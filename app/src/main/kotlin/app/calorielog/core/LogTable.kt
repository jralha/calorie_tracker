package app.calorielog.core

import java.time.LocalDate
import kotlin.math.abs

/** The Log tab as read from A1:D, row 1 first. */
class LogTable(values: List<List<Cell>>) {
    val headerOk: Boolean = values.firstOrNull().orEmpty().let { first ->
        first.size >= EXPECTED_HEADERS.size && EXPECTED_HEADERS.indices.all { i ->
            (first[i] as? Cell.Text)?.value?.trim() == EXPECTED_HEADERS[i]
        }
    }

    /** 1-based row number of the last row with any content; 0 if none. */
    val lastDataRowIndex: Int = values.indexOfLast { row -> row.any { !it.isBlank() } } + 1

    /** One entry per sheet row up to [lastDataRowIndex]; null where the row is not a complete log row. */
    private val bySheetRow: List<LogRow?> = values.take(lastDataRowIndex).mapIndexed { index, row ->
        if (index == 0) null else parse(row)
    }

    /** Complete rows only, in sheet order. */
    val rows: List<LogRow> = bySheetRow.filterNotNull()

    fun totalsFor(date: LocalDate): Totals {
        val matching = rows.filter { it.date == date }
        return Totals(matching.sumOf { it.kcal }, matching.sumOf { it.proteinG })
    }

    /** True when the sheet rows starting at [startRowIndex] are exactly [expected]. */
    fun hasRowsAt(startRowIndex: Int, expected: List<LogRow>): Boolean {
        if (expected.isEmpty() || startRowIndex < 1) return false
        if (startRowIndex + expected.size - 1 > lastDataRowIndex) return false
        return expected.indices.all { i ->
            val actual = bySheetRow[startRowIndex - 1 + i]
            actual != null && sameRow(actual, expected[i])
        }
    }

    fun endsWith(expected: List<LogRow>): Boolean =
        hasRowsAt(lastDataRowIndex - expected.size + 1, expected)

    /**
     * True when [expected] appears as one unbroken block that starts somewhere below [rowIndex].
     * An append does not always land on the very next row: another column may hold data further down.
     */
    fun containsRowsAfter(rowIndex: Int, expected: List<LogRow>): Boolean {
        if (expected.isEmpty()) return false
        val firstStart = maxOf(rowIndex + 1, 1)
        val lastStart = lastDataRowIndex - expected.size + 1
        return (firstStart..lastStart).any { hasRowsAt(it, expected) }
    }

    private fun parse(row: List<Cell>): LogRow? {
        val date = (row.getOrNull(0) as? Cell.Num)?.let { SheetDate.fromSerial(it.value) } ?: return null
        val description = (row.getOrNull(1) as? Cell.Text)?.value?.takeIf { it.isNotBlank() } ?: return null
        val kcal = (row.getOrNull(2) as? Cell.Num)?.value ?: return null
        val protein = (row.getOrNull(3) as? Cell.Num)?.value ?: return null
        return LogRow(date, description, kcal, protein)
    }

    private fun sameRow(a: LogRow, b: LogRow): Boolean =
        a.date == b.date && a.description == b.description &&
            abs(a.kcal - b.kcal) < TOLERANCE && abs(a.proteinG - b.proteinG) < TOLERANCE

    companion object {
        val EXPECTED_HEADERS = listOf("Date", "Description", "Kcal", "Protein (g)")
        private const val TOLERANCE = 1e-9
    }
}
