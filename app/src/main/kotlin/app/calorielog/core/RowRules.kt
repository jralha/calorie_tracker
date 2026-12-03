package app.calorielog.core

import java.time.LocalDate

/** What a row must satisfy before the app will offer to log it, whoever wrote it. */
object RowRules {
    /** Earlier dates are mistakes. A date before 1900 could not even be read back from the sheet. */
    val MIN_DATE: LocalDate = LocalDate.of(2000, 1, 1)
    const val MAX_DESCRIPTION_LENGTH = 200
    const val MAX_KCAL = 20_000.0
    const val MAX_PROTEIN_G = 2_000.0

    fun dateOk(date: LocalDate, today: LocalDate): Boolean = !date.isBefore(MIN_DATE) && !date.isAfter(today)

    fun isValid(row: LogRow, today: LocalDate): Boolean =
        dateOk(row.date, today) &&
            row.description.isNotBlank() && row.description.trim().length <= MAX_DESCRIPTION_LENGTH &&
            row.kcal.isFinite() && row.kcal in 0.0..MAX_KCAL &&
            row.proteinG.isFinite() && row.proteinG in 0.0..MAX_PROTEIN_G
}
