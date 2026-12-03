package app.calorielog.sheets

import app.calorielog.core.Cell
import app.calorielog.core.LogRow
import app.calorielog.core.LogTable
import app.calorielog.core.SheetDate
import app.calorielog.core.Targets

/** An in-memory spreadsheet that appends the way `appendCells` does: after the last row with data. */
class FakeSheetsApi(
    initial: List<List<Cell>>,
    var logSheetId: Int? = 0,
    var aggregate: List<List<Cell>> = emptyList(),
) : SheetsApi {
    private val log: MutableList<List<Cell>> = initial.toMutableList()

    var readCalls = 0
    var appendCalls = 0

    /** Every read fails with this while it is set. */
    var failRead: SheetError? = null

    /** Consumed one per read, before [failRead]; a null entry lets that read succeed. */
    val scriptedReadFailures = ArrayDeque<SheetError?>()
    var failAppendBeforeWriting: SheetError? = null
    var failAppendAfterWriting: SheetError? = null
    var dropAppends = false

    /** Runs at the start of every append, before anything is written. */
    var onAppend: (() -> Unit)? = null

    /** While set and not completed, an append stays in flight: the request is out but has not landed. */
    var appendGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /** Rows land this many rows lower than the last row of A:D, as when another column holds data further down. */
    var appendGap = 0

    fun logValues(): List<List<Cell>> = log.toList()

    override suspend fun read(spreadsheetId: String): SheetSnapshot {
        readCalls++
        if (scriptedReadFailures.isNotEmpty()) scriptedReadFailures.removeFirst()?.let { throw it }
        failRead?.let { throw it }
        return SheetSnapshot(logSheetId, LogTable(logValues()), Targets.parse(aggregate))
    }

    override suspend fun appendLogRows(spreadsheetId: String, logSheetId: Int, rows: List<LogRow>) {
        appendCalls++
        onAppend?.invoke()
        appendGate?.await()
        failAppendBeforeWriting?.let { throw it }
        if (!dropAppends) {
            val lastDataRow = LogTable(logValues()).lastDataRowIndex
            while (log.size > lastDataRow) log.removeAt(log.lastIndex)
            repeat(appendGap) { log += emptyList<Cell>() }
            rows.forEach { log += cells(it) }
        }
        failAppendAfterWriting?.let { throw it }
    }

    companion object {
        val HEADER: List<Cell> = LogTable.EXPECTED_HEADERS.map { Cell.Text(it) }

        fun cells(row: LogRow): List<Cell> = listOf(
            Cell.Num(SheetDate.toSerial(row.date).toDouble()),
            Cell.Text(row.description),
            Cell.Num(row.kcal),
            Cell.Num(row.proteinG),
        )

        /** A sheet with the right headers and the given log rows. */
        fun withRows(vararg rows: LogRow): FakeSheetsApi = FakeSheetsApi(listOf(HEADER) + rows.map(::cells))
    }
}
