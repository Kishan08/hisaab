package app.hisaab.core.ui.charts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import java.time.DayOfWeek
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Shade per day: 0 for no spending, then 1–4 by quarter of the month's spending days. Ranking keeps one very large
 * day (rent, a flight) from washing out all the others.
 */
fun heatLevels(amounts: List<Money>): List<Int> {
    val sorted = amounts.filter { it.isPositive }.map { it.minor }.sorted()
    return amounts.map { a ->
        if (!a.isPositive) 0 else (sorted.count { it <= a.minor } * 4 + sorted.size - 1) / sorted.size
    }
}

private val shades = floatArrayOf(0f, 0.16f, 0.35f, 0.6f, 1f)
private val spokenDay = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)

/**
 * The month as a calendar, darker on days with more spending. [amounts] has one entry per day; days after [lastDay]
 * haven't happened yet and can't be picked. [selected] is a day index, 0 for the 1st.
 */
@Composable
fun SpendCalendar(month: YearMonth, amounts: List<Money>, lastDay: Int, selected: Int?, onSelect: (Int?) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val levels = remember(amounts) { heatLevels(amounts) }
    val blanks = month.atDay(1).dayOfWeek.value - 1
    fun shade(level: Int) = lerp(scheme.surfaceContainerHigh, scheme.primary, shades[level])
    // Day numbers have a fixed square to fit in, so they stop growing at 1.3x.
    val d = LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.3f))) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                DayOfWeek.entries.forEach { day ->
                    Text(
                        day.getDisplayName(TextStyle.NARROW, Locale.ENGLISH),
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            (0 until blanks + month.lengthOfMonth()).chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(7) { col ->
                        val i = (week.getOrNull(col) ?: -1) - blanks
                        if (i < 0) {
                            Box(Modifier.weight(1f))
                        } else {
                            val future = i >= lastDay
                            val fill = if (future) Color.Transparent else shade(levels.getOrElse(i) { 0 })
                            val shape = RoundedCornerShape(12.dp)
                            Box(
                                Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(shape)
                                    .background(fill)
                                    .then(if (i == selected) Modifier.border(2.dp, scheme.onSurface, shape) else Modifier)
                                    .selectable(selected = i == selected, enabled = !future) { onSelect(if (i == selected) null else i) }
                                    .semantics {
                                        val amount = amounts.getOrNull(i)?.takeIf { it.isPositive }?.let(MoneyFormat::format) ?: "nothing"
                                        contentDescription = month.atDay(i + 1).format(spokenDay) + if (future) "" else ", spent $amount"
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "${i + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (future) scheme.onSurfaceVariant else readableOn(fill),
                                    modifier = Modifier.clearAndSetSemantics {},
                                )
                            }
                        }
                    }
                }
            }
            Row(
                Modifier.align(Alignment.End).clearAndSetSemantics {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Less", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                (0..4).forEach { Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(shade(it))) }
                Text("More", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}

/** Near-black or white, whichever has more contrast on [fill]. */
private fun readableOn(fill: Color): Color = if (fill.luminance() > 0.18f) Color(0xFF1B1830) else Color.White
