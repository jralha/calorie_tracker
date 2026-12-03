package app.calorielog.ui.analytics

import app.calorielog.core.Cell
import app.calorielog.core.LogRow
import app.calorielog.core.Metric
import app.calorielog.core.TimeSpan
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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class AnalyticsViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private val today = LocalDate.of(2026, 12, 3)
    private val clock = MutableClock(Instant.parse("2026-12-03T15:00:00Z"), ZoneOffset.UTC)
    private val sheet = FakeSheetsApi.withRows(
        LogRow(today.minusDays(40), "a", 1000.0, 40.0),
        LogRow(today.minusDays(1), "b", 2000.0, 80.0),
    ).apply {
        aggregate = listOf(listOf(Cell.Text("kcal target"), Cell.Num(2400.0)), listOf(Cell.Text("protein target (g)"), Cell.Num(150.0)))
    }
    private val settings = InMemorySettings(Settings(spreadsheetId = "ID", googleAuthorized = true))
    private val logRepository = LogRepository(sheet, settings, clock)
    private val choices = AnalyticsChoices()

    private fun viewModel() = AnalyticsViewModel(logRepository, settings, InMemoryKeyVault(), choices)

    @Test
    fun readsTheSheetWhenShownAndStartsOnCaloriesOverThirtyDays() {
        val viewModel = viewModel()

        viewModel.onShown()

        val state = viewModel.state.value
        assertEquals(Metric.CALORIES, state.metric)
        assertEquals(TimeSpan.MONTH, state.span)
        assertEquals(listOf(2000.0), state.analytics!!.points.map { it.value })
        assertEquals(2400.0, state.target!!, 0.0)
        assertEquals(emptyList<SetupItem>(), state.missing)
    }

    @Test
    fun theChoicesChangeWhatIsShownAndOutliveTheScreen() {
        val first = viewModel()
        first.onShown()

        first.choose(Metric.PROTEIN)
        first.choose(TimeSpan.ALL)

        assertEquals(listOf(40.0, 80.0), first.state.value.analytics!!.points.map { it.value })
        assertEquals(150.0, first.state.value.target!!, 0.0)
        val again = viewModel().state.value
        assertEquals(Metric.PROTEIN, again.metric)
        assertEquals(TimeSpan.ALL, again.span)
    }

    @Test
    fun unfinishedSetupIsReportedWithoutReadingAndNeedsNoGeminiKey() {
        settings.update { Settings() }
        val viewModel = viewModel()

        viewModel.onShown()

        assertEquals(listOf(SetupItem.GOOGLE_SIGN_IN, SetupItem.SHEET), viewModel.state.value.missing)
        assertNull(viewModel.state.value.analytics)
        assertEquals(0, sheet.readCalls)
    }

    @Test
    fun aFailedReadKeepsTheEarlierNumbersAndRetryClearsIt() {
        val viewModel = viewModel()
        viewModel.onShown()
        sheet.failRead = SheetError.NoNetwork

        viewModel.onShown()

        assertEquals(LogFailure.NO_NETWORK, viewModel.state.value.failure)
        assertNotNull(viewModel.state.value.analytics)

        sheet.failRead = null
        viewModel.retry()
        assertNull(viewModel.state.value.failure)
    }

    @Test
    fun aSheetWithTheWrongHeadersShowsNoNumbers() {
        val wrong = LogRepository(FakeSheetsApi(listOf(listOf(Cell.Text("When")))), settings, clock)
        val viewModel = AnalyticsViewModel(wrong, settings, InMemoryKeyVault(), choices)

        viewModel.onShown()

        assertEquals(LogFailure.UNEXPECTED_HEADERS, viewModel.state.value.failure)
        assertNull(viewModel.state.value.analytics)
    }

    @Test
    fun nothingIsEverWritten() {
        val viewModel = viewModel()
        viewModel.onShown()
        viewModel.choose(Metric.PROTEIN)

        assertEquals(0, sheet.appendCalls)
    }
}
