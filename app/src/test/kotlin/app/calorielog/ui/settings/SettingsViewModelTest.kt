package app.calorielog.ui.settings

import app.calorielog.core.Cell
import app.calorielog.core.LogRow
import app.calorielog.gemini.FakeGeminiApi
import app.calorielog.gemini.GeminiError
import app.calorielog.gemini.LookupRoute
import app.calorielog.gemini.ModelInfo
import app.calorielog.gemini.WebLookup
import app.calorielog.settings.AppLanguage
import app.calorielog.settings.InMemoryKeyVault
import app.calorielog.settings.InMemorySettings
import app.calorielog.settings.MutableClock
import app.calorielog.settings.Settings
import app.calorielog.sheets.FakeSheetsApi
import app.calorielog.sheets.LogRepository
import app.calorielog.sheets.SheetError
import app.calorielog.ui.MainDispatcherRule
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SettingsViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private val clock = MutableClock(Instant.parse("2026-12-02T15:00:00Z"))
    private val settings = InMemorySettings()
    private val keyVault = InMemoryKeyVault()
    private val gemini = FakeGeminiApi()
    private val sheet = FakeSheetsApi.withRows(LogRow(LocalDate.of(2026, 12, 2), "30g whey", 120.0, 20.0))
    private val logRepository = LogRepository(sheet, settings, clock)
    private val applied = mutableListOf<AppLanguage>()
    private val link = "https://docs.google.com/spreadsheets/d/1AbC_def-12345678901234567/edit"
    private val sheetId = "1AbC_def-12345678901234567"

    private fun viewModel() =
        SettingsViewModel(settings, keyVault, gemini, WebLookup(gemini, settings), sheet, logRepository) { applied += it }

    private fun model(id: String) = ModelInfo(id, id)

    private fun probeRefused() = gemini.enqueue(GeminiError.QuotaExceeded)

    private fun probeOk() = gemini.enqueue(FakeGeminiApi.text("OK"))

    @Test
    fun goodKeyIsStoredAndTheDefaultModelFollowsThePreference() {
        gemini.models = listOf(model("gemini-3.5-flash-lite"), model("gemini-3.8-flash"))
        probeRefused()
        probeOk()
        val viewModel = viewModel()

        viewModel.saveKey(" K ")

        assertEquals("K", keyVault.key)
        assertEquals("gemini-3.8-flash", settings.settings.value.model)
        val state = viewModel.state.value
        assertTrue(state.hasKey)
        assertEquals(KeyStatus.OK, state.keyStatus)
        assertEquals(gemini.models, state.models)
        assertEquals("gemini-3.8-flash", state.model)
    }

    @Test
    fun savingAKeyDetectsTheLookupRoute() {
        gemini.models = listOf(model("gemini-4-hydrogen"))
        probeRefused()
        probeOk()
        val viewModel = viewModel()

        viewModel.saveKey("K")

        assertEquals(LookupRoute.FLASH_LITE_25, viewModel.state.value.lookupRoute)
        assertEquals(LookupRoute.FLASH_LITE_25, settings.settings.value.lookupRoute)
        assertFalse(viewModel.state.value.checkingLookup)
        assertEquals(listOf("gemini-4-hydrogen", "gemini-2.5-flash-lite"), gemini.requests.map { it.model })
    }

    @Test
    fun unknownModelsFallBackToTheFirstListed() {
        gemini.models = listOf(model("gemini-9-x"), model("gemini-9-y"))
        probeOk()
        val viewModel = viewModel()

        viewModel.saveKey("K")

        assertEquals("gemini-9-x", settings.settings.value.model)
    }

    @Test
    fun currentModelIsKeptWhenStillListed() {
        settings.update { it.copy(model = "gemini-3.5-flash-lite") }
        gemini.models = listOf(model("gemini-4-hydrogen"), model("gemini-3.5-flash-lite"))
        probeOk()
        val viewModel = viewModel()

        viewModel.saveKey("K")

        assertEquals("gemini-3.5-flash-lite", settings.settings.value.model)
    }

    @Test
    fun badKeyIsNotStored() {
        keyVault.key = "OLD"
        gemini.models = listOf(model("gemini-4-hydrogen"))
        val viewModel = viewModel()
        gemini.listError = GeminiError.BadKey

        viewModel.saveKey("WRONG")

        assertEquals(KeyStatus.BAD_KEY, viewModel.state.value.keyStatus)
        assertEquals("OLD", keyVault.key)
        assertTrue(gemini.requests.isEmpty())
    }

    @Test
    fun aKeyThatCannotBeCheckedIsNotStored() {
        val viewModel = viewModel()
        gemini.listError = GeminiError.NoNetwork
        viewModel.saveKey("K")
        assertEquals(KeyStatus.NO_NETWORK, viewModel.state.value.keyStatus)
        assertNull(keyVault.key)

        gemini.listError = GeminiError.Server
        viewModel.saveKey("K")
        assertEquals(KeyStatus.OTHER, viewModel.state.value.keyStatus)
        assertNull(keyVault.key)
    }

    @Test
    fun aBlankKeyIsIgnored() {
        val viewModel = viewModel()
        viewModel.saveKey("   ")
        assertEquals(KeyStatus.NONE, viewModel.state.value.keyStatus)
        assertEquals(0, gemini.listCalls)
    }

    @Test
    fun anExistingKeyLoadsTheModelListOnOpen() {
        keyVault.key = "K"
        settings.update { it.copy(model = "gemini-4-hydrogen", lookupRoute = LookupRoute.MAIN_MODEL) }
        gemini.models = listOf(model("gemini-4-hydrogen"), model("gemini-3.8-flash"))

        val state = viewModel().state.value

        assertTrue(state.hasKey)
        assertEquals(gemini.models, state.models)
        assertEquals("gemini-4-hydrogen", state.model)
        assertEquals(LookupRoute.MAIN_MODEL, state.lookupRoute)
        assertTrue(gemini.requests.isEmpty())
    }

    @Test
    fun choosingAModelDetectsAgain() {
        keyVault.key = "K"
        settings.update { it.copy(model = "gemini-4-hydrogen", lookupRoute = LookupRoute.NONE) }
        gemini.models = listOf(model("gemini-4-hydrogen"), model("gemini-3.8-flash"))
        val viewModel = viewModel()
        probeOk()

        viewModel.chooseModel("gemini-3.8-flash")

        assertEquals("gemini-3.8-flash", settings.settings.value.model)
        assertEquals("gemini-3.8-flash", gemini.requests.single().model)
        assertEquals(LookupRoute.MAIN_MODEL, viewModel.state.value.lookupRoute)
    }

    @Test
    fun checkAgainDetectsAgain() {
        keyVault.key = "K"
        settings.update { it.copy(model = "gemini-4-hydrogen", lookupRoute = LookupRoute.NONE) }
        val viewModel = viewModel()
        probeRefused()
        probeOk()

        viewModel.checkLookupAgain()

        assertEquals(LookupRoute.FLASH_LITE_25, viewModel.state.value.lookupRoute)
    }

    @Test
    fun checkAgainWithoutAKeyDoesNothing() {
        val viewModel = viewModel()
        viewModel.checkLookupAgain()
        assertTrue(gemini.requests.isEmpty())
    }

    @Test
    fun badLinkIsRejected() {
        val viewModel = viewModel()

        viewModel.saveSheetLink("hello")

        assertEquals(SheetStatus.BAD_LINK, viewModel.state.value.sheetStatus)
        assertNull(settings.settings.value.spreadsheetId)
        assertEquals(0, sheet.readCalls)
    }

    @Test
    fun sheetWithoutLogTabIsRejected() {
        sheet.logSheetId = null
        val viewModel = viewModel()

        viewModel.saveSheetLink(link)

        assertEquals(SheetStatus.NO_LOG_TAB, viewModel.state.value.sheetStatus)
        assertNull(settings.settings.value.spreadsheetId)
    }

    @Test
    fun sheetWithWrongHeadersIsRejected() {
        val wrong = FakeSheetsApi(listOf(listOf(Cell.Text("Day"), Cell.Text("Food"), Cell.Text("Kcal"), Cell.Text("Protein (g)"))))
        val viewModel = SettingsViewModel(settings, keyVault, gemini, WebLookup(gemini, settings), wrong, logRepository) { }

        viewModel.saveSheetLink(link)

        assertEquals(SheetStatus.UNEXPECTED_HEADERS, viewModel.state.value.sheetStatus)
        assertNull(settings.settings.value.spreadsheetId)
    }

    @Test
    fun goodSheetIsSavedAndNeverWrittenTo() {
        val viewModel = viewModel()

        viewModel.saveSheetLink(link)

        assertEquals(SheetStatus.OK, viewModel.state.value.sheetStatus)
        assertEquals(sheetId, settings.settings.value.spreadsheetId)
        assertEquals(0, sheet.appendCalls)
        assertNotNull(logRepository.state.value.snapshot)
    }

    @Test
    fun sheetProblemsAreNamed() {
        val cases = mapOf(
            SheetError.AuthRequired to SheetStatus.SIGN_IN_NEEDED,
            SheetError.NotFound to SheetStatus.NOT_FOUND,
            SheetError.Forbidden to SheetStatus.NO_ACCESS,
            SheetError.NoNetwork to SheetStatus.NO_NETWORK,
            SheetError.Http(500, "boom") to SheetStatus.ERROR,
        )
        for ((error, status) in cases) {
            sheet.failRead = error
            val viewModel = viewModel()
            viewModel.saveSheetLink(link)
            assertEquals(status, viewModel.state.value.sheetStatus)
            assertNull(settings.settings.value.spreadsheetId)
        }
    }

    @Test
    fun aSheetCheckThatFindsTheSignInExpiredOffersSignInAgain() {
        settings.update { it.copy(googleAuthorized = true) }
        val viewModel = viewModel()
        sheet.failRead = SheetError.AuthRequired

        viewModel.saveSheetLink(link)

        assertEquals(SheetStatus.SIGN_IN_NEEDED, viewModel.state.value.sheetStatus)
        assertFalse(viewModel.state.value.googleAuthorized)
        assertFalse(settings.settings.value.googleAuthorized)
    }

    @Test
    fun aSavedSheetShowsAsSetOnOpen() {
        settings.update { it.copy(spreadsheetId = sheetId) }
        assertEquals(SheetStatus.OK, viewModel().state.value.sheetStatus)
        assertEquals(SheetStatus.NONE, SettingsViewModel(InMemorySettings(), keyVault, gemini, WebLookup(gemini, settings), sheet, logRepository) { }.state.value.sheetStatus)
    }

    @Test
    fun aFailedCheckKeepsTheSheetThatWasAlreadySet() {
        settings.update { it.copy(spreadsheetId = "previous-sheet-id-0123456789") }
        val viewModel = viewModel()
        sheet.failRead = SheetError.NotFound

        viewModel.saveSheetLink(link)

        assertEquals(SheetStatus.NOT_FOUND, viewModel.state.value.sheetStatus)
        assertEquals("previous-sheet-id-0123456789", settings.settings.value.spreadsheetId)
    }

    @Test
    fun googleSignInIsRecorded() {
        settings.update { it.copy(spreadsheetId = sheetId) }
        val viewModel = viewModel()

        viewModel.onGoogleAuthorized(true)
        assertTrue(settings.settings.value.googleAuthorized)
        assertTrue(viewModel.state.value.googleAuthorized)
        assertFalse(viewModel.state.value.signInFailed)
        assertNotNull(logRepository.state.value.snapshot)

        viewModel.onGoogleSignInFailed()
        assertTrue(viewModel.state.value.signInFailed)

        viewModel.onGoogleAuthorized(false)
        assertFalse(settings.settings.value.googleAuthorized)
    }

    @Test
    fun choosingALanguageSavesAndAppliesIt() {
        val viewModel = viewModel()

        viewModel.chooseLanguage(AppLanguage.PORTUGUESE_BR)

        assertEquals(AppLanguage.PORTUGUESE_BR, settings.settings.value.language)
        assertEquals(AppLanguage.PORTUGUESE_BR, viewModel.state.value.language)
        assertEquals(listOf(AppLanguage.PORTUGUESE_BR), applied)
    }
}
