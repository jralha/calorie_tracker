package app.calorielog.gemini

/** Which model, if any, can search the web with the owner's key. */
enum class LookupRoute { MAIN_MODEL, FLASH_LITE_25, NONE, UNKNOWN }

interface LookupRouteStore {
    var route: LookupRoute
}

sealed interface LookupResult {
    data class Answer(val text: String, val sources: List<WebSource>) : LookupResult
    data object Unavailable : LookupResult
}

/**
 * Web lookup as a separate request with Google Search switched on. Both routes are the same call
 * and differ only in the model: the one chosen in Settings (works on a paid key), or Gemini 2.5
 * Flash-Lite (free tier, when the key has access to it).
 */
class WebLookup(private val gemini: GeminiApi, private val store: LookupRouteStore) {
    private enum class Probe { OK, REFUSED, TRANSIENT }

    /** Works out which route the key allows and saves it. Network trouble never discards a good route. */
    suspend fun detect(apiKey: String, mainModel: String): LookupRoute {
        val detected = when (probe(apiKey, mainModel)) {
            Probe.OK -> LookupRoute.MAIN_MODEL
            Probe.TRANSIENT -> LookupRoute.UNKNOWN
            Probe.REFUSED ->
                if (mainModel == FLASH_LITE_25_MODEL) {
                    LookupRoute.NONE
                } else {
                    when (probe(apiKey, FLASH_LITE_25_MODEL)) {
                        Probe.OK -> LookupRoute.FLASH_LITE_25
                        Probe.TRANSIENT -> LookupRoute.UNKNOWN
                        Probe.REFUSED -> LookupRoute.NONE
                    }
                }
        }
        if (detected != LookupRoute.UNKNOWN || !store.route.isUsable()) store.route = detected
        return detected
    }

    suspend fun lookup(apiKey: String, mainModel: String, query: String): LookupResult {
        var route = store.route
        if (route == LookupRoute.UNKNOWN) route = detect(apiKey, mainModel)
        if (!route.isUsable()) return LookupResult.Unavailable

        return try {
            ask(apiKey, route.model(mainModel), query)
        } catch (e: GeminiError) {
            if (e.isTransient()) return LookupResult.Unavailable
            // Refused: the key's allowance may have changed, so work the route out again. `detect`
            // saves what it finds. A route that still passes its probe is kept: one refused question
            // (a blocked answer, a momentary rate limit) must not switch lookup off for good.
            val again = detect(apiKey, mainModel)
            if (!again.isUsable() || again == route) return LookupResult.Unavailable
            try {
                ask(apiKey, again.model(mainModel), query)
            } catch (e: GeminiError) {
                LookupResult.Unavailable
            }
        }
    }

    private suspend fun ask(apiKey: String, model: String, query: String): LookupResult {
        val reply = gemini.generate(
            apiKey,
            GenerateRequest(model, LOOKUP_INSTRUCTIONS, listOf(Turn.User(listOf(Part.Text(query)))), googleSearch = true),
        )
        return if (reply.text.isBlank()) LookupResult.Unavailable else LookupResult.Answer(reply.text.trim(), reply.sources)
    }

    private suspend fun probe(apiKey: String, model: String): Probe = try {
        gemini.generate(
            apiKey,
            GenerateRequest(model, "", listOf(Turn.User(listOf(Part.Text(PROBE_PROMPT)))), googleSearch = true),
        )
        Probe.OK
    } catch (e: GeminiError) {
        if (e.isTransient()) Probe.TRANSIENT else Probe.REFUSED
    }

    private fun LookupRoute.isUsable(): Boolean = this == LookupRoute.MAIN_MODEL || this == LookupRoute.FLASH_LITE_25

    private fun LookupRoute.model(mainModel: String): String =
        if (this == LookupRoute.FLASH_LITE_25) FLASH_LITE_25_MODEL else mainModel

    private fun GeminiError.isTransient(): Boolean =
        this is GeminiError.NoNetwork || this is GeminiError.Server || this is GeminiError.OutOfCredits

    companion object {
        const val FLASH_LITE_25_MODEL = "gemini-2.5-flash-lite"
        private const val PROBE_PROMPT = "Search the web for today's date and reply with the single word OK."
        private const val LOOKUP_INSTRUCTIONS =
            "Search the web and answer with published nutrition facts. Be brief: give the calories (kcal) and " +
                "protein (g) together with the portion they apply to, and say which source each number comes from. " +
                "If you find nothing reliable, say so plainly."
    }
}
