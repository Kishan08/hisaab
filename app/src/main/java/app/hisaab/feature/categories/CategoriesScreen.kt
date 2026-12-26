package app.hisaab.feature.categories

import app.hisaab.core.designsystem.component.SegmentedChoice
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import app.hisaab.core.designsystem.component.AddFab
import app.hisaab.core.designsystem.component.cardItems
import app.hisaab.core.designsystem.component.CardSlice
import app.hisaab.core.designsystem.component.HeroTile
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.IconBadge
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.ui.AppIcons
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.SectionLabel
import app.hisaab.core.ui.tonePair
import app.hisaab.domain.repository.CategoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class CategoriesViewModel @Inject constructor(repo: CategoryRepository) : ViewModel() {
    val categories: StateFlow<List<Category>?> = repo.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(
    onBack: () -> Unit,
    onEdit: (kind: CategoryKind, id: Long) -> Unit,
    viewModel: CategoriesViewModel = hiltViewModel(),
) {
    val all by viewModel.categories.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val kind = if (tab == 0) CategoryKind.EXPENSE else CategoryKind.INCOME

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { HisaabTopBar("Categories", onBack) },
        floatingActionButton = {
            AddFab("New category", onClick = { onEdit(kind, 0) })
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            SegmentedChoice(
                options = listOf(0, 1),
                selected = tab,
                label = { if (it == 0) "Spending" else "Income" },
                onSelect = { tab = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                fill = true,
            )
            val list = all?.filter { it.kind == kind } ?: return@Column
            val active = list.filter { !it.isArchived }
            val archived = list.filter { it.isArchived }
            LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                // One card per category, with its subcategories inside.
                active.filter { it.parentId == null }.forEach { parent ->
                    cardItems(listOf(parent) + active.filter { it.parentId == parent.id }, key = { it.id }) { c ->
                        CategoryRow(c, indent = c.id != parent.id, onClick = { onEdit(kind, c.id) })
                    }
                    item(key = "gap${parent.id}") { Spacer(Modifier.height(8.dp)) }
                }
                if (archived.isNotEmpty()) {
                    item(key = "archived") {
                        SectionLabel("Archived", Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp))
                    }
                    cardItems(archived, key = { it.id }) { c ->
                        CategoryRow(c, indent = false, onClick = { onEdit(kind, c.id) }, caption = "Hidden when adding transactions")
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryRow(c: Category, indent: Boolean, onClick: () -> Unit, caption: String? = null) {
    val tone = tonePair(c.color)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick, onClickLabel = "Edit")
            .padding(start = if (indent) 56.dp else 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconBadge(AppIcons.forKey(c.icon), tone.container, tone.content, size = if (indent) 34 else 40)
        Column(Modifier.weight(1f)) {
            Text(c.name, style = MaterialTheme.typography.bodyLarge)
            if (caption != null) {
                Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
