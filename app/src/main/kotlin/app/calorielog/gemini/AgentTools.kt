package app.calorielog.gemini

/** The functions the agent can call. It has no other way to act. */
object AgentTools {
    const val PROPOSE_ROWS = "propose_rows"
    const val WEB_LOOKUP = "web_lookup"

    val proposeRows = FunctionDecl(
        name = PROPOSE_ROWS,
        description = "Show the owner a card with the rows you propose for their food log. " +
            "The owner approves, edits or discards it; calling this does not write anything. " +
            "Call it again with the full corrected set of rows to replace the card.",
        parametersJson = """
            {"type":"object","properties":{"rows":{"type":"array","description":"One row per item. A plate is one row.",
            "items":{"type":"object","properties":{
            "date":{"type":"string","description":"The day it was eaten, as YYYY-MM-DD. Never in the future."},
            "description":{"type":"string","description":"Short, in the owner's language, with the weight when given."},
            "kcal":{"type":"number","description":"Calories, a whole number."},
            "protein_g":{"type":"number","description":"Protein in grams, at most one decimal."}},
            "required":["date","description","kcal","protein_g"]}}},"required":["rows"]}
        """.trimIndent().replace("\n", ""),
    )

    val webLookup = FunctionDecl(
        name = WEB_LOOKUP,
        description = "Search the web for published nutrition numbers, for example a packaged product or a " +
            "chain restaurant's own table. Returns an answer with its sources, or an error.",
        parametersJson = """
            {"type":"object","properties":{"query":{"type":"string",
            "description":"What to look up, including the brand or restaurant and the portion."}},"required":["query"]}
        """.trimIndent().replace("\n", ""),
    )

    fun forRequest(lookupAvailable: Boolean): List<FunctionDecl> =
        if (lookupAvailable) listOf(proposeRows, webLookup) else listOf(proposeRows)
}
