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
     * [mayHaveLanded] is true unless it is certain that nothing was written: either no write was
     * attempted, or Google refused it outright. A card in that state can only be retried.
     *
     * [acknowledged] is true once Google has accepted a write for these rows. After that the app
     * never sends them again; a retry only looks for them.
     */
    data class Failed(
        val reason: LogFailure,
        val mayHaveLanded: Boolean = false,
        val acknowledged: Boolean = false,
    ) : LogResult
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
 * `baseline` is the last data row seen before a card's first write attempt. The card's rows are
 * looked for below it, which tells "my rows are already there" apart from "an identical row from
 * an earlier card is there".
 */
class SheetLogger(private val api: SheetsApi) {
    suspend fun log(
        spreadsheetId: String,
        rows: List<LogRow>,
        baseline: Int?,
        acknowledged: Boolean = false,
        onBaseline: suspend (Int) -> Unit,
    ): LogResult {
        if (rows.isEmpty()) return LogResult.Failed(LogFailure.WRITE_FAILED)

        val before = try {
            api.read(spreadsheetId)
        } catch (e: SheetError) {
            // With a baseline, an earlier attempt may have written; without a read nobody can tell.
            return LogResult.Failed(e.toLogFailure(), mayHaveLanded = baseline != null, acknowledged = acknowledged)
        }
        // A retry first looks for its own rows, whatever else has changed in the sheet since.
        if (baseline != null && before.log.containsRowsAfter(baseline, rows)) return LogResult.Logged(before)
        // Google already accepted these rows once. Sending them again could only add a second copy.
        if (acknowledged) return LogResult.Failed(LogFailure.NOT_VERIFIED, mayHaveLanded = true, acknowledged = true)

        val logSheetId = before.logSheetId
            ?: return LogResult.Failed(LogFailure.NO_LOG_TAB, mayHaveLanded = baseline != null)
        if (!before.log.headerOk) return LogResult.Failed(LogFailure.UNEXPECTED_HEADERS, mayHaveLanded = baseline != null)

        val start = baseline ?: before.log.lastDataRowIndex.also { onBaseline(it) }

        // A thrown error does not prove the rows are missing, so the sheet is always read back.
        val appendError = try {
            api.appendLogRows(spreadsheetId, logSheetId, rows)
            null
        } catch (e: SheetError) {
            e
        }
        val accepted = appendError == null

        val after = try {
            api.read(spreadsheetId)
        } catch (e: SheetError) {
            return LogResult.Failed(e.toLogFailure(), mayHaveLanded = true, acknowledged = accepted)
        }
        if (after.log.containsRowsAfter(start, rows)) return LogResult.Logged(after)

        return when (appendError) {
            null -> LogResult.Failed(LogFailure.NOT_VERIFIED, mayHaveLanded = true, acknowledged = true)
            // Refused outright: nothing was written, and nothing will be.
            SheetError.Forbidden -> LogResult.Failed(LogFailure.NO_ACCESS, mayHaveLanded = baseline != null)
            SheetError.AuthRequired -> LogResult.Failed(LogFailure.SIGN_IN_NEEDED, mayHaveLanded = baseline != null)
            SheetError.NotFound -> LogResult.Failed(LogFailure.SHEET_NOT_FOUND, mayHaveLanded = baseline != null)
            is SheetError.Http ->
                LogResult.Failed(LogFailure.WRITE_FAILED, mayHaveLanded = baseline != null || appendError.code !in 400..499)
            // The connection failed somewhere along the way, so the request may still arrive.
            SheetError.NoNetwork -> LogResult.Failed(LogFailure.WRITE_FAILED, mayHaveLanded = true)
        }
    }
}
