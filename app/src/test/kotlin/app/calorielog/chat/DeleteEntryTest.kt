package app.calorielog.chat

import app.calorielog.core.LogRow
import app.calorielog.gemini.AgentTools
import app.calorielog.gemini.Part
import app.calorielog.gemini.ToolCall
import app.calorielog.gemini.Turn
import app.calorielog.sheets.LogFailure
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteEntryTest {
    private val t0: Instant = Instant.parse("2026-12-02T12:00:00Z")
    private val row = LogRow(LocalDate.of(2026, 12, 2), "plate 600g", 900.0, 58.0)
    private val call = ToolCall("c1", AgentTools.PROPOSE_ROWS, "{}")

    private fun user(id: String, text: String = id, images: List<String> = emptyList(), notes: List<String> = emptyList()) =
        UserEntry(id, t0, text, images, notes)

    private fun model(id: String, text: String = id, vararg calls: ToolCall) =
        ModelEntry(id, t0, text, """{"role":"model","parts":[{"text":"$id"}]}""", calls = calls.toList())

    private fun result(id: String) = ToolResultEntry(id, t0, listOf(ToolResultItem("c1", AgentTools.PROPOSE_ROWS, "{}")))

    private fun card(id: String, state: ProposalState, unresolved: Boolean = false) = ProposalEntry(
        id, t0, listOf(row), state, failure = if (state == ProposalState.FAILED) LogFailure.NO_NETWORK else null, unresolved = unresolved,
    )

    private fun chat(vararg entries: Entry) = Conversation("c", ConversationKind.SAVED, "x", entries.toList(), updatedAt = t0)

    private fun Conversation.ids() = entries.map { it.id }

    private fun turns(conversation: Conversation): List<Turn> {
        val files = object : FileSource {
            override fun chatImage(conversationId: String, fileName: String) = byteArrayOf(1)
            override fun referenceFile(scope: RefScope, fileName: String) = byteArrayOf(1)
        }
        val context = AgentContext(LocalDate.of(2026, 12, 2), "", emptyList(), emptyList(), false)
        return RequestBuilder(files).build(conversation, context, "m").turns
    }

    @Test
    fun aDeletedDraftIsGoneAndTheAgentIsTold() {
        val after = chat(user("u1"), model("m1", "", call), result("t1"), card("p", ProposalState.DRAFT)).without("p")

        assertEquals(listOf("u1", "m1", "t1"), after.ids())
        val note = after.pendingNotes.single()
        assertTrue(note, note.contains("deleted") && note.contains("plate 600g") && note.contains("not logged"))
    }

    @Test
    fun deletingALoggedOrReplacedCardSaysNothingToTheAgent() {
        listOf(ProposalState.LOGGED, ProposalState.SUPERSEDED).forEach { state ->
            val after = chat(user("u1"), card("p", state)).without("p")

            assertEquals(listOf("u1"), after.ids())
            assertTrue(after.pendingNotes.isEmpty())
        }
    }

    @Test
    fun aFailedCardThatMayHaveLandedIsNotDescribedAsUnlogged() {
        val after = chat(card("p", ProposalState.FAILED, unresolved = true)).without("p")

        assertTrue(after.entries.isEmpty())
        assertTrue(after.pendingNotes.single().contains("may or may not"))
    }

    @Test
    fun aCardBeingWrittenCannotBeDeleted() {
        val before = chat(card("p", ProposalState.LOGGING))

        assertEquals(before, before.without("p"))
    }

    @Test
    fun deletingAReplyTakesTheAnswersToItsCallsWithIt() {
        val after = chat(user("u1"), model("m1", "here", call), result("t1"), card("p", ProposalState.DRAFT)).without("m1")

        assertEquals(listOf("u1", "p"), after.ids())
    }

    @Test
    fun aMessageWithNoReplyGoesCompletelyAndHandsBackItsNotes() {
        val after = chat(user("u1"), model("m1"), user("u2", notes = listOf("The owner logged 1 row"))).without("u2")

        assertEquals(listOf("u1", "m1"), after.ids())
        assertEquals(listOf("The owner logged 1 row"), after.pendingNotes)
    }

    @Test
    fun aMessageWithRepliesLosesItsWordsAndPhotosButKeepsItsPlace() {
        val after = chat(user("u1"), model("m1"), user("u2", "secret", listOf("a.jpg")), model("m2", "", call), result("t2")).without("u2")

        val kept = after.entries[2] as UserEntry
        assertTrue(kept.deleted)
        assertEquals("", kept.text)
        assertTrue(kept.images.isEmpty())
        // The agent still sees an owner turn between its own two, which the API requires.
        val sent = turns(after)
        assertEquals(listOf("User", "Model", "User", "Model", "User"), sent.map { it::class.simpleName })
        assertEquals(listOf(Part.Text(RequestBuilder.DELETED_PLACEHOLDER)), (sent[2] as Turn.User).parts)
    }

    @Test
    fun theKeptPlaceGoesOnceItsRepliesAreDeleted() {
        val after = chat(user("u1"), model("m1")).without("u1").without("m1")

        assertTrue(after.entries.isEmpty())
    }

    @Test
    fun aMessageWhoseReplyWasDeletedIsNotMistakenForOneThatNeverArrived() {
        val after = chat(user("u1"), model("m1")).without("m1")

        assertTrue((after.entries.single() as UserEntry).replyDeleted)
    }

    @Test
    fun anUnknownIdChangesNothing() {
        val before = chat(user("u1"))

        assertEquals(before, before.without("nope"))
        assertEquals(before.without("u1"), before.without("u1").without("u1"))
    }

    @Test
    fun aChatEmptiedOfMessagesIsNotOfferedAgain() {
        val after = chat(user("u1"), model("m1", "", call), result("t1")).without("u1")

        assertEquals(false, TemporaryChatPolicy.canContinue(after, t0))
    }
}
