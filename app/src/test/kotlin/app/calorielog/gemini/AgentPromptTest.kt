package app.calorielog.gemini

import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentPromptTest {
    private val today = LocalDate.of(2026, 12, 2)
    private val digest = "2026-12-01 | 60g whey | 240 | 40"

    private fun input(lookup: Boolean, references: List<Pair<String, String>> = emptyList(), history: String = digest) =
        PromptInput(today, history, references, lookup)

    @Test
    fun includesDateDigestAndReferences() {
        val text = AgentPrompt.system(input(false, listOf("My usual items" to "Whey 30 g = 120 kcal, 20 g protein")))
        assertTrue(text.contains("2026-12-02"))
        assertTrue(text.contains(digest))
        assertTrue(text.contains("My usual items"))
        assertTrue(text.contains("Whey 30 g = 120 kcal, 20 g protein"))
    }

    @Test
    fun saysSoWhenThereIsNoHistoryOrReference() {
        val text = AgentPrompt.system(input(false, history = ""))
        assertTrue(text.contains("No entries yet."))
        assertTrue(text.contains("No text references."))
    }

    @Test
    fun mentionsLookupOnlyWhenAvailable() {
        assertTrue(AgentPrompt.system(input(true)).contains("web_lookup"))
        assertFalse(AgentPrompt.system(input(false)).contains("web_lookup"))
    }

    @Test
    fun carriesTheRulesTheOwnerAgreed() {
        val text = AgentPrompt.system(input(true))
        assertTrue(text.contains("propose_rows"))
        assertTrue(text.contains("language of the owner's latest message"))
        assertTrue(text.contains("whole number"))
        assertTrue(text.contains("one decimal"))
        assertTrue(text.contains("parentheses"))
        assertTrue(text.contains("could not look it up"))
    }

    @Test
    fun toolListFollowsLookupAvailability() {
        assertEquals(listOf(AgentTools.proposeRows), AgentTools.forRequest(false))
        assertEquals(listOf(AgentTools.proposeRows, AgentTools.webLookup), AgentTools.forRequest(true))
        assertEquals("propose_rows", AgentTools.PROPOSE_ROWS)
        assertEquals("web_lookup", AgentTools.WEB_LOOKUP)
        assertEquals(AgentTools.PROPOSE_ROWS, AgentTools.proposeRows.name)
        assertEquals(AgentTools.WEB_LOOKUP, AgentTools.webLookup.name)
    }

    @Test
    fun toolSchemasAreValidJson() {
        val propose = Json.parseToJsonElement(AgentTools.proposeRows.parametersJson).jsonObject
        val item = propose["properties"]!!.jsonObject["rows"]!!.jsonObject["items"]!!.jsonObject
        assertEquals(
            setOf("date", "description", "kcal", "protein_g"),
            item["required"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet(),
        )
        assertEquals(listOf("rows"), propose["required"]!!.jsonArray.map { it.jsonPrimitive.content })
        val lookup = Json.parseToJsonElement(AgentTools.webLookup.parametersJson).jsonObject
        assertEquals(listOf("query"), lookup["required"]!!.jsonArray.map { it.jsonPrimitive.content })
    }
}
