package app.hisaab.feature.transactions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hisaab.core.designsystem.component.EmptyState
import app.hisaab.core.designsystem.component.FigureText
import app.hisaab.core.designsystem.component.HisaabChip
import app.hisaab.core.designsystem.component.HisaabTextField
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.designsystem.component.ScreenTitle
import app.hisaab.core.designsystem.component.cardItems
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.designsystem.theme.TonePair
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.core.model.investmentIds
import app.hisaab.core.ui.AppIcons
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.SectionLabel
import app.hisaab.core.ui.TransactionRow
import app.hisaab.core.ui.label
import app.hisaab.core.ui.tonePair
import app.hisaab.domain.transactions.ListEntry
import app.hisaab.domain.transactions.PeriodFilter
import app.hisaab.domain.transactions.TxnSort
import app.hisaab.feature.groups.GroupListRow
import app.hisaab.feature.groups.listSpend
import app.hisaab.feature.transactions.editor.EditableTypes
import app.hisaab.navigation.floatingBarSpace
import java.time.LocalDate

private val PeriodFilter.label get() = when (this) {
    PeriodFilter.ALL -> "All time"
    PeriodFilter.THIS_MONTH -> "This month"
    PeriodFilter.LAST_MONTH -> "Last month"
    PeriodFilter.LAST_30_DAYS -> "Last 30 days"
}

private val TxnSort.label get() = when (this) {
    TxnSort.NEWEST -> "Newest first"
    TxnSort.OLDEST -> "Oldest first"
    TxnSort.AMOUNT_HIGH -> "Highest amount"
    TxnSort.AMOUNT_LOW -> "Lowest amount"
}

@Composable
fun TransactionsScreen(
    onOpen: (Long) -> Unit,
    onMonth: (java.time.YearMonth) -> Unit = {},
    onOpenGroup: (Long) -> Unit = {},
    viewModel: TransactionsViewModel = hiltViewModel(),
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    var sortMenu by remember { mutableStateOf(false) }
    var categorySheet by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ScreenTitle("Activity", Modifier.weight(1f))
            Box {
                IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = "Sort") }
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    TxnSort.entries.forEach { s ->
                        DropdownMenuItem(
                            text = { Text(s.label) },
                            trailingIcon = { if (ui.filter.sort == s) Icon(Icons.Rounded.Check, contentDescription = "Selected") },
                            onClick = { viewModel.setSort(s); sortMenu = false },
                        )
                    }
                }
            }
        }
        if (ui.loading) return@Column
        if (ui.isEmpty) {
            EmptyState(
                icon = Icons.AutoMirrored.Outlined.ReceiptLong,
                title = "Nothing to show yet",
                message = "Tap + to record an expense, income, refund or transfer.",
            )
            return@Column
        }

        HisaabTextField(
            value = viewModel.query.value,
            onValueChange = viewModel::setQuery,
            placeholder = { Text("Search name, note or amount", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            trailingIcon = {
                if (viewModel.query.value.isNotEmpty()) {
                    IconButton(onClick = { viewModel.setQuery("") }) { Icon(Icons.Outlined.Close, contentDescription = "Clear search") }
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )

        FilterBar(ui, viewModel, onCategories = { categorySheet = true })

        ui.totals?.let { totals ->
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val c = HisaabThemeExt.colors
                TotalTile("Spent", totals.netSpent, MaterialTheme.colorScheme.run { TonePair(primaryContainer, onPrimaryContainer) }, Modifier.weight(1f))
                TotalTile("Income", totals.income, c.incomeTone, Modifier.weight(1f))
            }
            val count = if (ui.items.size == 1) "1 transaction" else "${ui.items.size} transactions"
            Text(
                count + if (totals.invested.isZero) "" else " · ${MoneyFormat.format(totals.invested)} invested",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
            )
        }

        if (ui.items.isEmpty()) {
            EmptyState(
                icon = Icons.Outlined.SearchOff,
                title = "No matches",
                message = "Try a different search or clear the filters.",
                action = { TextButton(onClick = viewModel::clearFilters) { Text("Clear filters") } },
            )
            return@Column
        }

        TransactionList(ui, onOpen, onMonth, onOpenGroup)
    }

    if (categorySheet) {
        CategoryFilterSheet(
            categories = ui.categories,
            selected = ui.filter.categoryIds,
            onApply = viewModel::setCategories,
            onDismiss = { categorySheet = false },
        )
    }
}

@Composable
private fun FilterBar(ui: TransactionsUiState, viewModel: TransactionsViewModel, onCategories: () -> Unit) {
    var periodMenu by remember { mutableStateOf(false) }
    var typeMenu by remember { mutableStateOf(false) }
    var accountMenu by remember { mutableStateOf(false) }
    var groupMenu by remember { mutableStateOf(false) }
    val f = ui.filter
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box {
            HisaabChip(
                selected = f.period != PeriodFilter.ALL,
                onClick = { periodMenu = true },
                label = { Text(f.period.label) },
                trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, contentDescription = null) },
            )
            DropdownMenu(expanded = periodMenu, onDismissRequest = { periodMenu = false }) {
                PeriodFilter.entries.forEach { p ->
                    DropdownMenuItem(
                        text = { Text(p.label) },
                        trailingIcon = { if (f.period == p) Icon(Icons.Rounded.Check, contentDescription = "Selected") },
                        onClick = { viewModel.setPeriod(p); periodMenu = false },
                    )
                }
            }
        }
        Box {
            HisaabChip(
                selected = f.types.isNotEmpty(),
                onClick = { typeMenu = true },
                label = { Text(if (f.types.isEmpty()) "Type" else f.types.joinToString { it.label }) },
                trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, contentDescription = null) },
            )
            DropdownMenu(expanded = typeMenu, onDismissRequest = { typeMenu = false }) {
                (EditableTypes + TxnType.EXCLUDED).forEach { type ->
                    DropdownMenuItem(
                        text = { Text(type.label) },
                        leadingIcon = { Checkbox(checked = type in f.types, onCheckedChange = null) },
                        onClick = { viewModel.toggleType(type) },
                    )
                }
            }
        }
        HisaabChip(
            selected = f.categoryIds.isNotEmpty(),
            onClick = onCategories,
            label = {
                Text(
                    when (f.categoryIds.size) {
                        0 -> "Category"
                        1 -> ui.lookups.category(f.categoryIds.first())?.name ?: "1 category"
                        else -> "${f.categoryIds.size} categories"
                    },
                )
            },
            trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, contentDescription = null) },
        )
        if (ui.accounts.isNotEmpty()) {
            Box {
                HisaabChip(
                    selected = f.accountIds.isNotEmpty(),
                    onClick = { accountMenu = true },
                    label = {
                        Text(
                            when (f.accountIds.size) {
                                0 -> "Account"
                                1 -> ui.lookups.account(f.accountIds.first())?.name ?: "1 account"
                                else -> "${f.accountIds.size} accounts"
                            },
                        )
                    },
                    trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, contentDescription = null) },
                )
                DropdownMenu(expanded = accountMenu, onDismissRequest = { accountMenu = false }) {
                    ui.accounts.forEach { a ->
                        DropdownMenuItem(
                            text = { Text(a.name) },
                            leadingIcon = { Checkbox(checked = a.id in f.accountIds, onCheckedChange = null) },
                            onClick = { viewModel.toggleAccount(a.id) },
                        )
                    }
                }
            }
        }
        if (ui.groups.isNotEmpty()) {
            Box {
                HisaabChip(
                    selected = f.groupIds.isNotEmpty(),
                    onClick = { groupMenu = true },
                    label = {
                        Text(
                            when (f.groupIds.size) {
                                0 -> "Group"
                                1 -> ui.lookups.group(f.groupIds.first())?.name ?: "1 group"
                                else -> "${f.groupIds.size} groups"
                            },
                        )
                    },
                    trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, contentDescription = null) },
                )
                DropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                    ui.groups.forEach { g ->
                        DropdownMenuItem(
                            text = { Text(g.name + if (g.isArchived) " (archived)" else "") },
                            leadingIcon = { Checkbox(checked = g.id in f.groupIds, onCheckedChange = null) },
                            onClick = { viewModel.toggleGroup(g.id) },
                        )
                    }
                }
            }
        }
        HisaabChip(
            selected = TxnStatus.UNVERIFIED in f.statuses,
            onClick = viewModel::toggleUnconfirmed,
            label = { Text("Needs confirming") },
        )
        if (f.isActive) {
            TextButton(onClick = viewModel::clearFilters) { Text("Clear") }
        }
    }
}

@Composable
private fun TransactionList(
    ui: TransactionsUiState,
    onOpen: (Long) -> Unit,
    onMonth: (java.time.YearMonth) -> Unit,
    onOpenGroup: (Long) -> Unit,
) {
    val byDate = ui.filter.sort == TxnSort.NEWEST || ui.filter.sort == TxnSort.OLDEST
    // Groups start collapsed; ids of the ones opened in place survive rotation.
    var expanded by rememberSaveable { mutableStateOf(LongArray(0)) }
    fun toggle(id: Long) {
        expanded = if (id in expanded) expanded.filter { it != id }.toLongArray() else expanded + id
    }
    // Rows inside an open group don't repeat the group's name.
    val memberLookups = remember(ui.lookups) { ui.lookups.copy(groups = emptyMap()) }
    val investmentIds = remember(ui.categories) { ui.categories.investmentIds() }

    // The entries of one day (or the whole list when sorted by amount) share a card, open groups' rows included.
    fun LazyListScope.card(entries: List<ListEntry>, caption: (Transaction) -> String) {
        val rows = buildList<Pair<Any, @Composable () -> Unit>> {
            entries.forEach { e ->
                when (e) {
                    is ListEntry.Single -> add(e.transaction.id to {
                        val t = e.transaction
                        TransactionRow(t, ui.lookups, onClick = { onOpen(t.id) }, trailingCaption = caption(t))
                    })
                    is ListEntry.Group -> {
                        val group = ui.lookups.group(e.groupId) ?: return@forEach
                        val open = e.groupId in expanded
                        add(e.key to {
                            GroupListRow(group, e.items, open, investmentIds, onToggle = { toggle(e.groupId) }, onOpen = { onOpenGroup(e.groupId) })
                        })
                        if (open) e.items.forEach { t ->
                            add(t.id to {
                                TransactionRow(
                                    t, memberLookups, onClick = { onOpen(t.id) },
                                    modifier = Modifier.padding(start = 20.dp),
                                    trailingCaption = if (byDate) Dates.day(t.occurredAt.atZone(t.zoneId).toLocalDate(), ui.today) else caption(t),
                                )
                            })
                        }
                    }
                }
            }
        }
        cardItems(rows, key = { it.first }) { it.second() }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = floatingBarSpace)) {
        if (byDate) {
            // Month headers once the list goes beyond the current month, e.g. after scanning older messages.
            // A group sits under the date of its first transaction in list order (its newest when newest first).
            val byMonth = ui.entries.groupBy { java.time.YearMonth.from(it.anchor.occurredAt.atZone(it.anchor.zoneId)) }
            val showMonths = byMonth.keys.any { it != java.time.YearMonth.from(ui.today) }
            byMonth.forEach { (month, monthEntries) ->
                val count = monthEntries.sumOf { if (it is ListEntry.Group) it.items.size else 1 }
                if (showMonths) item(key = "m$month") { MonthHeader(month, count, onClick = { onMonth(month) }) }
                val byDay = monthEntries.groupBy { it.anchor.occurredAt.atZone(it.anchor.zoneId).toLocalDate() }
                byDay.forEach { (day, list) ->
                    item(key = "h$day") {
                        val items = list.flatMap { e -> when (e) { is ListEntry.Single -> listOf(e.transaction); is ListEntry.Group -> e.items } }
                        DayHeader(day, ui.today, listSpend(items, investmentIds))
                    }
                    card(list) { t -> Dates.time(t.occurredAt.atZone(t.zoneId).toLocalTime()) }
                }
            }
        } else {
            card(ui.entries) { t -> Dates.day(t.occurredAt.atZone(t.zoneId).toLocalDate(), ui.today) }
        }
    }
}

/** Tapping opens that month's summary (totals, categories, daily chart). */
@Composable
private fun MonthHeader(month: java.time.YearMonth, count: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = "Open ${Dates.month(month)} summary", onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(start = 20.dp, end = 12.dp, top = 20.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(Dates.month(month), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Text(
            if (count == 1) "1 transaction" else "$count transactions",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Icon(
            androidx.compose.material.icons.Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DayHeader(day: LocalDate, today: LocalDate, spent: Money) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 8.dp)) {
        SectionLabel(Dates.day(day, today), Modifier.weight(1f))
        if (!spent.isZero) {
            Text(MoneyFormat.format(spent), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun TotalTile(label: String, amount: Money, tone: TonePair, modifier: Modifier) {
    HisaabTile(modifier, tone.container, tone.content, PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        FigureText(MoneyFormat.format(amount), MaterialTheme.typography.titleLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryFilterSheet(
    categories: List<Category>,
    selected: Set<Long>,
    onApply: (Set<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    var picked by remember { mutableStateOf(selected) }
    ModalBottomSheet(onDismissRequest = { onApply(picked); onDismiss() }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Categories", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { picked = emptySet() }) { Text("Clear") }
            TextButton(onClick = { onApply(picked); onDismiss() }) { Text("Done") }
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            CategoryKind.entries.forEach { kind ->
                val ofKind = categories.filter { it.kind == kind }
                val parents = ofKind.filter { it.parentId == null }
                item(key = "k$kind") {
                    SectionLabel(
                        if (kind == CategoryKind.EXPENSE) "Spending" else "Income",
                        Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
                parents.forEach { p ->
                    item(key = p.id) { CategoryCheckRow(p, p.id in picked, indent = false) { picked = picked.toggle(p.id) } }
                    ofKind.filter { it.parentId == p.id }.forEach { child ->
                        item(key = child.id) { CategoryCheckRow(child, child.id in picked, indent = true) { picked = picked.toggle(child.id) } }
                    }
                }
            }
        }
    }
}

private fun Set<Long>.toggle(id: Long) = if (id in this) this - id else this + id

@Composable
private fun CategoryCheckRow(c: Category, checked: Boolean, indent: Boolean, onToggle: () -> Unit) {
    val tone = tonePair(c.color)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(start = if (indent) 52.dp else 20.dp, end = 20.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(AppIcons.forKey(c.icon), contentDescription = null, tint = tone.content, modifier = Modifier.size(20.dp))
        Text(c.name + if (c.isArchived) " (archived)" else "", modifier = Modifier.weight(1f))
        Checkbox(checked = checked, onCheckedChange = null)
    }
}
