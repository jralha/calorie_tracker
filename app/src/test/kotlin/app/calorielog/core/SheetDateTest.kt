package app.calorielog.core

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SheetDateTest {
    @Test
    fun convertsDatesToSheetSerials() {
        assertEquals(46286L, SheetDate.toSerial(LocalDate.of(2026, 9, 21)))
        assertEquals(46358L, SheetDate.toSerial(LocalDate.of(2026, 12, 2)))
    }

    @Test
    fun convertsSerialsToDates() {
        assertEquals(LocalDate.of(2026, 9, 21), SheetDate.fromSerial(46286.0))
    }

    @Test
    fun ignoresTheTimePart() {
        assertEquals(LocalDate.of(2026, 9, 21), SheetDate.fromSerial(46286.75))
    }

    @Test
    fun rejectsSerialsThatAreNotDates() {
        assertNull(SheetDate.fromSerial(0.0))
        assertNull(SheetDate.fromSerial(-3.0))
        assertNull(SheetDate.fromSerial(Double.NaN))
        assertNull(SheetDate.fromSerial(1e15))
    }
}
