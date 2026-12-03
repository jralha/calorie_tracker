package app.calorielog.sheets

import app.calorielog.core.HistoryDigest
import app.calorielog.core.Totals
import app.calorielog.settings.SettingsStore
import java.time.Clock
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class LogState(
    val snapshot: SheetSnapshot? = null,
    val totals: Totals? = null,
    val failure: LogFailure? = null,
    val loading: Boolean = false,
)

/** The app's view of the sheet. The log itself is never stored on the phone. */
class LogRepository(
    private val api: SheetsApi,
    private val settings: SettingsStore,
    private val clock: Clock,
) {
    private val _state = MutableStateFlow(LogState())
    val state: StateFlow<LogState> = _state

    /** Today on the phone's clock. */
    fun today(): LocalDate = LocalDate.now(clock)

    suspend fun refresh() {
        val spreadsheetId = settings.settings.value.spreadsheetId
        if (spreadsheetId == null) {
            _state.value = LogState()
            return
        }
        _state.update { it.copy(loading = true) }
        try {
            accept(api.read(spreadsheetId))
        } catch (e: SheetError) {
            _state.update { it.copy(failure = e.toLogFailure(), loading = false) }
            // The stored "signed in" flag must not outlive the sign-in itself.
            if (e == SheetError.AuthRequired) settings.update { it.copy(googleAuthorized = false) }
        }
    }

    /** Takes a snapshot that was just read, for example after a successful log. */
    fun accept(snapshot: SheetSnapshot) {
        val failure = when {
            snapshot.logSheetId == null -> LogFailure.NO_LOG_TAB
            !snapshot.log.headerOk -> LogFailure.UNEXPECTED_HEADERS
            else -> null
        }
        _state.value = LogState(snapshot, snapshot.log.totalsFor(today()), failure, loading = false)
    }

    fun historyDigest(): String = _state.value.snapshot?.let { HistoryDigest.build(it.log.rows) }.orEmpty()
}
