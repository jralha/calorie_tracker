package app.calorielog.ui.chat

import app.calorielog.core.RowRules
import java.time.LocalDate

/** The calendar's view of dates: it counts each day as its midnight in UTC, whatever the phone's zone. */
object PreviousDate {
    private const val DAY_MILLIS = 86_400_000L

    fun toMillis(date: LocalDate): Long = date.toEpochDay() * DAY_MILLIS

    fun fromMillis(utcMillis: Long): LocalDate = LocalDate.ofEpochDay(Math.floorDiv(utcMillis, DAY_MILLIS))

    fun canPick(utcMillis: Long, today: LocalDate): Boolean {
        val date = fromMillis(utcMillis)
        return date.isBefore(today) && RowRules.dateOk(date, today)
    }

    /** The day selected when the calendar opens: the card's own date if it is earlier, else yesterday. */
    fun startingAt(cardDate: LocalDate, today: LocalDate): LocalDate =
        if (cardDate.isBefore(today)) cardDate else today.minusDays(1)
}
