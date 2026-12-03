package app.calorielog.chat

import app.calorielog.gemini.AgentTools
import app.calorielog.gemini.GeminiApi
import app.calorielog.gemini.GeminiError
import app.calorielog.gemini.LookupResult
import app.calorielog.gemini.ParsedProposal
import app.calorielog.gemini.ProposalParser
import app.calorielog.gemini.ToolCall
import app.calorielog.gemini.WebLookup
import app.calorielog.gemini.WebSource
import java.time.Clock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

enum class SendError { NO_NETWORK, BAD_KEY, NO_ACCESS, MODEL_UNAVAILABLE, QUOTA, NO_CREDIT, BLOCKED, SERVER, TOO_LARGE, OTHER }

data class SendResult(val conversation: Conversation, val error: SendError? = null)

/**
 * Runs one turn of the conversation: the owner's message, the agent's reply, and any function
 * calls in between. It never writes to the sheet; a proposal only becomes a card.
 */
class AgentSession(
    private val gemini: GeminiApi,
    private val builder: RequestBuilder,
    private val lookup: WebLookup,
    private val newId: () -> String,
    private val clock: Clock,
) {
    suspend fun send(
        conversation: Conversation,
        apiKey: String,
        model: String,
        context: AgentContext,
        text: String,
        images: List<String>,
        onStarted: (Conversation) -> Unit = {},
    ): SendResult {
        val now = clock.instant()
        val message = UserEntry(newId(), now, text.trim(), images, notes = conversation.pendingNotes)
        val started = conversation.copy(
            entries = conversation.entries + message,
            pendingNotes = emptyList(),
            updatedAt = now,
        )
        // The caller stores the owner's message now, so it survives if the reply never arrives.
        onStarted(started)
        return run(started, message.id, apiKey, model, context)
    }

    /** Sends the message that failed last time again, without adding it a second time. */
    suspend fun retry(
        conversation: Conversation,
        apiKey: String,
        model: String,
        context: AgentContext,
        onStarted: (Conversation) -> Unit = {},
    ): SendResult {
        val unsent = conversation.entries.lastOrNull { it is UserEntry } as? UserEntry
        if (unsent == null || !unsent.unsent) return SendResult(conversation)
        val started = conversation.copy(
            entries = conversation.entries.map { if (it.id == unsent.id) unsent.copy(unsent = false) else it },
            updatedAt = clock.instant(),
        )
        onStarted(started)
        return run(started, unsent.id, apiKey, model, context)
    }

    private suspend fun run(
        started: Conversation,
        messageId: String,
        apiKey: String,
        model: String,
        context: AgentContext,
    ): SendResult {
        var current = started
        val lookupSources = mutableListOf<WebSource>()
        var saidSomething = false

        repeat(MAX_TOOL_ROUNDS) {
            val reply = try {
                gemini.generate(apiKey, builder.build(current, context, model))
            } catch (e: GeminiError) {
                return failed(started, messageId, e.toSendError())
            } catch (e: RequestTooLarge) {
                return failed(started, messageId, SendError.TOO_LARGE)
            }
            // A reply with neither text nor a call gives the owner nothing and would only clutter the history.
            if (reply.text.isBlank() && reply.calls.isEmpty()) return failed(started, messageId, SendError.OTHER)
            current = current.plus(ModelEntry(newId(), clock.instant(), reply.text, reply.rawContentJson, reply.sources, reply.calls))
            if (reply.text.isNotBlank()) saidSomething = true
            if (reply.calls.isEmpty()) return SendResult(withSources(current, lookupSources))

            val results = mutableListOf<ToolResultItem>()
            var onlyAcceptedProposals = true
            for (call in reply.calls) {
                when (call.name) {
                    AgentTools.PROPOSE_ROWS -> when (val parsed = ProposalParser.parse(call.argsJson, context.today)) {
                        is ParsedProposal.Ok -> {
                            current = current.copy(entries = current.entries.map(::supersedeDraft))
                                .plus(ProposalEntry(newId(), clock.instant(), parsed.rows, ProposalState.DRAFT))
                            saidSomething = true
                            results += call.result(SHOWN_TO_OWNER)
                        }
                        is ParsedProposal.Invalid -> {
                            onlyAcceptedProposals = false
                            results += call.result(error(parsed.reason))
                        }
                    }
                    AgentTools.WEB_LOOKUP -> {
                        onlyAcceptedProposals = false
                        results += call.result(lookUp(call, apiKey, model, lookupSources))
                    }
                    else -> {
                        onlyAcceptedProposals = false
                        results += call.result(UNKNOWN_FUNCTION)
                    }
                }
            }
            current = current.plus(ToolResultEntry(newId(), clock.instant(), results))
            if (onlyAcceptedProposals) return SendResult(withSources(current, lookupSources))
        }

        // The agent kept calling functions without ever answering.
        return SendResult(withSources(current, lookupSources), if (saidSomething) null else SendError.OTHER)
    }

    private suspend fun lookUp(call: ToolCall, apiKey: String, model: String, sources: MutableList<WebSource>): String {
        val query = runCatching { (Json.parseToJsonElement(call.argsJson) as? JsonObject)?.get("query") as? JsonPrimitive }
            .getOrNull()?.content?.trim().orEmpty()
        if (query.isEmpty()) return MISSING_QUERY
        return when (val result = lookup.lookup(apiKey, model, query)) {
            LookupResult.Unavailable -> LOOKUP_UNAVAILABLE
            is LookupResult.Answer -> {
                sources += result.sources
                buildJsonObject {
                    put("answer", result.text)
                    putJsonArray("sources") {
                        result.sources.forEach {
                            add(
                                buildJsonObject {
                                    put("title", it.title)
                                    put("url", it.url)
                                },
                            )
                        }
                    }
                }.toString()
            }
        }
    }

    /** The owner's message stays in the chat, marked unsent; anything added after it in this call is dropped. */
    private fun failed(started: Conversation, messageId: String, error: SendError): SendResult = SendResult(
        started.copy(entries = started.entries.map { if (it.id == messageId && it is UserEntry) it.copy(unsent = true) else it }),
        error,
    )

    private fun withSources(conversation: Conversation, sources: List<WebSource>): Conversation {
        if (sources.isEmpty()) return conversation
        val last = conversation.entries.lastOrNull { it is ModelEntry } as? ModelEntry ?: return conversation
        val updated = last.copy(sources = (last.sources + sources).distinctBy { it.url })
        return conversation.copy(entries = conversation.entries.map { if (it.id == last.id) updated else it })
    }

    private fun supersedeDraft(entry: Entry): Entry =
        if (entry is ProposalEntry && entry.state == ProposalState.DRAFT) entry.copy(state = ProposalState.SUPERSEDED) else entry

    private fun Conversation.plus(entry: Entry): Conversation = copy(entries = entries + entry, updatedAt = entry.at)

    private fun ToolCall.result(resultJson: String) = ToolResultItem(id, name, resultJson)

    private fun error(reason: String): String = buildJsonObject { put("error", reason) }.toString()

    private fun GeminiError.toSendError(): SendError = when (this) {
        GeminiError.NoNetwork -> SendError.NO_NETWORK
        GeminiError.BadKey -> SendError.BAD_KEY
        GeminiError.NoAccess -> SendError.NO_ACCESS
        GeminiError.ModelUnavailable -> SendError.MODEL_UNAVAILABLE
        GeminiError.QuotaExceeded -> SendError.QUOTA
        GeminiError.OutOfCredits -> SendError.NO_CREDIT
        GeminiError.Blocked -> SendError.BLOCKED
        GeminiError.Server -> SendError.SERVER
        is GeminiError.Other -> SendError.OTHER
    }

    companion object {
        const val MAX_TOOL_ROUNDS = 4
        const val SHOWN_TO_OWNER = """{"status":"shown_to_owner"}"""
        const val LOOKUP_UNAVAILABLE = """{"error":"lookup_unavailable"}"""
        const val MISSING_QUERY = """{"error":"missing_query"}"""
        const val UNKNOWN_FUNCTION = """{"error":"unknown_function"}"""
    }
}
