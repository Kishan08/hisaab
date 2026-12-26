package app.hisaab.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hisaab.core.designsystem.theme.TileShape
import app.hisaab.core.designsystem.theme.TonePair

/** True inside a tile, where fields and controls need a darker fill than on the page background. */
val LocalOnTile = staticCompositionLocalOf { false }

/** Colours of the one filled tile that leads a page: violet in light, deep violet in dark. */
val heroTone: TonePair
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.run {
        if (background.luminance() < 0.5f) TonePair(primaryContainer, onPrimaryContainer) else TonePair(primary, onPrimary)
    }

/** One line for an amount. It shrinks to fit rather than being cut, because part of an amount is a wrong amount. */
@Composable
fun FigureText(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = LocalContentColor.current) =
    BasicText(
        text,
        modifier,
        style = style.copy(color = color),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = style.fontSize),
    )

/** The tile that leads a page with its main figure. */
@Composable
fun HeroTile(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    HisaabTile(modifier.fillMaxWidth(), heroTone.container, heroTone.content, PaddingValues(20.dp), content = content)

/** White (light) / raised (dark) bento tile. */
@Composable
fun HisaabTile(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val inner: @Composable () -> Unit = {
        CompositionLocalProvider(LocalOnTile provides true) { Column(Modifier.padding(contentPadding), content = content) }
    }
    if (onClick != null) {
        Surface(onClick = onClick, modifier = modifier, shape = TileShape, color = containerColor, contentColor = contentColor, content = inner)
    } else {
        Surface(modifier = modifier, shape = TileShape, color = containerColor, contentColor = contentColor, content = inner)
    }
}

/** One row of a card that spans several rows of a lazy list. Only the ends are rounded, so the rows read as one tile. */
@Composable
fun CardSlice(first: Boolean, last: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val top = if (first) 28.dp else 0.dp
    val bottom = if (last) 28.dp else 0.dp
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(top, top, bottom, bottom),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        CompositionLocalProvider(LocalOnTile provides true) {
            Column(Modifier.padding(top = if (first) 6.dp else 0.dp, bottom = if (last) 6.dp else 0.dp), content = content)
        }
    }
}

/** [items] as rows of one card. */
fun <T> LazyListScope.cardItems(items: List<T>, key: (T) -> Any, row: @Composable (T) -> Unit) =
    itemsIndexed(items, key = { _, t -> key(t) }) { i, t -> CardSlice(i == 0, i == items.lastIndex) { row(t) } }

/** Rounded-square icon badge used for categories and tile headers. */
@Composable
fun IconBadge(
    icon: ImageVector,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
    size: Int = 42,
) {
    Box(
        modifier
            .size(size.dp)
            .clip(RoundedCornerShape((size / 3).dp))
            .background(container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size((size * 0.48).dp))
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        IconBadge(
            icon = icon,
            container = MaterialTheme.colorScheme.primaryContainer,
            content = MaterialTheme.colorScheme.onPrimaryContainer,
            size = 72,
        )
        Spacer(Modifier.height(4.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (action != null) {
            Spacer(Modifier.height(6.dp))
            action()
        }
    }
}

@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    Column(modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(text, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
    }
}
