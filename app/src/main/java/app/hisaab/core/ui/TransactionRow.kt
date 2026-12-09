package app.hisaab.core.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.model.Account
import app.hisaab.core.model.Category
import app.hisaab.core.model.TxnGroup
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType

/** Category, account and group names by id, so rows can be drawn without extra queries. */
data class Lookups(
    val categories: Map<Long, Category> = emptyMap(),
    val accounts: Map<Long, Account> = emptyMap(),
    /** Empty where the group is already shown around the row (inside an expanded group). */
    val groups: Map<Long, TxnGroup> = emptyMap(),
) {
    fun category(id: Long?) = id?.let(categories::get)
    fun account(id: Long?) = id?.let(accounts::get)
    fun group(id: Long?) = id?.let(groups::get)

    /** "Food & dining" or "Food & dining › Cafes" for subcategories. */
    fun categoryPath(id: Long?): String? {
        val c = category(id) ?: return null
        val parent = category(c.parentId)
        return if (parent != null) "${parent.name} › ${c.name}" else c.name
    }

    fun title(t: Transaction): String = when (t.type) {
        TxnType.TRANSFER -> "Transfer"
        else -> t.merchant ?: category(t.categoryId)?.name ?: t.type.label
    }

    fun subtitle(t: Transaction): String = when (t.type) {
        TxnType.TRANSFER -> listOfNotNull(
            "${account(t.accountId)?.name ?: "?"} → ${account(t.toAccountId)?.name ?: "?"}",
            group(t.groupId)?.name,
        ).joinToString(" · ")
        else -> listOfNotNull(
            if (t.merchant != null) category(t.categoryId)?.name else null,
            if (t.type == TxnType.REFUND) "Refund" else null,
            if (t.type == TxnType.EXCLUDED) "Not counted" else null,
            account(t.accountId)?.name,
            group(t.groupId)?.name,
        ).joinToString(" · ").ifEmpty { t.type.label }
    }

    companion object {
        fun of(categories: List<Category>, accounts: List<Account>, groups: List<TxnGroup> = emptyList()) =
            Lookups(categories.associateBy { it.id }, accounts.associateBy { it.id }, groups.associateBy { it.id })
    }
}

@Composable
fun TransactionRow(
    t: Transaction,
    lookups: Lookups,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingCaption: String? = null,
) {
    val muted = t.status == TxnStatus.IGNORED || t.type == TxnType.EXCLUDED
    val amount = signedAmount(t.type, t.amount, t.currency, muted)
    val title = lookups.title(t)
    val subtitle = lookups.subtitle(t)
    val c = HisaabThemeExt.colors
    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClick = onClick, onClickLabel = "Open details")
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CategoryBadge(lookups.category(t.categoryId), t.type)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            when (t.status) {
                TxnStatus.UNVERIFIED -> Tag(
                    if (t.isPendingDuplicate) "Already logged?" else "Needs confirming",
                    c.warningTone.container,
                    c.warningTone.content,
                    Modifier.padding(top = 2.dp),
                )
                TxnStatus.IGNORED -> Tag("Ignored", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant, Modifier.padding(top = 2.dp))
                TxnStatus.VERIFIED -> if (t.recurringRuleId != null) {
                    val tone = c.tone(app.hisaab.core.designsystem.theme.CategoryTone.GREEN)
                    Tag("Recurring", tone.container, tone.content, Modifier.padding(top = 2.dp))
                }
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                amount.text,
                style = MaterialTheme.typography.titleSmall,
                color = amount.color,
                textDecoration = if (muted) TextDecoration.LineThrough else null,
                modifier = Modifier.clearAndSetSemantics {
                    contentDescription = when (t.type) {
                        TxnType.EXPENSE -> "spent ${amount.text.removePrefix("-")}"
                        TxnType.INCOME -> "received ${amount.text.removePrefix("+")}"
                        TxnType.REFUND -> "refund ${amount.text.removePrefix("+")}"
                        else -> amount.text
                    }
                },
            )
            if (trailingCaption != null) {
                Text(trailingCaption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
