package app.calorielog.core

object SpreadsheetLink {
    private val inLink = Regex("""/spreadsheets/d/([A-Za-z0-9_-]+)""")
    private val bareId = Regex("""^[A-Za-z0-9_-]{20,}$""")

    /** The spreadsheet id from a Google Sheets link or a bare id; null when the input is neither. */
    fun idFrom(input: String): String? {
        val trimmed = input.trim()
        inLink.find(trimmed)?.let { return it.groupValues[1] }
        return trimmed.takeIf { bareId.matches(it) }
    }
}
