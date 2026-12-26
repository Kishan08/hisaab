package app.hisaab.feature.reports

import app.hisaab.core.designsystem.component.HeroTile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hisaab.core.designsystem.component.EmptyState
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.charts.BarChart
import app.hisaab.core.ui.charts.BarSeries
import app.hisaab.data.export.ExportFormat
import app.hisaab.domain.analytics.Insight
import app.hisaab.domain.analytics.InsightTone
import app.hisaab.domain.reports.MonthlyReport
import app.hisaab.domain.reports.ReportChange
import app.hisaab.domain.reports.ReportCsv
import app.hisaab.feature.insights.CategoryAmountRow
import app.hisaab.feature.insights.ChartCaption
import app.hisaab.feature.insights.ChartCard
import app.hisaab.feature.insights.InsightList
import app.hisaab.feature.insights.Stat
import app.hisaab.feature.insights.StatRow
import app.hisaab.feature.insights.changePhrase
import app.hisaab.feature.insights.countText
import app.hisaab.feature.insights.labelEvery
import app.hisaab.feature.insights.monthLabels
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val madeFormat = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)
private fun made(i: Instant) = madeFormat.format(i.atZone(ZoneId.systemDefault()))

@Composable
fun ReportsScreen(onBack: () -> Unit, onOpen: (YearMonth) -> Unit, viewModel: ReportsViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); viewModel.messageShown() }
    }
    Scaffold(
        topBar = { HisaabTopBar("Monthly reports", onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        if (ui.loading) return@Scaffold
        if (ui.items.isEmpty()) {
            EmptyState(
                Icons.Outlined.Description,
                "No reports yet",
                "A report is made on the 1st of each month for the month that just ended, once you have a full month of records.",
                Modifier.padding(padding),
            )
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    "Reports are saved snapshots. If transactions change later, a report shows it and you can make a new revision; earlier ones are kept.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
            items(ui.items, key = { it.month.toString() }) { item ->
                val r = item.report
                HisaabTile(Modifier.fillMaxWidth(), onClick = if (r != null) ({ onOpen(item.month) }) else null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(Dates.month(item.month), style = MaterialTheme.typography.titleMedium)
                            if (r != null) {
                                val o = r.report.overview
                                Text(
                                    "Spent ${MoneyFormat.format(Money(o.netSpent), r.report.currency)} · income ${MoneyFormat.format(Money(o.income), r.report.currency)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    listOfNotNull(
                                        if (r.revision > 1) "Revision ${r.revision}" else null,
                                        "made ${made(r.generatedAt)}",
                                        if (item.changes > 0) "${item.changes} changed since" else null,
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (item.changes > 0) HisaabThemeExt.colors.warningTone.content else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                Text("No report yet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        when {
                            r != null -> Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
                            ui.busyMonth == item.month -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                            else -> OutlinedButton(onClick = { viewModel.generate(item.month) }, enabled = ui.busyMonth == null) { Text("Make report") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ReportDetailScreen(onBack: () -> Unit, onMonth: (YearMonth) -> Unit, viewModel: ReportDetailViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); viewModel.messageShown() }
    }
    val pdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.PDF.mime)) { uri ->
        uri?.let { viewModel.export(it, ExportFormat.PDF) }
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.CSV.mime)) { uri ->
        uri?.let { viewModel.export(it, ExportFormat.CSV) }
    }
    var menu by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            HisaabTopBar(
                "${Dates.month(viewModel.month)} report",
                onBack,
                actions = {
                    if (ui.shown != null) {
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.IosShare, contentDescription = "Export") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Save as PDF") }, onClick = {
                                    menu = false
                                    pdf.launch(ReportCsv.fileName(viewModel.month, ExportFormat.PDF.extension))
                                })
                                DropdownMenuItem(text = { Text("Save as CSV") }, onClick = {
                                    menu = false
                                    csv.launch(ReportCsv.fileName(viewModel.month, ExportFormat.CSV.extension))
                                })
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        if (ui.loading) return@Scaffold
        val shown = ui.shown
        if (shown == null) {
            EmptyState(
                Icons.Outlined.Description,
                "No report for ${Dates.month(ui.month)}",
                if (ui.canGenerate) "Make one now from your records for that month." else "Reports are made for completed months that have records.",
                Modifier.padding(padding),
                action = if (ui.canGenerate) ({ Button(onClick = viewModel::regenerate, enabled = !ui.busy) { Text("Make report") } }) else null,
            )
            return@Scaffold
        }
        val r = shown.report
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { RevisionBar(ui, viewModel::showRevision) }
            if (ui.changes > 0 && ui.isLatest) {
                item {
                    val w = HisaabThemeExt.colors.warningTone
                    HisaabTile(Modifier.fillMaxWidth(), containerColor = w.container, contentColor = w.content) {
                        Text(
                            "${ui.changes} ${if (ui.changes == 1) "transaction" else "transactions"} in ${Dates.month(ui.month)} changed since this report was made. " +
                                "The report still shows the figures from then.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = viewModel::regenerate, enabled = ui.busy.not() && ui.canGenerate) { Text("Make a new revision") }
                    }
                }
            }
            item { OverviewTile(r) }
            if (r.history.trend.size >= 2) item { TrendTile(r) }
            if (r.categories.isNotEmpty()) item { CategoriesTile(r) }
            if (r.groups.isNotEmpty()) item { GroupsTile(r) }
            if (r.hasPreviousMonth && (r.increases.isNotEmpty() || r.decreases.isNotEmpty())) item { ChangesTile(r) }
            item { HistoryTile(r) }
            if (r.insights.isNotEmpty()) {
                item {
                    ChartCard("Observations") {
                        InsightList(r.insights.map { Insight(it.text, runCatching { InsightTone.valueOf(it.tone) }.getOrDefault(InsightTone.NEUTRAL)) })
                    }
                }
            }
            if (r.methods.isNotEmpty()) {
                item {
                    ChartCard("Payment methods") {
                        r.methods.forEach { m ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Text(ReportCsv.methodLabel(m.method), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                Text("${money(r, m.amount)} · ${m.pct}%", style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
            item {
                TextButton(onClick = { onMonth(ui.month) }) { Text("See ${Dates.month(ui.month)} with today's data") }
            }
            item {
                Text(
                    "Only confirmed transactions are counted. Transfers between your accounts, failed and reversed payments are left out.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

private fun money(r: MonthlyReport, minor: Long) = MoneyFormat.format(Money(minor), r.currency)

@Composable
private fun RevisionBar(ui: ReportDetailUiState, onPick: (Int) -> Unit) {
    val shown = ui.shown ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(
                if (ui.revisions.size > 1) "Revision ${shown.revision} of ${ui.revisions.size}" else "Saved report",
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                "Made ${made(shown.generatedAt)}${if (!ui.isLatest) " · an earlier revision" else ""}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (ui.revisions.size > 1) {
            Box {
                TextButton(onClick = { open = true }) { Text("Revisions") }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    ui.revisions.forEach { rev ->
                        DropdownMenuItem(
                            text = { Text("Revision ${rev.revision} · ${made(rev.generatedAt)}") },
                            onClick = { open = false; onPick(rev.revision) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OverviewTile(r: MonthlyReport) {
    val o = r.overview
    HeroTile {
        StatRow(
            { Stat("Income", money(r, o.income), it, countText(o.incomeCount)) },
            { Stat("Spent", money(r, o.netSpent), it, if (o.refunded > 0) "after ${money(r, o.refunded)} refunds" else countText(o.expenseCount)) },
        )
        StatRow(
            {
                val invested = o.invested.takeIf { v -> v > 0 }?.let { v -> "${money(r, v)} invested" }
                fun note(vararg parts: String?) = parts.filterNotNull().joinToString(" · ").ifEmpty { null }
                when {
                    o.income == 0L -> Stat("Saved", "–", it, note("No income recorded", invested))
                    o.saved < 0 -> Stat("Spent beyond income", money(r, -o.saved), it, invested)
                    else -> Stat("Saved", money(r, o.saved), it, note(o.savingsRatePct?.let { p -> "$p% of income" }, invested))
                }
            },
            { Stat("Per day", money(r, o.averageDaily), it, "${o.transactionCount} transactions in all") },
        )
    }
}

@Composable
private fun TrendTile(r: MonthlyReport) {
    val points = r.history.trend
    val months = points.map { YearMonth.parse(it.month) }
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    ChartCard("Spending over time", subtitle = r.history.averageMonthly?.let { "Dashed line: average ${money(r, it)} a month" }) {
        val sel = selected
        ChartCaption(if (sel != null && sel in points.indices) "${Dates.month(months[sel])}: ${money(r, points[sel].spent)}" else "Tap a bar to see its total")
        BarChart(
            labels = monthLabels(months),
            values = points.map { listOf(it.spent) },
            series = listOf(BarSeries("Spending", MaterialTheme.colorScheme.primary)),
            description = "Monthly spending: " + points.joinToString { "${Dates.month(YearMonth.parse(it.month))} ${money(r, it.spent)}" },
            selected = selected,
            onSelect = { selected = it },
            averageLine = r.history.averageMonthly,
            labelEvery = labelEvery(points.size),
            height = 160.dp,
        )
    }
}

@Composable
private fun CategoriesTile(r: MonthlyReport) {
    ChartCard("Categories", subtitle = "Compared with the month before and with your average") {
        val max = r.categories.first().amount.toFloat()
        r.categories.forEach { c ->
            // The report keeps the name, icon and colour from when it was made.
            val cat = Category(id = c.categoryId ?: 0, name = c.name, kind = CategoryKind.EXPENSE, icon = c.icon ?: "category", color = c.color ?: "SLATE")
            CategoryAmountRow(
                category = cat.takeIf { c.categoryId != null },
                name = c.name,
                amount = Money(c.amount),
                pct = c.pct,
                fraction = c.amount / max,
                detail = listOfNotNull(
                    countText(c.count),
                    changePhrase(c.changeVsPreviousPct, "the month before"),
                    if (c.baselineMonths >= 2) c.changeVsAveragePct?.let { p -> if (p == 0) "about average" else "${kotlin.math.abs(p)}% ${if (p > 0) "above" else "below"} average" } else null,
                ).joinToString(" · "),
                onClick = null,
            )
        }
    }
}

/** Top groups in the month. Part of the total spending, not on top of it. */
@Composable
private fun GroupsTile(r: MonthlyReport) {
    ChartCard("Top groups", subtitle = "Share of this month's spending") {
        val max = r.groups.first().amount.toFloat()
        r.groups.forEach { g ->
            // Drawn like a category row; the report keeps the group's name, icon and colour from when it was made.
            val look = Category(id = g.groupId, name = g.name, kind = CategoryKind.EXPENSE, icon = g.icon, color = g.color)
            CategoryAmountRow(
                category = look,
                name = g.name,
                amount = Money(g.amount),
                pct = g.pct,
                fraction = g.amount / max,
                detail = countText(g.count),
                onClick = null,
            )
        }
    }
}

@Composable
private fun ChangesTile(r: MonthlyReport) {
    ChartCard("Changes from the month before") {
        @Composable
        fun group(title: String, items: List<ReportChange>) {
            if (items.isEmpty()) return
            Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
            items.forEach { c ->
                val change = when {
                    c.previous == 0L -> "new this month"
                    c.current == 0L -> "none this month"
                    else -> "${if (c.delta > 0) "+" else "−"}${money(r, kotlin.math.abs(c.delta))} (${kotlin.math.abs(c.pct ?: 0)}%)"
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = MaterialTheme.typography.bodyLarge)
                        Text("${money(r, c.previous)} → ${money(r, c.current)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(change, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        group("Went up", r.increases)
        group("Went down", r.decreases)
    }
}

@Composable
private fun HistoryTile(r: MonthlyReport) {
    val h = r.history
    ChartCard("Compared with your history") {
        if (!h.enoughHistory) {
            InsightList(
                listOf(
                    Insight(
                        "Not enough history yet: ${h.baselineMonths} completed ${if (h.baselineMonths == 1) "month" else "months"} before this one. " +
                            "Comparisons with your usual spending need at least 3.",
                        InsightTone.INFO,
                    ),
                ),
            )
        }
        val month = YearMonth.parse(r.month)
        StatRow(
            { Stat("Average month", h.averageMonthly?.let { money(r, it) } ?: "–", it, if (h.baselineMonths > 0) "${h.baselineMonths} ${if (h.baselineMonths == 1) "month" else "months"}" else null) },
            { Stat("This month vs average", h.changeVsAveragePct?.let { p -> if (p >= 0) "+$p%" else "−${-p}%" } ?: "–", it) },
        )
        StatRow(
            { Stat("Highest month", h.highest?.let { money(r, it.amount) } ?: "–", it, h.highest?.let { label(it.month, month) }) },
            { Stat("Lowest month", h.lowest?.let { money(r, it.amount) } ?: "–", it, h.lowest?.let { label(it.month, month) }) },
        )
        val more = buildList {
            listOf(3 to h.rolling3, 6 to h.rolling6, 12 to h.rolling12).forEach { (n, v) -> v?.let { add("$n-month average: ${money(r, it)}") } }
            h.longTermChangePct?.let { add("Last 3 months against the 3 before: ${if (it >= 0) "+$it%" else "−${-it}%"}") }
            if (h.consistentIncreases.isNotEmpty()) add("Up three months running: ${h.consistentIncreases.joinToString()}")
            if (h.consistentDecreases.isNotEmpty()) add("Down three months running: ${h.consistentDecreases.joinToString()}")
        }
        more.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)) }
    }
}

private fun label(ym: String, reportMonth: YearMonth): String {
    val m = YearMonth.parse(ym)
    return if (m == reportMonth) "This month" else Dates.month(m)
}
