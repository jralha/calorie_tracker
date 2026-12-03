package app.calorielog.sheets

import app.calorielog.core.Cell
import app.calorielog.core.LogRow
import app.calorielog.core.Targets
import app.calorielog.core.Totals
import app.calorielog.gemini.LookupRoute
import app.calorielog.settings.InMemorySettings
import app.calorielog.settings.MutableClock
import app.calorielog.settings.Settings
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRepositoryTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val dec2 = LocalDate.of(2026, 12, 2)
    private val dec3 = LocalDate.of(2026, 12, 3)
    private val whey = LogRow(dec2, "30g whey", 120.0, 20.0)
    private val pizza = LogRow(dec3, "pizza", 500.0, 22.0)

    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant()

    private val clock = MutableClock(at("2026-12-02T23:30:00"), zone)
    private val settings = InMemorySettings(Settings(spreadsheetId = "ID"))
    private val sheet = FakeSheetsApi.withRows(whey, pizza).apply {
        aggregate = listOf(listOf(Cell.Text("kcal target"), Cell.Num(2000.0)), listOf(Cell.Text("protein target (g)"), Cell.Num(150.0)))
    }
    private val repository = LogRepository(sheet, settings, clock)

    @Test
    fun totalsAreForTheLocalDay() = runTest {
        repository.refresh()
        assertEquals(dec2, repository.today())
        assertEquals(Totals(120.0, 20.0), repository.state.value.totals)

        clock.now = at("2026-12-03T00:30:00")
        repository.refresh()
        assertEquals(dec3, repository.today())
        assertEquals(Totals(500.0, 22.0), repository.state.value.totals)
    }

    @Test
    fun refreshExposesTheSnapshotAndTargets() = runTest {
        repository.refresh()
        val state = repository.state.value
        assertEquals(Targets(2000.0, 150.0), state.snapshot!!.targets)
        assertNull(state.failure)
        assertFalse(state.loading)
    }

    @Test
    fun failedRefreshKeepsTheLastSnapshot() = runTest {
        repository.refresh()
        val before = repository.state.value.snapshot
        sheet.failRead = SheetError.NoNetwork

        repository.refresh()

        assertEquals(LogFailure.NO_NETWORK, repository.state.value.failure)
        assertTrue(repository.state.value.snapshot === before)
        assertEquals(Totals(120.0, 20.0), repository.state.value.totals)
        assertFalse(repository.state.value.loading)
    }

    @Test
    fun noSheetConfiguredIsNotAnError() = runTest {
        repository.refresh()
        settings.update { it.copy(spreadsheetId = null) }

        repository.refresh()

        assertEquals(LogState(), repository.state.value)
        assertEquals(1, sheet.readCalls)
    }

    @Test
    fun acceptReplacesTheSnapshotAndTotals() = runTest {
        repository.refresh()
        val later = FakeSheetsApi.withRows(whey, whey.copy(description = "second", kcal = 80.0, proteinG = 5.0)).read("ID")

        repository.accept(later)

        assertTrue(repository.state.value.snapshot === later)
        assertEquals(Totals(200.0, 25.0), repository.state.value.totals)
    }

    @Test
    fun digestComesFromTheLatestSnapshot() = runTest {
        assertEquals("", repository.historyDigest())
        repository.refresh()
        assertEquals("2026-12-03 | pizza | 500 | 22\n2026-12-02 | 30g whey | 120 | 20", repository.historyDigest())
    }

    @Test
    fun aSheetWithoutTheExpectedLogTabIsFlagged() = runTest {
        sheet.logSheetId = null
        repository.refresh()
        assertEquals(LogFailure.NO_LOG_TAB, repository.state.value.failure)

        val wrongHeaders = FakeSheetsApi(listOf(listOf(Cell.Text("Day"), Cell.Text("Food"))))
        val other = LogRepository(wrongHeaders, settings, clock)
        other.refresh()
        assertEquals(LogFailure.UNEXPECTED_HEADERS, other.state.value.failure)
    }

    @Test
    fun anExpiredSignInClearsTheSignedInFlag() = runTest {
        settings.update { it.copy(googleAuthorized = true) }
        sheet.failRead = SheetError.AuthRequired

        repository.refresh()

        assertEquals(LogFailure.SIGN_IN_NEEDED, repository.state.value.failure)
        assertFalse(settings.settings.value.googleAuthorized)
    }

    @Test
    fun otherFailuresLeaveTheSignedInFlagAlone() = runTest {
        settings.update { it.copy(googleAuthorized = true) }
        sheet.failRead = SheetError.NoNetwork

        repository.refresh()

        assertTrue(settings.settings.value.googleAuthorized)
    }

    @Test
    fun theLookupRouteIsBackedByTheSettings() {
        assertEquals(LookupRoute.UNKNOWN, settings.route)
        settings.route = LookupRoute.FLASH_LITE_25
        assertEquals(LookupRoute.FLASH_LITE_25, settings.settings.value.lookupRoute)
        settings.update { it.copy(lookupRoute = LookupRoute.NONE) }
        assertEquals(LookupRoute.NONE, settings.route)
    }
}
