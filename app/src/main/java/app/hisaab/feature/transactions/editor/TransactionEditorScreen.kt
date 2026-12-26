package app.hisaab.feature.transactions.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hisaab.core.designsystem.component.ActionChip
import app.hisaab.core.designsystem.component.HisaabChip
import app.hisaab.core.designsystem.component.HisaabTextField
import app.hisaab.core.designsystem.component.SegmentedChoice
import app.hisaab.core.designsystem.theme.AmountLarge
import app.hisaab.core.model.Account
import app.hisaab.core.model.Category
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.TxnType
import app.hisaab.core.ui.AppIcons
import app.hisaab.core.ui.ConfirmDialog
import app.hisaab.core.ui.DatePickDialog
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.PickerItem
import app.hisaab.core.ui.PickerSection
import app.hisaab.core.ui.PickerSheet
import app.hisaab.core.ui.SectionLabel
import app.hisaab.core.ui.TimePickDialog
import app.hisaab.core.ui.clearButton
import app.hisaab.core.ui.label
import app.hisaab.core.ui.tonePair
import app.hisaab.domain.transactions.Recorded
import app.hisaab.feature.groups.GroupPicker
import app.hisaab.feature.groups.NewGroupDialog
import java.time.LocalDate

@Composable
fun TransactionEditorScreen(onDone: () -> Unit, onPasteSms: () -> Unit, viewModel: TransactionEditorViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val e = viewModel.editor.value
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(e.done) { if (e.done) onDone() }
    LaunchedEffect(e.message) {
        e.message?.let { snackbar.showSnackbar(it); viewModel.messageShown() }
    }
    var confirmDelete by remember { mutableStateOf(false) }
    val form = e.form
    val scan = e.receipt?.takeIf { it.scanning }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            HisaabTopBar(
                title = when {
                    e.isEdit -> "Edit transaction"
                    form == null -> ""
                    scan != null -> "Reading receipt"
                    else -> "New ${form.type.label.lowercase()}"
                },
                onBack = onDone,
                navIcon = Icons.Rounded.Close,
                navLabel = "Discard",
                actions = {
                    if (form != null && !e.isEdit && e.receipt == null) {
                        IconButton(onClick = onPasteSms) { Icon(Icons.Outlined.Sms, contentDescription = "Fill from a bank SMS") }
                    }
                    if (scan == null) {
                        Button(onClick = viewModel::save, enabled = form != null && !e.saving, modifier = Modifier.padding(end = 12.dp)) { Text("Save") }
                    }
                },
            )
        },
    ) { padding ->
        if (form == null) {
            Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(Modifier.padding(48.dp))
            }
            return@Scaffold
        }
        AnimatedContent(
            targetState = scan,
            modifier = Modifier.padding(padding),
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            contentKey = { it != null },
            label = "scan",
        ) { scanning ->
            if (scanning != null) {
                ReceiptScanView(scanning.progress, onStop = viewModel::stopScan)
            } else {
                EditorContent(ui = ui, e = e, form = form, viewModel = viewModel, onDelete = { confirmDelete = true })
            }
        }
    }

    e.askAbout?.let { recorded ->
        AlreadyRecordedDialog(
            recorded = recorded,
            today = ui.today,
            onAddItems = viewModel::addItemsToDuplicate.takeIf { form?.type == TxnType.EXPENSE && form.lines.isNotEmpty() && recorded.takesItems() },
            onSaveAsNew = viewModel::saveAsNew,
            onDismiss = viewModel::dismissAsk,
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete this transaction?",
            message = "It will be removed from all totals. This can't be undone.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = viewModel::delete,
            onDismiss = { confirmDelete = false },
        )
    }
}

private fun Recorded?.takesItems() = this?.single?.lines?.isEmpty() == true

@Composable
private fun AlreadyRecordedDialog(
    recorded: Recorded,
    today: LocalDate,
    onAddItems: (() -> Unit)?,
    onSaveAsNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Already added?") },
        text = { Text("You may already have this: ${recorded.described(today)}. Saving counts it twice.") },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                if (onAddItems != null) TextButton(onClick = onAddItems) { Text("Add items to it") }
                TextButton(onClick = onSaveAsNew) { Text("Save as new") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorContent(
    ui: EditorUiState,
    e: EditorState,
    form: TransactionForm,
    viewModel: TransactionEditorViewModel,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val errors = if (e.showErrors) form.errors() else emptyMap()
    var pickDate by rememberSaveable { mutableStateOf(false) }
    var pickTime by rememberSaveable { mutableStateOf(false) }
    var newGroup by rememberSaveable { mutableStateOf(false) }
    var newGroupError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Excluded (failed/reversed, SMS only) isn't offered as a choice, but an excluded row stays editable.
        val types = if (form.type in EditableTypes) EditableTypes else EditableTypes + form.type
        SegmentedChoice(types, form.type, { it.label }, viewModel::setType, Modifier.fillMaxWidth(), fill = true)

        val receipt = e.receipt
        if (receipt != null && !receipt.scanning) {
            ReceiptCard(
                receipt,
                ui.today,
                viewModel::pickReceiptAmount,
                viewModel::closeReceipt,
                onAddItems = viewModel::addItemsToDuplicate.takeIf { form.type == TxnType.EXPENSE && form.lines.isNotEmpty() && receipt.duplicate.takesItems() },
            )
        }

        HisaabTextField(
            value = form.amountText,
            onValueChange = viewModel::setAmount,
            label = { Text("Amount") },
            prefix = { Text(if (form.currency == MoneyFormat.DEFAULT_CURRENCY) "₹ " else "${form.currency} ", style = AmountLarge) },
            textStyle = AmountLarge,
            singleLine = true,
            isError = FormField.AMOUNT in errors,
            supportingText = errors[FormField.AMOUNT]?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )

        if (form.type != TxnType.TRANSFER) {
            MerchantField(form, e.merchantSuggestions, viewModel::setMerchant, viewModel::pickMerchant)
        }

        if (form.usesCategory) {
            CategoryPicker(
                categories = ui.categories,
                selectedId = form.categoryId,
                frequentIds = ui.frequentCategoryIds,
                suggestedId = e.suggestedCategoryId,
                error = errors[FormField.CATEGORY],
                onSelect = viewModel::setCategory,
            )
        }

        if (form.type == TxnType.EXPENSE) {
            BillItems(form, ui.categories, viewModel::setLine, viewModel::removeLine, viewModel::setLineCategory)
        }

        if (form.type == TxnType.TRANSFER) {
            AccountDropdown("From account", ui.accounts, form.accountId, allowNone = false, error = errors[FormField.ACCOUNT], onSelect = viewModel::setAccount)
            AccountDropdown("To account", ui.accounts, form.toAccountId, allowNone = false, error = errors[FormField.TO_ACCOUNT], onSelect = viewModel::setToAccount)
            if (ui.accounts.size < 2) {
                Text(
                    "Add at least two accounts in More › Accounts to record transfers.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            AccountDropdown(
                label = if (form.type == TxnType.EXPENSE) "Paid from (optional)" else "Received in (optional)",
                accounts = ui.accounts,
                selectedId = form.accountId,
                allowNone = true,
                error = null,
                onSelect = viewModel::setAccount,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Payment method")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaymentMethod.entries.forEach { m ->
                        HisaabChip(selected = form.paymentMethod == m, onClick = { viewModel.setPaymentMethod(m) }, label = { Text(m.label) })
                    }
                }
            }
        }

        GroupPicker(
            groups = ui.groups,
            selectedId = form.groupId,
            onSelect = viewModel::setGroup,
            onNew = { newGroup = true; newGroupError = null },
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel("When")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionChip(
                    onClick = { pickDate = true },
                    label = { Text(Dates.day(form.date, ui.today)) },
                    leadingIcon = { Icon(Icons.Outlined.CalendarToday, contentDescription = null, Modifier.size(18.dp)) },
                )
                ActionChip(
                    onClick = { pickTime = true },
                    label = { Text(Dates.time(form.time)) },
                    leadingIcon = { Icon(Icons.Outlined.Schedule, contentDescription = null, Modifier.size(18.dp)) },
                )
            }
        }

        if (form.type == TxnType.INCOME) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = form.countInNextMonth, role = Role.Switch, onValueChange = viewModel::setCountInNextMonth),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Count in next month", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "For salary paid early, e.g. on the 31st for next month. Counted in ${Dates.month(form.attributedMonth())}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = form.countInNextMonth, onCheckedChange = null)
            }
        }

        HisaabTextField(
            value = form.notes,
            onValueChange = viewModel::setNotes,
            label = { Text("Notes (optional)") },
            minLines = 2,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )

        Button(onClick = viewModel::save, enabled = !e.saving, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(if (e.isEdit) "Save changes" else "Save ${form.type.label.lowercase()}")
        }
        if (e.isEdit) {
            OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.size(8.dp))
                Text("Delete transaction", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (pickDate) DatePickDialog(form.date, onPick = viewModel::setDate, onDismiss = { pickDate = false })
    if (pickTime) TimePickDialog(form.time, onPick = viewModel::setTime, onDismiss = { pickTime = false })
    if (newGroup) {
        NewGroupDialog(
            error = newGroupError,
            onCreate = { name, icon, color ->
                viewModel.createGroup(name, icon, color) { err -> if (err == null) newGroup = false else newGroupError = err }
            },
            onDismiss = { newGroup = false },
        )
    }
}

/** "Paid to" with past names offered below while typing. */
@Composable
private fun MerchantField(form: TransactionForm, suggestions: List<String>, onChange: (String) -> Unit, onPick: (String) -> Unit) {
    val income = form.type == TxnType.INCOME
    var focused by remember { mutableStateOf(false) }
    Column {
        HisaabTextField(
            value = form.merchant,
            onValueChange = onChange,
            label = { Text(if (income) "From (optional)" else "Paid to (optional)") },
            placeholder = { Text(if (income) "e.g. Employer" else "e.g. Swiggy") },
            trailingIcon = clearButton(form.merchant, "Clear name") { onChange("") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
        )
        if (focused) {
            suggestions.forEach { name ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { onPick(name) }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Outlined.History, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CategoryPicker(
    categories: List<Category>,
    selectedId: Long?,
    frequentIds: List<Long>,
    suggestedId: Long?,
    error: String?,
    onSelect: (Long) -> Unit,
) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Category", Modifier.weight(1f))
            if (suggestedId != null && suggestedId == selectedId) {
                Text("Suggested from merchant", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            quickCategories(categories, frequentIds, selectedId).forEach { c ->
                CategoryChip(c, selected = c.id == selectedId, onClick = { onSelect(c.id) })
            }
            ActionChip(
                onClick = { showAll = true },
                label = { Text("All categories") },
                leadingIcon = { Icon(Icons.Outlined.GridView, contentDescription = null, modifier = Modifier.size(18.dp)) },
            )
        }
        if (error != null) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    if (showAll) {
        PickerSheet(
            title = "Choose a category",
            sections = categorySections(categories),
            selectedId = selectedId,
            onPick = { id -> id?.let(onSelect); showAll = false },
            onDismiss = { showAll = false },
        )
    }
}

/** The most used categories, topped up in list order. The selected one is always included. */
internal fun quickCategories(categories: List<Category>, frequentIds: List<Long>, selectedId: Long?, limit: Int = 6): List<Category> {
    val byId = categories.associateBy { it.id }
    val quick = (frequentIds.mapNotNull(byId::get) + categories.filter { it.parentId == null }).distinct().take(limit)
    val selected = byId[selectedId]
    return if (selected == null || selected in quick) quick else listOf(selected) + quick.take(limit - 1)
}

/** A section for each parent with its subcategories, then the categories that have none. */
internal fun categorySections(categories: List<Category>): List<PickerSection> {
    fun item(c: Category) = PickerItem(c.id, c.name, c.icon, c.color)
    val ids = categories.map { it.id }.toSet()
    val children = categories.filter { it.parentId in ids }.groupBy { it.parentId }
    // A subcategory whose parent isn't listed (archived) stands on its own.
    val (families, single) = categories.filter { it.parentId !in ids }.partition { it.id in children }
    return families.map { p -> PickerSection(p.name, listOf(item(p)) + children.getValue(p.id).map(::item)) } +
        listOf(PickerSection("More categories", single.map(::item))).filter { it.items.isNotEmpty() }
}

@Composable
private fun CategoryChip(c: Category, selected: Boolean, onClick: () -> Unit) {
    val tone = tonePair(c.color)
    HisaabChip(
        selected = selected,
        onClick = onClick,
        label = { Text(c.name) },
        leadingIcon = { Icon(AppIcons.forKey(c.icon), contentDescription = null, tint = if (selected) LocalContentColor.current else tone.content, modifier = Modifier.size(18.dp)) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountDropdown(
    label: String,
    accounts: List<Account>,
    selectedId: Long?,
    allowNone: Boolean,
    error: String?,
    onSelect: (Long?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = accounts.firstOrNull { it.id == selectedId }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        HisaabTextField(
            value = selected?.let(::accountLabel) ?: if (allowNone) "None" else "",
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (allowNone) DropdownMenuItem(text = { Text("None") }, onClick = { onSelect(null); expanded = false })
            accounts.forEach { a ->
                DropdownMenuItem(
                    text = { Text(accountLabel(a)) },
                    leadingIcon = { Icon(AppIcons.forAccountType(a.type), contentDescription = null) },
                    onClick = { onSelect(a.id); expanded = false },
                )
            }
            if (accounts.isEmpty()) {
                DropdownMenuItem(text = { Text("No accounts yet. Add one in More › Accounts") }, onClick = { expanded = false }, enabled = false)
            }
        }
    }
}

/** Accounts created from SMS already have the digits in their name ("ICICI Bank ••1002"), so they aren't repeated. */
internal fun accountLabel(a: Account) = buildString {
    append(a.name)
    a.maskLast4?.takeIf { !Regex("(?<!\\d)${Regex.escape(it)}(?!\\d)").containsMatchIn(a.name) }?.let { append(" ••").append(it) }
    if (a.isArchived) append(" (archived)")
}
