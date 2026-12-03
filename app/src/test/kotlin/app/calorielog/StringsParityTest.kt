package app.calorielog

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class StringsParityTest {
    private val english = "src/main/res/values/strings.xml"
    private val portuguese = "src/main/res/values-pt-rBR/strings.xml"

    /** name -> text, skipping strings marked translatable="false". */
    private fun names(path: String): Map<String, String> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path))
        val nodes = document.getElementsByTagName("string")
        val result = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as Element
            if (element.getAttribute("translatable") == "false") continue
            result[element.getAttribute("name")] = element.textContent
        }
        return result
    }

    private fun placeholders(text: String): List<String> =
        Regex("""%(\d+\$)?[sd]""").findAll(text).map { it.value }.sorted().toList()

    @Test
    fun everyStringExistsInBothLanguages() {
        val en = names(english)
        val pt = names(portuguese)
        assertEquals(en.keys, pt.keys)
    }

    @Test
    fun placeholdersMatch() {
        val en = names(english)
        val pt = names(portuguese)
        for ((name, text) in en) {
            val other = pt[name] ?: continue
            assertEquals("placeholders of $name", placeholders(text), placeholders(other))
        }
    }
}
