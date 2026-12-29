package app.hisaab.feature.budgets

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.ui.charts.ShareBar
import app.hisaab.domain.budgets.BudgetLevel
import app.hisaab.domain.budgets.BudgetStatus
import app.hisaab.feature.insights.money

@Composable
fun budgetColor(level: BudgetLevel): Color = when (level) {
    BudgetLevel.ON_TRACK -> MaterialTheme.colorScheme.primary
    BudgetLevel.ALMOST -> HisaabThemeExt.colors.warningTone.content
    BudgetLevel.REACHED -> HisaabThemeExt.colors.expenseTone.content
}

/** "₹4,200 left", or the state in words once nothing is. */
fun leftText(status: BudgetStatus): String = if (status.left.isPositive) "${money(status.left)} left" else status.label

/** Progress bar with "₹3,800 of ₹5,000 · Almost used" under it. */
@Composable
fun BudgetProgress(status: BudgetStatus) {
    ShareBar((status.pct / 100f).coerceAtMost(1f), budgetColor(status.level), Modifier.padding(vertical = 4.dp))
    Text(
        "${money(status.spent)} of ${money(status.budget.limit)} · ${status.label}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
