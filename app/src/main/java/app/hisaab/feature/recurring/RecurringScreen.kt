package app.hisaab.feature.recurring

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
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import app.hisaab.core.model.Category
import app.hisaab.core.model.RecurringRule
import app.hisaab.core.ui.CategoryBadge
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.SectionLabel
import app.hisaab.core.ui.signedAmount
import app.hisaab.data.repository.RecurringRepository
import app.hisaab.domain.recurring.RecurringSchedule
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.schedule.MonthlyTasks
import kotlinx.coroutines.launch
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Clock
import java.time.YearMonth
import javax.inject.Inject

data class RecurringRow(val rule: RecurringRule, val category: Category?, val status: String)

@HiltViewModel
class RecurringViewModel @Inject constructor(
    private val repo: RecurringRepository,
    categories: CategoryRepository,
    private val tasks: MonthlyTasks,
    private val clock: Clock,
) : ViewModel() {
    /** Null while loading. */
    val rows: StateFlow<List<RecurringRow>?> = combine(repo.observeRules(), categories.observeAll()) { rules, cats ->
        val byId = cats.associateBy { it.id }
        rules.map { RecurringRow(it, byId[it.categoryId], statusLine(it)) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun statusLine(rule: RecurringRule): String {
        val schedule = "Every month on the ${dayLabel(rule.dayOfMonth)}"
        val next = RecurringSchedule.nextDue(rule, clock.zone)
        return when {
            rule.isPaused -> "$schedule · paused"
            next == null -> "$schedule · ended"
            else -> "$schedule · next ${Dates.day(next.toLocalDate(), java.time.LocalDate.now(clock))}"
        }
    }

    fun thisMonth(): YearMonth = YearMonth.now(clock)

    /** Resuming skips the months due while paused; the alarm then moves to the next due date. */
    fun setPaused(id: Long, paused: Boolean) = viewModelScope.launch {
        repo.setPaused(id, paused)
        runCatching { tasks.run(notify = false) }
    }
}

/** "5th", "22nd", or "last day" for 31 (which falls on the last day of shorter months). */
fun dayLabel(day: Int): String = when {
    day == 31 -> "last day"
    day in 11..13 -> "${day}th"
    day % 10 == 1 -> "${day}st"
    day % 10 == 2 -> "${day}nd"
    day % 10 == 3 -> "${day}rd"
    else -> "${day}th"
}

@Composable
fun RecurringScreen(onBack: () -> Unit, onEdit: (Long) -> Unit, viewModel: RecurringViewModel = hiltViewModel()) {
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { HisaabTopBar("Recurring", onBack) },
        floatingActionButton = {
            AddFab("New recurring", onClick = { onEdit(0) })
        },
    ) { padding ->
        val list = rows ?: return@Scaffold
        if (list.isEmpty()) {
            Column(Modifier.padding(padding).fillMaxSize()) {
                EmptyState(
                    icon = Icons.Outlined.EventRepeat,
                    title = "Nothing recurring yet",
                    message = "Add an EMI, SIP, rent or salary once and it's logged every month on its day. " +
                        "You can also open a transaction and choose \"Make recurring\".",
                )
            }
            return@Scaffold
        }
        val month = viewModel.thisMonth()
        val (expenses, incomes) = list.partition { it.rule.type == app.hisaab.core.model.TxnType.EXPENSE }
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            listOf("Expenses" to expenses, "Income" to incomes).filter { it.second.isNotEmpty() }.forEach { (title, section) ->
                item(key = title) { SectionLabel(title, Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp)) }
                cardItems(section, key = { it.rule.id }) { r ->
                    RecurringRuleRow(r, month, onPause = { viewModel.setPaused(r.rule.id, !r.rule.isPaused) }) { onEdit(r.rule.id) }
                }
            }
        }
    }
}

@Composable
private fun RecurringRuleRow(row: RecurringRow, month: YearMonth, onPause: () -> Unit, onClick: () -> Unit) {
    val rule = row.rule
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        CategoryBadge(row.category, rule.type)
        Column(Modifier.weight(1f)) {
            Text(rule.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                row.status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        rule.amountFor(month)?.let {
            val amount = signedAmount(rule.type, it, rule.currency, muted = rule.isPaused)
            Text(amount.text, style = MaterialTheme.typography.titleSmall, color = amount.color)
        }
        IconButton(onClick = onPause) {
            Icon(
                if (rule.isPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                contentDescription = if (rule.isPaused) "Resume ${rule.name}" else "Pause ${rule.name}",
            )
        }
    }
}
