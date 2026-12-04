package app.calorielog.ui.chat

import app.calorielog.chat.AgentSession
import app.calorielog.chat.CardWriter
import app.calorielog.chat.ConversationKind
import app.calorielog.chat.ConversationStore
import app.calorielog.chat.Entry
import app.calorielog.chat.FileSource
import app.calorielog.chat.ModelEntry
import app.calorielog.chat.ProposalEntry
import app.calorielog.chat.ProposalState
import app.calorielog.chat.RefScope
import app.calorielog.chat.ReferenceStore
import app.calorielog.chat.RequestBuilder
import app.calorielog.chat.SendError
import app.calorielog.chat.UserEntry
import app.calorielog.core.Cell
import app.calorielog.core.LogRow
import app.calorielog.core.Targets
import app.calorielog.core.Totals
import app.calorielog.gemini.AgentTools
import app.calorielog.gemini.FakeGeminiApi
import app.calorielog.gemini.GeminiError
import app.calorielog.gemini.LookupRoute
import app.calorielog.gemini.Part
import app.calorielog.gemini.Turn
import app.calorielog.gemini.WebLookup
import app.calorielog.settings.InMemoryKeyVault
import app.calorielog.settings.InMemorySettings
import app.calorielog.settings.MutableClock
import app.calorielog.settings.Settings
import app.calorielog.settings.SetupItem
import app.calorielog.sheets.FakeSheetsApi
import app.calorielog.sheets.FakeSheetsApi.Companion.cells
import app.calorielog.sheets.LogFailure
import app.calorielog.sheets.LogRepository
import app.calorielog.sheets.SheetError
import app.calorielog.sheets.SheetLogger
import app.calorielog.ui.MainDispatcherRule
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val now: Instant = Instant.parse("2026-12-02T15:00:00Z")
    private val today = LocalDate.of(2026, 12, 2)
    private val clock = MutableClock(now, ZoneOffset.UTC)
    private val earlier = LogRow(today.minusDays(1), "esfiha de carne", 200.0, 7.5)
    private val plate = LogRow(today, "prato 600g", 900.0, 58.0)
    private val validRows = """{"rows":[{"date":"2026-12-02","description":"prato 600g","kcal":900,"protein_g":58}]}"""

    private val sheet = FakeSheetsApi.withRows(earlier).apply {
        aggregate = listOf(listOf(Cell.Text("kcal target"), Cell.Num(2000.0)), listOf(Cell.Text("protein target (g)"), Cell.Num(150.0)))
    }
    private val settings = InMemorySettings(
        Settings(model = "gemini-4-hydrogen", spreadsheetId = "ID", googleAuthorized = true, lookupRoute = LookupRoute.NONE),
    )
    private val keyVault = InMemoryKeyVault("K")
    private val gemini = FakeGeminiApi()
    private var nextId = 0
    private val newId = { "id${++nextId}" }
    private val conversations by lazy { ConversationStore(folder.root, newId) }
    private val references by lazy { ReferenceStore(folder.root, newId) }
    private val logRepository = LogRepository(sheet, settings, clock)
    private val session by lazy {
        val files = object : FileSource {
            override fun chatImage(conversationId: String, fileName: String) = conversations.imageBytes(conversationId, fileName)
            override fun referenceFile(scope: RefScope, fileName: String) = references.fileBytes(scope, fileName)
        }
        AgentSession(gemini, RequestBuilder(files), WebLookup(FakeGeminiApi(), settings), newId, clock)
    }

    private val writer by lazy {
        CardWriter(conversations, SheetLogger(sheet), settings, logRepository, CoroutineScope(mainDispatcher.dispatcher), clock)
    }

    private fun viewModel(id: String) =
        ChatViewModel(id, session, writer, logRepository, conversations, references, settings, keyVault, clock)

    private fun saved(vararg entries: Entry): String {
        val conversation = conversations.createSaved("Nakayoshi", now)
        conversations.save(conversation.copy(entries = entries.toList()))
        return conversation.id
    }

    private fun draft(rows: List<LogRow> = listOf(plate)) = ProposalEntry("card", now, rows, ProposalState.DRAFT)

    private fun card(viewModel: ChatViewModel) = viewModel.state.value.entries.filterIsInstance<ProposalEntry>().last()

    private fun storedCard(id: String) = conversations.load(id)!!.entries.filterIsInstance<ProposalEntry>().last()

    private fun timesInSheet(row: LogRow) = sheet.logValues().count { it == cells(row) }

    @Test
    fun opensASavedConversationWithTotals() {
        val id = saved(UserEntry("u1", now, "hello"))
        val viewModel = viewModel(id)

        val state = viewModel.state.value
        assertTrue(state.exists)
        assertEquals("Nakayoshi", state.name)
        assertFalse(state.isTemporary)
        assertEquals(1, state.entries.size)
        assertEquals(Totals(0.0, 0.0), state.totals)
        assertEquals(Targets(2000.0, 150.0), state.targets)
    }

    @Test
    fun anUnknownConversationIsFlagged() {
        assertFalse(viewModel("nope").state.value.exists)
    }

    @Test
    fun theTemporaryChatIsCreatedWhenMissing() {
        val viewModel = viewModel(ConversationStore.TEMPORARY_ID)
        assertTrue(viewModel.state.value.exists)
        assertTrue(viewModel.state.value.isTemporary)
        assertEquals(ConversationKind.TEMPORARY, conversations.temporary()!!.kind)
    }

    @Test
    fun sendStoresImagesAndSavesTheConversation() {
        val id = saved()
        val viewModel = viewModel(id)
        gemini.enqueue(FakeGeminiApi.text("Looks like rice."))

        viewModel.send(" 600g ", listOf(byteArrayOf(1, 2, 3)))

        val state = viewModel.state.value
        assertFalse(state.sending)
        assertNull(state.sendError)
        val message = state.entries[0] as UserEntry
        assertEquals("600g", message.text)
        assertArrayEquals(byteArrayOf(1, 2, 3), conversations.imageBytes(id, message.images.single()))
        assertEquals("Looks like rice.", (state.entries[1] as ModelEntry).text)
        assertEquals(state.entries, conversations.load(id)!!.entries)
        val sent = (gemini.requests.single().turns.single() as Turn.User).parts
        assertEquals(1, sent.count { it is Part.Inline })
        assertEquals("K", gemini.keys.single())
        assertEquals("gemini-4-hydrogen", gemini.requests.single().model)
    }

    @Test
    fun blankSendDoesNothing() {
        val id = saved()
        val viewModel = viewModel(id)

        viewModel.send("   ", emptyList())

        assertTrue(viewModel.state.value.entries.isEmpty())
        assertTrue(gemini.requests.isEmpty())
    }

    @Test
    fun sendIsBlockedWhileSetupIsMissing() {
        val id = saved()
        keyVault.key = null
        val viewModel = viewModel(id)

        viewModel.send("600g", emptyList())

        assertEquals(listOf(SetupItem.GEMINI_KEY), viewModel.state.value.missing)
        assertTrue(viewModel.state.value.entries.isEmpty())
        assertTrue(gemini.requests.isEmpty())
    }

    @Test
    fun theAgentIsGivenReferencesHistoryAndTheLookupTool() {
        val id = saved()
        references.addText(RefScope.General, "My usual items", "Whey 30 g = 120 kcal", now)
        references.addText(RefScope.Of(id), "Menu", "Beirute picanha 635 kcal", now)
        val viewModel = viewModel(id)
        gemini.enqueue(FakeGeminiApi.text("ok"))
        gemini.enqueue(FakeGeminiApi.text("ok"))

        viewModel.send("one", emptyList())
        settings.route = LookupRoute.FLASH_LITE_25
        viewModel.send("two", emptyList())

        val first = gemini.requests[0]
        assertTrue(first.system.contains("Whey 30 g = 120 kcal"))
        assertTrue(first.system.contains("Beirute picanha 635 kcal"))
        assertTrue(first.system.contains("2026-12-01 | esfiha de carne | 200 | 7.5"))
        assertTrue(first.system.contains("Today is 2026-12-02."))
        assertEquals(AgentTools.forRequest(false), first.functions)
        assertEquals(AgentTools.forRequest(true), gemini.requests[1].functions)
    }

    @Test
    fun aProposalBecomesADraftCard() {
        val id = saved()
        val viewModel = viewModel(id)
        gemini.enqueue(FakeGeminiApi.call(AgentTools.PROPOSE_ROWS, validRows))

        viewModel.send("600g", emptyList())

        assertEquals(ProposalState.DRAFT, card(viewModel).state)
        assertEquals(listOf(plate), card(viewModel).rows)
        assertEquals(0, sheet.appendCalls)
    }

    @Test
    fun deletingACardDismissesItWithoutTouchingTheSheet() {
        val id = saved(UserEntry("u1", now, "600g"), draft())
        val viewModel = viewModel(id)

        viewModel.delete("card")

        assertEquals(listOf("u1"), viewModel.state.value.entries.map { it.id })
        assertEquals(listOf("u1"), conversations.load(id)!!.entries.map { it.id })
        assertEquals(0, sheet.appendCalls)
    }

    @Test
    fun deletingAMessageRemovesItsPhotos() {
        val id = saved()
        val name = conversations.addImage(id, byteArrayOf(7), "jpg")
        conversations.update(id) { it.copy(entries = listOf(UserEntry("u1", now, "", listOf(name), unsent = true))) }
        val viewModel = viewModel(id)

        viewModel.delete("u1")

        assertTrue(viewModel.state.value.entries.isEmpty())
        assertTrue(runCatching { conversations.imageBytes(id, name) }.isFailure)
    }

    @Test
    fun aMessageKeptAfterItsReplyWasDeletedDoesNotComeBackAsUnsent() {
        val id = saved(UserEntry("u1", now, "hi"), ModelEntry("m1", now, "hello", "{}"))
        viewModel(id).delete("m1")

        val reopened = viewModel(id)

        assertFalse((reopened.state.value.entries.single() as UserEntry).unsent)
    }

    @Test
    fun doubleTapLogsOnce() {
        val id = saved(draft())
        val viewModel = viewModel(id)
        sheet.onAppend = { viewModel.logIt("card") }

        viewModel.logIt("card")
        viewModel.logIt("card")

        assertEquals(1, sheet.appendCalls)
        assertEquals(1, timesInSheet(plate))
        assertEquals(ProposalState.LOGGED, card(viewModel).state)
    }

    @Test
    fun cardIsSavedAsLoggingBeforeTheWrite() {
        val id = saved(draft())
        val viewModel = viewModel(id)
        var seen: ProposalEntry? = null
        sheet.onAppend = { seen = storedCard(id) }

        viewModel.logIt("card")

        assertEquals(ProposalState.LOGGING, seen!!.state)
        assertEquals(2, seen!!.baseline)
    }

    @Test
    fun successMarksLoggedUpdatesTotalsAndQueuesANote() {
        val id = saved(draft())
        val viewModel = viewModel(id)

        viewModel.logIt("card")

        assertEquals(ProposalState.LOGGED, card(viewModel).state)
        assertNull(card(viewModel).failure)
        assertEquals(cells(plate), sheet.logValues().last())
        assertEquals(Totals(900.0, 58.0), viewModel.state.value.totals)
        assertEquals(Totals(900.0, 58.0), logRepository.state.value.totals)
        val note = conversations.load(id)!!.pendingNotes.single()
        assertTrue(note, note.contains("prato 600g") && note.contains("900") && note.contains("58"))
        assertEquals(ProposalState.LOGGED, storedCard(id).state)
    }

    @Test
    fun theNextMessageTellsTheAgentWhatWasLogged() {
        val id = saved(UserEntry("u1", now, "600g"), draft())
        val viewModel = viewModel(id)
        viewModel.logIt("card")
        gemini.enqueue(FakeGeminiApi.text("ok"))

        viewModel.send("and dessert", emptyList())

        val texts = (gemini.requests.single().turns.last() as Turn.User).parts.filterIsInstance<Part.Text>().map { it.text }
        assertTrue(texts.toString(), texts.any { it.startsWith("[note] The owner logged 1 row: 2026-12-02 prato 600g") })
        assertEquals("and dessert", texts.last())
        assertTrue(conversations.load(id)!!.pendingNotes.isEmpty())
    }

    @Test
    fun failureMarksFailedWithTheReason() {
        val id = saved(draft())
        val viewModel = viewModel(id)
        sheet.failRead = SheetError.NoNetwork

        viewModel.logIt("card")

        assertEquals(ProposalState.FAILED, card(viewModel).state)
        assertEquals(LogFailure.NO_NETWORK, card(viewModel).failure)
        assertFalse(card(viewModel).unresolved)
        assertEquals(ProposalState.FAILED, storedCard(id).state)
        assertEquals(0, sheet.appendCalls)
    }

    @Test
    fun logItIsBlockedWithoutASheet() {
        val id = saved(draft())
        settings.update { it.copy(spreadsheetId = null, googleAuthorized = false) }
        val viewModel = viewModel(id)

        viewModel.logIt("card")

        assertEquals(listOf(SetupItem.GOOGLE_SIGN_IN, SetupItem.SHEET), viewModel.state.value.missing)
        assertEquals(ProposalState.DRAFT, card(viewModel).state)
    }

    @Test
    fun loggingOnAPreviousDateChangesOnlyTheDateOfEveryRow() {
        val second = LogRow(today, "mochi", 120.0, 2.0)
        val id = saved(draft(listOf(plate, second)))
        val viewModel = viewModel(id)
        val day = today.minusDays(3)

        viewModel.logOn("card", day)

        assertEquals(ProposalState.LOGGED, card(viewModel).state)
        assertEquals(listOf(plate.copy(date = day), second.copy(date = day)), card(viewModel).rows)
        assertEquals(1, timesInSheet(plate.copy(date = day)))
        assertEquals(1, timesInSheet(second.copy(date = day)))
        assertEquals(0, timesInSheet(plate))
        assertTrue(conversations.load(id)!!.pendingNotes.single().contains("2026-11-29 prato 600g"))
    }

    @Test
    fun loggingTodayUsesTodaysDateEvenIfTheCardSaidOtherwise() {
        val id = saved(draft(listOf(plate.copy(date = today.minusDays(1)))))
        val viewModel = viewModel(id)

        viewModel.logToday("card")

        assertEquals(1, timesInSheet(plate))
        assertEquals(listOf(plate), card(viewModel).rows)
    }

    @Test
    fun aDateInTheFutureIsNotLogged() {
        val id = saved(draft())
        val viewModel = viewModel(id)

        viewModel.logOn("card", today.plusDays(1))

        assertEquals(ProposalState.DRAFT, card(viewModel).state)
        assertEquals(listOf(plate), card(viewModel).rows)
        assertEquals(0, sheet.appendCalls)
    }

    @Test
    fun theDateOfACardThatMayAlreadyBeInTheSheetCannotBeChanged() {
        val id = saved(ProposalEntry("card", now, listOf(plate), ProposalState.FAILED, LogFailure.NO_NETWORK, baseline = 2, unresolved = true))
        val viewModel = viewModel(id)

        viewModel.logOn("card", today.minusDays(3))

        assertEquals(listOf(plate), card(viewModel).rows)
        assertEquals(ProposalState.FAILED, card(viewModel).state)
        assertEquals(0, sheet.appendCalls)
    }

    @Test
    fun theDateIsLeftAloneWhileSetupIsIncomplete() {
        val id = saved(draft())
        settings.update { it.copy(spreadsheetId = null, googleAuthorized = false) }
        val viewModel = viewModel(id)

        viewModel.logOn("card", today.minusDays(3))

        assertEquals(listOf(plate), card(viewModel).rows)
        assertEquals(listOf(SetupItem.GOOGLE_SIGN_IN, SetupItem.SHEET), viewModel.state.value.missing)
    }

    @Test
    fun retryAfterAnUnknownOutcomeDoesNotDuplicate() {
        val id = saved(draft())
        val viewModel = viewModel(id)
        sheet.scriptedReadFailures += listOf(null, SheetError.NoNetwork)
        sheet.failAppendAfterWriting = SheetError.NoNetwork

        viewModel.logIt("card")

        assertEquals(ProposalState.FAILED, card(viewModel).state)
        assertTrue(card(viewModel).unresolved)
        assertEquals(1, timesInSheet(plate))

        sheet.failAppendAfterWriting = null
        viewModel.logIt("card")

        assertEquals(ProposalState.LOGGED, card(viewModel).state)
        assertFalse(card(viewModel).unresolved)
        assertEquals(1, sheet.appendCalls)
        assertEquals(1, timesInSheet(plate))
    }

    @Test
    fun aCardWhoseWriteMayHaveLandedCannotBeEdited() {
        val id = saved(ProposalEntry("card", now, listOf(plate), ProposalState.FAILED, LogFailure.NO_NETWORK, baseline = 2, unresolved = true))
        val viewModel = viewModel(id)

        viewModel.editRow("card", 0, plate.copy(kcal = 1.0))
        viewModel.removeRow("card", 0)

        assertEquals(listOf(plate), card(viewModel).rows)
        assertEquals(ProposalState.FAILED, card(viewModel).state)
        assertEquals(2, card(viewModel).baseline)
    }

    @Test
    fun interruptedLogIsResolvedOnOpen() {
        sheet.appendLogRowsForTest(plate)
        val id = saved(ProposalEntry("card", now, listOf(plate), ProposalState.LOGGING, baseline = 2))

        val viewModel = viewModel(id)

        assertEquals(ProposalState.LOGGED, card(viewModel).state)
        assertEquals(0, sheet.appendCalls)
        assertEquals(1, timesInSheet(plate))
    }

    @Test
    fun interruptedLogThatNeverLandedIsWrittenOnce() {
        val id = saved(ProposalEntry("card", now, listOf(plate), ProposalState.LOGGING, baseline = 2))

        val viewModel = viewModel(id)

        assertEquals(ProposalState.LOGGED, card(viewModel).state)
        assertEquals(1, sheet.appendCalls)
        assertEquals(1, timesInSheet(plate))
    }

    @Test
    fun editingADraftChangesItsRow() {
        val id = saved(draft())
        val viewModel = viewModel(id)

        viewModel.editRow("card", 0, plate.copy(kcal = 950.5))

        assertEquals(listOf(plate.copy(kcal = 950.5)), card(viewModel).rows)
        assertEquals(listOf(plate.copy(kcal = 950.5)), storedCard(id).rows)
    }

    @Test
    fun editingAFailedCardReturnsItToDraftAndClearsBaseline() {
        val id = saved(ProposalEntry("card", now, listOf(plate), ProposalState.FAILED, LogFailure.WRITE_FAILED, baseline = 5))
        val viewModel = viewModel(id)

        viewModel.editRow("card", 0, plate.copy(description = "prato 650g"))

        val edited = card(viewModel)
        assertEquals(ProposalState.DRAFT, edited.state)
        assertNull(edited.baseline)
        assertNull(edited.failure)
        assertEquals("prato 650g", edited.rows.single().description)
    }

    @Test
    fun removingOneOfTwoRowsKeepsTheOther() {
        val second = plate.copy(description = "gelato", kcal = 360.0, proteinG = 7.0)
        val id = saved(draft(listOf(plate, second)))
        val viewModel = viewModel(id)

        viewModel.removeRow("card", 0)

        assertEquals(listOf(second), card(viewModel).rows)
        assertEquals(ProposalState.DRAFT, card(viewModel).state)
    }

    @Test
    fun removingTheLastRowSupersedesTheCard() {
        val id = saved(draft())
        val viewModel = viewModel(id)

        viewModel.removeRow("card", 0)

        assertEquals(ProposalState.SUPERSEDED, card(viewModel).state)
        assertEquals(listOf(plate), card(viewModel).rows)
    }

    @Test
    fun loggedCardCannotBeEditedOrLoggedAgain() {
        val id = saved(draft())
        val viewModel = viewModel(id)
        viewModel.logIt("card")

        viewModel.editRow("card", 0, plate.copy(kcal = 1.0))
        viewModel.removeRow("card", 0)
        viewModel.logIt("card")

        assertEquals(listOf(plate), card(viewModel).rows)
        assertEquals(ProposalState.LOGGED, card(viewModel).state)
        assertEquals(1, sheet.appendCalls)
    }

    @Test
    fun messagesAreHeldBackWhileACardIsBeingLogged() {
        val id = saved(draft())
        val viewModel = viewModel(id)
        sheet.onAppend = { viewModel.send("meanwhile", emptyList()) }

        viewModel.logIt("card")

        assertTrue(gemini.requests.isEmpty())
        assertEquals(1, viewModel.state.value.entries.size)
    }

    @Test
    fun keepConvertsTheTemporaryChat() {
        val viewModel = viewModel(ConversationStore.TEMPORARY_ID)
        gemini.enqueue(FakeGeminiApi.text("Looks like rice."))
        viewModel.send("600g", emptyList())
        val entries = viewModel.state.value.entries

        val id = viewModel.keep(" Nakayoshi ")

        assertNotEquals(ConversationStore.TEMPORARY_ID, id)
        val kept = conversations.load(id!!)!!
        assertEquals(ConversationKind.SAVED, kept.kind)
        assertEquals("Nakayoshi", kept.name)
        assertEquals(entries, kept.entries)
        assertNull(conversations.temporary())
    }

    @Test
    fun keepRejectsABlankNameAndSavedConversations() {
        val temporary = viewModel(ConversationStore.TEMPORARY_ID)
        assertNull(temporary.keep("  "))
        assertEquals(ConversationKind.TEMPORARY, conversations.temporary()!!.kind)

        val saved = viewModel(saved())
        assertNull(saved.keep("Again"))
    }

    @Test
    fun sendFailureShowsTheErrorAndRetryWorks() {
        val id = saved()
        val viewModel = viewModel(id)
        gemini.enqueue(GeminiError.QuotaExceeded)

        viewModel.send("600g", emptyList())

        assertEquals(SendError.QUOTA, viewModel.state.value.sendError)
        assertTrue((viewModel.state.value.entries.single() as UserEntry).unsent)
        assertTrue((conversations.load(id)!!.entries.single() as UserEntry).unsent)

        gemini.enqueue(FakeGeminiApi.text("Looks like rice."))
        viewModel.retrySend()

        assertNull(viewModel.state.value.sendError)
        assertEquals(2, viewModel.state.value.entries.size)
        assertFalse((viewModel.state.value.entries[0] as UserEntry).unsent)
    }

    @Test
    fun aSentMessageIsSavedBeforeTheReplyArrives() {
        val id = saved()
        val viewModel = viewModel(id)
        var storedWhileWaiting: List<Entry>? = null
        gemini.onGenerate = { storedWhileWaiting = conversations.load(id)!!.entries }
        gemini.enqueue(FakeGeminiApi.text("Looks like rice."))

        viewModel.send("600g", listOf(byteArrayOf(1)))

        val waiting = storedWhileWaiting!!.single() as UserEntry
        assertEquals("600g", waiting.text)
        assertEquals(1, waiting.images.size)
        assertFalse(waiting.unsent)
    }

    @Test
    fun aMessageLeftWithoutAReplyIsOfferedAgainOnOpen() {
        val id = saved(UserEntry("u1", now, "600g", images = listOf("a.jpg")))

        val viewModel = viewModel(id)

        assertTrue((viewModel.state.value.entries.single() as UserEntry).unsent)
        assertTrue((conversations.load(id)!!.entries.single() as UserEntry).unsent)
    }

    @Test
    fun anAnsweredConversationIsLeftAsItIsOnOpen() {
        val id = saved(UserEntry("u1", now, "600g"), ModelEntry("m1", now, "ok", """{"role":"model","parts":[{"text":"ok"}]}"""))
        assertFalse((viewModel(id).state.value.entries.first() as UserEntry).unsent)
    }

    @Test
    fun waitingPhotosAreListedAndCanBeRemovedOneAtATime() {
        val viewModel = viewModel(saved())
        viewModel.attach(listOf(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3)))

        viewModel.removeAttached(1)
        viewModel.removeAttached(7)

        assertEquals(listOf(1, 3), viewModel.state.value.attached.map { it.single().toInt() })
    }

    @Test
    fun attachedPhotosGoWithTheNextMessage() {
        val id = saved()
        val viewModel = viewModel(id)
        gemini.enqueue(FakeGeminiApi.text("ok"))

        viewModel.attach(listOf(byteArrayOf(1), byteArrayOf(2)))
        assertEquals(2, viewModel.state.value.attachedCount)
        viewModel.send("two photos", emptyList())

        assertEquals(2, (viewModel.state.value.entries.first() as UserEntry).images.size)
        assertEquals(0, viewModel.state.value.attachedCount)

        viewModel.attach(listOf(byteArrayOf(3)))
        viewModel.removeAttached(0)
        assertEquals(0, viewModel.state.value.attachedCount)
    }

    @Test
    fun aRefusedSendKeepsTheAttachedPhotos() {
        val id = saved()
        keyVault.key = null
        val viewModel = viewModel(id)

        viewModel.attach(listOf(byteArrayOf(1)))
        assertFalse(viewModel.send("x", emptyList()))

        assertEquals(1, viewModel.state.value.attachedCount)
    }

    @Test
    fun dismissingAFailedCardRetiresIt() {
        val id = saved(ProposalEntry("card", now, listOf(plate), ProposalState.FAILED, LogFailure.NOT_VERIFIED, baseline = 2, unresolved = true))
        val viewModel = viewModel(id)

        viewModel.dismiss("card")

        assertEquals(ProposalState.SUPERSEDED, card(viewModel).state)
        assertEquals(ProposalState.SUPERSEDED, storedCard(id).state)
        assertEquals(0, sheet.appendCalls)
    }

    @Test
    fun onlyAFailedCardCanBeDismissed() {
        val id = saved(draft())
        val viewModel = viewModel(id)
        viewModel.dismiss("card")
        assertEquals(ProposalState.DRAFT, card(viewModel).state)
    }

    @Test
    fun editsOutsideTheRulesAreIgnored() {
        val id = saved(draft())
        val viewModel = viewModel(id)

        viewModel.editRow("card", 0, plate.copy(date = today.plusDays(1)))
        viewModel.editRow("card", 0, plate.copy(date = LocalDate.of(1899, 12, 1)))
        viewModel.editRow("card", 0, plate.copy(description = "  "))
        viewModel.editRow("card", 0, plate.copy(kcal = -1.0))
        viewModel.editRow("card", 0, plate.copy(proteinG = 5000.0))

        assertEquals(listOf(plate), card(viewModel).rows)
        assertEquals(today, viewModel.state.value.today)
    }

    @Test
    fun aCardSettledElsewhereShowsUpOnTheScreen() {
        val id = saved(draft())
        val viewModel = viewModel(id)

        writer.submit(id, "card")

        assertEquals(ProposalState.LOGGED, card(viewModel).state)
    }

    @Test
    fun aCardLeftInFlightIsSettledWhenTheConversationOpens() {
        val id = saved(ProposalEntry("card", now, listOf(plate), ProposalState.LOGGING))

        val viewModel = viewModel(id)

        assertEquals(ProposalState.LOGGED, card(viewModel).state)
        assertEquals(1, timesInSheet(plate))
    }
}

/** Puts a row straight into the fake sheet, as if an earlier write had landed. */
private fun FakeSheetsApi.appendLogRowsForTest(row: LogRow) {
    kotlinx.coroutines.runBlocking { appendLogRows("ID", 0, listOf(row)) }
    appendCalls = 0
}
