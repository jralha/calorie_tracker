package app.calorielog.ui.chat

/** Reads a number the owner typed, with either a comma or a dot as the decimal mark. */
object DecimalInput {
    private val pattern = Regex("""^(\d+([.,]\d+)?|[.,]\d+)$""")

    /** Null for blank, negative or non-numeric input. Grouping separators are not accepted. */
    fun parse(text: String): Double? {
        val trimmed = text.trim()
        if (!pattern.matches(trimmed)) return null
        return trimmed.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
    }
}
