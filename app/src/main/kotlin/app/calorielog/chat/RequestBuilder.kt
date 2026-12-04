package app.calorielog.chat

import app.calorielog.gemini.AgentPrompt
import app.calorielog.gemini.AgentTools
import app.calorielog.gemini.GenerateRequest
import app.calorielog.gemini.Part
import app.calorielog.gemini.PromptInput
import app.calorielog.gemini.Turn
import java.time.LocalDate

/** Everything the agent is given for a turn besides the conversation itself. */
data class AgentContext(
    val today: LocalDate,
    val historyDigest: String,
    val generalRefs: List<Reference>,
    val conversationRefs: List<Reference>,
    val lookupAvailable: Boolean,
)

interface FileSource {
    fun chatImage(conversationId: String, fileName: String): ByteArray

    fun referenceFile(scope: RefScope, fileName: String): ByteArray
}

/** The request would carry more inline data than the API accepts. Nothing is dropped to make it fit. */
class RequestTooLarge : Exception("The photos and reference files are too large to send together")

/** Turns a stored conversation into one Gemini request. */
class RequestBuilder(private val files: FileSource) {
    fun build(conversation: Conversation, context: AgentContext, model: String): GenerateRequest {
        val labelled = context.conversationRefs.map { CONVERSATION_LABEL to it } + context.generalRefs.map { GENERAL_LABEL to it }
        val textReferences = labelled
            .filter { (_, reference) -> reference.kind == ReferenceKind.TEXT }
            .map { (label, reference) -> "$label: ${reference.name}" to reference.text.orEmpty() }
        val system = AgentPrompt.system(
            PromptInput(context.today, context.historyDigest, textReferences, context.lookupAvailable),
        )

        val turns = merge(listOfNotNull(referenceTurn(conversation.id, labelled)) + conversationTurns(conversation))
        val inlineBytes = turns.filterIsInstance<Turn.User>()
            .flatMap { it.parts }
            .filterIsInstance<Part.Inline>()
            .sumOf { it.bytes.size.toLong() }
        if (inlineBytes > MAX_INLINE_BYTES) throw RequestTooLarge()

        return GenerateRequest(model, system, turns, AgentTools.forRequest(context.lookupAvailable))
    }

    private fun referenceTurn(conversationId: String, labelled: List<Pair<String, Reference>>): Turn.User? {
        val withFiles = labelled.filter { (_, reference) -> reference.files.isNotEmpty() }
        if (withFiles.isEmpty()) return null
        val parts = mutableListOf<Part>(Part.Text("Reference files follow."))
        for ((label, reference) in withFiles) {
            val scope = if (label == CONVERSATION_LABEL) RefScope.Of(conversationId) else RefScope.General
            parts += Part.Text("$label: ${reference.name}")
            reference.files.forEach { parts += Part.Inline(it.mimeType, files.referenceFile(scope, it.fileName)) }
        }
        return Turn.User(parts)
    }

    private fun conversationTurns(conversation: Conversation): List<Turn> {
        val entries = conversation.entries
        val starts = entries.indices.filter { entries[it] is UserEntry }
        if (starts.isEmpty()) return emptyList()
        val lastLogged = entries.indexOfLast { it is ProposalEntry && it.state == ProposalState.LOGGED }

        // An exchange is a message from the owner and everything up to the next one.
        val exchanges = starts.mapIndexed { i, start -> start until (starts.getOrNull(i + 1) ?: entries.size) }
        val (earlier, current) = exchanges.partition { it.first < lastLogged }
        val kept = earlier.takeLast(EARLIER_EXCHANGES).map { it to false } + current.map { it to true }

        val turns = mutableListOf<Turn>()
        for ((range, withImages) in kept) {
            // Cards are never sent, and neither is a model turn that said and called nothing.
            val sent = entries.subList(range.first, range.last + 1).filter {
                it !is ProposalEntry && !(it is ModelEntry && it.text.isBlank() && it.calls.isEmpty())
            }
            sent.forEachIndexed { index, entry ->
                when (entry) {
                    is UserEntry -> userTurn(conversation.id, entry, withImages)?.let { turns += it }
                    is ModelEntry -> {
                        turns += Turn.Model(entry.rawContentJson)
                        // The API refuses a function call that never gets an answer.
                        if (entry.calls.isNotEmpty() && sent.getOrNull(index + 1) !is ToolResultEntry) {
                            turns += Turn.User(entry.calls.map { Part.ToolResult(it.id, it.name, INTERRUPTED) })
                        }
                    }
                    is ToolResultEntry -> turns += Turn.User(
                        entry.results.map { Part.ToolResult(it.callId, it.name, it.resultJson) },
                    )
                    is ProposalEntry -> Unit
                }
            }
        }
        return turns
    }

    private fun userTurn(conversationId: String, entry: UserEntry, withImages: Boolean): Turn.User? {
        val parts = mutableListOf<Part>()
        entry.notes.forEach { parts += Part.Text("[note] $it") }
        if (entry.deleted) return Turn.User(listOf(Part.Text(DELETED_PLACEHOLDER)))
        if (entry.text.isNotBlank()) parts += Part.Text(entry.text)
        for (image in entry.images) {
            parts += if (withImages) {
                Part.Inline(imageType(image), files.chatImage(conversationId, image))
            } else {
                Part.Text(PHOTO_PLACEHOLDER)
            }
        }
        return if (parts.isEmpty()) null else Turn.User(parts)
    }

    /** Joins neighbouring owner turns into one, with function results first, as the API expects. */
    private fun merge(turns: List<Turn>): List<Turn> {
        val merged = mutableListOf<Turn>()
        for (turn in turns) {
            val previous = merged.lastOrNull()
            if (turn is Turn.User && previous is Turn.User) {
                val parts = previous.parts + turn.parts
                merged[merged.lastIndex] = Turn.User(parts.filter { it is Part.ToolResult } + parts.filter { it !is Part.ToolResult })
            } else {
                merged += turn
            }
        }
        return merged
    }

    private fun imageType(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }

    companion object {
        const val MAX_INLINE_BYTES = 15 * 1024 * 1024
        const val EARLIER_EXCHANGES = 8
        const val PHOTO_PLACEHOLDER = "[photo sent earlier]"
        const val DELETED_PLACEHOLDER = "[the owner deleted this message]"
        const val INTERRUPTED = """{"error":"interrupted"}"""
        private const val CONVERSATION_LABEL = "This conversation"
        private const val GENERAL_LABEL = "General"
    }
}
