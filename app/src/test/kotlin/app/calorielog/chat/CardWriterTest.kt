package app.calorielog.chat

import app.calorielog.core.LogRow
import app.calorielog.core.Totals
import app.calorielog.settings.InMemorySettings
import app.calorielog.settings.MutableClock
import app.calorielog.settings.Settings
import app.calorielog.sheets.FakeSheetsApi
import app.calorielog.sheets.FakeSheetsApi.Companion.cells
import app.calorielog.sheets.LogFailure
import app.calorielog.sheets.LogRepository
import app.calorielog.sheets.SheetError
import app.calorielog.sheets.SheetLogger
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class CardWriterTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val now: Instant = Instant.parse("2026-12-02T15:00:00Z")
    private val today = LocalDate.of(2026, 12, 2)
    private val clock = MutableClock(now, ZoneOffset.UTC)
    private val earlier = LogRow(today.minusDays(1), "esfiha de carne", 200.0, 7.5)
    private val plate = LogRow(today, "prato 600g", 900.0, 58.0)
    private val gelato = LogRow(today, "gelato", 360.0, 7.0)

    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private val sheet = FakeSheetsApi.withRows(earlier)
    private val settings = InMemorySettings(Settings(spreadsheetId = "ID", googleAuthorized = true))
    private val logRepository = LogRepository(sheet, settings, clock)
    private var nextId = 0
    private val conversations by lazy { ConversationStore(folder.root) { "id${++nextId}" } }
    private val writer by lazy { CardWriter(conversations, SheetLogger(sheet), settings, logRepository, scope, clock) }

    private fun saved(vararg cards: ProposalEntry): String {
        val conversation = conversations.createSaved("Nakayoshi", now)
        conversations.save(conversation.copy(entries = cards.toList()))
        return conversation.id
    }

    private fun card(id: String, rows: List<LogRow> = listOf(plate), state: ProposalState = ProposalState.DRAFT, baseline: Int? = null) =
        ProposalEntry(id, now, rows, state, baseline = baseline)

    private fun stored(conversationId: String, cardId: String) =
        conversations.load(conversationId)!!.entries.filterIsInstance<ProposalEntry>().first { it.id == cardId }

    private fun timesInSheet(row: LogRow) = sheet.logValues().count { it == cells(row) }

    @Test
    fun submitMarksTheCardAndWritesIt() = scope.runTest {
        val id = saved(card("c1"))

        assertTrue(writer.submit(id, "c1"))
        assertEquals(ProposalState.LOGGING, stored(id, "c1").state)
        advanceUntilIdle()

        assertEquals(ProposalState.LOGGED, stored(id, "c1").state)
        assertEquals(cells(plate), sheet.logValues().last())
        assertEquals(Totals(900.0, 58.0), logRepository.state.value.totals)
        val note = conversations.load(id)!!.pendingNotes.single()
        assertTrue(note, note.startsWith("The owner logged 1 row: 2026-12-02 prato 600g (900 kcal, 58 g protein)"))
    }

    @Test
    fun submitIsRefusedForACardThatIsNotDraftOrFailed() = scope.runTest {
        val id = saved(card("logged", state = ProposalState.LOGGED), card("old", state = ProposalState.SUPERSEDED))

        assertFalse(writer.submit(id, "logged"))
        assertFalse(writer.submit(id, "old"))
        assertFalse(writer.submit(id, "missing"))
        assertFalse(writer.submit("nope", "logged"))
        advanceUntilIdle()

        assertEquals(0, sheet.appendCalls)
    }

    @Test
    fun aCardInFlightIsNeverWrittenASecondTime() = scope.runTest {
        val id = saved(card("c1"))
        sheet.appendGate = CompletableDeferred()

        assertTrue(writer.submit(id, "c1"))
        advanceUntilIdle()
        // The request is out but has not landed. A second tap, or another screen opening, changes nothing.
        assertFalse(writer.submit(id, "c1"))
        writer.resumeInterrupted()
        advanceUntilIdle()
        assertEquals(1, sheet.appendCalls)

        sheet.appendGate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(ProposalState.LOGGED, stored(id, "c1").state)
        assertEquals(1, sheet.appendCalls)
        assertEquals(1, timesInSheet(plate))
    }

    @Test
    fun theWriteOutlivesTheScreenThatAskedForIt() = scope.runTest {
        val id = saved(card("c1"))
        sheet.appendGate = CompletableDeferred()
        val screen = CoroutineScope(Job() + dispatcher)

        screen.launch { writer.submit(id, "c1") }
        advanceUntilIdle()
        screen.cancel()
        sheet.appendGate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(ProposalState.LOGGED, stored(id, "c1").state)
        assertEquals(1, timesInSheet(plate))
    }

    @Test
    fun resumeSettlesCardsLeftInFlightInEveryConversation() = scope.runTest {
        // One landed before the app stopped, one never left the phone.
        sheet.appendGate = null
        kotlinx.coroutines.runBlocking { sheet.appendLogRows("ID", 0, listOf(plate)) }
        sheet.appendCalls = 0
        val landed = saved(card("landed", listOf(plate), ProposalState.LOGGING, baseline = 2))
        val temporary = conversations.newTemporary(now)
        conversations.save(temporary.copy(entries = listOf(card("never-sent", listOf(gelato), ProposalState.LOGGING))))

        writer.resumeInterrupted()
        advanceUntilIdle()

        assertEquals(ProposalState.LOGGED, stored(landed, "landed").state)
        assertEquals(ProposalState.LOGGED, stored(ConversationStore.TEMPORARY_ID, "never-sent").state)
        assertEquals(1, sheet.appendCalls)
        assertEquals(1, timesInSheet(plate))
        assertEquals(1, timesInSheet(gelato))
    }

    @Test
    fun writesToTheSheetRunOneAtATime() = scope.runTest {
        val id = saved(card("c1", listOf(plate)), card("c2", listOf(gelato)))
        sheet.appendGate = CompletableDeferred()

        assertTrue(writer.submit(id, "c1"))
        assertTrue(writer.submit(id, "c2"))
        advanceUntilIdle()
        assertEquals(1, sheet.appendCalls)

        sheet.appendGate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(2, sheet.appendCalls)
        assertEquals(listOf(cells(plate), cells(gelato)), sheet.logValues().takeLast(2))
        assertEquals(3, stored(id, "c2").baseline)
    }

    @Test
    fun aFailureIsRecordedAndAnExpiredSignInClearsTheFlag() = scope.runTest {
        val id = saved(card("c1"))
        sheet.failRead = SheetError.AuthRequired

        writer.submit(id, "c1")
        advanceUntilIdle()

        val failed = stored(id, "c1")
        assertEquals(ProposalState.FAILED, failed.state)
        assertEquals(LogFailure.SIGN_IN_NEEDED, failed.failure)
        assertFalse(failed.unresolved)
        assertFalse(settings.settings.value.googleAuthorized)
        assertTrue(conversations.load(id)!!.pendingNotes.isEmpty())
    }

    @Test
    fun anAcknowledgedCardIsNeverAppendedAgain() = scope.runTest {
        val id = saved(card("c1"))
        sheet.dropAppends = true

        writer.submit(id, "c1")
        advanceUntilIdle()
        val first = stored(id, "c1")
        assertEquals(ProposalState.FAILED, first.state)
        assertEquals(LogFailure.NOT_VERIFIED, first.failure)
        assertTrue(first.unresolved)
        assertTrue(first.acknowledged)

        assertTrue(writer.submit(id, "c1"))
        advanceUntilIdle()

        assertEquals(1, sheet.appendCalls)
        assertEquals(ProposalState.FAILED, stored(id, "c1").state)
    }

    @Test
    fun withoutASheetTheCardFailsWithoutAWrite() = scope.runTest {
        val id = saved(card("c1"))
        settings.update { it.copy(spreadsheetId = null) }

        writer.submit(id, "c1")
        advanceUntilIdle()

        assertEquals(ProposalState.FAILED, stored(id, "c1").state)
        assertEquals(LogFailure.SHEET_NOT_FOUND, stored(id, "c1").failure)
        assertNull(stored(id, "c1").baseline)
        assertEquals(0, sheet.readCalls)
    }
}
