package app.hisaab.feature.groups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import app.hisaab.core.designsystem.component.HisaabTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.hisaab.core.model.TxnGroup
import app.hisaab.core.ui.ColourPicker
import app.hisaab.core.ui.IconPicker
import app.hisaab.core.ui.ConfirmDialog
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.SnapshotValue
import app.hisaab.domain.repository.DuplicateNameException
import app.hisaab.domain.repository.TxnGroupRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

data class GroupForm(val name: String = "", val icon: String = DEFAULT_GROUP_ICON, val color: String = DefaultGroupColor)

data class GroupEditorUiState(
    val loading: Boolean = true,
    val original: TxnGroup? = null,
    val form: GroupForm = GroupForm(),
    val nameError: String? = null,
    /** Set while the delete confirmation is open: how many transactions will become ungrouped. */
    val deleteCount: Int? = null,
    val message: String? = null,
    /** After delete the group is gone, so the caller must leave its detail page too. */
    val deleted: Boolean = false,
    val done: Boolean = false,
) {
    val isEdit get() = original != null
}

@HiltViewModel
class GroupEditorViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: TxnGroupRepository,
) : ViewModel() {

    private val id: Long = savedState.get<Long>("id") ?: 0L

    /** Snapshot state so the name field types reliably (see SnapshotValue). */
    private val local = SnapshotValue(GroupEditorUiState())
    val state: GroupEditorUiState get() = local.value

    init {
        viewModelScope.launch {
            if (id == 0L) {
                local.update { it.copy(loading = false) }
            } else {
                val g = repo.get(id)
                if (g == null) local.update { it.copy(loading = false, done = true, deleted = true) }
                else local.update { it.copy(loading = false, original = g, form = GroupForm(g.name, g.icon, g.color)) }
            }
        }
    }

    private fun edit(block: (GroupForm) -> GroupForm) = local.update { it.copy(form = block(it.form), nameError = null) }

    fun setName(v: String) = edit { it.copy(name = v.take(40)) }
    fun setIcon(v: String) = edit { it.copy(icon = v) }
    fun setColor(v: String) = edit { it.copy(color = v) }
    fun messageShown() = local.update { it.copy(message = null) }

    fun save() {
        val s = state
        val name = s.form.name.trim()
        if (name.isEmpty()) {
            local.update { it.copy(nameError = "Enter a name") }
            return
        }
        viewModelScope.launch {
            try {
                val original = s.original
                if (original == null) repo.add(TxnGroup(name = name, icon = s.form.icon, color = s.form.color))
                else repo.update(original.copy(name = name, icon = s.form.icon, color = s.form.color))
                local.update { it.copy(done = true) }
            } catch (e: DuplicateNameException) {
                local.update { it.copy(nameError = e.message) }
            } catch (e: IllegalArgumentException) {
                local.update { it.copy(message = e.message ?: "Couldn't save") }
            }
        }
    }

    fun setArchived(archived: Boolean) {
        val original = state.original ?: return
        viewModelScope.launch {
            repo.setArchived(original.id, archived)
            local.update { it.copy(done = true) }
        }
    }

    fun requestDelete() {
        val original = state.original ?: return
        viewModelScope.launch {
            val count = repo.transactionCount(original.id)
            local.update { it.copy(deleteCount = count) }
        }
    }

    fun dismissDelete() = local.update { it.copy(deleteCount = null) }

    fun delete() {
        val original = state.original ?: return
        local.update { it.copy(deleteCount = null) }
        viewModelScope.launch {
            repo.delete(original.id)
            local.update { it.copy(done = true, deleted = true) }
        }
    }
}

/** [onDone] gets true when the group was deleted. */
@Composable
fun GroupEditorScreen(onDone: (deleted: Boolean) -> Unit, viewModel: GroupEditorViewModel = hiltViewModel()) {
    val ui = viewModel.state
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(ui.done) { if (ui.done) onDone(ui.deleted) }
    LaunchedEffect(ui.message) { ui.message?.let { snackbar.showSnackbar(it); viewModel.messageShown() } }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            HisaabTopBar(
                title = if (ui.isEdit) "Edit group" else "New group",
                onBack = { onDone(false) },
                actions = { TextButton(onClick = viewModel::save, enabled = !ui.loading) { Text("Save") } },
            )
        },
    ) { padding ->
        if (!ui.loading) EditorBody(ui, viewModel, Modifier.padding(padding))
    }

    ui.deleteCount?.let { n ->
        ConfirmDialog(
            title = "Delete \"${ui.original?.name}\"?",
            message = when (n) {
                0 -> "No transactions are in it."
                1 -> "The 1 transaction in it stays, it just won't be in a group."
                else -> "The $n transactions in it stay, they just won't be in a group."
            },
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = viewModel::delete,
            onDismiss = viewModel::dismissDelete,
        )
    }
}

@Composable
private fun EditorBody(ui: GroupEditorUiState, viewModel: GroupEditorViewModel, modifier: Modifier) {
    val form = ui.form
    Column(
        modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            GroupBadge(TxnGroup(name = form.name, icon = form.icon, color = form.color), size = 56)
            HisaabTextField(
                value = form.name,
                onValueChange = viewModel::setName,
                label = { Text("Name") },
                placeholder = { Text("e.g. DMart 14 Nov") },
                singleLine = true,
                isError = ui.nameError != null,
                supportingText = ui.nameError?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.weight(1f),
            )
        }

        ColourPicker(form.color, viewModel::setColor)
        IconPicker(form.icon, form.color, GroupIconKeys, viewModel::setIcon)

        Button(onClick = viewModel::save, modifier = Modifier.fillMaxWidth()) { Text(if (ui.isEdit) "Save changes" else "Create group") }

        val original = ui.original
        if (original != null) {
            OutlinedButton(onClick = { viewModel.setArchived(!original.isArchived) }, modifier = Modifier.fillMaxWidth()) {
                Icon(if (original.isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive, contentDescription = null)
                Text(if (original.isArchived) "  Unarchive" else "  Archive (keep history, hide when adding)")
            }
            OutlinedButton(onClick = viewModel::requestDelete, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Text("  Delete group", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
