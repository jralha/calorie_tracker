package app.calorielog.ui.analytics

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartMathTest {
    private val from = LocalDate.of(2026, 11, 1)
    private val to = from.plusDays(10)

    @Test
    fun theAxisStartsAtZeroAndEndsOnARoundNumberAtOrAboveTheLargestValue() {
        assertEquals(listOf(0.0, 1000.0, 2000.0, 3000.0, 4000.0), ChartMath.ticks(3258.1))
        listOf(0.4, 7.0, 99.0, 100.0, 244.6, 2432.0, 5000.0, 19999.0).forEach { max ->
            val ticks = ChartMath.ticks(max)
            assertEquals(0.0, ticks.first(), 0.0)
            assertTrue("$max -> $ticks", ticks.size in 3..6)
            assertTrue("$max -> $ticks", ticks.last() >= max)
        }
    }

    @Test
    fun anAxisForNothingStillHasHeight() {
        assertTrue(ChartMath.ticks(0.0).last() > 0)
    }

    @Test
    fun datesArePlacedByCalendar() {
        assertEquals(0f, ChartMath.position(from, from, to), 0f)
        assertEquals(0.3f, ChartMath.position(from.plusDays(3), from, to), 0.0001f)
        assertEquals(1f, ChartMath.position(to, from, to), 0f)
        assertEquals(0.5f, ChartMath.position(from, from, from), 0f)
    }

    @Test
    fun aTapPicksTheNearestLoggedDay() {
        val dates = listOf(from, from.plusDays(2), to)

        assertEquals(0, ChartMath.nearest(0.05f, dates, from, to))
        assertEquals(1, ChartMath.nearest(0.4f, dates, from, to))
        assertEquals(2, ChartMath.nearest(1.3f, dates, from, to))
        assertNull(ChartMath.nearest(0.5f, emptyList(), from, to))
    }

    @Test
    fun aTapPicksTheBarUnderIt() {
        assertEquals(0, ChartMath.bar(-0.1f))
        assertEquals(0, ChartMath.bar(0.1f))
        assertEquals(3, ChartMath.bar(0.5f))
        assertEquals(6, ChartMath.bar(1f))
    }
}
