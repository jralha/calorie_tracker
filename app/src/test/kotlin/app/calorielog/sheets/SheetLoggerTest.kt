package app.calorielog.sheets

import app.calorielog.core.Cell
import app.calorielog.core.LogRow
import app.calorielog.sheets.FakeSheetsApi.Companion.HEADER
import app.calorielog.sheets.FakeSheetsApi.Companion.cells
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetLoggerTest {
    private val day = LocalDate.of(2026, 12, 2)
    private val a = LogRow(LocalDate.of(2026, 12, 1), "esfiha de carne", 200.0, 7.5)
    private val whey = LogRow(day, "60g whey", 240.0, 40.0)
    private val plate = LogRow(day, "prato 600g", 900.0, 58.0)
    private val baselines = mutableListOf<Int>()

    private suspend fun first(sheet: FakeSheetsApi, rows: List<LogRow>): LogResult =
        SheetLogger(sheet).log("ID", rows, baseline = null) { baselines += it }

    private suspend fun retry(sheet: FakeSheetsApi, rows: List<LogRow>, baseline: Int): LogResult =
        SheetLogger(sheet).log("ID", rows, baseline) { baselines += it }

    private fun count(sheet: FakeSheetsApi, row: LogRow): Int = sheet.logValues().count { it == cells(row) }

    @Test
    fun refusesWhenLogTabIsMissing() = runTest {
        val sheet = FakeSheetsApi(emptyList(), logSheetId = null)
        assertEquals(LogResult.Failed(LogFailure.NO_LOG_TAB), first(sheet, listOf(plate)))
        assertEquals(0, sheet.appendCalls)
    }

    @Test
    fun refusesWhenHeadersDiffer() = runTest {
        val sheet = FakeSheetsApi(
            listOf(listOf(Cell.Text("Date"), Cell.Text("Food"), Cell.Text("Kcal"), Cell.Text("Protein (g)")), cells(a)),
        )
        assertEquals(LogResult.Failed(LogFailure.UNEXPECTED_HEADERS), first(sheet, listOf(plate)))
        assertEquals(0, sheet.appendCalls)
    }

    @Test
    fun appendsBelowDescriptionOnlyRowsAndVerifies() = runTest {
        val descriptionOnly = listOf(Cell.Empty, Cell.Text("300g cereja"))
        val sheet = FakeSheetsApi(
            listOf(HEADER, cells(a), cells(a), cells(a), descriptionOnly, descriptionOnly, emptyList(), emptyList()),
        )

        val result = first(sheet, listOf(plate, whey))

        assertTrue(result is LogResult.Logged)
        assertEquals(cells(plate), sheet.logValues()[6])
        assertEquals(cells(whey), sheet.logValues()[7])
        assertEquals(descriptionOnly, sheet.logValues()[5])
        assertTrue((result as LogResult.Logged).snapshot.log.endsWith(listOf(plate, whey)))
        assertEquals(1, sheet.appendCalls)
    }

    @Test
    fun reportsBaselineBeforeFirstWrite() = runTest {
        val sheet = FakeSheetsApi.withRows(a, a)
        var appendsSeenAtBaseline = -1

        SheetLogger(sheet).log("ID", listOf(plate), baseline = null) {
            baselines += it
            appendsSeenAtBaseline = sheet.appendCalls
        }

        assertEquals(listOf(3), baselines)
        assertEquals(0, appendsSeenAtBaseline)
    }

    @Test
    fun unknownOutcomeIsVerifiedNotRepeated() = runTest {
        val sheet = FakeSheetsApi.withRows(a)
        sheet.failAppendAfterWriting = SheetError.NoNetwork

        val result = first(sheet, listOf(plate))

        assertTrue(result is LogResult.Logged)
        assertEquals(1, sheet.appendCalls)
        assertEquals(1, count(sheet, plate))
    }

    @Test
    fun aWriteThatMayStillLandIsLeftOpen() = runTest {
        // A connection error says nothing about whether the request reached Google.
        val sheet = FakeSheetsApi.withRows(a)
        sheet.failAppendBeforeWriting = SheetError.NoNetwork

        assertEquals(LogResult.Failed(LogFailure.WRITE_FAILED, mayHaveLanded = true), first(sheet, listOf(plate)))
        assertEquals(0, count(sheet, plate))
    }

    @Test
    fun aRefusedWriteNamesTheReason() = runTest {
        val readOnly = FakeSheetsApi.withRows(a)
        readOnly.failAppendBeforeWriting = SheetError.Forbidden
        assertEquals(LogResult.Failed(LogFailure.NO_ACCESS), first(readOnly, listOf(plate)))

        val signedOut = FakeSheetsApi.withRows(a)
        signedOut.failAppendBeforeWriting = SheetError.AuthRequired
        assertEquals(LogResult.Failed(LogFailure.SIGN_IN_NEEDED), first(signedOut, listOf(plate)))
    }

    @Test
    fun retryFindsRowsAlreadyWritten() = runTest {
        val sheet = FakeSheetsApi.withRows(a, plate)

        val result = retry(sheet, listOf(plate), baseline = 2)

        assertTrue(result is LogResult.Logged)
        assertEquals(0, sheet.appendCalls)
        assertTrue(baselines.isEmpty())
    }

    @Test
    fun identicalRowFromAnEarlierCardIsNotMistaken() = runTest {
        val sheet = FakeSheetsApi.withRows(a, a, a, a, a, a, a, a, whey)

        val result = retry(sheet, listOf(whey), baseline = 10)

        assertTrue(result is LogResult.Logged)
        assertEquals(1, sheet.appendCalls)
        assertEquals(2, count(sheet, whey))
    }

    @Test
    fun silentlyDroppedWriteIsNotVerified() = runTest {
        val sheet = FakeSheetsApi.withRows(a)
        sheet.dropAppends = true

        assertEquals(LogResult.Failed(LogFailure.NOT_VERIFIED, mayHaveLanded = true, acknowledged = true), first(sheet, listOf(plate)))
    }

    @Test
    fun droppedWriteAfterAnIdenticalEarlierRowIsNotVerified() = runTest {
        val sheet = FakeSheetsApi.withRows(a, whey)
        sheet.dropAppends = true

        assertEquals(LogResult.Failed(LogFailure.NOT_VERIFIED, mayHaveLanded = true, acknowledged = true), first(sheet, listOf(whey)))
        assertEquals(1, count(sheet, whey))
    }

    @Test
    fun rowsLandAfterARowTheOwnerAddedByHand() = runTest {
        val sheet = FakeSheetsApi.withRows(a, a)

        val result = retry(sheet, listOf(plate), baseline = 2)

        assertTrue(result is LogResult.Logged)
        assertEquals(cells(plate), sheet.logValues()[3])
        assertEquals(1, sheet.appendCalls)
    }

    @Test
    fun failedVerifyingReadIsReportedAndARetryResolvesIt() = runTest {
        val sheet = FakeSheetsApi.withRows(a)
        sheet.scriptedReadFailures += listOf(null, SheetError.NoNetwork)

        assertEquals(LogResult.Failed(LogFailure.NO_NETWORK, mayHaveLanded = true, acknowledged = true), first(sheet, listOf(plate)))
        val result = retry(sheet, listOf(plate), baseline = baselines.single())

        assertTrue(result is LogResult.Logged)
        assertEquals(1, sheet.appendCalls)
        assertEquals(1, count(sheet, plate))
    }

    @Test
    fun mapsReadErrors() = runTest {
        val cases = mapOf(
            SheetError.NoNetwork to LogFailure.NO_NETWORK,
            SheetError.AuthRequired to LogFailure.SIGN_IN_NEEDED,
            SheetError.NotFound to LogFailure.SHEET_NOT_FOUND,
            SheetError.Forbidden to LogFailure.NO_ACCESS,
            SheetError.Http(500, "boom") to LogFailure.SHEET_ERROR,
        )
        for ((error, failure) in cases) {
            val sheet = FakeSheetsApi.withRows(a)
            sheet.failRead = error
            assertEquals(LogResult.Failed(failure), first(sheet, listOf(plate)))
            assertEquals(0, sheet.appendCalls)
        }
    }

    @Test
    fun onlyADefiniteRefusalMeansNothingWasWritten() = runTest {
        val definite = mapOf(
            SheetError.Forbidden to LogFailure.NO_ACCESS,
            SheetError.AuthRequired to LogFailure.SIGN_IN_NEEDED,
            SheetError.NotFound to LogFailure.SHEET_NOT_FOUND,
            SheetError.Http(400, "bad request") to LogFailure.WRITE_FAILED,
        )
        for ((error, failure) in definite) {
            val sheet = FakeSheetsApi.withRows(a)
            sheet.failAppendBeforeWriting = error
            assertEquals(LogResult.Failed(failure), first(sheet, listOf(plate)))
        }

        val unsure = listOf(SheetError.NoNetwork, SheetError.Http(503, "unavailable"))
        for (error in unsure) {
            val sheet = FakeSheetsApi.withRows(a)
            sheet.failAppendBeforeWriting = error
            assertEquals(LogResult.Failed(LogFailure.WRITE_FAILED, mayHaveLanded = true), first(sheet, listOf(plate)))
        }

        val unreachable = FakeSheetsApi.withRows(a)
        unreachable.failRead = SheetError.NoNetwork
        assertEquals(LogResult.Failed(LogFailure.NO_NETWORK), first(unreachable, listOf(plate)))
    }

    @Test
    fun anAcknowledgedWriteIsNeverSentAgain() = runTest {
        val missing = FakeSheetsApi.withRows(a)
        val result = SheetLogger(missing).log("ID", listOf(plate), baseline = 2, acknowledged = true) { baselines += it }
        assertEquals(LogResult.Failed(LogFailure.NOT_VERIFIED, mayHaveLanded = true, acknowledged = true), result)
        assertEquals(0, missing.appendCalls)

        val present = FakeSheetsApi.withRows(a, plate)
        val found = SheetLogger(present).log("ID", listOf(plate), baseline = 2, acknowledged = true) { baselines += it }
        assertTrue(found is LogResult.Logged)
        assertEquals(0, present.appendCalls)
    }

    @Test
    fun rowsThatLandLowerThanExpectedAreStillFound() = runTest {
        val sheet = FakeSheetsApi.withRows(a)
        sheet.appendGap = 2

        assertTrue(first(sheet, listOf(plate, whey)) is LogResult.Logged)
        assertEquals(cells(plate), sheet.logValues()[4])
    }

    @Test
    fun aRetryFindsRowsThatLandedLowerAndDoesNotWriteAgain() = runTest {
        val sheet = FakeSheetsApi.withRows(a)
        sheet.appendGap = 2
        sheet.scriptedReadFailures += listOf(null, SheetError.NoNetwork)

        assertEquals(LogResult.Failed(LogFailure.NO_NETWORK, mayHaveLanded = true, acknowledged = true), first(sheet, listOf(plate)))
        val result = retry(sheet, listOf(plate), baseline = baselines.single())

        assertTrue(result is LogResult.Logged)
        assertEquals(1, sheet.appendCalls)
        assertEquals(1, count(sheet, plate))
    }

    @Test
    fun aRetryThatCannotReadLeavesTheOutcomeOpen() = runTest {
        val sheet = FakeSheetsApi.withRows(a)
        sheet.failRead = SheetError.NoNetwork

        assertEquals(LogResult.Failed(LogFailure.NO_NETWORK, mayHaveLanded = true), retry(sheet, listOf(plate), baseline = 2))
    }

    @Test
    fun aRetryFindsItsRowsEvenIfTheHeadersWereChangedSince() = runTest {
        val sheet = FakeSheetsApi(
            listOf(listOf(Cell.Text("Date"), Cell.Text("Food"), Cell.Text("Kcal"), Cell.Text("Protein (g)")), cells(a), cells(plate)),
        )

        val result = retry(sheet, listOf(plate), baseline = 2)

        assertTrue(result is LogResult.Logged)
        assertEquals(0, sheet.appendCalls)
    }

    @Test
    fun nothingToLogIsAFailureNotAWrite() = runTest {
        val sheet = FakeSheetsApi.withRows(a)
        assertEquals(LogResult.Failed(LogFailure.WRITE_FAILED), first(sheet, emptyList()))
        assertEquals(0, sheet.appendCalls)
    }
}
