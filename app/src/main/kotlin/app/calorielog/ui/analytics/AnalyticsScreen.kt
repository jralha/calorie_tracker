package app.calorielog.ui.analytics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.calorielog.R
import app.calorielog.core.Analytics
import app.calorielog.core.Averages
import app.calorielog.core.Metric
import app.calorielog.core.TimeSpan
import app.calorielog.ui.common.NumberText
import app.calorielog.ui.common.SetupNotice
import app.calorielog.ui.common.currentLocale
import app.calorielog.ui.common.messageRes
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle

/** Trends from the sheet's log: rolling averages, the values over time, and by weekday. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalyticsScreen(
    state: AnalyticsState,
    onMetric: (Metric) -> Unit,
    onSpan: (TimeSpan) -> Unit,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
    bottomBar: @Composable () -> Unit,
) {
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.tab_analytics)) }) },
        bottomBar = bottomBar,
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Choices(
                Metric.entries, state.metric, onMetric,
            ) { if (it == Metric.CALORIES) R.string.metric_calories else R.string.metric_protein }
            Choices(
                TimeSpan.entries, state.span, onSpan,
            ) {
                when (it) {
                    TimeSpan.MONTH -> R.string.span_month
                    TimeSpan.QUARTER -> R.string.span_quarter
                    TimeSpan.ALL -> R.string.span_all
                }
            }

            if (state.loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            SetupNotice(state.missing, onSettings)
            state.failure?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(it.messageRes()),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.action_try_again)) }
                }
            }

            val analytics = state.analytics ?: return@Column
            val latest = analytics.latest
            if (latest == null) {
                Text(stringResource(R.string.analytics_nothing_yet), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            LatestAverages(latest, state.metric)
            if (analytics.points.isEmpty()) {
                Text(stringResource(R.string.analytics_nothing_in_span), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            OverTime(analytics, state)
            ByWeekday(analytics, state)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choices(options: List<T>, selected: T, onChoose: (T) -> Unit, label: (T) -> Int) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onChoose(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) { Text(stringResource(label(option))) }
        }
    }
}

/** A value with its unit, or a dash where there are not enough days for it yet. */
@Composable
private fun amount(value: Double?, metric: Metric): String {
    if (value == null) return stringResource(R.string.totals_unknown)
    val number = NumberText.whole(value, currentLocale())
    return stringResource(if (metric == Metric.CALORIES) R.string.card_kcal else R.string.totals_grams, number)
}

@Composable
private fun LatestAverages(latest: Averages, metric: Metric) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            R.string.average_3 to latest.three,
            R.string.average_7 to latest.seven,
            R.string.average_14 to latest.fourteen,
        ).forEach { (label, value) ->
            OutlinedCard(modifier = Modifier.weight(1f)) {
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(label), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, minLines = 2)
                    Text(amount(value, metric), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverTime(analytics: Analytics, state: AnalyticsState) {
    // Kept as the date, so a new read of the sheet does not move the selection to another day.
    var picked by rememberSaveable(state.metric, state.span) { mutableStateOf<Long?>(null) }
    val index = analytics.points.indexOfFirst { it.date.toEpochDay() == picked }.takeIf { it >= 0 }
    val looks = chartLooks()
    val title = stringResource(R.string.chart_over_time)

    Text(title, style = MaterialTheme.typography.titleMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Legend(R.string.legend_daily, null, looks.daily)
        Legend(R.string.average_3, looks.three)
        Legend(R.string.average_7, looks.seven)
        Legend(R.string.average_14, looks.fourteen)
        if (state.target != null) Legend(R.string.legend_target, looks.target)
    }
    TimeChart(analytics, state.target, index, { picked = analytics.points[it].date.toEpochDay() }, title)

    val point = index?.let { analytics.points[it] }
    if (point == null) {
        Hint()
    } else {
        val date = point.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(currentLocale()))
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("$date · ${amount(point.value, state.metric)}", style = MaterialTheme.typography.titleSmall)
                listOf(
                    R.string.average_3 to point.averages.three,
                    R.string.average_7 to point.averages.seven,
                    R.string.average_14 to point.averages.fourteen,
                ).forEach { (label, value) ->
                    Text(stringResource(label) + ": " + amount(value, state.metric), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun ByWeekday(analytics: Analytics, state: AnalyticsState) {
    var picked by rememberSaveable(state.metric, state.span) { mutableStateOf<Int?>(null) }
    val title = stringResource(R.string.chart_by_weekday)

    Text(title, style = MaterialTheme.typography.titleMedium)
    WeekdayChart(analytics.weekdays, state.target, picked, { picked = it }, title)

    val weekday = picked?.let { analytics.weekdays.getOrNull(it) }
    if (weekday == null) {
        Hint()
    } else {
        val name = weekday.day.getDisplayName(TextStyle.FULL, currentLocale()).replaceFirstChar { it.titlecase() }
        OutlinedCard(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Column(modifier = Modifier.padding(12.dp)) {
                if (weekday.mean == null) {
                    Text(stringResource(R.string.weekday_none, name), style = MaterialTheme.typography.titleSmall)
                } else {
                    Text("$name · ${amount(weekday.mean, state.metric)}", style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.weekday_days_counted, weekday.days), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun Legend(label: Int, look: LineLook?, dot: androidx.compose.ui.graphics.Color? = null) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendSample(look, dot)
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun Hint() {
    Text(
        stringResource(R.string.chart_tap_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 4.dp),
    )
}
