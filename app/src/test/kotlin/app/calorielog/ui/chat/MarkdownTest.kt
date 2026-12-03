package app.calorielog.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    private fun styled(source: String, style: Markdown.Style): List<String> {
        val parsed = Markdown.parse(source)
        return parsed.spans.filter { it.style == style }.map { parsed.text.substring(it.start, it.end) }
    }

    private fun text(source: String) = Markdown.parse(source).text

    @Test
    fun boldLosesItsAsterisks() {
        assertEquals("like this instead", text("like **this** instead"))
        assertEquals(listOf("this", "that"), styled("**this** and __that__", Markdown.Style.BOLD))
    }

    @Test
    fun italicAndInlineCodeAreStyled() {
        assertEquals("an estimate of 40g", text("an *estimate* of `40g`"))
        assertEquals(listOf("estimate", "so"), styled("*estimate* or _so_", Markdown.Style.ITALIC))
        assertEquals(listOf("40g"), styled("`40g`", Markdown.Style.CODE))
    }

    @Test
    fun stylesCanBeNested() {
        assertEquals("very sure", text("**very *sure***"))
        assertEquals(listOf("very sure"), styled("**very *sure***", Markdown.Style.BOLD))
        assertEquals(listOf("sure"), styled("**very *sure***", Markdown.Style.ITALIC))
    }

    @Test
    fun asterisksAndUnderscoresThatAreNotFormattingStay() {
        listOf("2 * 3 * 4", "2*3*4", "protein_g and kcal_total", "5 stars: *****", "an unmatched ** here").forEach {
            assertEquals(it, text(it))
            assertTrue(Markdown.parse(it).spans.isEmpty())
        }
    }

    @Test
    fun nothingInsideCodeIsFormatted() {
        assertEquals("a **b** c", text("`a **b** c`"))
        assertEquals("**raw**\n# also", text("```\n**raw**\n# also\n```"))
    }

    @Test
    fun listsGetBulletsAndKeepNumbersAndIndent() {
        assertEquals("• rice\n• beans\n  • black\n1. first", text("* rice\n- beans\n  * black\n1. first"))
        assertEquals(listOf("Rice"), styled("* **Rice**: 200 kcal", Markdown.Style.BOLD))
        assertEquals("• Rice: 200 kcal", text("*   **Rice**: 200 kcal"))
    }

    @Test
    fun headingsLoseTheirMarksAndAreBold() {
        assertEquals("Breakdown\ntext", text("### Breakdown\ntext"))
        assertEquals(listOf("Breakdown"), styled("### Breakdown\ntext", Markdown.Style.HEADING))
    }

    @Test
    fun linksShowTheirTextAndKeepTheAddress() {
        val parsed = Markdown.parse("see [the label](https://example.com/a_b) now")

        assertEquals("see the label now", parsed.text)
        val link = parsed.spans.single()
        assertEquals(Markdown.Style.LINK, link.style)
        assertEquals("https://example.com/a_b", link.url)
    }

    @Test
    fun onlyWebAddressesBecomeLinks() {
        assertEquals("[x](intent://evil)", text("[x](intent://evil)"))
    }

    @Test
    fun tablesBecomeOneLinePerRow() {
        val table = "| Item | Kcal |\n|:---|---:|\n| Rice | **200** |"

        assertEquals("Item · Kcal\nRice · 200", text(table))
        assertEquals(listOf("Item · Kcal", "200"), styled(table, Markdown.Style.BOLD))
    }

    @Test
    fun rulesAreDroppedAndBlankLinesKept() {
        assertEquals("a\n\nb", text("a\n\n---\nb"))
    }

    @Test
    fun plainTextIsUnchanged() {
        val plain = "About 900 kcal.\n\nShould I log it?"

        assertEquals(plain, text(plain))
    }
}
