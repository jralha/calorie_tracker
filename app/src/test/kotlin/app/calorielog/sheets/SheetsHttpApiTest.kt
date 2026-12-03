package app.calorielog.sheets

import app.calorielog.core.LogRow
import app.calorielog.core.Targets
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class SheetsHttpApiTest {
    private class FakeTokens : TokenProvider {
        var current = "T1"
        val invalidated = mutableListOf<String>()
        override suspend fun token(): String = current
        override suspend fun invalidate(token: String) {
            invalidated += token
            current = "T2"
        }
    }

    private lateinit var server: MockWebServer
    private val tokens = FakeTokens()
    private lateinit var api: SheetsHttpApi

    private val metadata =
        """{"sheets":[{"properties":{"sheetId":0,"title":"Log"}},{"properties":{"sheetId":77,"title":"Aggregate"}}]}"""
    private val values = """
        {"spreadsheetId":"ID","valueRanges":[
          {"range":"Log!A1:D1005","majorDimension":"ROWS","values":[
            ["Date","Description","Kcal","Protein (g)"],[46358,"whey",120,20],["","note"]]},
          {"range":"Aggregate!K1:L200","majorDimension":"ROWS","values":[["kcal target",2000]]}]}
    """.trimIndent()

    private fun json(code: Int, body: String) = MockResponse.Builder().code(code).body(body).build()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = SheetsHttpApi(OkHttpClient(), tokens, server.url("/"))
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun readSendsBearerTokenAndBothRanges() = runTest {
        server.enqueue(json(200, metadata))
        server.enqueue(json(200, values))

        api.read("ID")

        val first = server.takeRequest()
        assertEquals("GET", first.method)
        assertEquals("/v4/spreadsheets/ID", first.url.encodedPath)
        assertEquals("sheets.properties(sheetId,title)", first.url.queryParameter("fields"))
        assertEquals("Bearer T1", first.headers["Authorization"])
        val second = server.takeRequest()
        assertEquals("/v4/spreadsheets/ID/values:batchGet", second.url.encodedPath)
        assertEquals(listOf("Log!A1:D", "Aggregate!K1:L200"), second.url.queryParameterValues("ranges"))
        assertEquals("UNFORMATTED_VALUE", second.url.queryParameter("valueRenderOption"))
        assertEquals("SERIAL_NUMBER", second.url.queryParameter("dateTimeRenderOption"))
        assertEquals("Bearer T1", second.headers["Authorization"])
    }

    @Test
    fun readParsesNumbersTextAndBlanks() = runTest {
        server.enqueue(json(200, metadata))
        server.enqueue(json(200, values))

        val snapshot = api.read("ID")

        assertEquals(0, snapshot.logSheetId)
        assertTrue(snapshot.log.headerOk)
        assertEquals(listOf(LogRow(LocalDate.of(2026, 12, 2), "whey", 120.0, 20.0)), snapshot.log.rows)
        assertEquals(3, snapshot.log.lastDataRowIndex)
        assertEquals(Targets(2000.0, null), snapshot.targets)
    }

    @Test
    fun readWithoutLogTabGivesNullSheetId() = runTest {
        server.enqueue(json(200, """{"sheets":[{"properties":{"sheetId":5,"title":"Sheet1"}}]}"""))

        val snapshot = api.read("ID")

        assertNull(snapshot.logSheetId)
        assertFalse(snapshot.log.headerOk)
        assertEquals(Targets(null, null), snapshot.targets)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun readWithoutAggregateTabStillReadsTheLog() = runTest {
        server.enqueue(json(200, """{"sheets":[{"properties":{"sheetId":0,"title":"Log"}}]}"""))
        server.enqueue(
            json(200, """{"valueRanges":[{"range":"Log!A1:D","values":[["Date","Description","Kcal","Protein (g)"]]}]}"""),
        )

        val snapshot = api.read("ID")

        server.takeRequest()
        assertEquals(listOf("Log!A1:D"), server.takeRequest().url.queryParameterValues("ranges"))
        assertTrue(snapshot.log.headerOk)
        assertEquals(Targets(null, null), snapshot.targets)
    }

    @Test
    fun appendPostsTypedCells() = runTest {
        server.enqueue(json(200, "{}"))

        api.appendLogRows("ID", 0, listOf(LogRow(LocalDate.of(2026, 12, 2), "=1/2 pizza", 300.0, 12.5)))

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v4/spreadsheets/ID:batchUpdate", request.url.encodedPath)
        val expected = """
            {"requests":[{"appendCells":{"sheetId":0,"fields":"userEnteredValue,userEnteredFormat.numberFormat","rows":[{"values":[
              {"userEnteredValue":{"numberValue":46358},"userEnteredFormat":{"numberFormat":{"type":"DATE","pattern":"yyyy-mm-dd"}}},
              {"userEnteredValue":{"stringValue":"=1/2 pizza"}},
              {"userEnteredValue":{"numberValue":300}},
              {"userEnteredValue":{"numberValue":12.5}}]}]}}]}
        """.trimIndent()
        assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(request.body!!.utf8()))
    }

    @Test
    fun retriesOnceWithAFreshTokenAfter401() = runTest {
        server.enqueue(json(401, """{"error":{"code":401,"message":"expired"}}"""))
        server.enqueue(json(200, "{}"))

        api.appendLogRows("ID", 0, listOf(LogRow(LocalDate.of(2026, 12, 2), "x", 1.0, 1.0)))

        assertEquals(listOf("T1"), tokens.invalidated)
        assertEquals("Bearer T1", server.takeRequest().headers["Authorization"])
        assertEquals("Bearer T2", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun second401IsAuthRequired() = runTest {
        server.enqueue(json(401, "{}"))
        server.enqueue(json(401, "{}"))

        try {
            api.read("ID")
            fail("expected AuthRequired")
        } catch (e: SheetError) {
            assertEquals(SheetError.AuthRequired, e)
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun maps404ToNotFoundAnd403ToForbidden() = runTest {
        server.enqueue(json(404, "{}"))
        try {
            api.read("ID")
            fail("expected NotFound")
        } catch (e: SheetError) {
            assertEquals(SheetError.NotFound, e)
        }
        server.enqueue(json(403, "{}"))
        try {
            api.read("ID")
            fail("expected Forbidden")
        } catch (e: SheetError) {
            assertEquals(SheetError.Forbidden, e)
        }
    }

    @Test
    fun otherStatusesCarryTheirCode() = runTest {
        server.enqueue(json(500, """{"error":{"code":500,"message":"backend error"}}"""))
        try {
            api.read("ID")
            fail("expected Http")
        } catch (e: SheetError.Http) {
            assertEquals(500, e.code)
            assertEquals("backend error", e.message)
        }
    }

    @Test
    fun theHttpClientNeverResendsARequestByItself() {
        // A silent resend of the append after a dropped connection could write the rows twice.
        assertTrue(OkHttpClient().retryOnConnectionFailure)
        assertFalse(api.client.retryOnConnectionFailure)
    }

    @Test
    fun connectionFailureIsNoNetwork() = runTest {
        server.close()
        try {
            api.read("ID")
            fail("expected NoNetwork")
        } catch (e: SheetError) {
            assertEquals(SheetError.NoNetwork, e)
        }
    }
}
