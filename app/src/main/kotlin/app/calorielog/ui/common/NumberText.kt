package app.calorielog.ui.common

import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.util.Locale

/** Numbers as the interface shows them, in the active language's style. */
object NumberText {
    /** A whole number with grouping, such as 2,432 or 2.432. */
    fun whole(value: Double, locale: Locale): String =
        NumberFormat.getIntegerInstance(locale).apply { roundingMode = RoundingMode.HALF_UP }.format(value)

    /** A number with grouping and at most one decimal, such as 3.4 or 1,151. */
    fun amount(value: Double, locale: Locale): String = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 0
        maximumFractionDigits = 1
        roundingMode = RoundingMode.HALF_UP
    }.format(value)

    /** A number for an edit field: no grouping, every decimal kept. */
    fun editable(value: Double, locale: Locale): String =
        DecimalFormat("0.##########", DecimalFormatSymbols(locale)).format(value)
}
