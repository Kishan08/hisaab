package app.hisaab.feature.insights

import androidx.compose.material3.Icon
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Description
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hisaab.core.designsystem.component.EmptyState
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.designsystem.component.ScreenTitle
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.SectionLabel
import app.hisaab.core.ui.charts.BarChart
import app.hisaab.core.ui.charts.BarSeries
import app.hisaab.core.ui.charts.ChartLegend
import app.hisaab.core.ui.charts.DonutChart
import app.hisaab.core.ui.charts.DonutSlice
import app.hisaab.core.ui.charts.LineChart
import app.hisaab.core.ui.charts.ShareBar
import app.hisaab.core.ui.label
import java.time.YearMonth

@Composable
fun InsightsScreen(
    onCategory: (id: Long, month: YearMonth) -> Unit,
    onMonth: (YearMonth) -> Unit,
    onReports: () -> Unit,
    onGroup: (id: Long, month: YearMonth?) -> Unit = { _, _ -> },
    viewModel: InsightsViewModel = hiltViewModel(),
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
        ScreenTitle("Insights", modifier = Modifier.padding(top = 8.dp))
        if (ui.loading) return@Column
        if (!ui.hasData) {
            HisaabTile(Modifier.fillMaxWidth().padding(16.dp)) {
                EmptyState(
                    icon = Icons.Outlined.Insights,
                    title = "Not enough data yet",
                    message = "Charts appear after your first confirmed transactions. Comparisons with your usual spending need at least one full month.",
                )
            }
            return@Column
        }
        ChipRow(InsightsPeriod.entries, ui.controls.period, { it.label }, viewModel::setPeriod)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PeriodSummaryTile(ui)
            ReportsTile(onReports)
            CategoryCard(ui) { onCategory(it, ui.range.to) }
            MethodCard(ui)
            GroupCard(ui) { id -> onGroup(id, ui.range.to.takeIf { ui.range.size == 1 }) }

            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Over time", Modifier.weight(1f))
                SegmentedChoice(InsightsViewModel.HISTORY_OPTIONS, ui.controls.historyMonths, { "${it}m" }, viewModel::setHistoryMonths)
            }
            MonthlyCard(ui, onMonth)
            IncomeVsSpendingCard(ui)
            TrendCard(ui)
            ComparisonCard(ui)
            DailyCard(ui, viewModel::setDailyMonth)
        }
    }
}

@Composable
private fun ReportsTile(onClick: () -> Unit) {
    val t = app.hisaab.core.designsystem.theme.HisaabThemeExt.colors.tone(app.hisaab.core.designsystem.theme.CategoryTone.VIOLET)
    HisaabTile(Modifier.fillMaxWidth(), onClick = onClick, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            app.hisaab.core.designsystem.component.IconBadge(Icons.Outlined.Description, t.container, t.content, size = 40)
            Column(Modifier.weight(1f)) {
                Text("Monthly reports", style = MaterialTheme.typography.titleMedium)
                Text("A saved report for each month. Save as PDF or CSV.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun periodText(ui: InsightsUiState): String {
    val r = ui.range
    val text = if (r.size == 1) Dates.month(r.from) else "${shortMonth(r.from, true)} – ${shortMonth(r.to, true)}"
    return if (ui.currentMonth in r) "$text (so far)" else text
}

@Composable
private fun PeriodSummaryTile(ui: InsightsUiState) {
    val s = ui.summary ?: return
    HisaabTile(Modifier.fillMaxWidth()) {
        Text(periodText(ui), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        StatRow(
            { Stat("Spent", money(s.netSpent), it) },
            { Stat("Income", money(s.income), it) },
        )
        StatRow(
            { savedParts(s).let { (label, value, note) -> Stat(label, value, it, note) } },
            { Stat("Per day", ui.averageDaily?.let(::money) ?: "–", it, countText(s.transactionCount)) },
        )
    }
}

@Composable
private fun CategoryCard(ui: InsightsUiState, onCategory: (Long) -> Unit) {
    var selected by rememberSaveable(ui.range) { mutableStateOf<Int?>(null) }
    val cats = ui.categories
    fun name(id: Long?) = ui.lookups.category(id)?.name ?: "Uncategorised"
    ChartCard("By category", subtitle = periodText(ui)) {
        if (cats.isEmpty()) {
            Text("No spending in this period.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@ChartCard
        }
        val colors = cats.map { categoryColor(ui.lookups.category(it.categoryId)) }
        val total = cats.sumOf { it.amount.minor }
        DonutChart(
            slices = cats.mapIndexed { i, c -> DonutSlice(c.amount.minor, colors[i]) },
            description = "Spending by category: " + cats.joinToString { "${name(it.categoryId)} ${money(it.amount)}, ${it.pct}%, ${countText(it.count)}" },
            modifier = Modifier.widthIn(max = 220.dp).fillMaxWidth().align(Alignment.CenterHorizontally),
            selected = selected,
            onTap = { selected = if (it == selected) null else it },
        ) {
            val sel = selected?.let(cats::getOrNull)
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 40.dp)) {
                Text(
                    sel?.let { name(it.categoryId) } ?: "Total",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                )
                Text(money(sel?.amount ?: Money(total)), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                if (sel != null) Text("${sel.pct}% · ${countText(sel.count)}", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
        }
        Spacer(Modifier.height(8.dp))
        val max = cats.first().amount.minor.toFloat()
        cats.forEach { c ->
            CategoryAmountRow(
                category = ui.lookups.category(c.categoryId),
                name = name(c.categoryId),
                amount = c.amount,
                pct = c.pct,
                fraction = c.amount.minor / max,
                detail = countText(c.count),
                onClick = c.categoryId?.let { id -> { onCategory(id) } },
            )
        }
    }
}

@Composable
private fun MethodCard(ui: InsightsUiState) {
    if (ui.methods.isEmpty()) return
    val max = ui.methods.first().amount.minor.toFloat()
    val color = MaterialTheme.colorScheme.primary
    ChartCard("By payment method", subtitle = periodText(ui)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ui.methods.forEach { m ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row {
                        Text(m.method.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(money(m.amount), style = MaterialTheme.typography.bodyLarge)
                    }
                    ShareBar(m.amount.minor / max, color)
                    Text("${m.pct}% · ${countText(m.count)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (ui.methods.any { it.method == PaymentMethod.OTHER }) {
                Text(
                    "“Other” is spending without a payment method. Set one when adding or editing a transaction.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Spending split by group. The "Not in a group" row makes it add up to the period's total: groups divide the same
 * spending another way, they're never extra.
 */
@Composable
private fun GroupCard(ui: InsightsUiState, onGroup: (Long) -> Unit) {
    if (ui.groups.isEmpty()) return
    val max = ui.groups.first().amount.minor.toFloat()
    ChartCard("By group", subtitle = periodText(ui)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ui.groups.forEach { g ->
                val group = ui.lookups.group(g.groupId)
                val tone = if (group == null) app.hisaab.core.designsystem.theme.HisaabThemeExt.colors.tone(app.hisaab.core.designsystem.theme.CategoryTone.SLATE)
                else app.hisaab.core.ui.tonePair(group.color)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(if (group != null) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { onGroup(group.id) } else Modifier)
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (group != null) app.hisaab.feature.groups.GroupBadge(group, size = 38)
                    else app.hisaab.core.designsystem.component.IconBadge(app.hisaab.core.ui.AppIcons.forKey(null), tone.container, tone.content, size = 38)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(group?.name ?: "Not in a group", style = MaterialTheme.typography.bodyLarge, maxLines = 1, modifier = Modifier.weight(1f))
                            Text(money(g.amount), style = MaterialTheme.typography.bodyLarge)
                        }
                        ShareBar(g.amount.minor / max, tone.content)
                        Text("${g.pct}% · ${countText(g.count)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthlyCard(ui: InsightsUiState, onMonth: (YearMonth) -> Unit) {
    var selected by rememberSaveable(ui.controls.historyMonths) { mutableStateOf<Int?>(null) }
    val months = ui.history.map { it.range.from }
    ChartCard("Monthly spending", subtitle = ui.historyAverage?.let { "Dashed line: average of full months, ${money(it)}" }) {
        val sel = selected?.let(ui.history::getOrNull)
        ChartCaption(
            text = sel?.let { "${Dates.month(it.range.from)}: ${money(it.netSpent)}${if (it.range.from == ui.currentMonth) " so far" else ""}" } ?: "Tap a month to see its total",
            action = sel?.let { s -> { TextButton(onClick = { onMonth(s.range.from) }) { Text("Details") } } },
        )
        BarChart(
            labels = monthLabels(months),
            values = ui.history.map { listOf(it.netSpent.minor) },
            series = listOf(BarSeries("Spending", MaterialTheme.colorScheme.primary)),
            description = "Monthly spending: " + ui.history.joinToString { "${Dates.month(it.range.from)} ${money(it.netSpent)}" },
            selected = selected,
            onSelect = { selected = it },
            partialIndex = months.indexOf(ui.currentMonth).takeIf { it >= 0 },
            averageLine = ui.historyAverage?.minor,
            labelEvery = labelEvery(months.size),
        )
    }
}

@Composable
private fun IncomeVsSpendingCard(ui: InsightsUiState) {
    var selected by rememberSaveable(ui.controls.historyMonths) { mutableStateOf<Int?>(null) }
    val months = ui.history.map { it.range.from }
    val c = HisaabThemeExt.colors
    val series = listOf(BarSeries("Income", c.income), BarSeries("Spending", c.expense))
    ChartCard("Income vs spending") {
        ChartLegend(series)
        val sel = selected?.let(ui.history::getOrNull)
        ChartCaption(
            sel?.let {
                val diff = it.saved
                "${shortMonth(it.range.from, true)}: in ${money(it.income)}, out ${money(it.netSpent)} · " +
                    if (diff.isNegative) "${money(-diff)} more out" else "${money(diff)} kept"
            } ?: "Tap a month to compare",
        )
        BarChart(
            labels = monthLabels(months),
            values = ui.history.map { listOf(it.income.minor, it.netSpent.minor) },
            series = series,
            description = "Income and spending by month: " + ui.history.joinToString { "${Dates.month(it.range.from)} income ${money(it.income)}, spending ${money(it.netSpent)}" },
            selected = selected,
            onSelect = { selected = it },
            labelEvery = labelEvery(months.size),
        )
    }
}

@Composable
private fun TrendCard(ui: InsightsUiState) {
    var selected by rememberSaveable(ui.controls.historyMonths) { mutableStateOf<Int?>(null) }
    val months = ui.history.map { it.range.from }
    ChartCard("Spending trend", subtitle = "The latest month is only partly over") {
        val sel = selected?.let(ui.history::getOrNull)
        val idx = selected ?: -1
        val prev = ui.history.getOrNull(idx - 1)
        ChartCaption(
            sel?.let { s ->
                val change = prev?.let { p -> app.hisaab.domain.analytics.IntMath.change(s.netSpent.minor, p.netSpent.minor) }
                "${Dates.month(s.range.from)}: ${money(s.netSpent)}" +
                    (changePhrase(change, "the month before")?.takeIf { s.range.from != ui.currentMonth }?.let { " · $it" } ?: "")
            } ?: "Tap a point to see the change",
        )
        LineChart(
            labels = monthLabels(months),
            values = ui.history.map { it.netSpent.minor },
            color = MaterialTheme.colorScheme.primary,
            description = "Spending trend: " + ui.history.joinToString { "${Dates.month(it.range.from)} ${money(it.netSpent)}" },
            selected = selected,
            onSelect = { selected = it },
            averageLine = ui.historyAverage?.minor,
            labelEvery = labelEvery(months.size),
        )
    }
}

@Composable
private fun ComparisonCard(ui: InsightsUiState) {
    val cmp = ui.comparison
    if (cmp.categoryIds.isEmpty()) return
    var selected by rememberSaveable(ui.controls.historyMonths) { mutableStateOf<Int?>(null) }
    val months = ui.history.map { it.range.from }
    fun name(id: Long?) = ui.lookups.category(id)?.name ?: "Uncategorised"
    val series = cmp.categoryIds.map { BarSeries(name(it), categoryColor(ui.lookups.category(it))) } +
        BarSeries("Other", MaterialTheme.colorScheme.outline)
    ChartCard("Categories over time", subtitle = "Your top ${cmp.categoryIds.size} categories in this range") {
        ChartLegend(series)
        val i = selected
        ChartCaption(
            if (i == null || i !in months.indices) {
                "Tap a month for the split"
            } else {
                shortMonth(months[i], true) + ": " + (cmp.categoryIds.mapIndexed { s, id -> "${name(id)} ${MoneyFormat.compact(cmp.perMonth[i][s])}" } +
                    "Other ${MoneyFormat.compact(cmp.other[i])}").joinToString(", ")
            },
        )
        BarChart(
            labels = monthLabels(months),
            values = months.indices.map { m -> cmp.perMonth[m].map { it.minor } + cmp.other[m].minor },
            series = series,
            stacked = true,
            description = "Top categories by month: " + months.indices.joinToString("; ") { m ->
                Dates.month(months[m]) + " " + cmp.categoryIds.mapIndexed { s, id -> "${name(id)} ${money(cmp.perMonth[m][s])}" }.joinToString()
            },
            selected = selected,
            onSelect = { selected = it },
            labelEvery = labelEvery(months.size),
        )
    }
}

@Composable
private fun DailyCard(ui: InsightsUiState, onMonth: (YearMonth) -> Unit) {
    var selected by rememberSaveable(ui.dailyMonth) { mutableStateOf<Int?>(null) }
    val days = ui.daily
    ChartCard(
        "Daily spending",
        subtitle = ui.dailyAverage?.let { "Average ${money(it)} a day" + if (ui.dailyMonth == ui.currentMonth) " so far" else "" },
    ) {
        MonthSwitcher(
            ui.dailyMonth,
            canPrev = ui.firstMonth?.let { ui.dailyMonth.isAfter(it) } ?: false,
            canNext = ui.dailyMonth.isBefore(ui.currentMonth),
            onChange = onMonth,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        val sel = selected
        ChartCaption(
            if (sel != null && sel in days.indices) {
                "${Dates.day(ui.dailyMonth.atDay(sel + 1), java.time.LocalDate.MIN)}: ${money(days[sel])}"
            } else {
                "Tap a day to see its total"
            },
        )
        BarChart(
            labels = days.indices.map { (it + 1).toString() },
            values = days.map { listOf(it.minor) },
            series = listOf(BarSeries("Spending", MaterialTheme.colorScheme.tertiary)),
            description = "Daily spending in ${Dates.month(ui.dailyMonth)}: " +
                days.withIndex().filter { it.value.isPositive }.joinToString { "day ${it.index + 1} ${money(it.value)}" },
            selected = selected,
            onSelect = { selected = it },
            averageLine = ui.dailyAverage?.minor,
            labelEvery = 5,
            height = 150.dp,
        )
    }
}
