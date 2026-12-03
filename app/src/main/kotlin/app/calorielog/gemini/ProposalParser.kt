package app.calorielog.gemini

import app.calorielog.core.LogRow
import app.calorielog.core.RowRules
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlin.math.roundToLong
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

sealed interface ParsedProposal {
    data class Ok(val rows: List<LogRow>) : ParsedProposal

    /** [reason] is sent back to the model, so it is a full English sentence. */
    data class Invalid(val reason: String) : ParsedProposal
}

/** Checks and normalises the arguments of a `propose_rows` call before a card is shown. */
object ProposalParser {
    const val MAX_ROWS = 10
    const val MAX_DESCRIPTION_LENGTH = 200
    const val MAX_KCAL = 20_000.0
    const val MAX_PROTEIN_G = 2_000.0

    fun parse(argsJson: String, today: LocalDate): ParsedProposal {
        val root = runCatching { Json.parseToJsonElement(argsJson) }.getOrNull() as? JsonObject
            ?: return ParsedProposal.Invalid("The arguments must be a JSON object with a rows array.")
        val rows = root["rows"] as? JsonArray
            ?: return ParsedProposal.Invalid("The rows field must be an array of row objects.")
        if (rows.isEmpty()) return ParsedProposal.Invalid("Propose at least one row.")
        if (rows.size > MAX_ROWS) return ParsedProposal.Invalid("Propose at most $MAX_ROWS rows at a time.")

        val parsed = mutableListOf<LogRow>()
        rows.forEachIndexed { index, element ->
            val label = "Row ${index + 1}"
            val row = element as? JsonObject
                ?: return ParsedProposal.Invalid("$label must be an object with date, description, kcal and protein_g.")

            val dateText = (row["date"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val date = try {
                dateText?.let { LocalDate.parse(it) }
            } catch (e: DateTimeParseException) {
                null
            } ?: return ParsedProposal.Invalid("$label: date must be a YYYY-MM-DD string.")
            if (date.isAfter(today)) return ParsedProposal.Invalid("$label: date $date is after today, $today.")
            if (date.isBefore(RowRules.MIN_DATE)) {
                return ParsedProposal.Invalid("$label: date $date is too far in the past to be a meal in this log.")
            }

            val description = (row["description"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            if (description.isEmpty()) return ParsedProposal.Invalid("$label: description must not be empty.")
            if (description.length > MAX_DESCRIPTION_LENGTH) {
                return ParsedProposal.Invalid("$label: description must be at most $MAX_DESCRIPTION_LENGTH characters.")
            }

            val kcal = number(row["kcal"]) ?: return ParsedProposal.Invalid("$label: kcal must be a number.")
            if (kcal < 0 || kcal > MAX_KCAL) {
                return ParsedProposal.Invalid("$label: kcal must be between 0 and ${MAX_KCAL.toInt()}.")
            }
            val protein = number(row["protein_g"]) ?: return ParsedProposal.Invalid("$label: protein_g must be a number.")
            if (protein < 0 || protein > MAX_PROTEIN_G) {
                return ParsedProposal.Invalid("$label: protein_g must be between 0 and ${MAX_PROTEIN_G.toInt()}.")
            }

            parsed += LogRow(date, description, kcal.roundToLong().toDouble(), (protein * 10).roundToLong() / 10.0)
        }
        return ParsedProposal.Ok(parsed)
    }

    private fun number(element: JsonElement?): Double? =
        (element as? JsonPrimitive)?.content?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }
}
