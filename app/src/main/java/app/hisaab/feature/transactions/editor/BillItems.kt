package app.hisaab.feature.transactions.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import app.hisaab.core.designsystem.component.HisaabTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.model.BillLine
import app.hisaab.core.model.Category
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.ui.PickerSheet
import java.math.BigDecimal

/** The bill's items, each of which can have its own category. Tap one to change it, or select several to file together. */
@Composable
internal fun BillItems(
    form: TransactionForm,
    categories: List<Category>,
    onSet: (Int, BillLine) -> Unit,
    onRemove: (Int) -> Unit,
    onCategory: (Set<Int>, Long?) -> Unit,
) {
    // ADDING, or the place of the line being changed.
    var editing by remember { mutableStateOf<Int?>(null) }
    // Null when not selecting.
    var selected by remember { mutableStateOf<Set<Int>?>(null) }
    var pickCategory by remember { mutableStateOf(false) }
    val lines = form.lines
    fun name(id: Long?) = categories.firstOrNull { it.id == id }?.name

    if (lines.isEmpty()) {
        OutlinedButton(onClick = { editing = ADDING }, modifier = Modifier.fillMaxWidth()) { Text("Add items") }
    } else {
        HisaabTile(Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp)) {
            val chosen = selected
            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (chosen == null) "Items" else "${chosen.size} selected",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (chosen == null) {
                    TextButton(onClick = { selected = emptySet() }) { Text("Select") }
                    TextButton(onClick = { editing = ADDING }) { Text("Add") }
                } else {
                    TextButton(onClick = { selected = lines.indices.toSet() }) { Text("All") }
                    TextButton(onClick = { pickCategory = true }, enabled = chosen.isNotEmpty()) { Text("Set category") }
                    TextButton(onClick = { selected = null }) { Text("Done") }
                }
            }
            lines.forEachIndexed { i, line ->
                val action = if (chosen == null) {
                    Modifier.clickable(onClickLabel = "Change", role = Role.Button) { editing = i }
                } else {
                    Modifier.toggleable(i in chosen, role = Role.Checkbox) { on -> selected = if (on) chosen + i else chosen - i }
                }
                Row(
                    Modifier.fillMaxWidth().then(action).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (chosen != null) Checkbox(checked = i in chosen, onCheckedChange = null)
                    Column(Modifier.weight(1f)) {
                        Text(line.title(), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            name(line.categoryId) ?: "Same as expense" + name(form.categoryId)?.let { " ($it)" }.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (line.categoryId != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(MoneyFormat.format(line.amount, form.currency), style = MaterialTheme.typography.bodyLarge)
                }
            }
            difference(form)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }

    editing?.let { i ->
        LineDialog(
            line = lines.getOrNull(i),
            categories = categories,
            currency = form.currency,
            // Added at the end as it is now: a scan may have filled the list while the dialog was open.
            onSave = { onSet(if (i == ADDING) lines.size else i, it); editing = null },
            onRemove = { onRemove(i); editing = null },
            onDismiss = { editing = null },
        )
    }
    if (pickCategory) {
        LineCategoryPicker(categories, null, onPick = { onCategory(selected.orEmpty(), it); selected = null; pickCategory = false }, onDismiss = { pickCategory = false })
    }
}

private const val ADDING = -1

/** "Tea × 2". */
internal fun BillLine.title(): String {
    val count = quantityMilli?.takeIf { it != 1000L } ?: return name
    return "$name × ${BigDecimal.valueOf(count, 3).stripTrailingZeros().toPlainString()}"
}

private fun difference(form: TransactionForm): String? {
    val left = form.unexplained ?: return null
    val gap = MoneyFormat.format(if (left.minor < 0) -left else left, form.currency)
    return when {
        left == Money.ZERO -> null
        left.minor > 0 -> "$gap of the amount isn't in these items. It counts under the expense's own category."
        else -> "These items add up to $gap more than the amount. Check them against the bill."
    }
}

@Composable
private fun LineCategoryPicker(categories: List<Category>, current: Long?, onPick: (Long?) -> Unit, onDismiss: () -> Unit) {
    PickerSheet(
        title = "Category for the items",
        sections = categorySections(categories),
        selectedId = current,
        onPick = onPick,
        onDismiss = onDismiss,
        action = { TextButton(onClick = { onPick(null) }) { Text("Same as expense") } },
    )
}

@Composable
private fun LineDialog(
    line: BillLine?,
    categories: List<Category>,
    currency: String,
    onSave: (BillLine) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(line?.name.orEmpty()) }
    var amount by remember { mutableStateOf(line?.let { MoneyFormat.format(it.amount, currency, showSymbol = false).replace(",", "") }.orEmpty()) }
    var categoryId by remember { mutableStateOf(line?.categoryId) }
    var picking by remember { mutableStateOf(false) }

    // The sheet replaces the dialog while it's open, so there's never a window on top of a window.
    if (picking) {
        LineCategoryPicker(categories, categoryId, onPick = { categoryId = it; picking = false }, onDismiss = { picking = false })
        return
    }
    val parsed = parseLineAmount(amount, currency)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (line == null) "Add item" else "Change item") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HisaabTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text("Item") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                HisaabTextField(
                    value = amount,
                    onValueChange = { v -> amount = v.filter { it.isDigit() || it in ".,-" }.take(18) },
                    label = { Text("Amount") },
                    supportingText = { Text("Use a minus for a discount, e.g. -20") },
                    singleLine = true,
                    // Not Decimal: many keyboards leave the minus out of it.
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                )
                OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(categories.firstOrNull { it.id == categoryId }?.name ?: "Same category as expense")
                }
                if (line != null) {
                    TextButton(onClick = onRemove) { Text("Remove item", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && parsed != null,
                onClick = { onSave((line ?: BillLine(name, parsed!!)).copy(name = name.trim(), amount = parsed!!, categoryId = categoryId)) },
            ) { Text(if (line == null) "Add" else "Change") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Like an amount, but a leading minus is allowed. Null when it isn't one, is zero or is absurdly large. */
internal fun parseLineAmount(text: String, currency: String): Money? {
    val t = text.trim()
    val amount = MoneyFormat.parse(t.removePrefix("-"), currency)?.takeIf { it.minor in 1..BillLine.MAX_MINOR } ?: return null
    return if (t.startsWith("-")) -amount else amount
}
