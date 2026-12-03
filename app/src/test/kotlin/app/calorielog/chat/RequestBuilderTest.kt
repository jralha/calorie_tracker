package app.calorielog.chat

import app.calorielog.core.LogRow
import app.calorielog.gemini.AgentTools
import app.calorielog.gemini.Part
import app.calorielog.gemini.ToolCall
import app.calorielog.gemini.Turn
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RequestBuilderTest {
    private val t0: Instant = Instant.parse("2026-12-02T12:00:00Z")
    private val today = LocalDate.of(2026, 12, 2)
    private val row = LogRow(today, "prato 600g", 900.0, 58.0)

    private class FakeFiles : FileSource {
        val images = mutableMapOf<String, ByteArray>()
        val references = mutableMapOf<String, ByteArray>()
        override fun chatImage(conversationId: String, fileName: String): ByteArray = images.getValue(fileName)
        override fun referenceFile(scope: RefScope, fileName: String): ByteArray = references.getValue(fileName)
    }

    private val files = FakeFiles()
    private val builder = RequestBuilder(files)
    private var counter = 0

    private fun user(text: String, images: List<String> = emptyList(), notes: List<String> = emptyList()) =
        UserEntry("u${++counter}", t0, text, images, notes)

    private fun model(text: String, vararg calls: ToolCall) =
        ModelEntry("m${++counter}", t0, text, """{"role":"model","parts":[{"text":"$text"}]}""", calls = calls.toList())

    private fun result(callId: String, name: String, json: String = """{"status":"shown_to_owner"}""") =
        ToolResultEntry("t${++counter}", t0, listOf(ToolResultItem(callId, name, json)))

    private fun proposal(state: ProposalState) = ProposalEntry("p${++counter}", t0, listOf(row), state)

    private fun conversation(vararg entries: Entry) =
        Conversation("c1", ConversationKind.SAVED, "Nakayoshi", entries.toList(), updatedAt = t0)

    private fun context(
        general: List<Reference> = emptyList(),
        own: List<Reference> = emptyList(),
        lookup: Boolean = false,
    ) = AgentContext(today, "2026-12-01 | 60g whey | 240 | 40", general, own, lookup)

    private fun build(conversation: Conversation, context: AgentContext = context()) =
        builder.build(conversation, context, "gemini-4-hydrogen")

    private fun texts(turn: Turn): List<String> = (turn as Turn.User).parts.filterIsInstance<Part.Text>().map { it.text }

    private fun inlines(turn: Turn): List<Part.Inline> = (turn as Turn.User).parts.filterIsInstance<Part.Inline>()

    @Test
    fun mapsEntriesToTurnsInOrder() {
        val reply = model("Looks like rice.")
        val request = build(conversation(user("600g"), reply, user("and beans")))

        assertEquals("gemini-4-hydrogen", request.model)
        assertEquals(3, request.turns.size)
        assertEquals(listOf("600g"), texts(request.turns[0]))
        assertEquals(Turn.Model(reply.rawContentJson), request.turns[1])
        assertEquals(listOf("and beans"), texts(request.turns[2]))
        assertFalse(request.googleSearch)
    }

    @Test
    fun mergesToolResultWithTheFollowingUserMessage() {
        val call = ToolCall("c1", AgentTools.PROPOSE_ROWS, "{}")
        val request = build(
            conversation(user("600g"), model("", call), proposal(ProposalState.DRAFT), result("c1", AgentTools.PROPOSE_ROWS), user("plus 4 gyoza")),
        )

        assertEquals(3, request.turns.size)
        val parts = (request.turns[2] as Turn.User).parts
        assertEquals(
            listOf(
                Part.ToolResult("c1", AgentTools.PROPOSE_ROWS, """{"status":"shown_to_owner"}"""),
                Part.Text("plus 4 gyoza"),
            ),
            parts,
        )
    }

    @Test
    fun notesComeBeforeTheUserText() {
        val request = build(conversation(user("and dessert", notes = listOf("The owner logged 1 row."))))
        assertEquals(listOf("[note] The owner logged 1 row.", "and dessert"), texts(request.turns.single()))
    }

    @Test
    fun imagesAfterTheLastLoggedProposalAreSent() {
        files.images["new.jpg"] = byteArrayOf(4, 5, 6)
        val request = build(
            conversation(user("first"), model("ok"), proposal(ProposalState.LOGGED), user("dessert", images = listOf("new.jpg"))),
        )

        val inline = inlines(request.turns.last()).single()
        assertEquals("image/jpeg", inline.mimeType)
        assertArrayEquals(byteArrayOf(4, 5, 6), inline.bytes)
    }

    @Test
    fun imagesBeforeItBecomeAPlaceholder() {
        val request = build(
            conversation(user("plate", images = listOf("old.jpg")), model("ok"), proposal(ProposalState.LOGGED), user("dessert")),
        )

        assertTrue(inlines(request.turns[0]).isEmpty())
        assertEquals(listOf("plate", "[photo sent earlier]"), texts(request.turns[0]))
    }

    @Test
    fun aChatWithNoLoggedCardSendsItsPhotos() {
        files.images["a.jpg"] = byteArrayOf(1)
        val request = build(conversation(user("", images = listOf("a.jpg"))))
        assertEquals(1, inlines(request.turns.single()).size)
        assertTrue(texts(request.turns.single()).isEmpty())
    }

    @Test
    fun keepsOnlyEightEarlierExchanges() {
        val earlier = (1..12).flatMap { listOf(user("meal $it"), model("reply $it")) }
        val request = build(conversation(*earlier.toTypedArray(), proposal(ProposalState.LOGGED), user("now")))

        val userTexts = request.turns.filterIsInstance<Turn.User>().flatMap { texts(it) }
        assertEquals((5..12).map { "meal $it" } + "now", userTexts)
        assertEquals(17, request.turns.size)
    }

    @Test
    fun neverSeparatesAModelCallFromItsResult() {
        val exchanges = (1..10).flatMap {
            val call = ToolCall("call$it", AgentTools.WEB_LOOKUP, "{}")
            listOf(user("meal $it"), model("", call), result("call$it", AgentTools.WEB_LOOKUP, """{"answer":"x"}"""), model("done $it"))
        }
        val request = build(conversation(*exchanges.toTypedArray(), proposal(ProposalState.LOGGED), user("now")))

        assertTrue(request.turns.first() is Turn.User)
        assertEquals(listOf("meal 3"), texts(request.turns.first()))
        request.turns.forEachIndexed { index, turn ->
            val hasResult = turn is Turn.User && turn.parts.any { it is Part.ToolResult }
            if (hasResult) assertTrue("a tool result must follow a model turn", request.turns[index - 1] is Turn.Model)
        }
    }

    @Test
    fun aCallLeftWithoutAResultGetsOne() {
        val call = ToolCall("c9", AgentTools.WEB_LOOKUP, "{}")
        val request = build(conversation(user("kinder bueno"), model("", call), user("hello?")))

        val parts = (request.turns.last() as Turn.User).parts
        assertEquals(Part.ToolResult("c9", AgentTools.WEB_LOOKUP, """{"error":"interrupted"}"""), parts[0])
        assertEquals(Part.Text("hello?"), parts[1])
    }

    @Test
    fun emptyModelTurnsAreNotResent() {
        val empty = ModelEntry("m0", t0, "", """{"role":"model"}""")
        val request = build(conversation(user("600g"), empty, user("hello?")))

        assertEquals(1, request.turns.size)
        assertEquals(listOf("600g", "hello?"), texts(request.turns.single()))
    }

    @Test
    fun referenceFilesLeadTheRequest() {
        files.references["menu.pdf"] = byteArrayOf(7, 7)
        files.references["label.jpg"] = byteArrayOf(8)
        val menu = Reference("r1", "Menu", ReferenceKind.PDF, files = listOf(RefFile("menu.pdf", "application/pdf")), addedAt = t0)
        val label = Reference("r2", "Iogurte label", ReferenceKind.IMAGES, files = listOf(RefFile("label.jpg", "image/jpeg")), addedAt = t0)

        val request = build(conversation(user("600g")), context(general = listOf(label), own = listOf(menu)))

        val first = request.turns.first() as Turn.User
        assertEquals(Part.Text("Reference files follow."), first.parts[0])
        assertEquals(Part.Text("This conversation: Menu"), first.parts[1])
        assertEquals("application/pdf", (first.parts[2] as Part.Inline).mimeType)
        assertArrayEquals(byteArrayOf(7, 7), (first.parts[2] as Part.Inline).bytes)
        assertEquals(Part.Text("General: Iogurte label"), first.parts[3])
        assertEquals("image/jpeg", (first.parts[4] as Part.Inline).mimeType)
        assertEquals(Part.Text("600g"), first.parts.last())
        assertEquals(1, request.turns.size)
    }

    @Test
    fun textReferencesGoIntoTheSystemText() {
        val usual = Reference("r1", "My usual items", ReferenceKind.TEXT, text = "Whey 30 g = 120 kcal", addedAt = t0)
        val menu = Reference("r2", "Menu", ReferenceKind.TEXT, text = "Beirute picanha 635 kcal", addedAt = t0)

        val request = build(conversation(user("600g")), context(general = listOf(usual), own = listOf(menu)))

        assertTrue(request.system.contains("Whey 30 g = 120 kcal"))
        assertTrue(request.system.contains("Beirute picanha 635 kcal"))
        assertTrue(request.system.indexOf("This conversation: Menu") < request.system.indexOf("General: My usual items"))
        assertTrue(request.system.contains("2026-12-01 | 60g whey | 240 | 40"))
        assertTrue(request.system.contains("2026-12-02"))
        assertEquals(1, request.turns.size)
    }

    @Test
    fun throwsWhenInlineBytesExceedTheLimit() {
        files.references["a.pdf"] = ByteArray(8 * 1024 * 1024)
        files.references["b.pdf"] = ByteArray(8 * 1024 * 1024)
        val a = Reference("r1", "A", ReferenceKind.PDF, files = listOf(RefFile("a.pdf", "application/pdf")), addedAt = t0)
        val b = Reference("r2", "B", ReferenceKind.PDF, files = listOf(RefFile("b.pdf", "application/pdf")), addedAt = t0)

        try {
            build(conversation(user("600g")), context(general = listOf(a, b)))
            fail("expected RequestTooLarge")
        } catch (e: RequestTooLarge) {
            // expected
        }
        build(conversation(user("600g")), context(general = listOf(a)))
    }

    @Test
    fun proposalsAreNeverSent() {
        val request = build(conversation(user("600g"), model("ok"), proposal(ProposalState.DRAFT), proposal(ProposalState.SUPERSEDED)))
        assertEquals(2, request.turns.size)
    }

    @Test
    fun toolsFollowLookupAvailability() {
        assertEquals(AgentTools.forRequest(false), build(conversation(user("x")), context(lookup = false)).functions)
        val withLookup = build(conversation(user("x")), context(lookup = true))
        assertEquals(AgentTools.forRequest(true), withLookup.functions)
        assertTrue(withLookup.system.contains(AgentTools.WEB_LOOKUP))
    }
}
