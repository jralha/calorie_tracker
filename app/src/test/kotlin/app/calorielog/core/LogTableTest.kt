package app.calorielog.core

import app.calorielog.core.Cell.Empty
import app.calorielog.core.Cell.Num
import app.calorielog.core.Cell.Text
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogTableTest {
    private val header = listOf(Text("Date"), Text("Description"), Text("Kcal"), Text("Protein (g)"))
    private val dec1 = LocalDate.of(2026, 12, 1)
    private val dec2 = LocalDate.of(2026, 12, 2)

    private fun row(date: LocalDate, description: String, kcal: Double, protein: Double): List<Cell> =
        listOf(Num(SheetDate.toSerial(date).toDouble()), Text(description), Num(kcal), Num(protein))

    @Test
    fun headerMustMatchExactly() {
        assertTrue(LogTable(listOf(header)).headerOk)
        assertFalse(LogTable(listOf(listOf(Text("Date"), Text("Description"), Text("Kcal"), Text("Protein")))).headerOk)
        assertFalse(LogTable(listOf(listOf(Text("Date"), Text("Description"), Text("Kcal")))).headerOk)
        assertFalse(LogTable(emptyList()).headerOk)
    }

    @Test
    fun parsesCompleteRows() {
        val table = LogTable(listOf(header, listOf(Num(46358.0), Text("whey 30g"), Num(120.0), Num(20.0))))
        assertEquals(listOf(LogRow(dec2, "whey 30g", 120.0, 20.0)), table.rows)
    }

    @Test
    fun skipsRowsThatAreNotDateTextNumberNumber() {
        val table = LogTable(
            listOf(
                header,
                listOf(Empty, Text("300g cereja")),
                listOf(Text("2026-12-02"), Text("x"), Num(1.0), Num(1.0)),
                listOf(Num(46358.0), Text("x"), Text("abc"), Num(1.0)),
                emptyList(),
                listOf(Num(46358.0), Text("  "), Num(1.0), Num(1.0)),
                listOf(Num(46358.0), Text("ok"), Num(10.0), Num(1.5)),
            ),
        )
        assertEquals(listOf(LogRow(dec2, "ok", 10.0, 1.5)), table.rows)
    }

    @Test
    fun lastDataRowCountsIncompleteRows() {
        val table = LogTable(
            listOf(
                header,
                row(dec1, "a", 1.0, 1.0),
                row(dec2, "b", 2.0, 2.0),
                listOf(Empty, Text("only a description")),
                emptyList(),
                listOf(Empty, Text("")),
                listOf(Empty, Empty, Empty, Empty),
            ),
        )
        assertEquals(4, table.lastDataRowIndex)
        assertEquals(0, LogTable(emptyList()).lastDataRowIndex)
    }

    @Test
    fun totalsSumOnlyThatDate() {
        val table = LogTable(
            listOf(header, row(dec1, "yesterday", 500.0, 30.0), row(dec2, "whey", 120.0, 20.0), row(dec2, "plate", 240.5, 15.5)),
        )
        assertEquals(Totals(360.5, 35.5), table.totalsFor(dec2))
    }

    @Test
    fun totalsAreZeroForADayWithNoRows() {
        val table = LogTable(listOf(header, row(dec1, "yesterday", 500.0, 30.0)))
        assertEquals(Totals(0.0, 0.0), table.totalsFor(dec2))
    }

    @Test
    fun hasRowsAtMatchesExactRows() {
        val table = LogTable(listOf(header, row(dec1, "a", 1.0, 1.0), row(dec2, "b", 2.0, 2.5), row(dec2, "c", 3.0, 3.0)))
        val expected = listOf(LogRow(dec2, "b", 2.0, 2.5), LogRow(dec2, "c", 3.0, 3.0))
        assertTrue(table.hasRowsAt(3, expected))
        assertFalse(table.hasRowsAt(2, expected))
        assertFalse(table.hasRowsAt(3, listOf(LogRow(dec2, "b", 2.0, 2.6), LogRow(dec2, "c", 3.0, 3.0))))
        assertFalse(table.hasRowsAt(4, expected))
        assertFalse(table.hasRowsAt(9, expected))
        assertFalse(table.hasRowsAt(0, expected))
        assertFalse(table.hasRowsAt(3, emptyList()))
    }

    @Test
    fun findsABlockOfRowsAnywhereAfterARow() {
        val a = LogRow(dec1, "a", 1.0, 1.0)
        val b = LogRow(dec2, "b", 2.0, 2.5)
        val c = LogRow(dec2, "c", 3.0, 3.0)
        val table = LogTable(
            listOf(header, row(dec1, "a", 1.0, 1.0), emptyList(), row(dec2, "b", 2.0, 2.5), row(dec2, "c", 3.0, 3.0), row(dec1, "z", 9.0, 9.0)),
        )
        assertTrue(table.containsRowsAfter(1, listOf(b, c)))
        assertTrue(table.containsRowsAfter(3, listOf(b, c)))
        assertFalse(table.containsRowsAfter(4, listOf(b, c)))
        assertFalse(table.containsRowsAfter(1, listOf(c, b)))
        assertFalse(table.containsRowsAfter(1, emptyList()))
        assertTrue(table.containsRowsAfter(0, listOf(a)))
        assertFalse(table.containsRowsAfter(2, listOf(a)))
    }

    @Test
    fun endsWithIgnoresTrailingEmptyRows() {
        val table = LogTable(
            listOf(header, row(dec1, "a", 1.0, 1.0), row(dec2, "b", 2.0, 2.5), emptyList(), listOf(Empty, Empty)),
        )
        assertTrue(table.endsWith(listOf(LogRow(dec2, "b", 2.0, 2.5))))
        assertTrue(table.endsWith(listOf(LogRow(dec1, "a", 1.0, 1.0), LogRow(dec2, "b", 2.0, 2.5))))
        assertFalse(table.endsWith(listOf(LogRow(dec1, "a", 1.0, 1.0))))
        assertFalse(table.endsWith(emptyList()))
    }
}
