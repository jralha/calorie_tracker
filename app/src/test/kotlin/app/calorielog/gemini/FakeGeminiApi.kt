package app.calorielog.gemini

/** A scripted Gemini: each call to [generate] takes the next queued reply or error. */
class FakeGeminiApi : GeminiApi {
    val requests = mutableListOf<GenerateRequest>()
    val keys = mutableListOf<String>()
    var models: List<ModelInfo> = emptyList()
    var listError: GeminiError? = null
    var listCalls = 0

    private val queue = ArrayDeque<Any>()

    fun enqueue(reply: ModelReply) {
        queue += reply
    }

    fun enqueue(error: GeminiError) {
        queue += error
    }

    /** Runs when a request arrives, before the reply is given. */
    var onGenerate: (() -> Unit)? = null

    override suspend fun generate(apiKey: String, request: GenerateRequest): ModelReply {
        onGenerate?.invoke()
        requests += request
        keys += apiKey
        return when (val next = queue.removeFirstOrNull() ?: error("FakeGeminiApi: no reply queued for request ${requests.size}")) {
            is ModelReply -> next
            is GeminiError -> throw next
            else -> error("unexpected item")
        }
    }

    override suspend fun listModels(apiKey: String): List<ModelInfo> {
        listCalls++
        keys += apiKey
        listError?.let { throw it }
        return models
    }

    companion object {
        fun text(text: String, sources: List<WebSource> = emptyList()): ModelReply =
            ModelReply(text, emptyList(), """{"role":"model","parts":[{"text":"${text.replace("\"", "'")}"}]}""", sources)

        fun call(name: String, argsJson: String, id: String? = "c1", text: String = ""): ModelReply = ModelReply(
            text,
            listOf(ToolCall(id, name, argsJson)),
            """{"role":"model","parts":[{"functionCall":{"name":"$name","args":$argsJson,"id":"$id"}}]}""",
            emptyList(),
        )
    }
}
