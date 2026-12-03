package app.calorielog.gemini

import kotlinx.serialization.Serializable

/** A function the model may call. [parametersJson] is a JSON Schema object. */
data class FunctionDecl(val name: String, val description: String, val parametersJson: String)

sealed interface Part {
    data class Text(val text: String) : Part
    class Inline(val mimeType: String, val bytes: ByteArray) : Part
    data class ToolResult(val callId: String?, val name: String, val resultJson: String) : Part
}

sealed interface Turn {
    data class User(val parts: List<Part>) : Turn

    /** A model turn exactly as the API returned it, so call ids and thought signatures survive. */
    data class Model(val rawContentJson: String) : Turn
}

data class GenerateRequest(
    val model: String,
    val system: String,
    val turns: List<Turn>,
    val functions: List<FunctionDecl> = emptyList(),
    val googleSearch: Boolean = false,
)

@Serializable
data class ToolCall(val id: String?, val name: String, val argsJson: String)

@Serializable
data class WebSource(val title: String, val url: String)

data class ModelReply(
    val text: String,
    val calls: List<ToolCall>,
    val rawContentJson: String,
    val sources: List<WebSource>,
)

data class ModelInfo(val id: String, val displayName: String)

sealed class GeminiError(message: String? = null) : Exception(message) {
    object NoNetwork : GeminiError("No network")
    object BadKey : GeminiError("The API key was not accepted")
    object NoAccess : GeminiError("The key has no access to this")
    object ModelUnavailable : GeminiError("The model is not available")
    object QuotaExceeded : GeminiError("Quota or rate limit reached")
    object OutOfCredits : GeminiError("The prepaid credit is used up")
    object Blocked : GeminiError("The request was blocked")
    object Server : GeminiError("The service failed")
    class Other(val code: Int, val detail: String) : GeminiError(detail)
}

interface GeminiApi {
    suspend fun generate(apiKey: String, request: GenerateRequest): ModelReply

    suspend fun listModels(apiKey: String): List<ModelInfo>
}
