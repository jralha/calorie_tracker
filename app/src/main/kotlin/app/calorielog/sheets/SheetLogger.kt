package app.calorielog.sheets

import app.calorielog.core.LogRow

enum class LogFailure {
    NO_NETWORK,
    SIGN_IN_NEEDED,
    SHEET_NOT_FOUND,
    NO_ACCESS,
    NO_LOG_TAB,
    UNEXPECTED_HEADERS,
    WRITE_FAILED,
    NOT_VERIFIED,
    SHEET_ERROR,
}

sealed interface LogResult {
    data class Logged(val snapshot: SheetSnapshot) : LogResult
    /**
     * [mayHaveLanded] is true when a write was attempted and the sheet could not be read back,
     * so the rows may or may not be there. Only a retry can settle it.
     */
    data class Failed(val reason: LogFailure, val mayHaveLanded: Boolean = false) : LogResult
}

fun SheetError.toLogFailure(): LogFailure = when (this) {
    SheetError.NoNetwork -> LogFailure.NO_NETWORK
    SheetError.AuthRequired -> LogFailure.SIGN_IN_NEEDED
    SheetError.NotFound -> LogFailure.SHEET_NOT_FOUND
    SheetError.Forbidden -> LogFailure.NO_ACCESS
    is SheetError.Http -> LogFailure.SHEET_ERROR
}

/**
 * Adds approved rows to the Log tab and proves they are there.
 *
 * `baseline` is the last data row seen before a card's first write attempt. It lets a retry tell
 * "my rows are already there" apart from "an identical row from an earlier card is there".
 */
class SheetLogger(private val api: SheetsApi) {
    suspend fun log(
        spreadsheetId: String,
        rows: List<LogRow>,
        baseline: Int?,
        onBaseline: suspend (Int) -> Unit,
    ): LogResult {
        if (rows.isEmpty()) return LogResult.Failed(LogFailure.WRITE_FAILED)

        val before = try {
            api.read(spreadsheetId)
        } catch (e: SheetError) {
            // With a baseline, an earlier attempt may have written; without a read nobody can tell.
            return LogResult.Failed(e.toLogFailure(), mayHaveLanded = baseline != null)
        }
        // A retry first looks for its own rows, whatever else has changed in the sheet since.
        if (baseline != null && before.log.hasRowsAt(baseline + 1, rows)) return LogResult.Logged(before)

        val logSheetId = before.logSheetId ?: return LogResult.Failed(LogFailure.NO_LOG_TAB)
        if (!before.log.headerOk) return LogResult.Failed(LogFailure.UNEXPECTED_HEADERS)

        val start = baseline ?: before.log.lastDataRowIndex.also { onBaseline(it) }

        // A thrown error does not prove the rows are missing, so the sheet is always read back.
        val appendError = try {
            api.appendLogRows(spreadsheetId, logSheetId, rows)
            null
        } catch (e: SheetError) {
            e
        }

        val after = try {
            api.read(spreadsheetId)
        } catch (e: SheetError) {
            return LogResult.Failed(e.toLogFailure(), mayHaveLanded = true)
        }
        val landedAfterBaseline = after.log.hasRowsAt(start + 1, rows) ||
            (after.log.lastDataRowIndex - rows.size >= start && after.log.endsWith(rows))
        if (landedAfterBaseline) return LogResult.Logged(after)

        return LogResult.Failed(
            when (appendError) {
                null -> LogFailure.NOT_VERIFIED
                SheetError.Forbidden -> LogFailure.NO_ACCESS
                SheetError.AuthRequired -> LogFailure.SIGN_IN_NEEDED
                else -> LogFailure.WRITE_FAILED
            },
        )
    }
}
