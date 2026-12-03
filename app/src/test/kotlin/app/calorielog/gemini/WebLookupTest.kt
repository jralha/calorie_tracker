package app.calorielog.gemini

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebLookupTest {
    private class Store(override var route: LookupRoute = LookupRoute.UNKNOWN) : LookupRouteStore

    private val gemini = FakeGeminiApi()
    private val store = Store()
    private val lookup = WebLookup(gemini, store)
    private val main = "gemini-4-hydrogen"
    private val source = WebSource("Maker site", "https://example.com/label")

    private fun ok() = gemini.enqueue(FakeGeminiApi.text("OK"))

    @Test
    fun runningOutOfCreditIsNotARefusal() = runTest {
        store.route = LookupRoute.MAIN_MODEL
        gemini.enqueue(GeminiError.OutOfCredits)

        assertEquals(LookupRoute.UNKNOWN, lookup.detect("K", main))
        assertEquals(LookupRoute.MAIN_MODEL, store.route)
        assertEquals(1, gemini.requests.size)
    }

    @Test
    fun paidKeyUsesTheMainModel() = runTest {
        ok()

        assertEquals(LookupRoute.MAIN_MODEL, lookup.detect("K", main))

        val request = gemini.requests.single()
        assertEquals(main, request.model)
        assertTrue(request.googleSearch)
        assertTrue(request.functions.isEmpty())
        assertEquals(LookupRoute.MAIN_MODEL, store.route)
        assertEquals(listOf("K"), gemini.keys)
    }

    @Test
    fun freeKeyFallsBackToFlashLite() = runTest {
        gemini.enqueue(GeminiError.QuotaExceeded)
        ok()

        assertEquals(LookupRoute.FLASH_LITE_25, lookup.detect("K", main))

        assertEquals(listOf(main, "gemini-2.5-flash-lite"), gemini.requests.map { it.model })
        assertTrue(gemini.requests.all { it.googleSearch })
        assertEquals(LookupRoute.FLASH_LITE_25, store.route)
    }

    @Test
    fun refusedOnBothIsNone() = runTest {
        gemini.enqueue(GeminiError.NoAccess)
        gemini.enqueue(GeminiError.ModelUnavailable)

        assertEquals(LookupRoute.NONE, lookup.detect("K", main))
        assertEquals(LookupRoute.NONE, store.route)
    }

    @Test
    fun networkTroubleIsUnknownAndKeepsAGoodRoute() = runTest {
        store.route = LookupRoute.FLASH_LITE_25
        gemini.enqueue(GeminiError.NoNetwork)

        assertEquals(LookupRoute.UNKNOWN, lookup.detect("K", main))
        assertEquals(LookupRoute.FLASH_LITE_25, store.route)
        assertEquals(1, gemini.requests.size)
    }

    @Test
    fun networkTroubleOnTheSecondProbeIsUnknown() = runTest {
        store.route = LookupRoute.NONE
        gemini.enqueue(GeminiError.QuotaExceeded)
        gemini.enqueue(GeminiError.Server)

        assertEquals(LookupRoute.UNKNOWN, lookup.detect("K", main))
        assertEquals(LookupRoute.UNKNOWN, store.route)
    }

    @Test
    fun aMainModelThatIsFlashLiteIsProbedOnce() = runTest {
        gemini.enqueue(GeminiError.NoAccess)

        assertEquals(LookupRoute.NONE, lookup.detect("K", WebLookup.FLASH_LITE_25_MODEL))
        assertEquals(1, gemini.requests.size)
    }

    @Test
    fun lookupReturnsAnswerAndSources() = runTest {
        store.route = LookupRoute.FLASH_LITE_25
        gemini.enqueue(FakeGeminiApi.text("39 g bar: 223 kcal, 3.4 g protein", listOf(source)))

        val result = lookup.lookup("K", main, "kinder bueno white nutrition")

        assertEquals(LookupResult.Answer("39 g bar: 223 kcal, 3.4 g protein", listOf(source)), result)
        val request = gemini.requests.single()
        assertEquals("gemini-2.5-flash-lite", request.model)
        assertTrue(request.googleSearch)
        assertTrue(request.functions.isEmpty())
        assertEquals(Turn.User(listOf(Part.Text("kinder bueno white nutrition"))), request.turns.single())
    }

    @Test
    fun lookupOnTheMainRouteUsesTheMainModel() = runTest {
        store.route = LookupRoute.MAIN_MODEL
        gemini.enqueue(FakeGeminiApi.text("answer"))

        lookup.lookup("K", main, "q")

        assertEquals(main, gemini.requests.single().model)
    }

    @Test
    fun lookupOnNoneIsUnavailableWithoutACall() = runTest {
        store.route = LookupRoute.NONE
        assertEquals(LookupResult.Unavailable, lookup.lookup("K", main, "q"))
        assertTrue(gemini.requests.isEmpty())
    }

    @Test
    fun lookupDetectsFirstWhenUnknown() = runTest {
        gemini.enqueue(GeminiError.QuotaExceeded)
        ok()
        gemini.enqueue(FakeGeminiApi.text("answer", listOf(source)))

        val result = lookup.lookup("K", main, "q")

        assertEquals(LookupResult.Answer("answer", listOf(source)), result)
        assertEquals(LookupRoute.FLASH_LITE_25, store.route)
        assertEquals(3, gemini.requests.size)
    }

    @Test
    fun refusedLookupRedetectsAndRetriesOnce() = runTest {
        store.route = LookupRoute.MAIN_MODEL
        gemini.enqueue(GeminiError.NoAccess) // the lookup itself
        gemini.enqueue(GeminiError.NoAccess) // probe on the main model
        ok() // probe on Flash-Lite
        gemini.enqueue(FakeGeminiApi.text("answer")) // the retried lookup

        val result = lookup.lookup("K", main, "q")

        assertEquals(LookupResult.Answer("answer", emptyList()), result)
        assertEquals(LookupRoute.FLASH_LITE_25, store.route)
        assertEquals(listOf(main, main, "gemini-2.5-flash-lite", "gemini-2.5-flash-lite"), gemini.requests.map { it.model })
    }

    @Test
    fun refusedEverywhereStoresNone() = runTest {
        store.route = LookupRoute.FLASH_LITE_25
        gemini.enqueue(GeminiError.NoAccess)
        gemini.enqueue(GeminiError.NoAccess)
        gemini.enqueue(GeminiError.ModelUnavailable)

        assertEquals(LookupResult.Unavailable, lookup.lookup("K", main, "q"))
        assertEquals(LookupRoute.NONE, store.route)
    }

    @Test
    fun aRouteThatStillPassesTheProbeIsKept() = runTest {
        store.route = LookupRoute.MAIN_MODEL
        gemini.enqueue(GeminiError.Blocked)
        ok()

        assertEquals(LookupResult.Unavailable, lookup.lookup("K", main, "q"))
        assertEquals(LookupRoute.MAIN_MODEL, store.route)
        assertEquals(2, gemini.requests.size)
    }

    @Test
    fun aRetryOnTheNewRouteThatFailsKeepsThatRoute() = runTest {
        store.route = LookupRoute.MAIN_MODEL
        gemini.enqueue(GeminiError.NoAccess) // the lookup itself
        gemini.enqueue(GeminiError.NoAccess) // probe on the main model
        ok() // probe on Flash-Lite
        gemini.enqueue(GeminiError.Blocked) // the retried lookup is refused for this one question

        assertEquals(LookupResult.Unavailable, lookup.lookup("K", main, "q"))
        assertEquals(LookupRoute.FLASH_LITE_25, store.route)
    }

    @Test
    fun networkTroubleDuringALookupKeepsTheRoute() = runTest {
        store.route = LookupRoute.MAIN_MODEL
        gemini.enqueue(GeminiError.NoNetwork)

        assertEquals(LookupResult.Unavailable, lookup.lookup("K", main, "q"))
        assertEquals(LookupRoute.MAIN_MODEL, store.route)
        assertEquals(1, gemini.requests.size)
    }

    @Test
    fun aRateLimitDuringALookupChangesNothingAndTheNextOneWorks() = runTest {
        store.route = LookupRoute.MAIN_MODEL
        gemini.enqueue(GeminiError.QuotaExceeded)

        assertEquals(LookupResult.Unavailable, lookup.lookup("K", main, "q"))
        assertEquals(LookupRoute.MAIN_MODEL, store.route)
        assertEquals(1, gemini.requests.size)

        gemini.enqueue(FakeGeminiApi.text("answer"))
        assertEquals(LookupResult.Answer("answer", emptyList()), lookup.lookup("K", main, "q"))
    }

    @Test
    fun checkingDuringABurstOfRateLimitsKeepsAGoodRoute() = runTest {
        store.route = LookupRoute.MAIN_MODEL
        gemini.enqueue(GeminiError.QuotaExceeded)
        gemini.enqueue(GeminiError.QuotaExceeded)

        assertEquals(LookupRoute.UNKNOWN, lookup.detect("K", main))
        assertEquals(LookupRoute.MAIN_MODEL, store.route)
    }

    @Test
    fun aRateLimitWhileFindingTheRouteDuringALookupIsNotSavedAsNone() = runTest {
        gemini.enqueue(GeminiError.QuotaExceeded)
        gemini.enqueue(GeminiError.QuotaExceeded)

        assertEquals(LookupResult.Unavailable, lookup.lookup("K", main, "q"))
        assertEquals(LookupRoute.UNKNOWN, store.route)
    }

    @Test
    fun checkingAKeyThatIsLimitedOnBothAndHasNoRouteSaysNone() = runTest {
        gemini.enqueue(GeminiError.QuotaExceeded)
        gemini.enqueue(GeminiError.QuotaExceeded)

        assertEquals(LookupRoute.NONE, lookup.detect("K", main))
        assertEquals(LookupRoute.NONE, store.route)
    }

    @Test
    fun anEmptyAnswerIsUnavailable() = runTest {
        store.route = LookupRoute.MAIN_MODEL
        gemini.enqueue(FakeGeminiApi.text("  "))
        assertEquals(LookupResult.Unavailable, lookup.lookup("K", main, "q"))
    }
}
