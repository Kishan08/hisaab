package app.hisaab.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import app.hisaab.core.designsystem.component.HisaabTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.hisaab.core.designsystem.component.IconBadge

/** One choice in a [PickerSheet]. A null [id] means "None". */
data class PickerItem(val id: Long?, val name: String, val icon: String, val color: String)

data class PickerSection(val title: String?, val items: List<PickerItem>)

/** Items whose name contains [query]; a section named after its first item (a parent) is kept whole when that matches. */
fun List<PickerSection>.matching(query: String): List<PickerSection> {
    val q = query.trim()
    if (q.isEmpty()) return this
    return mapNotNull { s ->
        if (s.title == s.items.firstOrNull()?.name && s.title.orEmpty().contains(q, ignoreCase = true)) s
        else s.copy(items = s.items.filter { it.name.contains(q, ignoreCase = true) }).takeIf { it.items.isNotEmpty() }
    }
}

/** Bottom sheet with search and an icon grid, for choosing one item. [action] sits beside the title. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickerSheet(
    title: String,
    sections: List<PickerSection>,
    selectedId: Long?,
    onPick: (Long?) -> Unit,
    onDismiss: () -> Unit,
    action: @Composable () -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = sections.matching(query)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            action()
        }
        HisaabTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search") },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            trailingIcon = clearButton(query, "Clear search") { query = "" },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        )
        LazyVerticalGrid(
            // Wider cells with large text, so names don't break inside a word.
            columns = GridCells.Adaptive(96.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            shown.forEach { s ->
                if (s.title != null) {
                    item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel(s.title, Modifier.padding(top = 8.dp)) }
                }
                items(s.items) { PickerCell(it, selected = it.id == selectedId, onClick = { onPick(it.id) }) }
            }
            if (shown.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "Nothing matches “${query.trim()}”",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PickerCell(item: PickerItem, selected: Boolean, onClick: () -> Unit) {
    val tone = tonePair(item.color)
    Surface(
        selected = selected,
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.semantics { role = Role.RadioButton },
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 92.dp).padding(horizontal = 4.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconBadge(AppIcons.forKey(item.icon), tone.container, tone.content)
            Text(
                item.name,
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Trailing "clear" icon for a text field; null while the field is empty. */
fun clearButton(text: String, label: String, onClear: () -> Unit): (@Composable () -> Unit)? =
    if (text.isEmpty()) null else {
        { IconButton(onClick = onClear) { Icon(Icons.Rounded.Close, contentDescription = label) } }
    }
