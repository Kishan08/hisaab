package app.hisaab.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.hisaab.core.designsystem.component.IconBadge
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.designsystem.theme.TileShape
import kotlinx.coroutines.launch

/** Everything that isn't in the floating bar. Insights and Reports lead, as the pages people come back to. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreSheet(onOpen: (MoreDestination) -> Unit, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val open: (MoreDestination) -> Unit = { d -> scope.launch { state.hide() }.invokeOnCompletion { onDismiss(); onOpen(d) } }
    val (lead, rest) = MoreDestination.entries.partition { it == MoreDestination.INSIGHTS || it == MoreDestination.REPORTS }
    val columns = if (LocalDensity.current.fontScale > 1.3f) 2 else 4
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("More", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() })
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                lead.forEach { d ->
                    val tone = HisaabThemeExt.colors.tone(d.tone)
                    Surface(onClick = { open(d) }, modifier = Modifier.weight(1f), shape = TileShape, color = tone.container, contentColor = tone.content) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                            androidx.compose.material3.Icon(d.icon, contentDescription = null)
                            Column {
                                Text(d.label, style = MaterialTheme.typography.titleMedium)
                                Text(if (d == MoreDestination.INSIGHTS) "Charts and trends" else "Month by month", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
            Surface(shape = TileShape, color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(8.dp)) {
                    rest.chunked(columns).forEach { row ->
                        Row {
                            row.forEach { d ->
                                val tone = HisaabThemeExt.colors.tone(d.tone)
                                Surface(onClick = { open(d) }, modifier = Modifier.weight(1f), shape = MaterialTheme.shapes.medium, color = androidx.compose.ui.graphics.Color.Transparent) {
                                    Column(
                                        Modifier.heightIn(min = 104.dp).padding(vertical = 12.dp, horizontal = 2.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        IconBadge(d.icon, tone.container, tone.content, size = 48)
                                        Text(d.label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 2)
                                    }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}
