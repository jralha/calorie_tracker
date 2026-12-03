package app.calorielog.core

import kotlin.math.floor

/** A compact list of the foods already in the log, newest first, for the agent to reuse. */
object HistoryDigest {
    fun build(rows: List<LogRow>, maxEntries: Int = 400): String {
        val latestByFood = linkedMapOf<String, IndexedValue<LogRow>>()
        rows.forEachIndexed { index, row ->
            latestByFood[normalize(row.description).lowercase()] = IndexedValue(index, row)
        }
        return latestByFood.values
            .sortedWith(compareByDescending<IndexedValue<LogRow>> { it.value.date }.thenByDescending { it.index })
            .take(maxEntries)
            .joinToString("\n") { (_, row) ->
                "${row.date} | ${normalize(row.description)} | ${number(row.kcal)} | ${number(row.proteinG)}"
            }
    }

    private val whitespace = Regex("""\s+""")

    private fun normalize(description: String): String = description.trim().replace(whitespace, " ")

    internal fun number(value: Double): String =
        if (value == floor(value) && kotlin.math.abs(value) < 1e15) value.toLong().toString() else value.toString()
}
