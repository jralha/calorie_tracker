package app.calorielog.gemini

import java.util.Base64
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

class GeminiHttpApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: GeminiHttpApi

    private val okReply = """{"candidates":[{"content":{"role":"model","parts":[{"text":"ok"}]},"finishReason":"STOP"}]}"""
    private val proposeRows = FunctionDecl(
        "propose_rows",
        "Propose rows",
        """{"type":"object","properties":{"rows":{"type":"array"}},"required":["rows"]}""",
    )

    private fun json(code: Int, body: String) = MockResponse.Builder().code(code).body(body).build()

    private fun parse(text: String): JsonElement = Json.parseToJsonElement(text)

    private suspend fun bodyOf(request: GenerateRequest): JsonObject {
        server.enqueue(json(200, okReply))
        api.generate("K", request)
        return parse(server.takeRequest().body!!.utf8()).jsonObject
    }

    private fun keysAtAnyDepth(element: JsonElement): Set<String> = when (element) {
        is JsonObject -> element.keys + element.values.flatMap { keysAtAnyDepth(it) }
        is JsonArray -> element.flatMap { keysAtAnyDepth(it) }.toSet()
        else -> emptySet()
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = GeminiHttpApi(OkHttpClient(), server.url("/"))
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun postsToTheModelEndpointWithTheKeyHeader() = runTest {
        server.enqueue(json(200, okReply))

        api.generate("K", GenerateRequest("gemini-4-hydrogen", "", listOf(Turn.User(listOf(Part.Text("hi"))))))

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1beta/models/gemini-4-hydrogen:generateContent", request.url.encodedPath)
        assertEquals("K", request.headers["x-goog-api-key"])
        assertNull(request.url.queryParameter("key"))
    }

    @Test
    fun buildsSystemTextImageAndFunctions() = runTest {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val body = bodyOf(
            GenerateRequest(
                model = "m",
                system = "You estimate calories.",
                turns = listOf(Turn.User(listOf(Part.Text("what is this?"), Part.Inline("image/jpeg", bytes)))),
                functions = listOf(proposeRows),
            ),
        )

        assertEquals(
            "You estimate calories.",
            body["system_instruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
        )
        val content = body["contents"]!!.jsonArray[0].jsonObject
        assertEquals("user", content["role"]!!.jsonPrimitive.content)
        val parts = content["parts"]!!.jsonArray
        assertEquals("what is this?", parts[0].jsonObject["text"]!!.jsonPrimitive.content)
        val inline = parts[1].jsonObject["inline_data"]!!.jsonObject
        assertEquals("image/jpeg", inline["mime_type"]!!.jsonPrimitive.content)
        assertEquals(Base64.getEncoder().encodeToString(bytes), inline["data"]!!.jsonPrimitive.content)
        val declaration = body["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray[0].jsonObject
        assertEquals("propose_rows", declaration["name"]!!.jsonPrimitive.content)
        assertEquals("Propose rows", declaration["description"]!!.jsonPrimitive.content)
        assertEquals(parse(proposeRows.parametersJson), declaration["parameters"])
    }

    @Test
    fun neverSendsSamplingParameters() = runTest {
        val body = bodyOf(
            GenerateRequest("m", "sys", listOf(Turn.User(listOf(Part.Text("hi")))), listOf(proposeRows), googleSearch = true),
        )
        val keys = keysAtAnyDepth(body).map { it.lowercase() }
        for (banned in listOf("temperature", "topp", "top_p", "topk", "top_k", "generationconfig", "generation_config")) {
            assertFalse("found $banned", banned in keys)
        }
    }

    @Test
    fun googleSearchAddsTheSearchTool() = runTest {
        val body = bodyOf(GenerateRequest("m", "", listOf(Turn.User(listOf(Part.Text("hi")))), googleSearch = true))
        assertEquals(parse("""[{"google_search":{}}]"""), body["tools"])
    }

    @Test
    fun noToolsMeansNoToolsField() = runTest {
        val body = bodyOf(GenerateRequest("m", "", listOf(Turn.User(listOf(Part.Text("hi"))))))
        assertFalse("tools" in body)
        assertFalse("system_instruction" in body)
    }

    @Test
    fun modelTurnIsResentVerbatim() = runTest {
        val raw = """{"role":"model","parts":[{"functionCall":{"name":"propose_rows","args":{"rows":[]},"id":"c1"},"thoughtSignature":"sig"}]}"""
        val body = bodyOf(
            GenerateRequest("m", "", listOf(Turn.User(listOf(Part.Text("hi"))), Turn.Model(raw), Turn.User(listOf(Part.Text("more"))))),
        )
        assertEquals(parse(raw), body["contents"]!!.jsonArray[1])
    }

    @Test
    fun toolResultBecomesFunctionResponse() = runTest {
        val body = bodyOf(
            GenerateRequest(
                "m",
                "",
                listOf(
                    Turn.User(
                        listOf(
                            Part.ToolResult("c1", "web_lookup", """{"answer":"223 kcal"}"""),
                            Part.ToolResult(null, "propose_rows", """{"status":"shown_to_owner"}"""),
                        ),
                    ),
                ),
            ),
        )
        val parts = body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray
        assertEquals(
            parse("""{"functionResponse":{"name":"web_lookup","id":"c1","response":{"answer":"223 kcal"}}}"""),
            parts[0],
        )
        assertEquals(
            parse("""{"functionResponse":{"name":"propose_rows","response":{"status":"shown_to_owner"}}}"""),
            parts[1],
        )
    }

    @Test
    fun parsesTextCallsRawContentAndSources() = runTest {
        val content = """{"role":"model","parts":[{"text":"hidden","thought":true},{"text":"Looks like "},{"text":"rice."},""" +
            """{"functionCall":{"name":"propose_rows","args":{"rows":[]},"id":"c1"},"thoughtSignature":"sig"}]}"""
        val grounding = """{"groundingChunks":[{"web":{"uri":"https://example.com/label","title":"Maker site"}},""" +
            """{"web":{"uri":"https://example.com/label","title":"Maker site"}}],"webSearchQueries":["x"]}"""
        server.enqueue(
            json(200, """{"candidates":[{"content":$content,"finishReason":"STOP","groundingMetadata":$grounding}],"usageMetadata":{"promptTokenCount":3}}"""),
        )

        val reply = api.generate("K", GenerateRequest("m", "", listOf(Turn.User(listOf(Part.Text("hi"))))))

        assertEquals("Looks like rice.", reply.text)
        val call = reply.calls.single()
        assertEquals("c1", call.id)
        assertEquals("propose_rows", call.name)
        assertEquals(parse("""{"rows":[]}"""), parse(call.argsJson))
        assertEquals(parse(content), parse(reply.rawContentJson))
        assertEquals(listOf(WebSource("Maker site", "https://example.com/label")), reply.sources)
    }

    @Test
    fun blockedPromptIsBlocked() = runTest {
        server.enqueue(json(200, """{"promptFeedback":{"blockReason":"SAFETY"}}"""))
        assertEquals(GeminiError.Blocked, failure())
        server.enqueue(json(200, """{"candidates":[{"finishReason":"SAFETY"}]}"""))
        assertEquals(GeminiError.Blocked, failure())
    }

    @Test
    fun mapsErrors() = runTest {
        fun error(code: Int, message: String) = json(code, """{"error":{"code":$code,"message":"$message","status":"X"}}""")
        val cases = listOf(
            error(400, "API key not valid. Please pass a valid API key.") to GeminiError.BadKey,
            error(401, "unauthenticated") to GeminiError.BadKey,
            error(403, "permission denied") to GeminiError.NoAccess,
            error(404, "model not found") to GeminiError.ModelUnavailable,
            error(402, "prepayment credits are depleted") to GeminiError.OutOfCredits,
            error(429, "quota") to GeminiError.QuotaExceeded,
            error(500, "internal") to GeminiError.Server,
            error(503, "overloaded") to GeminiError.Server,
        )
        for ((response, expected) in cases) {
            server.enqueue(response)
            assertEquals(expected, failure())
        }
        server.enqueue(error(418, "teapot"))
        val other = failure() as GeminiError.Other
        assertEquals(418, other.code)
        assertEquals("teapot", other.detail)
        server.enqueue(error(400, "Invalid JSON payload"))
        assertEquals(400, (failure() as GeminiError.Other).code)
    }

    @Test
    fun aSlowReplyIsNotCutOffByAShortReadTimeout() = runTest {
        val impatient = OkHttpClient.Builder().readTimeout(200, java.util.concurrent.TimeUnit.MILLISECONDS).build()
        val slowApi = GeminiHttpApi(impatient, server.url("/"))
        server.enqueue(
            MockResponse.Builder().code(200).body(okReply).headersDelay(800, java.util.concurrent.TimeUnit.MILLISECONDS).build(),
        )

        val reply = slowApi.generate("K", GenerateRequest("m", "", listOf(Turn.User(listOf(Part.Text("hi"))))))

        assertEquals("ok", reply.text)
    }

    @Test
    fun aReplyWithNoPartsIsAnError() = runTest {
        server.enqueue(json(200, """{"candidates":[{"content":{"role":"model"},"finishReason":"MALFORMED_FUNCTION_CALL"}]}"""))
        val malformed = failure() as GeminiError.Other
        assertTrue(malformed.detail, malformed.detail.contains("MALFORMED_FUNCTION_CALL"))

        server.enqueue(json(200, """{"candidates":[{"content":{"role":"model","parts":[]},"finishReason":"STOP"}]}"""))
        assertTrue(failure() is GeminiError.Other)
    }

    @Test
    fun deadServerIsNoNetwork() = runTest {
        server.close()
        assertEquals(GeminiError.NoNetwork, failure())
    }

    @Test
    fun listsOnlyGeminiModelsThatGenerateContent() = runTest {
        server.enqueue(
            json(
                200,
                """{"models":[
                  {"name":"models/gemini-4-hydrogen","displayName":"Gemini 4 Hydrogen","supportedGenerationMethods":["generateContent","countTokens"]},
                  {"name":"models/gemini-embedding-001","displayName":"Embedding","supportedGenerationMethods":["embedContent"]},
                  {"name":"models/imagen-5","displayName":"Imagen","supportedGenerationMethods":["predict"]},
                  {"name":"models/gemma-4","displayName":"Gemma","supportedGenerationMethods":["generateContent"]},
                  {"name":"models/gemini-3.5-flash-lite","supportedGenerationMethods":["generateContent"]}]}""",
            ),
        )

        val models = api.listModels("K")

        assertEquals(
            listOf(ModelInfo("gemini-4-hydrogen", "Gemini 4 Hydrogen"), ModelInfo("gemini-3.5-flash-lite", "gemini-3.5-flash-lite")),
            models,
        )
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/v1beta/models", request.url.encodedPath)
        assertEquals("1000", request.url.queryParameter("pageSize"))
        assertEquals("K", request.headers["x-goog-api-key"])
    }

    @Test
    fun listModelsMapsABadKey() = runTest {
        server.enqueue(json(400, """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key."}}"""))
        try {
            api.listModels("K")
            fail("expected BadKey")
        } catch (e: GeminiError) {
            assertTrue(e === GeminiError.BadKey)
        }
    }

    private suspend fun failure(): GeminiError = try {
        api.generate("K", GenerateRequest("m", "", listOf(Turn.User(listOf(Part.Text("hi"))))))
        throw AssertionError("expected a GeminiError")
    } catch (e: GeminiError) {
        e
    }
}
