package app.calorielog.sheets

import app.calorielog.core.Cell
import app.calorielog.core.LogRow
import app.calorielog.core.LogTable
import app.calorielog.core.SheetDate
import app.calorielog.core.Targets
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Google Sheets REST client. It only ever reads, or appends rows to the Log tab. */
class SheetsHttpApi(
    client: OkHttpClient,
    private val tokens: TokenProvider,
    private val baseUrl: HttpUrl = "https://sheets.googleapis.com/".toHttpUrl(),
) : SheetsApi {
    // OkHttp resends a request by itself after some connection failures. For the append that
    // could write the rows twice, so it is switched off: every retry here is the app's own decision.
    internal val client: OkHttpClient = client.newBuilder()
        .retryOnConnectionFailure(false)
        .readTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun read(spreadsheetId: String): SheetSnapshot {
        val metadataUrl = spreadsheetUrl(spreadsheetId)
            .addQueryParameter("fields", "sheets.properties(sheetId,title)")
            .build()
        val metadata = parseObject(execute { Request.Builder().url(metadataUrl).get() })
        val sheetIdsByTitle = (metadata["sheets"] as? JsonArray).orEmpty().mapNotNull { sheet ->
            val properties = (sheet as? JsonObject)?.get("properties") as? JsonObject ?: return@mapNotNull null
            val title = (properties["title"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            title to ((properties["sheetId"] as? JsonPrimitive)?.intOrNull ?: 0)
        }.toMap()

        val logSheetId = sheetIdsByTitle[LOG_TAB]
        val ranges = buildList {
            if (logSheetId != null) add(LOG_RANGE)
            if (AGGREGATE_TAB in sheetIdsByTitle) add(AGGREGATE_RANGE)
        }
        if (ranges.isEmpty()) return SheetSnapshot(null, LogTable(emptyList()), Targets(null, null))

        val valuesUrl = spreadsheetUrl(spreadsheetId)
            .addPathSegment("values:batchGet")
            .apply { ranges.forEach { addQueryParameter("ranges", it) } }
            .addQueryParameter("valueRenderOption", "UNFORMATTED_VALUE")
            .addQueryParameter("dateTimeRenderOption", "SERIAL_NUMBER")
            .build()
        val valueRanges = (parseObject(execute { Request.Builder().url(valuesUrl).get() })["valueRanges"] as? JsonArray).orEmpty()
        val cellsByRange = ranges.mapIndexed { index, range -> range to cells(valueRanges.getOrNull(index)) }.toMap()

        return SheetSnapshot(
            logSheetId = logSheetId,
            log = LogTable(cellsByRange[LOG_RANGE].orEmpty()),
            targets = Targets.parse(cellsByRange[AGGREGATE_RANGE].orEmpty()),
        )
    }

    override suspend fun appendLogRows(spreadsheetId: String, logSheetId: Int, rows: List<LogRow>) {
        val body = buildJsonObject {
            putJsonArray("requests") {
                add(
                    buildJsonObject {
                        putJsonObject("appendCells") {
                            put("sheetId", logSheetId)
                            put("fields", "userEnteredValue,userEnteredFormat.numberFormat")
                            putJsonArray("rows") { rows.forEach { add(rowData(it)) } }
                        }
                    },
                )
            }
        }.toString()
        val url = baseUrl.newBuilder()
            .addPathSegments("v4/spreadsheets")
            .addPathSegment("$spreadsheetId:batchUpdate")
            .build()
        execute { Request.Builder().url(url).post(body.toRequestBody(JSON_MEDIA_TYPE)) }
    }

    private fun rowData(row: LogRow): JsonObject = buildJsonObject {
        put(
            "values",
            buildJsonArray {
                add(
                    buildJsonObject {
                        putJsonObject("userEnteredValue") { put("numberValue", SheetDate.toSerial(row.date)) }
                        putJsonObject("userEnteredFormat") {
                            putJsonObject("numberFormat") {
                                put("type", "DATE")
                                put("pattern", "yyyy-mm-dd")
                            }
                        }
                    },
                )
                add(buildJsonObject { putJsonObject("userEnteredValue") { put("stringValue", row.description) } })
                add(buildJsonObject { putJsonObject("userEnteredValue") { put("numberValue", number(row.kcal)) } })
                add(buildJsonObject { putJsonObject("userEnteredValue") { put("numberValue", number(row.proteinG)) } })
            },
        )
    }

    private fun number(value: Double): JsonPrimitive =
        if (value == floor(value) && kotlin.math.abs(value) < 1e15) JsonPrimitive(value.toLong()) else JsonPrimitive(value)

    private fun spreadsheetUrl(spreadsheetId: String): HttpUrl.Builder =
        baseUrl.newBuilder().addPathSegments("v4/spreadsheets").addPathSegment(spreadsheetId)

    private fun parseObject(body: String): JsonObject =
        runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())

    private fun cells(valueRange: JsonElement?): List<List<Cell>> {
        val rows = ((valueRange as? JsonObject)?.get("values") as? JsonArray).orEmpty()
        return rows.map { row -> (row as? JsonArray).orEmpty().map(::cell) }
    }

    private fun cell(element: JsonElement): Cell = when {
        element is JsonNull -> Cell.Empty
        element !is JsonPrimitive -> Cell.Empty
        element.isString -> if (element.content.isEmpty()) Cell.Empty else Cell.Text(element.content)
        else -> element.doubleOrNull?.let { Cell.Num(it) } ?: Cell.Text(element.content)
    }

    /** Runs the request with a bearer token, retrying once with a fresh token after a 401. */
    private suspend fun execute(build: () -> Request.Builder): String = withContext(Dispatchers.IO) {
        var token = tokens.token()
        for (attempt in 0..1) {
            val request = build().header("Authorization", "Bearer $token").build()
            val (code, body) = try {
                client.newCall(request).execute().use { it.code to it.body.string() }
            } catch (e: IOException) {
                throw SheetError.NoNetwork
            }
            when {
                code in 200..299 -> return@withContext body
                code == 401 && attempt == 0 -> {
                    tokens.invalidate(token)
                    token = tokens.token()
                }
                code == 401 -> throw SheetError.AuthRequired
                code == 403 -> throw SheetError.Forbidden
                code == 404 -> throw SheetError.NotFound
                else -> throw SheetError.Http(code, errorMessage(body) ?: "HTTP $code")
            }
        }
        throw SheetError.AuthRequired
    }

    private fun errorMessage(body: String): String? =
        ((parseObject(body)["error"] as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull

    private companion object {
        const val LOG_TAB = "Log"
        const val AGGREGATE_TAB = "Aggregate"
        const val LOG_RANGE = "Log!A1:D"
        const val AGGREGATE_RANGE = "Aggregate!K1:L200"
        const val CALL_TIMEOUT_SECONDS = 20L
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
