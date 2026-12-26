package app.hisaab.core.ui.charts

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import kotlin.math.atan2
import kotlin.math.min

/*
 * Charts are drawn with Compose Canvas. Amounts stay Long minor units; they're converted to Float only to place
 * pixels. Taps select an item and the caller shows the exact amount (the "tooltip") in text above the chart, which
 * TalkBack can read. Each chart also carries a content description that lists its values.
 */

/** Y-axis gridlines: [steps] lines of [step] minor units each. Steps are 1, 2 or 5 × 10ⁿ whole currency units. */
data class AxisScale(val step: Long, val steps: Int) {
    val max: Long get() = step * steps

    companion object {
        fun of(maxMinor: Long, target: Int = 4, unit: Long = 100): AxisScale {
            if (maxMinor <= 0) return AxisScale(100 * unit, target)
            val units = (maxMinor + unit - 1) / unit
            val raw = maxOf(1L, (units + target - 1) / target)
            var mag = 1L
            while (mag * 10 <= raw) mag *= 10
            val step = listOf(1L, 2L, 5L, 10L).map { it * mag }.first { it >= raw }
            val steps = ((units + step - 1) / step).toInt().coerceAtLeast(1)
            return AxisScale(step * unit, steps)
        }
    }
}

data class DonutSlice(val value: Long, val color: Color)

/** Ring chart. A tap on a segment calls [onTap] with its index (null for taps outside the ring). */
@Composable
fun DonutChart(
    slices: List<DonutSlice>,
    description: String,
    modifier: Modifier = Modifier,
    selected: Int? = null,
    thickness: Dp = 22.dp,
    onTap: ((Int?) -> Unit)? = null,
    center: @Composable BoxScope.() -> Unit = {},
) {
    val total = slices.sumOf { it.value }.coerceAtLeast(1)
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(650)) }
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val tap = if (onTap == null) Modifier else Modifier.pointerInput(slices) {
        detectTapGestures { pos ->
            val d = pos - Offset(size.width / 2f, size.height / 2f)
            val r = d.getDistance()
            val outer = min(size.width, size.height) / 2f
            if (r > outer + 12f || r < outer - thickness.toPx() * 2.2f) {
                onTap(null)
                return@detectTapGestures
            }
            var angle = Math.toDegrees(atan2(d.y, d.x).toDouble()).toFloat() + 90f
            if (angle < 0) angle += 360f
            var acc = 0f
            onTap(slices.indexOfFirst { s -> acc += s.value.toFloat() / total * 360f; angle <= acc }.takeIf { it >= 0 })
        }
    }
    Box(modifier.aspectRatio(1f).semantics { contentDescription = description }.then(tap), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = thickness.toPx()
            val wide = stroke * 1.3f
            val diameter = size.minDimension - wide
            val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
            val arcSize = Size(diameter, diameter)
            drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            val gap = if (slices.size > 1) 1.8f else 0f
            var start = -90f
            slices.forEachIndexed { i, s ->
                val sweep = s.value.toFloat() / total * 360f * progress.value
                val faded = selected != null && i != selected
                drawArc(
                    color = if (faded) s.color.copy(alpha = 0.35f) else s.color,
                    startAngle = start + gap / 2f,
                    sweepAngle = (sweep - gap).coerceAtLeast(0.4f),
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(if (i == selected) wide else stroke, cap = StrokeCap.Butt),
                )
                start += sweep
            }
        }
        center()
    }
}

/**
 * Running total through the month: [current] so far as a solid line with a fill, [previous] month dashed behind it.
 * No axis labels, because the figures sit next to it in text.
 */
@Composable
fun PaceChart(current: List<Long>, previous: List<Long>, color: Color, description: String, modifier: Modifier = Modifier, height: Dp = 96.dp) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(700)) }
    val days = maxOf(31, current.size, previous.size)
    val max = maxOf(current.maxOrNull() ?: 0, previous.maxOrNull() ?: 0, 1L)
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        val inset = 6.dp.toPx()
        val bottom = size.height - 2.dp.toPx()
        fun points(values: List<Long>, scale: Float) = values.mapIndexed { i, v ->
            Offset(inset + (size.width - inset * 2) * i / (days - 1), bottom - (bottom - inset) * (v.coerceAtLeast(0).toFloat() / max) * scale)
        }
        fun path(points: List<Offset>) = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
        if (previous.size > 1) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 5.dp.toPx()))
            drawPath(path(points(previous, 1f)), color.copy(alpha = 0.6f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = dash))
        }
        val now = points(current, progress.value)
        if (now.isEmpty()) return@Canvas
        val fill = path(now).apply { lineTo(now.last().x, bottom); lineTo(now.first().x, bottom); close() }
        drawPath(fill, color.copy(alpha = 0.16f))
        drawPath(path(now), color, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(color, 5.dp.toPx(), now.last())
    }
}

data class BarSeries(val label: String, val color: Color)

/**
 * Vertical bars. [values] is one list per x position with one value per series.
 * [stacked] stacks the series; otherwise they're grouped side by side.
 */
@Composable
fun BarChart(
    labels: List<String>,
    values: List<List<Long>>,
    series: List<BarSeries>,
    description: String,
    modifier: Modifier = Modifier,
    stacked: Boolean = false,
    selected: Int? = null,
    onSelect: ((Int?) -> Unit)? = null,
    /** Drawn lighter, e.g. the current month that isn't over yet. */
    partialIndex: Int? = null,
    averageLine: Long? = null,
    labelEvery: Int = 1,
    height: Dp = 180.dp,
) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    val avgColor = MaterialTheme.colorScheme.onSurfaceVariant
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(500)) }
    val maxValue = maxOf(
        values.maxOfOrNull { v -> if (stacked) v.sumOf { it.coerceAtLeast(0) } else v.maxOfOrNull { it } ?: 0 } ?: 0,
        averageLine ?: 0,
    )
    val scale = AxisScale.of(maxValue)
    val left = rememberAxisLeft(measurer, scale, style)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics { contentDescription = description }
            .then(tapToIndex(labels.size, onSelect, selected, left)),
    ) {
        val plot = axes(measurer, scale, labels, labelEvery, style, grid, left)
        val slot = plot.width / labels.size.coerceAtLeast(1)
        // Bars stay slim when there are only a few months.
        val perBar = if (series.size > 1 && !stacked) series.size else 1
        val barArea = min(slot * if (perBar > 1) 0.78f else 0.58f, 34.dp.toPx() * perBar)
        values.forEachIndexed { i, v ->
            val faded = selected != null && i != selected
            val x0 = plot.left + slot * i + (slot - barArea) / 2f
            if (stacked) {
                var base = plot.bottom
                v.forEachIndexed { s, value ->
                    val h = value.coerceAtLeast(0).toFloat() / scale.max * plot.height * progress.value
                    if (h > 0f) {
                        drawRect(series[s].color.alpha(faded, i == partialIndex), Offset(x0, base - h), Size(barArea, h))
                        base -= h
                    }
                }
            } else {
                val w = barArea / v.size
                v.forEachIndexed { s, value ->
                    val h = value.coerceAtLeast(0).toFloat() / scale.max * plot.height * progress.value
                    if (h > 0f) {
                        val r = min(w * 0.35f, 6.dp.toPx())
                        drawRoundRect(
                            series[s].color.alpha(faded, i == partialIndex),
                            Offset(x0 + w * s + w * 0.06f, plot.bottom - h),
                            Size(w * 0.88f, h),
                            CornerRadius(r, r),
                        )
                    }
                }
            }
        }
        if (averageLine != null && averageLine > 0) {
            val y = plot.bottom - averageLine.toFloat() / scale.max * plot.height
            drawLine(avgColor, Offset(plot.left, y), Offset(plot.right, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        }
    }
}

/** A single-series line with a soft fill, and an optional dashed average line. */
@Composable
fun LineChart(
    labels: List<String>,
    values: List<Long>,
    color: Color,
    description: String,
    modifier: Modifier = Modifier,
    selected: Int? = null,
    onSelect: ((Int?) -> Unit)? = null,
    averageLine: Long? = null,
    labelEvery: Int = 1,
    height: Dp = 180.dp,
) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    val avgColor = MaterialTheme.colorScheme.onSurfaceVariant
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(600)) }
    val scale = AxisScale.of(maxOf(values.maxOrNull() ?: 0, averageLine ?: 0))
    val left = rememberAxisLeft(measurer, scale, style)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics { contentDescription = description }
            .then(tapToIndex(labels.size, onSelect, selected, left)),
    ) {
        val plot = axes(measurer, scale, labels, labelEvery, style, grid, left)
        if (values.isEmpty()) return@Canvas
        val slot = plot.width / values.size
        val points = values.mapIndexed { i, v ->
            Offset(plot.left + slot * i + slot / 2f, plot.bottom - v.coerceAtLeast(0).toFloat() / scale.max * plot.height * progress.value)
        }
        val line = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
        val fill = Path().apply {
            addPath(line)
            lineTo(points.last().x, plot.bottom)
            lineTo(points.first().x, plot.bottom)
            close()
        }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0.02f)), plot.top, plot.bottom))
        drawPath(line, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (averageLine != null && averageLine > 0) {
            val y = plot.bottom - averageLine.toFloat() / scale.max * plot.height
            drawLine(avgColor, Offset(plot.left, y), Offset(plot.right, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        }
        points.forEachIndexed { i, p ->
            val big = i == selected
            drawCircle(surface, if (big) 6.dp.toPx() else 4.dp.toPx(), p)
            drawCircle(color, if (big) 4.5.dp.toPx() else 2.5.dp.toPx(), p)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChartLegend(items: List<BarSeries>, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(s.color))
                Text(s.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A thin proportional bar, used in category and payment-method lists. */
@Composable
fun ShareBar(fraction: Float, color: Color, modifier: Modifier = Modifier, track: Color = MaterialTheme.colorScheme.surfaceContainerHighest) {
    Canvas(modifier.fillMaxWidth().height(8.dp)) {
        val r = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(track, cornerRadius = r)
        if (fraction > 0f) drawRoundRect(color, size = Size(size.width * fraction.coerceIn(0.02f, 1f), size.height), cornerRadius = r)
    }
}

// --- internals ---

private class Plot(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
}

private fun Color.alpha(faded: Boolean, partial: Boolean): Color = when {
    faded -> copy(alpha = 0.3f)
    partial -> copy(alpha = 0.55f)
    else -> this
}

private fun DrawScope.axes(
    measurer: TextMeasurer,
    scale: AxisScale,
    labels: List<String>,
    labelEvery: Int,
    style: TextStyle,
    grid: Color,
    left: Float,
): Plot {
    val yLayouts = yLabels(scale).map { measurer.measure(it, style) }
    val labelHeight = measurer.measure("Mg", style).size.height
    val plot = Plot(
        left = left,
        top = labelHeight / 2f,
        right = size.width,
        bottom = size.height - labelHeight - 6.dp.toPx(),
    )
    yLayouts.forEachIndexed { i, layout ->
        val y = plot.bottom - plot.height * i / scale.steps
        drawLine(grid, Offset(plot.left, y), Offset(plot.right, y), 1.dp.toPx())
        drawText(layout, topLeft = Offset(0f, y - layout.size.height / 2f))
    }
    if (labels.isNotEmpty()) {
        val slot = plot.width / labels.size
        labels.forEachIndexed { i, text ->
            if (i % labelEvery != 0) return@forEachIndexed
            val layout = measurer.measure(text, style)
            val x = (plot.left + slot * i + slot / 2f - layout.size.width / 2f).coerceIn(plot.left, size.width - layout.size.width)
            drawText(layout, topLeft = Offset(x, plot.bottom + 5.dp.toPx()))
        }
    }
    return plot
}

private fun yLabels(scale: AxisScale) = (0..scale.steps).map { MoneyFormat.compact(Money(scale.step * it)) }

/** Width of the y-axis label column in pixels; the plot starts here. */
@Composable
private fun rememberAxisLeft(measurer: TextMeasurer, scale: AxisScale, style: TextStyle): Float {
    val gap = with(LocalDensity.current) { 8.dp.toPx() }
    return remember(scale, style) { yLabels(scale).maxOf { measurer.measure(it, style).size.width } + gap }
}

/** Maps a tap to the x slot under it. A second tap on the selected slot clears the selection. */
private fun tapToIndex(count: Int, onSelect: ((Int?) -> Unit)?, selected: Int?, left: Float): Modifier =
    if (onSelect == null || count == 0) {
        Modifier
    } else {
        Modifier.pointerInput(count, selected, left) {
            detectTapGestures { pos ->
                if (pos.x < left) return@detectTapGestures
                val i = (((pos.x - left) / (size.width - left)) * count).toInt().coerceIn(0, count - 1)
                onSelect(if (i == selected) null else i)
            }
        }
    }
