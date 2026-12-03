package app.calorielog.ui.start

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.calorielog.chat.ConversationStore
import app.calorielog.chat.TemporaryChatPolicy
import app.calorielog.chat.UnsettledConversation
import app.calorielog.core.Targets
import app.calorielog.core.Totals
import app.calorielog.settings.KeyVault
import app.calorielog.settings.SettingsStore
import app.calorielog.settings.SetupItem
import app.calorielog.settings.missingSetup
import app.calorielog.sheets.LogFailure
import app.calorielog.sheets.LogRepository
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class StartState(
    val today: LocalDate,
    val totals: Totals? = null,
    val targets: Targets? = null,
    val failure: LogFailure? = null,
    val loading: Boolean = false,
    val missing: List<SetupItem> = emptyList(),
    val canContinue: Boolean = false,
    val minutesSinceLastChat: Long? = null,
    /** Conversations holding a meal that was approved but is not known to be in the sheet. */
    val unsettled: List<UnsettledConversation> = emptyList(),
)

class StartViewModel(
    private val logRepository: LogRepository,
    private val conversations: ConversationStore,
    private val settings: SettingsStore,
    private val keyVault: KeyVault,
    private val clock: Clock,
) : ViewModel() {
    private val _state = MutableStateFlow(StartState(today = logRepository.today()))
    val state: StateFlow<StartState> = _state

    init {
        viewModelScope.launch {
            logRepository.state.collect { log ->
                _state.update {
                    it.copy(totals = log.totals, targets = log.snapshot?.targets, failure = log.failure, loading = log.loading)
                }
            }
        }
    }

    /** Call whenever the start screen comes to the front. */
    fun onShown() {
        val now = clock.instant()
        val temporary = conversations.temporary()
        val canContinue = TemporaryChatPolicy.canContinue(temporary, now)
        _state.update {
            it.copy(
                today = logRepository.today(),
                missing = missingSetup(settings.settings.value, keyVault),
                canContinue = canContinue,
                minutesSinceLastChat = temporary?.takeIf { canContinue }?.let { chat -> Duration.between(chat.updatedAt, now).toMinutes() },
                unsettled = conversations.unsettled(),
            )
        }
        viewModelScope.launch { logRepository.refresh() }
    }

    /** Starts a fresh temporary chat and returns its id. */
    fun startOneOff(): String = conversations.newTemporary(clock.instant()).id

    fun continueLast(): String = ConversationStore.TEMPORARY_ID
}
