package app.hisaab.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hisaab.core.designsystem.component.EmptyState
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.designsystem.component.IconBadge
import app.hisaab.core.designsystem.component.ScreenTitle
import app.hisaab.core.designsystem.theme.AmountLarge
import app.hisaab.core.designsystem.theme.CategoryTone
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.model.Money
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.TransactionRow
import app.hisaab.core.ui.charts.BarChart
import app.hisaab.core.ui.charts.BarSeries
import app.hisaab.core.ui.charts.DonutChart
import app.hisaab.core.ui.charts.DonutSlice
import app.hisaab.feature.insights.ChartCaption
import app.hisaab.feature.insights.ChartCard
import app.hisaab.feature.insights.InsightList
import app.hisaab.feature.insights.SegmentedChoice
import app.hisaab.feature.insights.categoryColor
import app.hisaab.feature.insights.money
import app.hisaab.feature.insights.savedParts
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun HomeScreen(
    onAddIncome: () -> Unit,
    onOpenTransaction: (Long) -> Unit,
    onSeeAll: () -> Unit,
    onReview: () -> Unit,
    onCategory: (id: Long, month: YearMonth) -> Unit,
    onMonth: (YearMonth) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 96.dp),
    ) {
        ScreenTitle(
            text = "Hi there",
            subtitle = if (ui.loading) null else ui.today.format(DateTimeFormatter.ofPattern("EEEE, d MMM", Locale.ENGLISH)),
            modifier = Modifier.padding(top = 8.dp),
        )
        val summary = ui.summary ?: return@Column
        val monthName = ui.month.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH)
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (ui.showIncomeCard) IncomeReminderTile(monthName, onAddIncome, viewModel::snoozeIncome, viewModel::dismissIncome)

            OverviewTiles(ui, monthName)

            if (ui.unverifiedCount > 0) {
                val w = HisaabThemeExt.colors.warningTone
                HisaabTile(Modifier.fillMaxWidth(), containerColor = w.container, contentColor = w.content, onClick = onReview) {
                    Text(
                        "${ui.unverifiedCount} ${if (ui.unverifiedCount == 1) "transaction needs" else "transactions need"} confirming. They aren't counted until you do. Tap to review.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            if (ui.breakdown.isNotEmpty()) BreakdownTile(ui, monthName) { onCategory(it, ui.month) }
            if (ui.trend.any { it.amount.isPositive }) TrendTile(ui, viewModel::setTrendMode, onMonth)
            if (ui.insights.isNotEmpty()) {
                ChartCard("Insights") { InsightList(ui.insights) { onCategory(it, ui.month) } }
            }

            HisaabTile(Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 12.dp)) {
                Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (ui.recent.isNotEmpty()) TextButton(onClick = onSeeAll) { Text("See all") }
                }
                if (ui.recent.isEmpty()) {
                    EmptyState(
                        icon = Icons.AutoMirrored.Outlined.ReceiptLong,
                        title = "No transactions yet",
                        message = "Tap Add to record your first expense.",
                    )
                } else {
                    ui.recent.forEach { t ->
                        TransactionRow(
                            t,
                            ui.lookups,
                            onClick = { onOpenTransaction(t.id) },
                            trailingCaption = Dates.day(t.occurredAt.atZone(t.zoneId).toLocalDate(), ui.today),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OverviewTiles(ui: HomeUiState, monthName: String) {
    val summary = ui.summary ?: return
    val c = HisaabThemeExt.colors
    HisaabTile(Modifier.fillMaxWidth()) {
        Text("Spent in $monthName", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(money(summary.netSpent), style = AmountLarge)
        val notes = listOfNotNull(
            summary.refunded.takeIf { it.isPositive }?.let { "after ${money(it)} refunds" },
            ui.lastMonthSoFar?.let { comparedWithLastMonth(summary.netSpent, it) },
        )
        notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    // Both tiles take the height of the taller one.
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HisaabTile(Modifier.weight(1f).fillMaxHeight(), containerColor = c.incomeTone.container, contentColor = c.incomeTone.content) {
            Text("Income", style = MaterialTheme.typography.labelLarge)
            Text(money(summary.income), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ui.lastMonth?.let { Text("Last month ${money(it.income)}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        val tone = c.tone(CategoryTone.VIOLET)
        val (label, value, note) = savedParts(summary)
        HisaabTile(Modifier.weight(1f).fillMaxHeight(), containerColor = tone.container, contentColor = tone.content) {
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(note ?: "More than your income", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Same-day comparison, so day 7 of this month is compared with days 1–7 of last month. */
private fun comparedWithLastMonth(now: Money, then: Money): String {
    val diff = now - then
    return when {
        diff.isZero -> "Same as this point last month"
        diff.isNegative -> "${money(-diff)} less than this point last month"
        else -> "${money(diff)} more than this point last month"
    }
}

@Composable
private fun BreakdownTile(ui: HomeUiState, monthName: String, onCategory: (Long) -> Unit) {
    val top = ui.breakdown.take(5)
    val rest = ui.breakdown.drop(5)
    val slices = top.map { DonutSlice(it.amount.minor, categoryColor(ui.lookups.category(it.categoryId))) } +
        if (rest.isEmpty()) emptyList() else listOf(DonutSlice(rest.sumOf { it.amount.minor }, MaterialTheme.colorScheme.outline))
    val total = ui.breakdown.sumOf { it.amount.minor }
    fun name(id: Long?) = ui.lookups.category(id)?.name ?: "Uncategorised"
    ChartCard("Where it went", subtitle = "$monthName so far · tap a category for details") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DonutChart(
                slices = slices,
                description = "Spending by category: " + ui.breakdown.joinToString { "${name(it.categoryId)} ${money(it.amount)}, ${it.pct}%" },
                modifier = Modifier.width(132.dp),
                thickness = 18.dp,
                onTap = { i -> top.getOrNull(i ?: -1)?.categoryId?.let(onCategory) },
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Total", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(app.hisaab.core.model.MoneyFormat.compact(Money(total)), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                top.forEachIndexed { i, s ->
                    val cat = ui.lookups.category(s.categoryId)
                    LegendLine(
                        color = slices[i].color,
                        name = name(s.categoryId),
                        value = "${s.pct}%",
                        onClick = s.categoryId?.let { id -> { onCategory(id) } },
                        icon = cat?.icon,
                    )
                }
                if (rest.isNotEmpty()) {
                    LegendLine(slices.last().color, "${rest.size} more", "${rest.sumOf { it.pct }}%", null, null)
                }
            }
        }
    }
}

@Composable
private fun LegendLine(color: androidx.compose.ui.graphics.Color, name: String, value: String, onClick: (() -> Unit)?, icon: String?) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickableRow(onClick) else Modifier)
            .heightIn(min = 48.dp)
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconBadge(app.hisaab.core.ui.AppIcons.forKey(icon), color.copy(alpha = 0.16f), color, size = 24)
        Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun Modifier.clickableRow(onClick: () -> Unit) = clickable(role = Role.Button, onClick = onClick)

@Composable
private fun TrendTile(ui: HomeUiState, onMode: (TrendMode) -> Unit, onMonth: (YearMonth) -> Unit) {
    var selected by rememberSaveable(ui.trendMode) { mutableStateOf<Int?>(null) }
    val bars = ui.trend
    ChartCard(
        "Spending trend",
        action = {
            SegmentedChoice(TrendMode.entries, ui.trendMode, { if (it == TrendMode.MONTHLY) "Monthly" else "Yearly" }, onMode)
        },
    ) {
        val sel = selected?.let(bars::getOrNull)
        ChartCaption(
            text = when {
                sel != null -> "${if (sel.month != null) Dates.month(sel.month) else sel.label}: ${money(sel.amount)}${if (sel.partial) " so far" else ""}"
                ui.trendMode == TrendMode.MONTHLY -> (if (bars.size == 1) "This month" else "Last ${bars.size} months") + " · tap a bar"
                else -> "By year · tap a bar"
            },
            action = sel?.month?.let { m -> { TextButton(onClick = { onMonth(m) }) { Text("Details") } } },
        )
        BarChart(
            labels = bars.map { it.label },
            values = bars.map { listOf(it.amount.minor) },
            series = listOf(BarSeries("Spending", MaterialTheme.colorScheme.primary)),
            description = "Spending trend: " + bars.joinToString { "${it.label} ${money(it.amount)}" },
            selected = selected,
            onSelect = { selected = it },
            partialIndex = bars.indexOfFirst { it.partial }.takeIf { it >= 0 },
            height = 160.dp,
        )
    }
}

@Composable
private fun IncomeReminderTile(month: String, onAddIncome: () -> Unit, onSnooze: () -> Unit, onDismiss: () -> Unit) {
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    HisaabTile(
        modifier = Modifier.fillMaxWidth(),
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = onPrimary,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            IconBadge(Icons.Outlined.WorkOutline, container = onPrimary.copy(alpha = 0.18f), content = onPrimary)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Add your $month income", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Add it so your savings are accurate. Later hides this for 3 days.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = onPrimary.copy(alpha = 0.9f),
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = onAddIncome,
                colors = ButtonDefaults.buttonColors(containerColor = onPrimary, contentColor = MaterialTheme.colorScheme.primary),
            ) { Text("Add income") }
            Spacer(Modifier.weight(1f))
            androidx.compose.material3.TextButton(onClick = onSnooze, colors = ButtonDefaults.textButtonColors(contentColor = onPrimary)) { Text("Later") }
            androidx.compose.material3.TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = onPrimary)) { Text("Dismiss") }
        }
    }
}
