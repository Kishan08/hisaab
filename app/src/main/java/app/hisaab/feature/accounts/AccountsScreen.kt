package app.hisaab.feature.accounts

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
import androidx.compose.material.icons.outlined.AccountBalance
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.EmptyState
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.designsystem.component.IconBadge
import app.hisaab.core.designsystem.theme.AmountLarge
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.model.Account
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.sum
import app.hisaab.core.ui.AppIcons
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.SectionLabel
import app.hisaab.core.ui.label
import app.hisaab.core.ui.tonePair
import app.hisaab.domain.repository.AccountRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class AccountWithBalance(val account: Account, val balance: Money)

data class AccountsUiState(
    val loading: Boolean = true,
    val active: List<AccountWithBalance> = emptyList(),
    val archived: List<AccountWithBalance> = emptyList(),
) {
    /** Net position across active accounts in the default currency; credit card dues count as negative. */
    val total: Money get() = active.filter { it.account.currency == MoneyFormat.DEFAULT_CURRENCY }.map { it.balance }.sum()
}

@HiltViewModel
class AccountsViewModel @Inject constructor(repo: AccountRepository) : ViewModel() {
    val state: StateFlow<AccountsUiState> = combine(
        repo.observeAll(includeArchived = true),
        repo.observeBalances(includeArchived = true),
    ) { accounts, balances ->
        val byId = balances.associate { it.accountId to it.balance }
        val rows = accounts.map { AccountWithBalance(it, byId[it.id] ?: it.openingBalance) }
        AccountsUiState(false, rows.filter { !it.account.isArchived }, rows.filter { it.account.isArchived })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountsUiState())
}

@Composable
fun AccountsScreen(onBack: () -> Unit, onEdit: (Long) -> Unit, viewModel: AccountsViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { HisaabTopBar("Accounts", onBack) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { onEdit(0) },
                icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                text = { Text("New account") },
            )
        },
    ) { padding ->
        if (ui.loading) return@Scaffold
        if (ui.active.isEmpty() && ui.archived.isEmpty()) {
            EmptyState(
                icon = Icons.Outlined.AccountBalance,
                title = "No accounts yet",
                message = "Add your bank accounts, cards, wallets and cash to track balances and transfers. Accounts are optional.",
                modifier = Modifier.padding(padding),
            )
            return@Scaffold
        }
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                HisaabTile(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("Total across accounts", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(MoneyFormat.format(ui.total), style = AmountLarge, color = if (ui.total.isNegative) HisaabThemeExt.colors.expense else MaterialTheme.colorScheme.onSurface)
                    Text(
                        "Opening balances plus confirmed transactions. Credit card dues count as negative.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(ui.active, key = { it.account.id }) { AccountRow(it, onClick = { onEdit(it.account.id) }) }
            if (ui.archived.isNotEmpty()) {
                item { SectionLabel("Archived", Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp)) }
                items(ui.archived, key = { it.account.id }) { AccountRow(it, onClick = { onEdit(it.account.id) }) }
            }
        }
    }
}

@Composable
private fun AccountRow(row: AccountWithBalance, onClick: () -> Unit) {
    val a = row.account
    val tone = tonePair(a.color)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick, onClickLabel = "Edit").padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconBadge(AppIcons.forAccountType(a.type), tone.container, tone.content)
        Column(Modifier.weight(1f)) {
            Text(a.name, style = MaterialTheme.typography.titleSmall)
            Text(
                listOfNotNull(a.type.label, a.institution, a.maskLast4?.let { "••$it" }).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            MoneyFormat.format(row.balance, a.currency),
            style = MaterialTheme.typography.titleSmall,
            color = if (row.balance.isNegative) HisaabThemeExt.colors.expense else MaterialTheme.colorScheme.onSurface,
        )
    }
}
