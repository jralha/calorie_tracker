package app.calorielog.gemini

import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Gemini over the `generateContent` REST API. Google documents this API as legacy but fully
 * supported; the wire format is confined to this file.
 */
class GeminiHttpApi(
    client: OkHttpClient,
    private val baseUrl: HttpUrl = "https://generativelanguage.googleapis.com/".toHttpUrl(),
) : GeminiApi {
    // A reply arrives in one piece once the model has finished, which can take well over OkHttp's
    // default 10 second read timeout. Without a longer one, a slow answer looks like a lost connection.
    internal val client: OkHttpClient = client.newBuilder()
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun generate(apiKey: String, request: GenerateRequest): ModelReply {
        val url = baseUrl.newBuilder()
            .addPathSegments("v1beta/models")
            .addPathSegment("${request.model}:generateContent")
            .build()
        val body = requestBody(request).toString().toRequestBody(JSON_MEDIA_TYPE)
        val response = execute(apiKey, Request.Builder().url(url).post(body))
        return parseReply(response)
    }

    override suspend fun listModels(apiKey: String): List<ModelInfo> {
        val result = mutableListOf<ModelInfo>()
        var pageToken: String? = null
        var pages = 0
        do {
            val url = baseUrl.newBuilder()
                .addPathSegments("v1beta/models")
                .addQueryParameter("pageSize", "1000")
                .apply { pageToken?.let { addQueryParameter("pageToken", it) } }
                .build()
            val page = execute(apiKey, Request.Builder().url(url).get())
            for (model in (page["models"] as? JsonArray).orEmpty()) {
                val obj = model as? JsonObject ?: continue
                val name = obj.string("name") ?: continue
                val methods = (obj["supportedGenerationMethods"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                if (!name.startsWith(GEMINI_PREFIX) || GENERATE_CONTENT !in methods) continue
                val id = name.removePrefix("models/")
                result += ModelInfo(id, obj.string("displayName") ?: id)
            }
            pageToken = page.string("nextPageToken")
            pages++
        } while (pageToken != null && pages < MAX_MODEL_PAGES)
        return result
    }

    private fun requestBody(request: GenerateRequest): JsonObject = buildJsonObject {
        if (request.system.isNotBlank()) {
            putJsonObject("system_instruction") {
                putJsonArray("parts") { add(buildJsonObject { put("text", request.system) }) }
            }
        }
        putJsonArray("contents") {
            for (turn in request.turns) {
                when (turn) {
                    is Turn.Model -> add(json.parseToJsonElement(turn.rawContentJson))
                    is Turn.User -> add(
                        buildJsonObject {
                            put("role", "user")
                            putJsonArray("parts") { turn.parts.forEach { add(part(it)) } }
                        },
                    )
                }
            }
        }
        val tools = buildJsonArray {
            if (request.functions.isNotEmpty()) {
                add(
                    buildJsonObject {
                        putJsonArray("functionDeclarations") {
                            for (function in request.functions) {
                                add(
                                    buildJsonObject {
                                        put("name", function.name)
                                        put("description", function.description)
                                        put("parameters", json.parseToJsonElement(function.parametersJson))
                                    },
                                )
                            }
                        }
                    },
                )
            }
            if (request.googleSearch) add(buildJsonObject { putJsonObject("google_search") {} })
        }
        if (tools.isNotEmpty()) put("tools", tools)
    }

    private fun part(part: Part): JsonObject = when (part) {
        is Part.Text -> buildJsonObject { put("text", part.text) }
        is Part.Inline -> buildJsonObject {
            putJsonObject("inline_data") {
                put("mime_type", part.mimeType)
                put("data", Base64.getEncoder().encodeToString(part.bytes))
            }
        }
        is Part.ToolResult -> buildJsonObject {
            putJsonObject("functionResponse") {
                put("name", part.name)
                part.callId?.let { put("id", it) }
                val result = runCatching { json.parseToJsonElement(part.resultJson) }.getOrNull()
                put("response", result as? JsonObject ?: buildJsonObject { put("result", result ?: JsonPrimitive(part.resultJson)) })
            }
        }
    }

    private fun parseReply(root: JsonObject): ModelReply {
        val candidate = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
        val content = candidate?.get("content") as? JsonObject
        if (content == null) {
            val blocked = (root["promptFeedback"] as? JsonObject)?.string("blockReason") != null ||
                candidate?.string("finishReason") in BLOCKING_FINISH_REASONS
            if (blocked) throw GeminiError.Blocked
            throw GeminiError.Other(200, candidate?.string("finishReason") ?: "The model returned no content")
        }

        val parts = (content["parts"] as? JsonArray).orEmpty()
        if (parts.isEmpty()) {
            // An empty turn must never be stored: the API rejects it when it is sent back.
            val reason = candidate.string("finishReason")?.let { " ($it)" }.orEmpty()
            throw GeminiError.Other(200, "The model returned an empty reply$reason")
        }

        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        for (element in parts) {
            val obj = element as? JsonObject ?: continue
            val isThought = (obj["thought"] as? JsonPrimitive)?.booleanOrNull == true
            obj.string("text")?.takeIf { !isThought }?.let { text.append(it) }
            (obj["functionCall"] as? JsonObject)?.let { call ->
                val name = call.string("name") ?: return@let
                calls += ToolCall(call.string("id"), name, (call["args"] ?: JsonObject(emptyMap())).toString())
            }
        }

        val chunks = ((candidate["groundingMetadata"] as? JsonObject)?.get("groundingChunks") as? JsonArray).orEmpty()
        val sources = chunks.mapNotNull { chunk ->
            val web = (chunk as? JsonObject)?.get("web") as? JsonObject ?: return@mapNotNull null
            val uri = web.string("uri") ?: return@mapNotNull null
            WebSource(web.string("title") ?: uri, uri)
        }.distinctBy { it.url }

        return ModelReply(text.toString(), calls, content.toString(), sources)
    }

    private suspend fun execute(apiKey: String, builder: Request.Builder): JsonObject = withContext(Dispatchers.IO) {
        val request = builder.header("x-goog-api-key", apiKey).build()
        val (code, body) = try {
            client.newCall(request).execute().use { it.code to it.body.string() }
        } catch (e: IOException) {
            throw GeminiError.NoNetwork
        }
        val parsed = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
        if (code in 200..299) return@withContext parsed

        val message = (parsed["error"] as? JsonObject)?.string("message") ?: "HTTP $code"
        throw when {
            code == 401 -> GeminiError.BadKey
            code == 400 && message.contains("API key", ignoreCase = true) -> GeminiError.BadKey
            code == 403 -> GeminiError.NoAccess
            code == 404 -> GeminiError.ModelUnavailable
            code == 402 -> GeminiError.OutOfCredits
            code == 429 -> GeminiError.QuotaExceeded
            code >= 500 -> GeminiError.Server
            else -> GeminiError.Other(code, message)
        }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()

    private companion object {
        const val READ_TIMEOUT_SECONDS = 90L
        const val WRITE_TIMEOUT_SECONDS = 60L
        const val CALL_TIMEOUT_SECONDS = 150L
        const val GEMINI_PREFIX = "models/gemini-"
        const val GENERATE_CONTENT = "generateContent"
        const val MAX_MODEL_PAGES = 5
        val BLOCKING_FINISH_REASONS = setOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "RECITATION", "SPII")
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
