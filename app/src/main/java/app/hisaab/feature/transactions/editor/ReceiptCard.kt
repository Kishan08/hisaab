package app.hisaab.feature.transactions.editor

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import app.hisaab.core.designsystem.component.ActionChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnSource
import app.hisaab.domain.receipt.ReceiptDraft
import app.hisaab.core.ui.Dates
import app.hisaab.domain.receipt.ReceiptWarning
import app.hisaab.domain.transactions.Recorded
import java.time.LocalDate

/** Shows the receipt next to what was read from it. [onAddItems] is offered when the payment is already recorded without items. The form below is filled in, but nothing is saved yet. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReceiptCard(receipt: ReceiptCheck, today: LocalDate, onAmount: (Money) -> Unit, onClose: () -> Unit, onAddItems: (() -> Unit)?) {
    var large by rememberSaveable { mutableStateOf(false) }
    HisaabTile(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (receipt.scanning) "Reading receipt…" else "Check these details",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = if (receipt.scanning) "Stop reading" else "Remove receipt") }
        }
        if (receipt.scanning) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(16.dp))
        }
        receipt.preview?.let { bitmap ->
            Image(
                bitmap.asImageBitmap(),
                contentDescription = "Receipt",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = if (large) 1200.dp else 200.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClickLabel = if (large) "Make smaller" else "Make larger") { large = !large },
            )
        }
        val draft = receipt.draft ?: return@HisaabTile
        problems(draft, receipt.duplicate, today).forEach {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        }
        if (onAddItems != null) {
            OutlinedButton(onClick = onAddItems, modifier = Modifier.padding(top = 8.dp)) { Text("Add the items to that expense") }
        }
        toComplete(draft)?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        }
        if (draft.amountOptions.isNotEmpty()) {
            Text(
                if (draft.amount == null) "Which amount is right?" else "If the amount is wrong, it may be:",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOfNotNull(draft.amount) + draft.amountOptions).forEach { amount ->
                    ActionChip(onClick = { onAmount(amount) }, label = { Text(MoneyFormat.format(amount)) })
                }
            }
        }
        Text(
            "Nothing is saved until you tap Save. The image isn't kept.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

private fun problems(draft: ReceiptDraft, duplicate: Recorded?, today: LocalDate): List<String> = listOfNotNull(
    when (draft.warning) {
        ReceiptWarning.FAILED -> "This payment looks failed."
        ReceiptWarning.PENDING -> "This payment looks pending."
        ReceiptWarning.RECEIVED -> "This looks like money you received, not an expense."
        null -> null
    },
    duplicate?.let { "You may already have this: ${it.described(today)}." },
)

/** One entry as below, or "10 entries in the group Corner Shop, ₹1,657 in all (Tue, 22 Dec)". */
internal fun Recorded.described(today: LocalDate): String {
    single?.let { return it.described(today) }
    val first = entries.first()
    val total = MoneyFormat.format(Money(entries.sumOf { it.amount.minor }), first.currency)
    val group = groupName?.let { " in the group $it" }.orEmpty()
    return "${entries.size} entries$group, $total in all (${Dates.day(first.occurredAt.atZone(first.zoneId).toLocalDate(), today)})"
}

/** "₹1,657 for Corner Shop (Tue, 22 Dec, from a bank SMS)". */
private fun Transaction.described(today: LocalDate): String {
    val name = merchant?.let { " for $it" }.orEmpty()
    val from = if (source == TxnSource.SMS) ", from a bank SMS" else ""
    return "${MoneyFormat.format(amount, currency)}$name (${Dates.day(occurredAt.atZone(zoneId).toLocalDate(), today)}$from)"
}

private fun toComplete(draft: ReceiptDraft): String? {
    val missing = listOfNotNull(
        "amount".takeIf { draft.amount == null && draft.amountOptions.isEmpty() },
        "date (set to now)".takeIf { draft.date == null },
        "name".takeIf { draft.merchant == null },
        "payment method".takeIf { draft.paymentMethod == null && !draft.someCard },
    )
    val card = if (draft.someCard) "Paid by card: choose debit or credit below." else null
    val list = if (missing.isEmpty()) null else "Not found: ${missing.joinToString(", ")}."
    return listOfNotNull(card, list).joinToString(" ").ifEmpty { null }
}
