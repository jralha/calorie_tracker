package app.calorielog.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.calorielog.chat.AgentContext
import app.calorielog.chat.AgentSession
import app.calorielog.chat.CardWriter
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
import app.calorielog.chat.UserEntry
import app.calorielog.chat.without
import app.calorielog.core.LogRow
import app.calorielog.core.RowRules
import app.calorielog.core.Targets
import app.calorielog.core.Totals
import app.calorielog.gemini.LookupRoute
import app.calorielog.settings.KeyVault
import app.calorielog.settings.SettingsStore
import app.calorielog.settings.SetupItem
import app.calorielog.settings.missingSetup
import app.calorielog.sheets.LogRepository
import java.time.Clock
import java.time.LocalDate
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
    /** Photos waiting to go with the next message. */
    val attached: List<ByteArray> = emptyList(),
    val sendError: SendError? = null,
    val missing: List<SetupItem> = emptyList(),
    val totals: Totals? = null,
    val targets: Targets? = null,
    val today: LocalDate,
) {
    val attachedCount: Int get() = attached.size
}

/**
 * One conversation: talking to the agent, and asking for approved cards to be logged.
 *
 * The stored conversation is the truth. This class changes it only through the store, and hears
 * about changes made elsewhere, such as the [CardWriter] settling a card. Writing to the sheet is
 * the writer's job, so it carries on if the owner leaves this screen.
 *
 * Only one thing runs at a time here: no message is sent while a card is being written, and
 * cards cannot be edited or logged while the agent is replying.
 */
class ChatViewModel(
    conversationId: String,
    private val session: AgentSession,
    private val writer: CardWriter,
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

    /** Photos picked for the next message. Kept here so they survive the screen being rebuilt. */
    private var attached: List<ByteArray> = emptyList()

    private val _state = MutableStateFlow(ChatState(exists = conversation != null, conversationId = conversationId, today = logRepository.today()))
    val state: StateFlow<ChatState> = _state

    init {
        conversation?.let(::publish)
        if (conversation != null) {
            // A message with no reply after it means the app stopped while waiting. Offer it again.
            val last = conversation?.entries?.lastOrNull()
            if (last is UserEntry && !last.unsent && !last.replyDeleted) {
                change { it.copy(entries = it.entries.dropLast(1) + last.copy(unsent = true)) }
            }
            viewModelScope.launch {
                conversations.changes.collect { changedId ->
                    if (changedId == this@ChatViewModel.conversationId) conversations.load(changedId)?.let(::publish)
                }
            }
            refreshLogIfNeeded()
            // A card still marked as being written means the app stopped mid-write. Settle it now.
            writer.resumeInterrupted()
        }
        viewModelScope.launch {
            logRepository.state.collect { log -> _state.update { it.copy(totals = log.totals, targets = log.snapshot?.targets) } }
        }
    }

    /** Call when the screen comes back to the front, for example after a visit to Settings. */
    fun onShown() {
        _state.update { it.copy(missing = emptyList(), today = logRepository.today()) }
        refreshLogIfNeeded()
    }

    fun attach(photos: List<ByteArray>) {
        attached = attached + photos
        _state.update { it.copy(attached = attached) }
    }

    fun removeAttached(index: Int) {
        if (index !in attached.indices) return
        attached = attached.filterIndexed { i, _ -> i != index }
        _state.update { it.copy(attached = attached) }
    }

    /** Returns true when the message was accepted, so the screen knows it can clear the input. */
    fun send(text: String, images: List<ByteArray> = emptyList()): Boolean {
        val current = conversation ?: return false
        if (isBusy()) return false
        val photos = attached + images
        if (text.isBlank() && photos.isEmpty()) return false
        val missing = missingSetup(settings.settings.value, keyVault)
        if (missing.isNotEmpty()) {
            _state.update { it.copy(missing = missing) }
            return false
        }
        val apiKey = keyVault.apiKey() ?: return false
        val model = settings.settings.value.model ?: return false

        val names = photos.map { conversations.addImage(current.id, it, "jpg") }
        attached = emptyList()
        _state.update { it.copy(sending = true, sendError = null, missing = emptyList(), attached = emptyList()) }
        viewModelScope.launch {
            if (logRepository.state.value.snapshot == null) logRepository.refresh()
            finish(session.send(conversation ?: current, apiKey, model, context(), text, names, onStarted = ::store))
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
        viewModelScope.launch { finish(session.retry(current, apiKey, model, context(), onStarted = ::store)) }
    }

    fun editRow(proposalId: String, index: Int, row: LogRow) {
        val card = editableCard(proposalId) ?: return
        if (index !in card.rows.indices || !RowRules.isValid(row, logRepository.today())) return
        changeCard(proposalId) { it.reopened().copy(rows = it.rows.toMutableList().apply { set(index, row) }) }
    }

    fun removeRow(proposalId: String, index: Int) {
        val card = editableCard(proposalId) ?: return
        if (index !in card.rows.indices) return
        changeCard(proposalId) {
            if (it.rows.size == 1) {
                it.copy(state = ProposalState.SUPERSEDED)
            } else {
                it.reopened().copy(rows = it.rows.toMutableList().apply { removeAt(index) })
            }
        }
    }

    /** Logs a draft card with today's date on every row. */
    fun logToday(proposalId: String) = logOn(proposalId, logRepository.today())

    /**
     * Logs a draft card with [date] on every row. Nothing else about the rows changes. A card that
     * has already been sent keeps its dates, since a retry has to look for what was sent.
     */
    fun logOn(proposalId: String, date: LocalDate) {
        val card = cards().firstOrNull { it.id == proposalId } ?: return
        if (_state.value.sending || card.state != ProposalState.DRAFT) return
        if (!RowRules.dateOk(date, logRepository.today()) || reportMissingSheetSetup()) return
        if (card.rows.any { it.date != date }) {
            changeCard(proposalId) { it.copy(rows = it.rows.map { row -> row.copy(date = date) }) }
        }
        logIt(proposalId)
    }

    /** Asks for the card to be written to the sheet as it stands. Only the owner's tap reaches this. */
    fun logIt(proposalId: String) {
        val card = cards().firstOrNull { it.id == proposalId } ?: return
        if (_state.value.sending) return
        if (card.state != ProposalState.DRAFT && card.state != ProposalState.FAILED) return
        if (reportMissingSheetSetup()) return
        writer.submit(conversationId, proposalId)
        reload()
    }

    private fun reportMissingSheetSetup(): Boolean {
        val missing = missingSetup(settings.settings.value, keyVault).filter { it != SetupItem.GEMINI_KEY }
        if (missing.isNotEmpty()) _state.update { it.copy(missing = missing) }
        return missing.isNotEmpty()
    }

    /** Retires a failed card the owner no longer wants. Nothing is written or removed in the sheet. */
    fun dismiss(proposalId: String) {
        if (cards().firstOrNull { it.id == proposalId }?.state != ProposalState.FAILED) return
        changeCard(proposalId) { if (it.state == ProposalState.FAILED) it.copy(state = ProposalState.SUPERSEDED) else it }
    }

    /** Deletes one message or card from the chat, with its photos. Nothing in the sheet changes. */
    fun delete(entryId: String) {
        if (_state.value.sending) return
        val message = conversation?.entries?.firstOrNull { it.id == entryId } as? UserEntry
        change { it.without(entryId) }
        message?.images?.forEach { conversations.deleteImage(conversationId, it) }
        _state.update { it.copy(sendError = null) }
    }

    /** Turns the temporary chat into a saved conversation. Returns its new id, or null if it cannot. */
    fun keep(name: String): String? {
        val current = conversation ?: return null
        if (current.kind != ConversationKind.TEMPORARY || name.isBlank() || isBusy()) return null
        val kept = conversations.keepTemporary(name, clock.instant())
        conversationId = kept.id
        publish(kept)
        return kept.id
    }

    private fun finish(result: SendResult) {
        store(result.conversation)
        _state.update { it.copy(sending = false, sendError = result.error) }
    }

    private fun store(updated: Conversation) {
        conversations.save(updated)
        publish(updated)
    }

    private fun publish(updated: Conversation) {
        conversation = updated
        _state.update {
            it.copy(
                conversationId = updated.id,
                name = updated.name,
                isTemporary = updated.kind == ConversationKind.TEMPORARY,
                entries = updated.entries,
            )
        }
    }

    private fun reload() {
        conversations.load(conversationId)?.let(::publish)
    }

    private fun change(change: (Conversation) -> Conversation) {
        conversations.update(conversationId) { change(it).copy(updatedAt = clock.instant()) }?.let(::publish)
    }

    private fun changeCard(proposalId: String, change: (ProposalEntry) -> ProposalEntry) = change { current ->
        current.copy(entries = current.entries.map { if (it is ProposalEntry && it.id == proposalId) change(it) else it })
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
        if (state == ProposalState.FAILED) copy(state = ProposalState.DRAFT, failure = null, baseline = null, acknowledged = false) else this
}
