package app.hisaab.feature.groups

import androidx.compose.material3.Surface
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import app.hisaab.core.designsystem.component.HisaabTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.hisaab.core.designsystem.component.IconBadge
import app.hisaab.core.designsystem.theme.CategoryTone
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.Transaction
import app.hisaab.domain.transactions.Totals
import app.hisaab.core.model.TxnGroup
import app.hisaab.core.ui.ColourPicker
import app.hisaab.core.ui.IconPicker
import app.hisaab.core.ui.AppIcons
import app.hisaab.core.ui.PickerItem
import app.hisaab.core.ui.PickerSection
import app.hisaab.core.ui.PickerSheet
import app.hisaab.core.ui.tonePair
import java.time.format.DateTimeFormatter
import java.util.Locale

const val DEFAULT_GROUP_ICON = "folder"
val DefaultGroupColor: String = CategoryTone.BLUE.name

private val featuredGroupIcons = listOf(
    "folder", "local_mall", "shopping_bag", "local_grocery_store", "credit_card", "event", "luggage", "flight",
)

/** Icons offered for groups: shopping, cards and trips first, then the rest of the category set. */
val GroupIconKeys: List<String> = featuredGroupIcons + AppIcons.all.map { it.first }.filter { it !in featuredGroupIcons }

@Composable
fun GroupBadge(group: TxnGroup?, modifier: Modifier = Modifier, size: Int = 42) {
    val tone = tonePair(group?.color ?: DefaultGroupColor)
    IconBadge(AppIcons.forKey(group?.icon ?: DEFAULT_GROUP_ICON), tone.container, tone.content, modifier, size)
}

/**
 * Confirmed spending after refunds, the same figure the group page and the totals above the list use. Rows in
 * [investmentIds] are saving, not spending.
 */
fun listSpend(items: List<Transaction>, investmentIds: Set<Long>): Money = Totals.of(items, investmentIds).netSpent

private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** "12 Nov" or "12 Nov – 14 Nov". */
fun dateSpan(items: List<Transaction>): String {
    val dates = items.map { it.occurredAt.atZone(it.zoneId).toLocalDate() }
    val first = dates.minOrNull() ?: return ""
    val last = dates.max()
    return if (first == last) first.format(shortDay) else "${first.format(shortDay)} – ${last.format(shortDay)}"
}

/** The collapsed group row in the Activity list. Tapping toggles it; the arrow opens the group. */
@Composable
fun GroupListRow(
    group: TxnGroup,
    items: List<Transaction>,
    expanded: Boolean,
    investmentIds: Set<Long>,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    val spend = listSpend(items, investmentIds)
    val n = items.size
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = if (expanded) "Collapse" else "Expand", onClick = onToggle)
            .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GroupBadge(group)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(group.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(if (n == 1) "1 item" else "$n items", dateSpan(items)).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!spend.isZero) {
                Text("-" + MoneyFormat.format(spend), style = MaterialTheme.typography.titleSmall)
            }
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp).size(20.dp),
            )
        }
        IconButton(onClick = onOpen) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Open ${group.name}")
        }
    }
}

/** Optional group choice in the transaction editor: one row that opens a sheet with None, the groups and "New group". */
@Composable
fun GroupPicker(groups: List<TxnGroup>, selectedId: Long?, onSelect: (Long?) -> Unit, onNew: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val selected = groups.firstOrNull { it.id == selectedId }
    fun name(g: TxnGroup) = g.name + if (g.isArchived) " (archived)" else ""
    Surface(onClick = { open = true }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GroupBadge(selected, size = 32)
            Text(
                "Group: ${selected?.let(::name) ?: "None"}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.Rounded.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (open) {
        val none = PickerItem(null, "None", "none", CategoryTone.SLATE.name)
        PickerSheet(
            title = "Choose a group",
            sections = listOf(PickerSection(null, listOf(none) + groups.map { PickerItem(it.id, name(it), it.icon, it.color) })),
            selectedId = selectedId,
            onPick = { onSelect(it); open = false },
            onDismiss = { open = false },
            action = {
                TextButton(onClick = { open = false; onNew() }) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.padding(end = 6.dp).size(18.dp))
                    Text("New group")
                }
            },
        )
    }
}

/** Quick "New group" from the editor: name, colour and icon in one dialog. */
@Composable
fun NewGroupDialog(error: String?, onCreate: (name: String, icon: String, color: String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var icon by rememberSaveable { mutableStateOf(DEFAULT_GROUP_ICON) }
    var color by rememberSaveable { mutableStateOf(DefaultGroupColor) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New group") },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                HisaabTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text("Name") },
                    placeholder = { Text("e.g. DMart 14 Nov") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                ColourPicker(color) { color = it }
                IconPicker(icon, color, GroupIconKeys) { icon = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(name, icon, color) }, enabled = name.isNotBlank()) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
