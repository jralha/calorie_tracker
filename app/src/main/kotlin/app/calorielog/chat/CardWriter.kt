package app.calorielog.chat

import app.calorielog.core.HistoryDigest
import app.calorielog.core.LogRow
import app.calorielog.settings.SettingsStore
import app.calorielog.sheets.LogFailure
import app.calorielog.sheets.LogRepository
import app.calorielog.sheets.LogResult
import app.calorielog.sheets.SheetLogger
import java.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Writes approved cards to the sheet. This is the only thing in the app that writes there.
 *
 * It belongs to the app, not to a screen: a write the owner approved carries on when they leave
 * the conversation, and a card left mid-write when the app stopped is settled the next time the
 * app starts. Writes run one at a time, and a card that is already being written is never
 * started a second time.
 */
class CardWriter(
    private val conversations: ConversationStore,
    private val logger: SheetLogger,
    private val settings: SettingsStore,
    private val logRepository: LogRepository,
    private val scope: CoroutineScope,
    private val clock: Clock,
) {
    private val oneWriteAtATime = Mutex()
    private val inFlight = mutableSetOf<Pair<String, String>>()

    /**
     * Marks the card as being written and starts the write. Call this only for the owner's tap.
     * False when the card is not a draft or a failed card, so there is nothing to start.
     */
    fun submit(conversationId: String, proposalId: String): Boolean {
        var accepted = false
        conversations.update(conversationId) { conversation ->
            conversation.withCard(proposalId) { card ->
                if (card.state == ProposalState.DRAFT || card.state == ProposalState.FAILED) {
                    accepted = true
                    card.copy(state = ProposalState.LOGGING, failure = null)
                } else {
                    card
                }
            }
        }
        if (accepted) start(conversationId, proposalId)
        return accepted
    }

    /** Settles every card that was left mid-write, in every conversation. Safe to call at any time. */
    fun resumeInterrupted() {
        val saved = conversations.listSaved().mapNotNull { conversations.load(it.id) }
        for (conversation in listOfNotNull(conversations.temporary()) + saved) {
            conversation.entries.filterIsInstance<ProposalEntry>()
                .filter { it.state == ProposalState.LOGGING }
                .forEach { start(conversation.id, it.id) }
        }
    }

    private fun start(conversationId: String, proposalId: String) {
        val key = conversationId to proposalId
        synchronized(inFlight) { if (!inFlight.add(key)) return }
        scope.launch {
            try {
                oneWriteAtATime.withLock { write(conversationId, proposalId) }
            } finally {
                synchronized(inFlight) { inFlight.remove(key) }
            }
        }
    }

    private suspend fun write(conversationId: String, proposalId: String) {
        val card = conversations.load(conversationId)?.entries?.filterIsInstance<ProposalEntry>()?.firstOrNull { it.id == proposalId }
        if (card == null || card.state != ProposalState.LOGGING) return

        val spreadsheetId = settings.settings.value.spreadsheetId
        if (spreadsheetId == null) {
            fail(conversationId, proposalId, LogResult.Failed(LogFailure.SHEET_NOT_FOUND, mayHaveLanded = card.baseline != null))
            return
        }

        val result = logger.log(spreadsheetId, card.rows, card.baseline, card.acknowledged) { baseline ->
            // Saved before the write goes out, so a retry after a crash knows where to look.
            conversations.update(conversationId) { it.withCard(proposalId) { c -> c.copy(baseline = baseline) } }
        }
        when (result) {
            is LogResult.Logged -> {
                conversations.update(conversationId) { conversation ->
                    conversation
                        .withCard(proposalId) { it.copy(state = ProposalState.LOGGED, failure = null, unresolved = false) }
                        .copy(pendingNotes = conversation.pendingNotes + note(card.rows), updatedAt = clock.instant())
                }
                logRepository.accept(result.snapshot)
            }
            is LogResult.Failed -> fail(conversationId, proposalId, result)
        }
    }

    private fun fail(conversationId: String, proposalId: String, result: LogResult.Failed) {
        conversations.update(conversationId) { conversation ->
            conversation.withCard(proposalId) {
                it.copy(
                    state = ProposalState.FAILED,
                    failure = result.reason,
                    unresolved = result.mayHaveLanded,
                    acknowledged = it.acknowledged || result.acknowledged,
                )
            }.copy(updatedAt = clock.instant())
        }
        // The stored "signed in" flag must not outlive the sign-in itself.
        if (result.reason == LogFailure.SIGN_IN_NEEDED) settings.update { it.copy(googleAuthorized = false) }
    }

    private fun Conversation.withCard(proposalId: String, change: (ProposalEntry) -> ProposalEntry): Conversation =
        copy(entries = entries.map { if (it is ProposalEntry && it.id == proposalId) change(it) else it })

    /** Tells the agent, with the owner's next message, what was logged. */
    private fun note(rows: List<LogRow>): String {
        val listed = rows.joinToString("; ") {
            "${it.date} ${it.description.trim()} (${HistoryDigest.number(it.kcal)} kcal, ${HistoryDigest.number(it.proteinG)} g protein)"
        }
        return "The owner logged ${rows.size} row${if (rows.size == 1) "" else "s"}: $listed."
    }
}
