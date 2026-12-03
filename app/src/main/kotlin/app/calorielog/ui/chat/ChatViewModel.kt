package app.calorielog.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.calorielog.chat.AgentContext
import app.calorielog.chat.AgentSession
import app.calorielog.chat.Conversation
import app.calorielog.chat.ConversationKind
import app.calorielog.chat.ConversationStore
import app.calorielog.chat.Entry
import app.calorielog.chat.ProposalEntry
import app.calorielog.chat.ProposalState
import app.calorielog.chat.RefScope
import app.calorielog.chat.ReferenceStore
import app.calorielog.chat.SendError
import app.calorielog.chat.SendResult
import app.calorielog.core.HistoryDigest
import app.calorielog.core.LogRow
import app.calorielog.core.Targets
import app.calorielog.core.Totals
import app.calorielog.gemini.LookupRoute
import app.calorielog.settings.KeyVault
import app.calorielog.settings.SettingsStore
import app.calorielog.settings.SetupItem
import app.calorielog.settings.missingSetup
import app.calorielog.sheets.LogFailure
import app.calorielog.sheets.LogRepository
import app.calorielog.sheets.LogResult
import app.calorielog.sheets.SheetLogger
import java.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatState(
    val exists: Boolean = true,
    val conversationId: String = "",
    val name: String? = null,
    val isTemporary: Boolean = true,
    val entries: List<Entry> = emptyList(),
    val sending: Boolean = false,
    val pendingText: String? = null,
    val pendingImages: Int = 0,
    val sendError: SendError? = null,
    val missing: List<SetupItem> = emptyList(),
    val totals: Totals? = null,
    val targets: Targets? = null,
)

/**
 * One conversation: talking to the agent, and logging approved cards.
 *
 * Only one thing runs at a time. While the agent is replying, cards cannot be edited or logged,
 * and while a card is being written, no message is sent. That keeps every change to the stored
 * conversation in order.
 */
class ChatViewModel(
    conversationId: String,
    private val session: AgentSession,
    private val logger: SheetLogger,
    private val logRepository: LogRepository,
    private val conversations: ConversationStore,
    private val references: ReferenceStore,
    private val settings: SettingsStore,
    private val keyVault: KeyVault,
    private val clock: Clock,
) : ViewModel() {
    private var conversationId: String = conversationId
    private var conversation: Conversation? = conversations.load(conversationId)
        ?: if (conversationId == ConversationStore.TEMPORARY_ID) conversations.newTemporary(clock.instant()) else null

    private val _state = MutableStateFlow(
        conversation?.let {
            ChatState(conversationId = it.id, name = it.name, isTemporary = it.kind == ConversationKind.TEMPORARY, entries = it.entries)
        } ?: ChatState(exists = false, conversationId = conversationId),
    )
    val state: StateFlow<ChatState> = _state

    init {
        viewModelScope.launch {
            logRepository.state.collect { log -> _state.update { it.copy(totals = log.totals, targets = log.snapshot?.targets) } }
        }
        if (conversation != null) {
            refreshLogIfNeeded()
            // A card still marked as being written means the app stopped mid-write. Settle it now.
            cards().filter { it.state == ProposalState.LOGGING }.forEach { card ->
                viewModelScope.launch { performLog(card.id) }
            }
        }
    }

    /** Call when the screen comes back to the front, for example after a visit to Settings. */
    fun onShown() {
        _state.update { it.copy(missing = emptyList()) }
        refreshLogIfNeeded()
    }

    /** Returns true when the message was accepted, so the screen knows it can clear the input. */
    fun send(text: String, images: List<ByteArray>): Boolean {
        val current = conversation ?: return false
        if (isBusy()) return false
        if (text.isBlank() && images.isEmpty()) return false
        val missing = missingSetup(settings.settings.value, keyVault)
        if (missing.isNotEmpty()) {
            _state.update { it.copy(missing = missing) }
            return false
        }
        val apiKey = keyVault.apiKey() ?: return false
        val model = settings.settings.value.model ?: return false

        val names = images.map { conversations.addImage(current.id, it, "jpg") }
        _state.update {
            it.copy(sending = true, sendError = null, missing = emptyList(), pendingText = text.trim(), pendingImages = images.size)
        }
        viewModelScope.launch {
            if (logRepository.state.value.snapshot == null) logRepository.refresh()
            apply(session.send(conversation ?: current, apiKey, model, context(), text, names))
        }
        return true
    }

    /** Sends the message that failed last time again. */
    fun retrySend() {
        val current = conversation ?: return
        if (isBusy()) return
        val apiKey = keyVault.apiKey()
        val model = settings.settings.value.model
        if (apiKey == null || model == null) {
            _state.update { it.copy(missing = missingSetup(settings.settings.value, keyVault)) }
            return
        }
        _state.update { it.copy(sending = true, sendError = null) }
        viewModelScope.launch { apply(session.retry(current, apiKey, model, context())) }
    }

    fun editRow(proposalId: String, index: Int, row: LogRow) {
        val card = editableCard(proposalId) ?: return
        if (index !in card.rows.indices) return
        updateCard(proposalId) { it.reopened().copy(rows = it.rows.toMutableList().apply { set(index, row) }) }
    }

    fun removeRow(proposalId: String, index: Int) {
        val card = editableCard(proposalId) ?: return
        if (index !in card.rows.indices) return
        updateCard(proposalId) {
            if (it.rows.size == 1) {
                it.copy(state = ProposalState.SUPERSEDED)
            } else {
                it.reopened().copy(rows = it.rows.toMutableList().apply { removeAt(index) })
            }
        }
    }

    /** Writes the card to the sheet. This is the only path that writes, and only on the owner's tap. */
    fun logIt(proposalId: String) {
        val card = cards().firstOrNull { it.id == proposalId } ?: return
        if (_state.value.sending) return
        if (card.state != ProposalState.DRAFT && card.state != ProposalState.FAILED) return
        val missing = missingSetup(settings.settings.value, keyVault).filter { it != SetupItem.GEMINI_KEY }
        if (missing.isNotEmpty()) {
            _state.update { it.copy(missing = missing) }
            return
        }
        // Saved as "being written" before the write starts, so a crash mid-write is noticed on reopening.
        updateCard(proposalId) { it.copy(state = ProposalState.LOGGING, failure = null) }
        viewModelScope.launch { performLog(proposalId) }
    }

    /** Turns the temporary chat into a saved conversation. Returns its new id, or null if it cannot. */
    fun keep(name: String): String? {
        val current = conversation ?: return null
        if (current.kind != ConversationKind.TEMPORARY || name.isBlank() || isBusy()) return null
        conversations.save(current)
        val kept = conversations.keepTemporary(name, clock.instant())
        conversation = kept
        conversationId = kept.id
        _state.update { it.copy(conversationId = kept.id, name = kept.name, isTemporary = false, entries = kept.entries) }
        return kept.id
    }

    private suspend fun performLog(proposalId: String) {
        val card = cards().firstOrNull { it.id == proposalId } ?: return
        val spreadsheetId = settings.settings.value.spreadsheetId
        if (spreadsheetId == null) {
            updateCard(proposalId) { it.copy(state = ProposalState.FAILED, failure = LogFailure.SHEET_NOT_FOUND, unresolved = it.baseline != null) }
            return
        }
        val result = logger.log(spreadsheetId, card.rows, card.baseline) { baseline ->
            updateCard(proposalId) { it.copy(baseline = baseline) }
        }
        when (result) {
            is LogResult.Logged -> {
                mutate { current ->
                    current.copy(
                        entries = current.entries.map {
                            if (it is ProposalEntry && it.id == proposalId) {
                                it.copy(state = ProposalState.LOGGED, failure = null, unresolved = false)
                            } else {
                                it
                            }
                        },
                        pendingNotes = current.pendingNotes + note(card.rows),
                    )
                }
                logRepository.accept(result.snapshot)
            }
            is LogResult.Failed -> updateCard(proposalId) {
                it.copy(state = ProposalState.FAILED, failure = result.reason, unresolved = result.mayHaveLanded)
            }
        }
    }

    private fun apply(result: SendResult) {
        conversation = result.conversation
        conversations.save(result.conversation)
        _state.update {
            it.copy(
                entries = result.conversation.entries,
                sending = false,
                pendingText = null,
                pendingImages = 0,
                sendError = result.error,
            )
        }
    }

    private fun context(): AgentContext = AgentContext(
        today = logRepository.today(),
        historyDigest = logRepository.historyDigest(),
        generalRefs = references.list(RefScope.General),
        conversationRefs = references.list(RefScope.Of(conversationId)),
        lookupAvailable = settings.route != LookupRoute.NONE,
    )

    private fun refreshLogIfNeeded() {
        if (logRepository.state.value.snapshot == null && settings.settings.value.spreadsheetId != null) {
            viewModelScope.launch { logRepository.refresh() }
        }
    }

    private fun cards(): List<ProposalEntry> = conversation?.entries.orEmpty().filterIsInstance<ProposalEntry>()

    private fun isBusy(): Boolean = _state.value.sending || cards().any { it.state == ProposalState.LOGGING }

    /** A card can be edited while it is a draft, or after a failure that is known not to have written anything. */
    private fun editableCard(proposalId: String): ProposalEntry? {
        if (_state.value.sending) return null
        val card = cards().firstOrNull { it.id == proposalId } ?: return null
        val editable = card.state == ProposalState.DRAFT || (card.state == ProposalState.FAILED && !card.unresolved)
        return card.takeIf { editable }
    }

    private fun ProposalEntry.reopened(): ProposalEntry =
        if (state == ProposalState.FAILED) copy(state = ProposalState.DRAFT, failure = null, baseline = null) else this

    private fun updateCard(proposalId: String, change: (ProposalEntry) -> ProposalEntry) = mutate { current ->
        current.copy(entries = current.entries.map { if (it is ProposalEntry && it.id == proposalId) change(it) else it })
    }

    private fun mutate(change: (Conversation) -> Conversation) {
        val next = change(conversation ?: return).copy(updatedAt = clock.instant())
        conversation = next
        conversations.save(next)
        _state.update { it.copy(entries = next.entries, name = next.name) }
    }

    private fun note(rows: List<LogRow>): String {
        val listed = rows.joinToString("; ") {
            "${it.date} ${it.description.trim()} (${HistoryDigest.number(it.kcal)} kcal, ${HistoryDigest.number(it.proteinG)} g protein)"
        }
        return "The owner logged ${rows.size} row${if (rows.size == 1) "" else "s"}: $listed."
    }
}
