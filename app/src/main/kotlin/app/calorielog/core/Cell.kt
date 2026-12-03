package app.calorielog.core

/** One cell as read from the sheet with unformatted values. */
sealed interface Cell {
    data class Num(val value: Double) : Cell
    data class Text(val value: String) : Cell
    data object Empty : Cell
}

internal fun Cell.isBlank(): Boolean = when (this) {
    is Cell.Empty -> true
    is Cell.Text -> value.isBlank()
    is Cell.Num -> false
}
