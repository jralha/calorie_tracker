package app.calorielog.ui.common

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class NumberTextTest {
    private val english = Locale.US
    private val portuguese = Locale.forLanguageTag("pt-BR")

    @Test
    fun wholeNumbersUseTheLocalesGrouping() {
        assertEquals("2,432", NumberText.whole(2432.25, english))
        assertEquals("2.432", NumberText.whole(2432.25, portuguese))
        assertEquals("840", NumberText.whole(839.6, english))
        assertEquals("0", NumberText.whole(0.0, english))
    }

    @Test
    fun amountsKeepAtMostOneDecimal() {
        assertEquals("3.4", NumberText.amount(3.4, english))
        assertEquals("3,4", NumberText.amount(3.4, portuguese))
        assertEquals("58", NumberText.amount(58.0, english))
        assertEquals("1,151", NumberText.amount(1151.0, english))
        assertEquals("31.6", NumberText.amount(31.57894737, english))
    }

    @Test
    fun editableNumbersHaveNoGroupingAndKeepTheirDecimals() {
        assertEquals("1151", NumberText.editable(1151.0, english))
        assertEquals("223,5", NumberText.editable(223.5, portuguese))
        assertEquals("223.5", NumberText.editable(223.5, english))
        assertEquals("31,57894737", NumberText.editable(31.57894737, portuguese))
    }
}
