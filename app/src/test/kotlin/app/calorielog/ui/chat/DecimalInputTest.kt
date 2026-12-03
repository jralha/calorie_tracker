package app.calorielog.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DecimalInputTest {
    @Test
    fun acceptsACommaOrADotAsTheDecimalMark() {
        assertEquals(223.5, DecimalInput.parse("223,5")!!, 0.0)
        assertEquals(223.5, DecimalInput.parse("223.5")!!, 0.0)
        assertEquals(900.0, DecimalInput.parse(" 900 ")!!, 0.0)
        assertEquals(0.0, DecimalInput.parse("0")!!, 0.0)
        assertEquals(0.5, DecimalInput.parse(",5")!!, 0.0)
    }

    @Test
    fun rejectsWhatIsNotAPlainNonNegativeNumber() {
        assertNull(DecimalInput.parse(""))
        assertNull(DecimalInput.parse("   "))
        assertNull(DecimalInput.parse("abc"))
        assertNull(DecimalInput.parse("-5"))
        assertNull(DecimalInput.parse("1,2,3"))
        assertNull(DecimalInput.parse("1.234,5"))
        assertNull(DecimalInput.parse("1e3"))
        assertNull(DecimalInput.parse("NaN"))
    }
}
