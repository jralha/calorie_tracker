package app.calorielog.ui.analytics

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.calorielog.core.Analytics
import app.calorielog.core.DayPoint
import app.calorielog.core.WeekdayMean
import app.calorielog.ui.common.NumberText
import app.calorielog.ui.common.currentLocale
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DayNameStyle

/** How one line is drawn. Each differs in dash or weight as well as colour. */
data class LineLook(val color: Color, val width: Float, val dash: List<Float> = emptyList())

data class ChartLooks(val three: LineLook, val seven: LineLook, val fourteen: LineLook, val target: LineLook, val daily: Color)

@Composable
fun chartLooks(): ChartLooks {
    // Checked for colour-blind separation and contrast against the light and dark surfaces.
    val dark = isSystemInDarkTheme()
    val neutral = MaterialTheme.colorScheme.onSurfaceVariant
    return ChartLooks(
        three = LineLook(if (dark) Color(0xFF3987E5) else Color(0xFF1F5FBF), 1.5f, listOf(4f, 3f)),
        seven = LineLook(if (dark) Color(0xFF199E70) else Color(0xFF169A6C), 2.5f),
        fourteen = LineLook(if (dark) Color(0xFFC98500) else Color(0xFFB86E00), 2f, listOf(10f, 4f)),
        target = LineLook(neutral, 1f, listOf(8f, 3f, 2f, 3f)),
        daily = neutral.copy(alpha = 0.6f),
    )
}

fun DrawScope.drawLook(look: LineLook, path: Path) {
    val dash = look.dash.takeIf { it.isNotEmpty() }?.let { lengths -> PathEffect.dashPathEffect(FloatArray(lengths.size) { lengths[it].dp.toPx() }) }
    drawPath(path, look.color, style = Stroke(look.width.dp.toPx(), cap = StrokeCap.Butt, join = StrokeJoin.Round, pathEffect = dash))
}

/** The area inside the axis labels, and where a value sits in it. */
private class Plot(val area: Rect, private val top: Double) {
    fun y(value: Double): Float = area.bottom - (value / top).toFloat() * area.height
}

private fun DrawScope.axis(max: Double, measurer: TextMeasurer, style: TextStyle, grid: Color, label: (Double) -> String): Plot {
    val ticks = ChartMath.ticks(max)
    val labels = ticks.map { measurer.measure(label(it), style) }
    val left = labels.maxOf { it.size.width } + 8.dp.toPx()
    val textHeight = labels.first().size.height.toFloat()
    val plot = Plot(Rect(left, textHeight / 2, size.width, size.height - textHeight - 8.dp.toPx()), ticks.last())
    ticks.forEachIndexed { i, tick ->
        val y = plot.y(tick)
        drawLine(grid, Offset(plot.area.left, y), Offset(plot.area.right, y), 1.dp.toPx())
        drawText(labels[i], topLeft = Offset(left - 8.dp.toPx() - labels[i].size.width, y - textHeight / 2))
    }
    return plot
}

private fun DrawScope.targetLine(plot: Plot, target: Double?, look: LineLook) {
    if (target == null) return
    val y = plot.y(target)
    drawLook(look, Path().apply { moveTo(plot.area.left, y); lineTo(plot.area.right, y) })
}

/** Horizontal room left of the first and right of the last point, so neither is cut in half. */
private val EDGE = 6.dp

@Composable
fun TimeChart(
    analytics: Analytics,
    target: Double?,
    selected: Int?,
    onSelect: (Int) -> Unit,
    description: String,
    modifier: Modifier = Modifier,
) {
    val looks = chartLooks()
    val locale = currentLocale()
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val cursor = MaterialTheme.colorScheme.onSurface
    val select by rememberUpdatedState(onSelect)
    val points = analytics.points
    val dates = points.map { it.date }
    val max = maxOf(
        points.maxOfOrNull { p -> listOfNotNull(p.value, p.averages.three, p.averages.seven, p.averages.fourteen).max() } ?: 0.0,
        target ?: 0.0,
    )
    // The same measurement the drawing uses, so a tap lands on what is under the finger.
    val labelWidth = ChartMath.ticks(max).maxOf { measurer.measure(NumberText.whole(it, locale), style).size.width }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(220.dp)
            .semantics { contentDescription = description }
            .pointerInput(analytics, labelWidth) {
                detectTapGestures { tap ->
                    val start = labelWidth + 8.dp.toPx() + EDGE.toPx()
                    val width = size.width - start - EDGE.toPx()
                    ChartMath.nearest((tap.x - start) / width, dates, analytics.from, analytics.to)?.let(select)
                }
            },
    ) {
        val plot = axis(max, measurer, style, grid) { NumberText.whole(it, locale) }
        val start = plot.area.left + EDGE.toPx()
        val width = plot.area.right - EDGE.toPx() - start
        fun x(point: DayPoint) = start + ChartMath.position(point.date, analytics.from, analytics.to) * width

        targetLine(plot, target, looks.target)
        points.forEach { drawCircle(looks.daily, 2.5.dp.toPx(), Offset(x(it), plot.y(it.value))) }

        fun line(look: LineLook, value: (DayPoint) -> Double?) {
            val path = Path()
            var started = false
            points.forEach { point ->
                val v = value(point) ?: return@forEach
                if (started) path.lineTo(x(point), plot.y(v)) else path.moveTo(x(point), plot.y(v))
                started = true
            }
            drawLook(look, path)
        }
        line(looks.fourteen) { it.averages.fourteen }
        line(looks.seven) { it.averages.seven }
        line(looks.three) { it.averages.three }

        selected?.let { points.getOrNull(it) }?.let { point ->
            drawLine(cursor, Offset(x(point), plot.area.top), Offset(x(point), plot.area.bottom), 1.dp.toPx())
            drawCircle(cursor, 4.dp.toPx(), Offset(x(point), plot.y(point.value)))
        }

        val format = DateTimeFormatter.ofPattern("d MMM", locale)
        val first = measurer.measure(analytics.from.format(format), style)
        val last = measurer.measure(analytics.to.format(format), style)
        val labelTop = plot.area.bottom + 6.dp.toPx()
        drawText(first, topLeft = Offset(plot.area.left, labelTop))
        if (analytics.from != analytics.to) drawText(last, topLeft = Offset(size.width - last.size.width, labelTop))
    }
}

@Composable
fun WeekdayChart(
    weekdays: List<WeekdayMean>,
    target: Double?,
    selected: Int?,
    onSelect: (Int) -> Unit,
    description: String,
    modifier: Modifier = Modifier,
) {
    val looks = chartLooks()
    val locale = currentLocale()
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val bar = MaterialTheme.colorScheme.primary
    val select by rememberUpdatedState(onSelect)
    val max = maxOf(weekdays.maxOfOrNull { it.mean ?: 0.0 } ?: 0.0, target ?: 0.0)
    val labelWidth = ChartMath.ticks(max).maxOf { measurer.measure(NumberText.whole(it, locale), style).size.width }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(180.dp)
            .semantics { contentDescription = description }
            .pointerInput(labelWidth) {
                detectTapGestures { tap ->
                    val start = labelWidth + 8.dp.toPx()
                    select(ChartMath.bar((tap.x - start) / (size.width - start)))
                }
            },
    ) {
        val plot = axis(max, measurer, style, grid) { NumberText.whole(it, locale) }
        val slot = plot.area.width / weekdays.size
        val barWidth = slot * 0.6f
        weekdays.forEachIndexed { i, weekday ->
            val left = plot.area.left + i * slot + (slot - barWidth) / 2
            weekday.mean?.let { mean ->
                val top = plot.y(mean)
                val corner = CornerRadius(4.dp.toPx())
                val shape = RoundRect(Rect(Offset(left, top), Size(barWidth, plot.area.bottom - top)), topLeft = corner, topRight = corner)
                drawPath(Path().apply { addRoundRect(shape) }, if (selected == null || selected == i) bar else bar.copy(alpha = 0.45f))
            }
            val name = measurer.measure(weekday.day.getDisplayName(DayNameStyle.SHORT, locale), style)
            drawText(name, topLeft = Offset(left + (barWidth - name.size.width) / 2, plot.area.bottom + 6.dp.toPx()))
        }
        targetLine(plot, target, looks.target)
    }
}

/** A short sample of a line or dot for the legend. */
@Composable
fun LegendSample(look: LineLook?, dot: Color? = null) {
    Canvas(Modifier.size(width = 24.dp, height = 12.dp)) {
        if (look != null) drawLook(look, Path().apply { moveTo(0f, size.height / 2); lineTo(size.width, size.height / 2) })
        if (dot != null) drawCircle(dot, 3.dp.toPx(), Offset(size.width / 2, size.height / 2))
    }
}
