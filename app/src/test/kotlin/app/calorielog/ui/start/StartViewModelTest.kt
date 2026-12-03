package app.calorielog.ui.start

import app.calorielog.chat.ConversationStore
import app.calorielog.chat.ProposalEntry
import app.calorielog.chat.ProposalState
import app.calorielog.chat.UnsettledConversation
import app.calorielog.chat.UserEntry
import app.calorielog.core.Cell
import app.calorielog.core.LogRow
import app.calorielog.core.Targets
import app.calorielog.core.Totals
import app.calorielog.settings.InMemoryKeyVault
import app.calorielog.settings.InMemorySettings
import app.calorielog.settings.MutableClock
import app.calorielog.settings.Settings
import app.calorielog.settings.SetupItem
import app.calorielog.sheets.FakeSheetsApi
import app.calorielog.sheets.LogFailure
import app.calorielog.sheets.LogRepository
import app.calorielog.sheets.SheetError
import app.calorielog.ui.MainDispatcherRule
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StartViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val now: Instant = Instant.parse("2026-12-02T15:00:00Z")
    private val today = LocalDate.of(2026, 12, 2)
    private val clock = MutableClock(now)
    private val whey = LogRow(today, "30g whey", 120.0, 20.0)
    private val sheet = FakeSheetsApi.withRows(whey).apply {
        aggregate = listOf(listOf(Cell.Text("kcal target"), Cell.Num(2000.0)), listOf(Cell.Text("protein target (g)"), Cell.Num(150.0)))
    }
    private val settings = InMemorySettings(Settings(model = "gemini-4-hydrogen", spreadsheetId = "ID", googleAuthorized = true))
    private val keyVault = InMemoryKeyVault("K")
    private var nextId = 0
    private val conversations by lazy { ConversationStore(folder.root) { "id${++nextId}" } }

    private fun viewModel() = StartViewModel(LogRepository(sheet, settings, clock), conversations, settings, keyVault, clock)

    private fun temporaryChat(minutesAgo: Long, logged: Boolean = false) {
        val at = now.minus(Duration.ofMinutes(minutesAgo))
        val chat = conversations.newTemporary(at)
        val entries = buildList {
            add(UserEntry("u1", at, "600g"))
            if (logged) add(ProposalEntry("p1", at, listOf(whey), ProposalState.LOGGED))
        }
        conversations.save(chat.copy(entries = entries, updatedAt = at))
    }

    @Test
    fun showsTotalsAndTargetsFromTheRepository() {
        val viewModel = viewModel()
        viewModel.onShown()

        val state = viewModel.state.value
        assertEquals(Totals(120.0, 20.0), state.totals)
        assertEquals(Targets(2000.0, 150.0), state.targets)
        assertNull(state.failure)
        assertFalse(state.loading)
        assertEquals(today, state.today)
    }

    @Test
    fun listsWhatIsMissing() {
        val complete = viewModel()
        complete.onShown()
        assertTrue(complete.state.value.missing.isEmpty())

        keyVault.key = null
        settings.update { Settings() }
        val empty = viewModel()
        empty.onShown()
        assertEquals(listOf(SetupItem.GEMINI_KEY, SetupItem.GOOGLE_SIGN_IN, SetupItem.SHEET), empty.state.value.missing)
    }

    @Test
    fun aKeyWithoutAChosenModelCountsAsMissing() {
        settings.update { it.copy(model = null) }
        val viewModel = viewModel()
        viewModel.onShown()
        assertEquals(listOf(SetupItem.GEMINI_KEY), viewModel.state.value.missing)
    }

    @Test
    fun offersContinueOnlyForAnUnfinishedRecentChat() {
        temporaryChat(minutesAgo = 20)
        val viewModel = viewModel()
        viewModel.onShown()
        assertTrue(viewModel.state.value.canContinue)
        assertEquals(20L, viewModel.state.value.minutesSinceLastChat)

        temporaryChat(minutesAgo = 90)
        viewModel.onShown()
        assertFalse(viewModel.state.value.canContinue)
        assertNull(viewModel.state.value.minutesSinceLastChat)

        temporaryChat(minutesAgo = 5, logged = true)
        viewModel.onShown()
        assertFalse(viewModel.state.value.canContinue)
    }

    @Test
    fun oneOffDiscardsTheOldTemporaryChat() {
        temporaryChat(minutesAgo = 20)
        val viewModel = viewModel()

        val id = viewModel.startOneOff()

        assertEquals(ConversationStore.TEMPORARY_ID, id)
        val fresh = conversations.temporary()!!
        assertTrue(fresh.entries.isEmpty())
        assertEquals(now, fresh.updatedAt)
    }

    @Test
    fun continueKeepsTheTemporaryChat() {
        temporaryChat(minutesAgo = 20)
        val viewModel = viewModel()

        val id = viewModel.continueLast()

        assertEquals(ConversationStore.TEMPORARY_ID, id)
        assertEquals(1, conversations.temporary()!!.entries.size)
    }

    @Test
    fun refreshFailureIsShownWithTheLastTotals() {
        val viewModel = viewModel()
        viewModel.onShown()
        sheet.failRead = SheetError.NoNetwork

        viewModel.onShown()

        assertEquals(LogFailure.NO_NETWORK, viewModel.state.value.failure)
        assertEquals(Totals(120.0, 20.0), viewModel.state.value.totals)
    }

    @Test
    fun showsMealsThatHaveNotReachedTheSheet() {
        val saved = conversations.createSaved("Nakayoshi", now)
        conversations.save(saved.copy(entries = listOf(ProposalEntry("p1", now, listOf(whey), ProposalState.FAILED))))
        val viewModel = viewModel()

        viewModel.onShown()

        assertEquals(listOf(UnsettledConversation(saved.id, "Nakayoshi", "30g whey")), viewModel.state.value.unsettled)
    }

    @Test
    fun oneOffKeepsATemporaryChatWhoseMealHasNotReachedTheSheet() {
        val old = now.minus(Duration.ofHours(5))
        val chat = conversations.newTemporary(old)
        conversations.save(chat.copy(entries = listOf(UserEntry("u1", old, "600g"), ProposalEntry("p1", old, listOf(whey), ProposalState.FAILED))))
        val viewModel = viewModel()
        viewModel.onShown()
        assertEquals(ConversationStore.TEMPORARY_ID, viewModel.state.value.unsettled.single().id)

        viewModel.startOneOff()
        viewModel.onShown()

        assertTrue(conversations.temporary()!!.entries.isEmpty())
        val kept = viewModel.state.value.unsettled.single()
        assertEquals("30g whey", kept.name)
        assertEquals(ProposalState.FAILED, (conversations.load(kept.id)!!.entries.last() as ProposalEntry).state)
    }

    @Test
    fun theDayShownFollowsTheClock() {
        val viewModel = viewModel()
        viewModel.onShown()
        clock.now = now.plus(Duration.ofDays(1))

        viewModel.onShown()

        assertEquals(today.plusDays(1), viewModel.state.value.today)
        assertEquals(Totals(0.0, 0.0), viewModel.state.value.totals)
    }
}
