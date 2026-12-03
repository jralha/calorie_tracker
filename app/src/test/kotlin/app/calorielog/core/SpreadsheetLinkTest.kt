package app.calorielog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpreadsheetLinkTest {
    private val id = "1AbC_def-12345678901234567"

    @Test
    fun readsTheIdFromAFullLink() {
        assertEquals(id, SpreadsheetLink.idFrom("https://docs.google.com/spreadsheets/d/$id/edit?gid=0#gid=0"))
        assertEquals(id, SpreadsheetLink.idFrom("docs.google.com/spreadsheets/d/$id"))
    }

    @Test
    fun acceptsABareId() {
        assertEquals(id, SpreadsheetLink.idFrom("  $id "))
    }

    @Test
    fun rejectsAnythingElse() {
        assertNull(SpreadsheetLink.idFrom("hello"))
        assertNull(SpreadsheetLink.idFrom(""))
        assertNull(SpreadsheetLink.idFrom("https://docs.google.com/document/d/short"))
    }
}
