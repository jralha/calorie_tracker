package app.calorielog.ui.analytics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.calorielog.core.Analytics
import app.calorielog.core.Metric
import app.calorielog.core.TimeSpan
import app.calorielog.settings.KeyVault
import app.calorielog.settings.SettingsStore
import app.calorielog.settings.SetupItem
import app.calorielog.settings.missingSetup
import app.calorielog.sheets.LogFailure
import app.calorielog.sheets.LogRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the owner is looking at. Lives as long as the app, not the screen. */
class AnalyticsChoices {
    val metric = MutableStateFlow(Metric.CALORIES)
    val span = MutableStateFlow(TimeSpan.MONTH)
}

data class AnalyticsState(
    val metric: Metric,
    val span: TimeSpan,
    val analytics: Analytics? = null,
    val target: Double? = null,
    val loading: Boolean = false,
    val failure: LogFailure? = null,
    val missing: List<SetupItem> = emptyList(),
)

/** The Analytics tab. It only ever reads. */
class AnalyticsViewModel(
    private val logRepository: LogRepository,
    private val settings: SettingsStore,
    private val keyVault: KeyVault,
    private val choices: AnalyticsChoices,
) : ViewModel() {
    private val _state = MutableStateFlow(AnalyticsState(choices.metric.value, choices.span.value))
    val state: StateFlow<AnalyticsState> = _state

    init {
        viewModelScope.launch {
            combine(logRepository.state, choices.metric, choices.span) { log, metric, span -> Triple(log, metric, span) }
                .collect { (log, metric, span) ->
                    val readable = log.snapshot?.takeIf { it.logSheetId != null && it.log.headerOk }
                    _state.update {
                        it.copy(
                            metric = metric,
                            span = span,
                            analytics = readable?.let { sheet -> Analytics.of(sheet.log.rows, metric, span, logRepository.today()) },
                            target = readable?.targets?.let { t -> if (metric == Metric.CALORIES) t.kcal else t.proteinG },
                            loading = log.loading,
                            failure = log.failure,
                        )
                    }
                }
        }
    }

    /** Call whenever the tab comes to the front. */
    fun onShown() {
        // Reading the sheet does not involve Gemini, so a missing key does not matter here.
        val missing = missingSetup(settings.settings.value, keyVault).filter { it != SetupItem.GEMINI_KEY }
        _state.update { it.copy(missing = missing) }
        if (missing.isEmpty()) retry()
    }

    fun retry() {
        viewModelScope.launch { logRepository.refresh() }
    }

    fun choose(metric: Metric) {
        choices.metric.value = metric
    }

    fun choose(span: TimeSpan) {
        choices.span.value = span
    }
}
