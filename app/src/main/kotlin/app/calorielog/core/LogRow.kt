package app.calorielog.core

import java.time.LocalDate

data class LogRow(val date: LocalDate, val description: String, val kcal: Double, val proteinG: Double)

data class Totals(val kcal: Double, val proteinG: Double)
