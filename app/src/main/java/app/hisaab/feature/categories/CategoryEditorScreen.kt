package app.hisaab.feature.categories

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hisaab.core.designsystem.component.HisaabTextField
import app.hisaab.core.designsystem.component.IconBadge
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.ui.AppIcons
import app.hisaab.core.ui.ColourPicker
import app.hisaab.core.ui.ConfirmDialog
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.IconPicker
import app.hisaab.core.ui.tonePair

@Composable
fun CategoryEditorScreen(onDone: () -> Unit, viewModel: CategoryEditorViewModel = hiltViewModel()) {
    val ui = viewModel.state
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(ui.done) { if (ui.done) onDone() }
    LaunchedEffect(ui.message) { ui.message?.let { snackbar.showSnackbar(it); viewModel.messageShown() } }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            HisaabTopBar(
                title = if (ui.isEdit) "Edit category" else if (ui.kind == CategoryKind.INCOME) "New income category" else "New category",
                onBack = onDone,
                actions = { TextButton(onClick = viewModel::save, enabled = !ui.loading) { Text("Save") } },
            )
        },
    ) { padding ->
        if (!ui.loading) EditorBody(ui, choices, viewModel, Modifier.padding(padding))
    }

    when (val prompt = ui.deletePrompt) {
        null -> Unit
        DeletePrompt.Confirm -> ConfirmDialog(
            title = "Delete \"${ui.original?.name}\"?",
            message = "No transactions use it. Merchant rules that point to it are removed too" + if (ui.budgetId != null) ", and so is its budget." else ".",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = { viewModel.delete() },
            onDismiss = viewModel::dismissDelete,
        )
        DeletePrompt.HasSubcategories -> AlertDialog(
            onDismissRequest = viewModel::dismissDelete,
            title = { Text("Has subcategories") },
            text = { Text("Delete or move its subcategories first, or archive it instead.") },
            confirmButton = { TextButton(onClick = viewModel::dismissDelete) { Text("OK") } },
        )
        is DeletePrompt.Reassign -> ReassignDialog(
            name = ui.original?.name.orEmpty(),
            prompt = prompt,
            hasBudget = ui.budgetId != null,
            onConfirm = { viewModel.delete(it) },
            onDismiss = viewModel::dismissDelete,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun EditorBody(ui: CategoryEditorUiState, choices: CategoryChoices, viewModel: CategoryEditorViewModel, modifier: Modifier) {
    val form = ui.form
    val preview = tonePair(form.color)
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
            IconBadge(AppIcons.forKey(form.icon), preview.container, preview.content, size = 56)
            HisaabTextField(
                value = form.name,
                onValueChange = viewModel::setName,
                label = { Text("Name") },
                singleLine = true,
                isError = ui.nameError != null,
                supportingText = ui.nameError?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.weight(1f),
            )
        }

        // Only one level of subcategories: a category that has its own subcategories stays top-level.
        if (!choices.hasChildren) {
            var expanded by remember { mutableStateOf(false) }
            val parent = choices.parentChoices.firstOrNull { it.id == form.parentId }
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                HisaabTextField(
                    value = parent?.name ?: "None (top level)",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Subcategory of") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
                )
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    DropdownMenuItem(text = { Text("None (top level)") }, onClick = { viewModel.setParent(null); expanded = false })
                    choices.parentChoices.forEach { c ->
                        DropdownMenuItem(
                            text = { Text(c.name) },
                            leadingIcon = { Icon(AppIcons.forKey(c.icon), contentDescription = null, tint = tonePair(c.color).content) },
                            onClick = { viewModel.setParent(c.id); expanded = false },
                        )
                    }
                }
            }
        } else {
            Text(
                "Has subcategories, so it stays at the top level.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (ui.kind == CategoryKind.EXPENSE && form.parentId == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("Investment", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Money put aside, like a SIP or PPF. Not counted as spending, shown as invested. Its subcategories follow it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                androidx.compose.material3.Switch(checked = form.isInvestment, onCheckedChange = viewModel::setInvestment)
            }
        }

        ColourPicker(form.color, viewModel::setColor)
        IconPicker(form.icon, form.color, onPick = viewModel::setIcon)

        Button(onClick = viewModel::save, modifier = Modifier.fillMaxWidth()) { Text(if (ui.isEdit) "Save changes" else "Create category") }

        val original = ui.original
        if (original != null) {
            OutlinedButton(onClick = { viewModel.setArchived(!original.isArchived) }, modifier = Modifier.fillMaxWidth()) {
                Icon(if (original.isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive, contentDescription = null)
                Text(if (original.isArchived) "  Unarchive" else "  Archive (keep history, hide when adding)")
            }
            OutlinedButton(onClick = viewModel::requestDelete, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Text("  Delete category", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun ReassignDialog(name: String, prompt: DeletePrompt.Reassign, hasBudget: Boolean, onConfirm: (Long) -> Unit, onDismiss: () -> Unit) {
    var picked by remember { mutableStateOf<Long?>(null) }
    val n = prompt.transactionCount
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete \"$name\"?") },
        text = {
            Column {
                Text("$n ${if (n == 1) "transaction uses" else "transactions use"} it. Move ${if (n == 1) "it" else "them"} to:")
                if (hasBudget) Text("Its budget is removed, not moved.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                LazyColumn(Modifier.heightIn(max = 320.dp).padding(top = 8.dp)) {
                    items(prompt.choices, key = { it.id }) { c -> ReassignRow(c, picked == c.id) { picked = c.id } }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { picked?.let(onConfirm) }, enabled = picked != null) {
                Text("Move and delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ReassignRow(c: Category, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Icon(AppIcons.forKey(c.icon), contentDescription = null, tint = tonePair(c.color).content, modifier = Modifier.padding(horizontal = 8.dp).size(20.dp))
        Text(c.name)
    }
}
