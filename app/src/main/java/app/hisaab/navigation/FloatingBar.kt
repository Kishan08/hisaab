package app.hisaab.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val BarHeight = 64.dp
private val BarMargin = 12.dp

/** Space a page under the floating bar leaves at its end, so its last row can scroll clear of the bar. */
val floatingBarSpace: Dp
    @Composable get() = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + BarHeight + BarMargin * 2

/** The floating pill with the main pages and More, and the round Add button beside it. */
@Composable
fun FloatingBar(
    current: TopLevelDestination?,
    moreOpen: Boolean,
    onSelect: (TopLevelDestination) -> Unit,
    onMore: () -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = BarMargin).widthIn(max = 480.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(Modifier.weight(1f).height(BarHeight), shape = CircleShape, color = if (scheme.background.luminance() < 0.5f) scheme.surfaceContainerHigh else scheme.surfaceContainer, shadowElevation = 10.dp) {
            Row(Modifier.padding(6.dp).selectableGroup()) {
                TopLevelDestination.entries.forEach { top ->
                    val on = top == current && !moreOpen
                    BarItem(top.label, if (on) top.selectedIcon else top.unselectedIcon, on, Role.Tab, Modifier.weight(1f)) { onSelect(top) }
                }
                BarItem("More", Icons.Rounded.GridView, moreOpen, Role.Button, Modifier.weight(1f), onMore)
            }
        }
        Surface(onClick = onAdd, modifier = Modifier.size(BarHeight), shape = CircleShape, color = scheme.primary, contentColor = scheme.onPrimary, shadowElevation = 10.dp) {
            Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Add, contentDescription = "Add transaction", modifier = Modifier.size(30.dp))
            }
        }
    }
}

@Composable
private fun BarItem(label: String, icon: ImageVector, selected: Boolean, role: Role, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (selected) scheme.primaryContainer else scheme.primaryContainer.copy(alpha = 0f), label = "tab")
    val ink = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant
    Column(
        modifier.fillMaxHeight().clip(CircleShape).background(fill).selectable(selected = selected, role = role, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
        // The bar has a fixed height, so labels grow with font size only up to 1.2x.
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.2f))) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
