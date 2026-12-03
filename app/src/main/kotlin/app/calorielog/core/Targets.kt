package app.calorielog.core

/** Daily targets, read from labelled cells on the Aggregate tab (label in K, value in L). */
data class Targets(val kcal: Double?, val proteinG: Double?) {
    companion object {
        const val KCAL_LABEL = "kcal target"
        const val PROTEIN_LABEL = "protein target (g)"

        fun parse(values: List<List<Cell>>): Targets {
            fun valueFor(label: String): Double? = values.firstNotNullOfOrNull { row ->
                val text = (row.getOrNull(0) as? Cell.Text)?.value?.trim()?.lowercase()
                if (text == label) (row.getOrNull(1) as? Cell.Num)?.value else null
            }
            return Targets(valueFor(KCAL_LABEL), valueFor(PROTEIN_LABEL))
        }
    }
}
