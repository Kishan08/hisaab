package app.hisaab.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.hisaab.core.designsystem.theme.CategoryTone
import app.hisaab.core.designsystem.theme.HisaabThemeExt

// Colour and icon choosers shared by the category and group editors.

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColourPicker(selected: String, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel("Colour")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CategoryTone.entries.forEach { tone ->
                val pair = HisaabThemeExt.colors.tone(tone)
                val isSelected = selected == tone.name
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(pair.container)
                        .border(
                            BorderStroke(if (isSelected) 3.dp else 1.dp, if (isSelected) pair.content else pair.content.copy(alpha = 0.3f)),
                            CircleShape,
                        )
                        .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onPick(tone.name) })
                        .semantics { contentDescription = tone.name.lowercase().replaceFirstChar { it.uppercase() } },
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) Icon(Icons.Rounded.Check, contentDescription = null, tint = pair.content, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IconPicker(selected: String, color: String, keys: List<String> = AppIcons.all.map { it.first }, onPick: (String) -> Unit) {
    val preview = tonePair(color)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel("Icon")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            keys.forEach { key ->
                val isSelected = selected == key
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isSelected) preview.container else MaterialTheme.colorScheme.surfaceContainer)
                        .border(
                            BorderStroke(2.dp, if (isSelected) preview.content else MaterialTheme.colorScheme.surfaceContainer),
                            RoundedCornerShape(14.dp),
                        )
                        .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onPick(key) })
                        .semantics { contentDescription = key.replace('_', ' ') },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        AppIcons.forKey(key),
                        contentDescription = null,
                        tint = if (isSelected) preview.content else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
