package app.calorielog.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.floor

/** Google Sheets stores a date as the number of days since 1899-12-30. */
object SheetDate {
    private val EPOCH: LocalDate = LocalDate.of(1899, 12, 30)
    private const val MAX_SERIAL = 2_958_465.0 // 9999-12-31

    fun toSerial(date: LocalDate): Long = ChronoUnit.DAYS.between(EPOCH, date)

    fun fromSerial(serial: Double): LocalDate? {
        if (serial.isNaN() || serial <= 0.0 || serial > MAX_SERIAL) return null
        return EPOCH.plusDays(floor(serial).toLong())
    }
}
