package app.hisaab.feature.groups

import app.hisaab.core.designsystem.component.AddFab
import app.hisaab.core.designsystem.component.cardItems
import app.hisaab.core.designsystem.component.CardSlice
import app.hisaab.core.designsystem.component.HeroTile
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.EmptyState
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.TxnGroup
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.SectionLabel
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.domain.repository.TxnGroupRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import app.hisaab.core.model.investmentIds
import javax.inject.Inject

data class GroupRowData(val group: TxnGroup, val count: Int, val spend: Money, val dates: String)

@HiltViewModel
class GroupsViewModel @Inject constructor(
    groups: TxnGroupRepository,
    transactions: TransactionRepository,
    categories: app.hisaab.domain.repository.CategoryRepository,
) : ViewModel() {
    val rows: StateFlow<List<GroupRowData>?> = combine(groups.observeAll(), transactions.observeAll(), categories.observeAll()) { gs, all, cats ->
        val investmentIds = cats.investmentIds()
        val byGroup = all.filter { it.groupId != null }.groupBy { it.groupId }
        gs.map { g ->
            val items = byGroup[g.id].orEmpty()
            GroupRowData(g, items.size, listSpend(items, investmentIds), dateSpan(items))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun GroupsScreen(
    onBack: () -> Unit,
    onOpen: (Long) -> Unit,
    onNew: () -> Unit,
    viewModel: GroupsViewModel = hiltViewModel(),
) {
    val rows by viewModel.rows.collectAsStateWithLifecycle()

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { HisaabTopBar("Groups", onBack) },
        floatingActionButton = {
            AddFab("New group", onClick = onNew)
        },
    ) { padding ->
        val list = rows ?: return@Scaffold
        if (list.isEmpty()) {
            Column(Modifier.padding(padding).fillMaxSize()) {
                EmptyState(
                    icon = Icons.Outlined.Folder,
                    title = "No groups yet",
                    message = "Use a group to keep related transactions together, like one shopping trip or one card bill. " +
                        "Each transaction keeps its own category.",
                )
            }
            return@Scaffold
        }
        val active = list.filter { !it.group.isArchived }
        val archived = list.filter { it.group.isArchived }
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp)) {
            cardItems(active, key = { it.group.id }) { r -> GroupManageRow(r, onClick = { onOpen(r.group.id) }) }
            if (archived.isNotEmpty()) {
                item(key = "archived") {
                    SectionLabel("Archived", Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp))
                }
                cardItems(archived, key = { it.group.id }) { r -> GroupManageRow(r, onClick = { onOpen(r.group.id) }) }
            }
        }
    }
}

@Composable
private fun GroupManageRow(r: GroupRowData, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick, onClickLabel = "Open")
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GroupBadge(r.group, size = 40)
        Column(Modifier.weight(1f)) {
            Text(r.group.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(if (r.count == 1) "1 item" else "${r.count} items", r.dates).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!r.spend.isZero) Text(MoneyFormat.format(r.spend), style = MaterialTheme.typography.titleSmall)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
