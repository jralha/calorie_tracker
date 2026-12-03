package app.calorielog.sheets

import app.calorielog.core.LogRow
import app.calorielog.core.LogTable
import app.calorielog.core.Targets

/** What the app reads from the spreadsheet in one go. */
data class SheetSnapshot(val logSheetId: Int?, val log: LogTable, val targets: Targets)

/** Supplies the Google access token for Sheets calls. */
interface TokenProvider {
    /** Throws [SheetError.AuthRequired] when the owner has to sign in again. */
    suspend fun token(): String

    suspend fun invalidate(token: String)
}

sealed class SheetError(message: String? = null) : Exception(message) {
    object NoNetwork : SheetError("No network")
    object AuthRequired : SheetError("Sign-in required")
    object NotFound : SheetError("Spreadsheet not found")
    object Forbidden : SheetError("No access to the spreadsheet")
    class Http(val code: Int, message: String) : SheetError(message)
}

interface SheetsApi {
    suspend fun read(spreadsheetId: String): SheetSnapshot

    /** Adds [rows] after the last row with data on the Log tab. Never edits existing cells. */
    suspend fun appendLogRows(spreadsheetId: String, logSheetId: Int, rows: List<LogRow>)
}
