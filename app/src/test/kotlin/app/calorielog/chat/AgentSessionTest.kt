package app.calorielog.chat

import app.calorielog.core.LogRow
import app.calorielog.gemini.AgentTools
import app.calorielog.gemini.FakeGeminiApi
import app.calorielog.gemini.GeminiError
import app.calorielog.gemini.LookupRoute
import app.calorielog.gemini.LookupRouteStore
import app.calorielog.gemini.Part
import app.calorielog.gemini.Turn
import app.calorielog.gemini.WebLookup
import app.calorielog.gemini.WebSource
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSessionTest {
    private class Store(override var route: LookupRoute) : LookupRouteStore

    private val t0: Instant = Instant.parse("2026-12-02T12:00:00Z")
    private val today = LocalDate.of(2026, 12, 2)
    private val plate = LogRow(today, "prato 600g", 900.0, 58.0)
    private val validRows = """{"rows":[{"date":"2026-12-02","description":"prato 600g","kcal":900,"protein_g":58}]}"""
    private val futureRows = """{"rows":[{"date":"2026-12-09","description":"prato 600g","kcal":900,"protein_g":58}]}"""
    private val source = WebSource("Maker site", "https://example.com/label")

    private val gemini = FakeGeminiApi()
    private val lookupGemini = FakeGeminiApi()
    private val routeStore = Store(LookupRoute.MAIN_MODEL)
    private val files = object : FileSource {
        override fun chatImage(conversationId: String, fileName: String): ByteArray = byteArrayOf(1)
        override fun referenceFile(scope: RefScope, fileName: String): ByteArray = ByteArray(8 * 1024 * 1024)
    }
    private var counter = 0
    private val session = AgentSession(
        gemini, RequestBuilder(files), WebLookup(lookupGemini, routeStore), { "e${++counter}" }, Clock.fixed(t0, ZoneOffset.UTC),
    )
    private val context = AgentContext(today, "", emptyList(), emptyList(), lookupAvailable = true)

    private fun conversation(vararg entries: Entry, notes: List<String> = emptyList()) =
        Conversation("c1", ConversationKind.SAVED, "Test", entries.toList(), notes, t0.minusSeconds(600))

    private suspend fun send(conversation: Conversation, text: String = "600g", images: List<String> = emptyList()) =
        session.send(conversation, "K", "gemini-4-hydrogen", context, text, images)

    private fun toolResults(turn: Turn): List<Part.ToolResult> = (turn as Turn.User).parts.filterIsInstance<Part.ToolResult>()

    @Test
    fun textReplyAppendsUserAndModelEntries() = runTest {
        gemini.enqueue(FakeGeminiApi.text("Looks like rice."))

        val result = send(conversation(), text = " 600g ", images = listOf("a.jpg"))

        assertNull(result.error)
        val (user, model) = result.conversation.entries
        assertEquals(UserEntry("e1", t0, "600g", listOf("a.jpg")), user)
        assertEquals("Looks like rice.", (model as ModelEntry).text)
        assertEquals(t0, result.conversation.updatedAt)
        assertEquals("K", gemini.keys.single())
        assertEquals("gemini-4-hydrogen", gemini.requests.single().model)
        assertEquals(AgentTools.forRequest(true), gemini.requests.single().functions)
    }

    @Test
    fun pendingNotesMoveOntoTheUserEntry() = runTest {
        gemini.enqueue(FakeGeminiApi.text("ok"))

        val result = send(conversation(notes = listOf("The owner logged 1 row.")), text = "and dessert")

        assertTrue(result.conversation.pendingNotes.isEmpty())
        assertEquals(listOf("The owner logged 1 row."), (result.conversation.entries.first() as UserEntry).notes)
        val parts = (gemini.requests.single().turns.single() as Turn.User).parts
        assertEquals(listOf(Part.Text("[note] The owner logged 1 row."), Part.Text("and dessert")), parts)
    }

    @Test
    fun proposalCreatesADraftCardAndStops() = runTest {
        gemini.enqueue(FakeGeminiApi.call(AgentTools.PROPOSE_ROWS, validRows, id = "c7"))

        val result = send(conversation())

        assertNull(result.error)
        assertEquals(1, gemini.requests.size)
        val entries = result.conversation.entries
        assertEquals(4, entries.size)
        assertTrue(entries[1] is ModelEntry)
        val card = entries[2] as ProposalEntry
        assertEquals(listOf(plate), card.rows)
        assertEquals(ProposalState.DRAFT, card.state)
        assertEquals(
            listOf(ToolResultItem("c7", AgentTools.PROPOSE_ROWS, """{"status":"shown_to_owner"}""")),
            (entries[3] as ToolResultEntry).results,
        )
    }

    @Test
    fun aNewProposalSupersedesTheOldDraft() = runTest {
        gemini.enqueue(FakeGeminiApi.call(AgentTools.PROPOSE_ROWS, validRows))
        val before = conversation(
            UserEntry("u0", t0, "first"),
            ProposalEntry("old-draft", t0, listOf(plate.copy(kcal = 1.0)), ProposalState.DRAFT),
            ProposalEntry("old-failed", t0, listOf(plate.copy(kcal = 2.0)), ProposalState.FAILED),
            ProposalEntry("old-logged", t0, listOf(plate.copy(kcal = 3.0)), ProposalState.LOGGED),
        )

        val cards = send(before, text = "plus gyoza").conversation.entries.filterIsInstance<ProposalEntry>()

        assertEquals(
            listOf(ProposalState.SUPERSEDED, ProposalState.FAILED, ProposalState.LOGGED, ProposalState.DRAFT),
            cards.map { it.state },
        )
        assertEquals(listOf(plate), cards.last().rows)
    }

    @Test
    fun invalidProposalIsSentBackAndCorrected() = runTest {
        gemini.enqueue(FakeGeminiApi.call(AgentTools.PROPOSE_ROWS, futureRows, id = "bad"))
        gemini.enqueue(FakeGeminiApi.call(AgentTools.PROPOSE_ROWS, validRows, id = "good"))

        val result = send(conversation())

        assertNull(result.error)
        assertEquals(2, gemini.requests.size)
        assertEquals(listOf(plate), result.conversation.entries.filterIsInstance<ProposalEntry>().single().rows)
        val sentBack = toolResults(gemini.requests[1].turns.last()).single()
        assertEquals("bad", sentBack.callId)
        assertTrue(sentBack.resultJson, sentBack.resultJson.contains("\"error\"") && sentBack.resultJson.contains("2026-12-09"))
    }

    @Test
    fun lookupResultFeedsTheNextRound() = runTest {
        gemini.enqueue(FakeGeminiApi.call(AgentTools.WEB_LOOKUP, """{"query":"kinder bueno white nutrition"}""", id = "w1"))
        lookupGemini.enqueue(FakeGeminiApi.text("39 g bar: 223 kcal, 3.4 g protein", listOf(source)))
        gemini.enqueue(FakeGeminiApi.call(AgentTools.PROPOSE_ROWS, validRows, id = "p1", text = "Found the label online."))

        val result = send(conversation(), text = "kinder bueno white")

        assertNull(result.error)
        assertEquals("kinder bueno white nutrition", (lookupGemini.requests.single().turns.single() as Turn.User).parts.filterIsInstance<Part.Text>().single().text)
        val fed = toolResults(gemini.requests[1].turns.last()).single()
        assertEquals("w1", fed.callId)
        assertTrue(fed.resultJson, fed.resultJson.contains("223 kcal") && fed.resultJson.contains("https://example.com/label"))
        val lastModel = result.conversation.entries.filterIsInstance<ModelEntry>().last()
        assertEquals("Found the label online.", lastModel.text)
        assertEquals(listOf(source), lastModel.sources)
        assertEquals(1, result.conversation.entries.filterIsInstance<ProposalEntry>().size)
    }

    @Test
    fun unavailableLookupIsReportedToTheModel() = runTest {
        routeStore.route = LookupRoute.NONE
        gemini.enqueue(FakeGeminiApi.call(AgentTools.WEB_LOOKUP, """{"query":"kinder"}"""))
        gemini.enqueue(FakeGeminiApi.text("I could not look it up, so this is an estimate."))

        val result = send(conversation())

        assertNull(result.error)
        assertEquals("""{"error":"lookup_unavailable"}""", toolResults(gemini.requests[1].turns.last()).single().resultJson)
        assertTrue(lookupGemini.requests.isEmpty())
    }

    @Test
    fun aLookupWithoutAQueryIsAnError() = runTest {
        gemini.enqueue(FakeGeminiApi.call(AgentTools.WEB_LOOKUP, """{}"""))
        gemini.enqueue(FakeGeminiApi.text("ok"))

        send(conversation())

        assertEquals("""{"error":"missing_query"}""", toolResults(gemini.requests[1].turns.last()).single().resultJson)
    }

    @Test
    fun unknownFunctionIsAnsweredWithAnError() = runTest {
        gemini.enqueue(FakeGeminiApi.call("delete_everything", "{}"))
        gemini.enqueue(FakeGeminiApi.text("ok"))

        send(conversation())

        assertEquals("""{"error":"unknown_function"}""", toolResults(gemini.requests[1].turns.last()).single().resultJson)
    }

    @Test
    fun stopsAfterFourRounds() = runTest {
        repeat(6) {
            gemini.enqueue(FakeGeminiApi.call(AgentTools.WEB_LOOKUP, """{"query":"q$it"}""", id = "w$it"))
            lookupGemini.enqueue(FakeGeminiApi.text("answer $it"))
        }

        val result = send(conversation())

        assertEquals(4, gemini.requests.size)
        assertEquals(SendError.OTHER, result.error)
        assertFalse((result.conversation.entries.first() as UserEntry).unsent)
    }

    @Test
    fun failureMarksTheMessageUnsentAndKeepsIt() = runTest {
        gemini.enqueue(GeminiError.QuotaExceeded)

        val result = send(conversation(notes = listOf("note")))

        assertEquals(SendError.QUOTA, result.error)
        assertEquals(UserEntry("e1", t0, "600g", notes = listOf("note"), unsent = true), result.conversation.entries.single())
        assertTrue(result.conversation.pendingNotes.isEmpty())
    }

    @Test
    fun failureAfterALookupDropsThePartialTurn() = runTest {
        gemini.enqueue(FakeGeminiApi.call(AgentTools.WEB_LOOKUP, """{"query":"kinder"}"""))
        lookupGemini.enqueue(FakeGeminiApi.text("answer"))
        gemini.enqueue(GeminiError.Server)

        val result = send(conversation())

        assertEquals(SendError.SERVER, result.error)
        assertTrue((result.conversation.entries.single() as UserEntry).unsent)
    }

    @Test
    fun anEmptyReplyLeavesTheMessageUnsent() = runTest {
        gemini.enqueue(
            app.calorielog.gemini.ModelReply("", emptyList(), """{"role":"model","parts":[{"text":"","thought":true}]}""", emptyList()),
        )

        val result = send(conversation())

        assertEquals(SendError.OTHER, result.error)
        assertTrue((result.conversation.entries.single() as UserEntry).unsent)
    }

    @Test
    fun retryResendsWithoutDuplicatingTheMessage() = runTest {
        gemini.enqueue(GeminiError.NoNetwork)
        val failed = send(conversation())
        gemini.enqueue(FakeGeminiApi.text("Looks like rice."))

        val result = session.retry(failed.conversation, "K", "gemini-4-hydrogen", context)

        assertNull(result.error)
        assertEquals(2, result.conversation.entries.size)
        assertEquals(UserEntry("e1", t0, "600g"), result.conversation.entries[0])
        assertEquals("Looks like rice.", (result.conversation.entries[1] as ModelEntry).text)
        assertEquals(gemini.requests[0].turns, gemini.requests[1].turns)
    }

    @Test
    fun retryWithNothingUnsentDoesNothing() = runTest {
        val before = conversation(UserEntry("u0", t0, "sent"))
        val result = session.retry(before, "K", "gemini-4-hydrogen", context)
        assertEquals(SendResult(before), result)
        assertTrue(gemini.requests.isEmpty())
    }

    @Test
    fun tooLargeRequestIsReported() = runTest {
        fun pdf(id: String) = Reference(id, id, ReferenceKind.PDF, files = listOf(RefFile("$id.pdf", "application/pdf")), addedAt = t0)
        val heavy = context.copy(generalRefs = listOf(pdf("a"), pdf("b")))

        val result = session.send(conversation(), "K", "gemini-4-hydrogen", heavy, "600g", emptyList())

        assertEquals(SendError.TOO_LARGE, result.error)
        assertTrue(gemini.requests.isEmpty())
        assertTrue((result.conversation.entries.single() as UserEntry).unsent)
    }

    @Test
    fun mapsEveryGeminiError() = runTest {
        val cases = mapOf(
            GeminiError.NoNetwork to SendError.NO_NETWORK,
            GeminiError.BadKey to SendError.BAD_KEY,
            GeminiError.NoAccess to SendError.NO_ACCESS,
            GeminiError.ModelUnavailable to SendError.MODEL_UNAVAILABLE,
            GeminiError.QuotaExceeded to SendError.QUOTA,
            GeminiError.OutOfCredits to SendError.NO_CREDIT,
            GeminiError.Blocked to SendError.BLOCKED,
            GeminiError.Server to SendError.SERVER,
            GeminiError.Other(418, "teapot") to SendError.OTHER,
        )
        for ((error, expected) in cases) {
            gemini.enqueue(error)
            assertEquals(expected, send(conversation()).error)
        }
    }
}
