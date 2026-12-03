package app.calorielog.core

import java.time.LocalDate
import kotlinx.serialization.Serializable

@Serializable
data class LogRow(
    @Serializable(with = LocalDateIsoSerializer::class) val date: LocalDate,
    val description: String,
    val kcal: Double,
    val proteinG: Double,
)

data class Totals(val kcal: Double, val proteinG: Double)
