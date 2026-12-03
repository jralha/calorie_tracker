package app.calorielog.core

import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalyticsTest {
    /** A Thursday. */
    private val today = LocalDate.of(2026, 12, 3)

    private fun row(daysAgo: Long, kcal: Double, protein: Double = 0.0) = LogRow(today.minusDays(daysAgo), "food", kcal, protein)

    private fun of(rows: List<LogRow>, metric: Metric = Metric.CALORIES, span: TimeSpan = TimeSpan.ALL) =
        Analytics.of(rows, metric, span, today)

    @Test
    fun rowsAreSummedIntoDaysForTheChosenMetric() {
        val rows = listOf(row(1, 500.0, 30.0), row(2, 100.0, 5.0), row(1, 700.0, 20.0))

        assertEquals(listOf(100.0, 1200.0), of(rows).points.map { it.value })
        assertEquals(listOf(5.0, 50.0), of(rows, Metric.PROTEIN).points.map { it.value })
    }

    @Test
    fun anAverageUsesTheMostRecentLoggedDaysAndSkipsEmptyOnes() {
        // Nothing was logged three days ago.
        val rows = listOf(row(4, 2400.0), row(2, 2100.0), row(1, 2700.0))

        assertEquals(2400.0, of(rows).latest!!.three!!, 0.001)
    }

    @Test
    fun todayAndLaterDatesAreLeftOutEverywhere() {
        val rows = listOf(row(1, 2000.0), row(0, 800.0), row(-2, 9000.0))

        val analytics = of(rows)

        assertEquals(listOf(today.minusDays(1)), analytics.points.map { it.date })
        assertEquals(1, analytics.weekdays.sumOf { it.days })
        assertEquals(today.minusDays(1), analytics.to)
    }

    @Test
    fun anAverageNeedsAsManyDaysAsItNames() {
        val rows = (1L..7L).map { row(it, it * 100.0) }

        val latest = of(rows).latest!!

        assertEquals(200.0, latest.three!!, 0.001)
        assertEquals(400.0, latest.seven!!, 0.001)
        assertNull(latest.fourteen)
        val points = of(rows).points
        assertNull(points[1].averages.three)
        assertEquals(600.0, points[2].averages.three!!, 0.001)
    }

    @Test
    fun aSpanCountsCalendarDaysEndingYesterdayAndItsAveragesLookFurtherBack() {
        val rows = listOf(row(33, 300.0), row(32, 600.0), row(31, 900.0), row(30, 1200.0), row(1, 1500.0))

        val month = of(rows, span = TimeSpan.MONTH)

        assertEquals(listOf(today.minusDays(30), today.minusDays(1)), month.points.map { it.date })
        assertEquals(900.0, month.points.first().averages.three!!, 0.001)
        assertEquals(today.minusDays(30), month.from)
        assertEquals(today.minusDays(33), of(rows, span = TimeSpan.ALL).from)
        assertEquals(5, of(rows, span = TimeSpan.QUARTER).points.size)
    }

    @Test
    fun theLatestAveragesDoNotDependOnTheSpan() {
        val rows = listOf(row(200, 1000.0), row(150, 2000.0), row(100, 3000.0))

        val month = of(rows, span = TimeSpan.MONTH)

        assertEquals(2000.0, month.latest!!.three!!, 0.001)
        assertTrue(month.points.isEmpty())
        assertTrue(month.weekdays.all { it.mean == null && it.days == 0 })
    }

    @Test
    fun weekdaysRunSundayToSaturdayAndAverageTheirOwnDays() {
        // 1 and 8 days ago are Wednesdays; 4 days ago is a Sunday.
        val rows = listOf(row(1, 2000.0), row(8, 3000.0), row(4, 1000.0))

        val weekdays = of(rows).weekdays

        assertEquals(DayOfWeek.SUNDAY, weekdays.first().day)
        assertEquals(DayOfWeek.SATURDAY, weekdays.last().day)
        assertEquals(7, weekdays.size)
        assertEquals(WeekdayMean(DayOfWeek.SUNDAY, 1000.0, 1), weekdays[0])
        assertEquals(WeekdayMean(DayOfWeek.WEDNESDAY, 2500.0, 2), weekdays[3])
        assertEquals(WeekdayMean(DayOfWeek.MONDAY, null, 0), weekdays[1])
    }

    @Test
    fun aLogWithOnlyTodayHasNothingToShow() {
        val analytics = of(listOf(row(0, 800.0)))

        assertNull(analytics.latest)
        assertTrue(analytics.points.isEmpty())
    }
}
