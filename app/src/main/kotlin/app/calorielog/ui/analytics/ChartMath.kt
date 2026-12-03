package app.calorielog.ui.analytics

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Where things sit on the charts, kept apart from the drawing. */
object ChartMath {
    private val ROUND_STEPS = listOf(1.0, 2.0, 2.5, 5.0, 10.0)
    private const val MAX_GAPS = 5

    /** Axis values from zero up in round steps; the last is above zero and at least [max]. */
    fun ticks(max: Double): List<Double> {
        val top = if (max > 0) max else 1.0
        val rough = top / MAX_GAPS
        val scale = 10.0.pow(floor(log10(rough)))
        val step = ROUND_STEPS.first { it * scale >= rough * (1 - 1e-9) } * scale
        val gaps = ceil(top / step - 1e-9).toInt().coerceAtLeast(2)
        return (0..gaps).map { it * step }
    }

    /** How far along the span [date] is, from 0 to 1. A span of one day puts it in the middle. */
    fun position(date: LocalDate, from: LocalDate, to: LocalDate): Float {
        val length = ChronoUnit.DAYS.between(from, to)
        return if (length <= 0) 0.5f else ChronoUnit.DAYS.between(from, date).toFloat() / length
    }

    /** The index of the date drawn closest to [fraction] of the way across. */
    fun nearest(fraction: Float, dates: List<LocalDate>, from: LocalDate, to: LocalDate): Int? =
        dates.indices.minByOrNull { abs(position(dates[it], from, to) - fraction) }

    /** Which of the seven weekday bars covers [fraction] of the way across. */
    fun bar(fraction: Float): Int = floor(fraction * 7).toInt().coerceIn(0, 6)
}
