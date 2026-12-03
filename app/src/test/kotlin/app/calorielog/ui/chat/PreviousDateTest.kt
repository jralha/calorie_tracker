package app.calorielog.ui.chat

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviousDateTest {
    private val today = LocalDate.of(2026, 12, 2)
    private val dayMillis = 86_400_000L

    private fun millis(date: LocalDate) = date.toEpochDay() * dayMillis

    @Test
    fun thePickersMidnightUtcIsReadAsThatCalendarDay() {
        assertEquals(today, PreviousDate.fromMillis(millis(today)))
        assertEquals(millis(today), PreviousDate.toMillis(today))
    }

    @Test
    fun onlyDaysBeforeTodayCanBePicked() {
        assertTrue(PreviousDate.canPick(millis(today.minusDays(1)), today))
        assertTrue(PreviousDate.canPick(millis(LocalDate.of(2000, 1, 1)), today))
        assertFalse(PreviousDate.canPick(millis(today), today))
        assertFalse(PreviousDate.canPick(millis(today.plusDays(1)), today))
        assertFalse(PreviousDate.canPick(millis(LocalDate.of(1999, 12, 31)), today))
    }

    @Test
    fun thePickerOpensOnTheCardsDateWhenItIsAlreadyInThePast() {
        assertEquals(today.minusDays(5), PreviousDate.startingAt(today.minusDays(5), today))
        assertEquals(today.minusDays(1), PreviousDate.startingAt(today, today))
    }
}
