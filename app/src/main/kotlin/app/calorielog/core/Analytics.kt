package app.calorielog.core

import java.time.DayOfWeek
import java.time.LocalDate

enum class Metric { CALORIES, PROTEIN }

/** How far back the charts go, in calendar days ending yesterday. */
enum class TimeSpan(val days: Long?) { MONTH(30), QUARTER(90), ALL(null) }

/** The means of the 3, 7 and 14 most recent logged days; null where there are not that many yet. */
data class Averages(val three: Double?, val seven: Double?, val fourteen: Double?)

data class DayPoint(val date: LocalDate, val value: Double, val averages: Averages)

data class WeekdayMean(val day: DayOfWeek, val mean: Double?, val days: Int)

/**
 * What the Analytics tab shows for one metric. Only days with something logged count, and today is
 * left out until it is over, so a half-logged or forgotten day does not read as a low one.
 */
data class Analytics(
    /** As of the latest counted day, whatever the span; null when no day counts at all. */
    val latest: Averages?,
    /** The counted days inside the span, oldest first. */
    val points: List<DayPoint>,
    /** Sunday to Saturday, over the days inside the span. */
    val weekdays: List<WeekdayMean>,
    val from: LocalDate,
    val to: LocalDate,
) {
    companion object {
        private val SUNDAY_FIRST = listOf(DayOfWeek.SUNDAY) + DayOfWeek.entries.filter { it != DayOfWeek.SUNDAY }

        fun of(rows: List<LogRow>, metric: Metric, span: TimeSpan, today: LocalDate): Analytics {
            val days = rows.filter { it.date.isBefore(today) }
                .groupBy { it.date }
                .map { (date, logged) -> date to logged.sumOf { if (metric == Metric.CALORIES) it.kcal else it.proteinG } }
                .sortedBy { it.first }
            val values = days.map { it.second }

            fun mean(count: Int, endingAt: Int): Double? =
                if (endingAt + 1 < count) null else values.subList(endingAt + 1 - count, endingAt + 1).average()

            // Worked out over the whole log, so the left edge of a short span is already right.
            val all = days.mapIndexed { i, (date, value) -> DayPoint(date, value, Averages(mean(3, i), mean(7, i), mean(14, i))) }

            val to = today.minusDays(1)
            val from = span.days?.let { today.minusDays(it) } ?: days.firstOrNull()?.first ?: to
            val shown = all.filter { !it.date.isBefore(from) }
            val weekdays = SUNDAY_FIRST.map { day ->
                val matching = shown.filter { it.date.dayOfWeek == day }
                WeekdayMean(day, matching.takeIf { it.isNotEmpty() }?.map { it.value }?.average(), matching.size)
            }
            return Analytics(all.lastOrNull()?.averages, shown, weekdays, from, to)
        }
    }
}
