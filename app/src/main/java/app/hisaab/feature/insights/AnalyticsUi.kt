package app.hisaab.feature.insights

import androidx.compose.material3.LocalContentColor
import app.hisaab.core.ui.toneOf
import app.hisaab.core.ui.charts.SpendCalendar
import java.time.LocalDate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingFlat
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Info
import app.hisaab.core.designsystem.component.HisaabChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.designsystem.component.IconBadge
import app.hisaab.core.designsystem.theme.CategoryTone
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.model.Category
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.ui.AppIcons
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.charts.ShareBar
import app.hisaab.core.ui.tonePair
import app.hisaab.domain.analytics.Insight
import app.hisaab.domain.analytics.InsightTone
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/** Chart colour for a category. For chart marks only; text and icons use the category's tone. */
@Composable
fun categoryColor(category: Category?): Color =
    HisaabThemeExt.colors.chart(if (category == null) CategoryTone.SLATE else toneOf(category.color))

/** "Nov", or "Jan ’26" when the year changes inside a range. */
fun shortMonth(m: YearMonth, withYear: Boolean = false): String {
    val n = m.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
    return if (withYear) "$n ’${(m.year % 100).toString().padStart(2, '0')}" else n
}

fun monthLabels(months: List<YearMonth>): List<String> =
    months.mapIndexed { i, m -> shortMonth(m, withYear = i == 0 || m.monthValue == 1) }

/** Every n-th label so labels don't collide on narrow screens. */
fun labelEvery(count: Int): Int = when {
    count <= 7 -> 1
    count <= 13 -> 2
    count <= 25 -> 4
    else -> 7
}

fun money(m: Money): String = MoneyFormat.format(m)

@Composable
fun ChartCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    HisaabTile(modifier.fillMaxWidth()) {
        // The action (e.g. Monthly/Yearly) moves under the title when large text leaves no room beside it.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.align(Alignment.CenterVertically)) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (action != null) Box(Modifier.align(Alignment.CenterVertically)) { action() }
        }
        Spacer(Modifier.height(12.dp))
        content()
    }
}

/** The tooltip line under a chart title: the selected item's exact value, or a hint. */
@Composable
fun ChartCaption(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun <T> ChipRow(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { o -> HisaabChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) }) }
    }
}

/** The month's days as a calendar with the picked day's total above it. */
@Composable
fun DailyCalendarCard(month: YearMonth, days: List<Money>, average: Money?, today: LocalDate, switcher: @Composable ColumnScope.() -> Unit = {}) {
    var selected by rememberSaveable(month) { mutableStateOf<Int?>(null) }
    val current = month == YearMonth.from(today)
    ChartCard("Daily spending", subtitle = average?.let { "Average ${money(it)} a day" + if (current) " so far" else "" }) {
        switcher()
        ChartCaption(
            selected?.takeIf { it in days.indices }?.let { "${Dates.day(month.atDay(it + 1), today)}: ${money(days[it])}" } ?: "Tap a day to see its total",
        )
        SpendCalendar(month, days, lastDay = if (current) today.dayOfMonth else days.size, selected = selected, onSelect = { selected = it })
    }
}

@Composable
fun MonthSwitcher(month: YearMonth, canPrev: Boolean, canNext: Boolean, onChange: (YearMonth) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onChange(month.minusMonths(1)) }, enabled = canPrev) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = "Previous month")
        }
        Text(Dates.month(month), style = MaterialTheme.typography.titleSmall)
        IconButton(onClick = { onChange(month.plusMonths(1)) }, enabled = canNext) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Next month")
        }
    }
}

/** Insight sentences. Arrows show which way a number moved; colours stay neutral (more spending isn't "bad"). */
@Composable
fun InsightList(insights: List<Insight>, onCategory: ((Long) -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        insights.forEach { i ->
            val icon = when (i.tone) {
                InsightTone.UP -> Icons.AutoMirrored.Rounded.TrendingUp
                InsightTone.DOWN -> Icons.AutoMirrored.Rounded.TrendingDown
                InsightTone.NEUTRAL -> Icons.AutoMirrored.Rounded.TrendingFlat
                InsightTone.INFO -> Icons.Rounded.Info
            }
            val tone = if (i.tone == InsightTone.INFO) HisaabThemeExt.colors.tone(CategoryTone.SLATE) else HisaabThemeExt.colors.tone(CategoryTone.VIOLET)
            val click = i.categoryId?.let { id -> onCategory?.let { cb -> Modifier.clickable(role = Role.Button) { cb(id) } } } ?: Modifier
            Row(click.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBadge(icon, tone.container, tone.content, size = 34)
                Text(i.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Category row with icon, amount, share and optional extra line (e.g. "12 transactions" or a change). */
@Composable
fun CategoryAmountRow(
    category: Category?,
    name: String,
    amount: Money,
    pct: Int?,
    fraction: Float,
    detail: String?,
    onClick: (() -> Unit)?,
) {
    val tone = if (category == null) HisaabThemeExt.colors.tone(CategoryTone.SLATE) else tonePair(category.color)
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(AppIcons.forKey(category?.icon), tone.container, tone.content, size = 38)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(money(amount), style = MaterialTheme.typography.bodyLarge)
            }
            ShareBar(fraction, categoryColor(category))
            val line = listOfNotNull(pct?.let { "$it%" }, detail).joinToString(" · ")
            if (line.isNotEmpty()) {
                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Small label/value pair for stat grids. */
@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, note: String? = null) {
    // Follows the tile's own colour, so it also reads on a hero tile.
    val muted = LocalContentColor.current.copy(alpha = 0.8f)
    Column(modifier.padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = muted)
        Text(value, style = MaterialTheme.typography.titleMedium)
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

@Composable
fun StatRow(vararg stats: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        stats.forEach { it(Modifier.weight(1f)) }
    }
}

/** "12% more than …" / "8% less than …" / "about the same as …". */
fun changePhrase(pct: Int?, what: String): String? = when {
    pct == null -> null
    pct > 0 -> "$pct% more than $what"
    pct < 0 -> "${-pct}% less than $what"
    else -> "the same as $what"
}

/** Label, value and note for "saved". Without income there's nothing to save from, so no figure is shown. */
fun savedParts(s: app.hisaab.domain.analytics.PeriodSummary): Triple<String, String, String?> = when {
    s.income.isZero -> Triple("Saved", "–", listOfNotNull("No income recorded", investedNote(s)).joinToString(" · "))
    s.saved.isNegative -> Triple("Spent beyond income", money(-s.saved), investedNote(s))
    else -> Triple("Saved", money(s.saved), listOfNotNull(s.savingsRatePct?.let { "$it% of income" }, investedNote(s)).joinToString(" · ").ifEmpty { null })
}

/** Investments (SIP, PPF) aren't spending; they're shown as part of what was saved. */
private fun investedNote(s: app.hisaab.domain.analytics.PeriodSummary): String? =
    s.invested.takeIf { it.isPositive }?.let { "${money(it)} invested" }

fun countText(n: Int): String = if (n == 1) "1 transaction" else "$n transactions"
