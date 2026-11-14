package app.hisaab.feature.categories

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.MatchType
import app.hisaab.core.model.MerchantRule
import app.hisaab.core.model.RuleOrigin
import app.hisaab.core.ui.AppIcons
import app.hisaab.core.ui.AppMessage
import app.hisaab.core.ui.AppMessages
import app.hisaab.core.ui.ConfirmDialog
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.SectionLabel
import app.hisaab.core.ui.SnapshotValue
import app.hisaab.core.ui.tonePair
import app.hisaab.domain.merchant.MerchantNormalizer
import app.hisaab.domain.merchant.MerchantRuleMatcher
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.domain.repository.MerchantRuleRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

// ---------------------------------------------------------------- list

data class MerchantRulesUiState(
    val loaded: Boolean = false,
    val query: String = "",
    val yours: List<MerchantRule> = emptyList(),
    val learned: List<MerchantRule> = emptyList(),
    val builtIn: List<MerchantRule> = emptyList(),
    val categories: Map<Long, Category> = emptyMap(),
)

@HiltViewModel
class MerchantRulesViewModel @Inject constructor(
    rules: MerchantRuleRepository,
    categories: CategoryRepository,
) : ViewModel() {
    private val query = MutableStateFlow("")

    val state: StateFlow<MerchantRulesUiState> = combine(rules.observeAll(), categories.observeAll(), query) { all, cats, q ->
        val needle = MerchantNormalizer.normalize(q)
        val byId = cats.associateBy { it.id }
        val shown = all.filter { r ->
            needle.isEmpty() || r.pattern.contains(needle) || r.displayName?.lowercase()?.contains(needle) == true ||
                byId[r.categoryId]?.name?.lowercase()?.contains(needle) == true
        }.sortedBy { it.pattern }
        MerchantRulesUiState(
            loaded = true,
            query = q,
            yours = shown.filter { it.origin == RuleOrigin.USER },
            learned = shown.filter { it.origin == RuleOrigin.LEARNED },
            builtIn = shown.filter { it.origin == RuleOrigin.BUILT_IN },
            categories = byId,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MerchantRulesUiState())

    fun setQuery(q: String) { query.value = q.take(40) }
}

private val MatchType.label get() = when (this) {
    MatchType.CONTAINS -> "contains"
    MatchType.EXACT -> "is"
    MatchType.PREFIX -> "starts with"
    MatchType.REGEX -> "matches"
}

@Composable
fun MerchantRulesScreen(
    onBack: () -> Unit,
    onEdit: (id: Long) -> Unit,
    viewModel: MerchantRulesViewModel = hiltViewModel(),
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    // Built-in rules run to a few hundred; they stay folded unless searched for or opened.
    var showBuiltIn by rememberSaveable { mutableStateOf(false) }
    val builtInOpen = showBuiltIn || ui.query.isNotBlank()

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { HisaabTopBar("Merchant rules", onBack) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { onEdit(0) },
                icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                text = { Text("Add rule") },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item(key = "intro") {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "A rule files a merchant under a category, and can give it a clearer name. Your rules come first, then ones " +
                            "Hisaab learned when you changed a category, then the built-in list.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = ui.query,
                        onValueChange = viewModel::setQuery,
                        label = { Text("Search merchant or category") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            section("yours", "Your rules", ui.yours, ui, onEdit, empty = "None yet. Tap Add rule to write one.")
            section("learned", "Learned from your changes", ui.learned, ui, onEdit, empty = "None yet.")
            item(key = "builtin-header") {
                Row(
                    Modifier.fillMaxWidth().clickable(onClickLabel = if (builtInOpen) "Hide" else "Show") { showBuiltIn = !showBuiltIn }
                        .heightIn(min = 48.dp).padding(start = 20.dp, end = 12.dp, top = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Built-in (${ui.builtIn.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).semantics { heading() })
                    Icon(if (builtInOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
                }
            }
            if (builtInOpen) items(ui.builtIn, key = { it.id }) { RuleRow(it, ui.categories[it.categoryId], onEdit) }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(
    key: String,
    title: String,
    rules: List<MerchantRule>,
    ui: MerchantRulesUiState,
    onEdit: (Long) -> Unit,
    empty: String,
) {
    item(key = "$key-header") { SectionLabel(title, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp)) }
    if (rules.isEmpty() && ui.loaded && ui.query.isBlank()) {
        item(key = "$key-empty") {
            Text(empty, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp))
        }
    }
    items(rules, key = { it.id }) { RuleRow(it, ui.categories[it.categoryId], onEdit) }
}

@Composable
private fun RuleRow(rule: MerchantRule, category: Category?, onEdit: (Long) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Edit rule") { onEdit(rule.id) }
            .heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            AppIcons.forKey(category?.icon ?: "category"),
            contentDescription = null,
            tint = category?.let { tonePair(it.color).content } ?: MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(
                "Merchant ${rule.matchType.label} “${rule.pattern}”",
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val details = listOfNotNull(
                category?.name ?: "Deleted category",
                rule.displayName?.takeIf { rule.origin == RuleOrigin.USER }?.let { "shown as $it" },
                if (rule.hitCount > 0) "used ${rule.hitCount}×" else null,
            )
            Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------------------------------------------------------- editor

data class RuleForm(
    val pattern: String = "",
    val matchType: MatchType = MatchType.CONTAINS,
    val categoryId: Long? = null,
    val displayName: String = "",
)

data class RuleEditorUiState(
    val loading: Boolean = true,
    val id: Long = 0,
    val origin: RuleOrigin = RuleOrigin.USER,
    val form: RuleForm = RuleForm(),
    val tryName: String = "",
    val saving: Boolean = false,
    val done: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class MerchantRuleEditorViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val rules: MerchantRuleRepository,
    categories: CategoryRepository,
    private val messages: AppMessages,
) : ViewModel() {
    private val id: Long = savedState.get<Long>("id") ?: 0L
    val editor = SnapshotValue(RuleEditorUiState(id = id))
    val categories: StateFlow<List<Category>> = categories.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val allRules: StateFlow<List<MerchantRule>> = rules.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            val r = if (id != 0L) rules.get(id) else null
            editor.update {
                it.copy(
                    loading = false,
                    origin = r?.origin ?: RuleOrigin.USER,
                    form = r?.let { x -> RuleForm(x.pattern, x.matchType, x.categoryId, x.displayName?.takeIf { _ -> x.origin == RuleOrigin.USER }.orEmpty()) } ?: it.form,
                    done = id != 0L && r == null,
                )
            }
        }
    }

    private fun edit(block: (RuleForm) -> RuleForm) = editor.update { it.copy(form = block(it.form), error = null) }
    fun setPattern(v: String) = edit { it.copy(pattern = v.take(80)) }
    fun setMatchType(v: MatchType) = edit { it.copy(matchType = v) }
    fun setCategory(v: Long) = edit { it.copy(categoryId = v) }
    fun setDisplayName(v: String) = edit { it.copy(displayName = v.take(40)) }
    fun setTryName(v: String) = editor.update { it.copy(tryName = v.take(80)) }
    fun errorShown() = editor.update { it.copy(error = null) }

    /** Whether the rule as typed matches [tryName], and which rule would actually win once saved. */
    fun tryResult(): String? {
        val e = editor.value
        val name = e.tryName.trim()
        val f = e.form
        if (name.isEmpty() || f.pattern.isBlank() || f.categoryId == null) return null
        val pattern = if (f.matchType == MatchType.REGEX) f.pattern.trim() else MerchantNormalizer.normalize(f.pattern)
        if (f.matchType == MatchType.REGEX && runCatching { Regex(pattern) }.isFailure) return "The pattern isn't a valid regular expression."
        val draft = MerchantRule(id = if (e.id == 0L) -1 else e.id, pattern = pattern, matchType = f.matchType, categoryId = f.categoryId, origin = RuleOrigin.USER)
        if (!MerchantRuleMatcher.matches(MerchantNormalizer.normalize(name), draft)) return "Doesn't match “$name”."
        val others = allRules.value.filter { it.id != e.id }
        val winner = MerchantRuleMatcher.bestMatch(name, others + draft)
        return if (winner?.id == draft.id) "Matches. “$name” would use this rule."
        else "Matches, but your rule “${winner?.pattern}” ranks higher for “$name”."
    }

    fun save() {
        val e = editor.value
        val f = e.form
        val categoryId = f.categoryId
        if (categoryId == null) { editor.update { it.copy(error = "Choose a category") }; return }
        if (e.saving) return
        editor.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                val applied = rules.save(
                    MerchantRule(id = e.id, pattern = f.pattern, matchType = f.matchType, categoryId = categoryId, displayName = f.displayName, origin = RuleOrigin.USER),
                )
                val parts = listOfNotNull(
                    if (applied.renamed > 0) "renamed ${applied.renamed}" else null,
                    if (applied.recategorised > 0) "filed ${applied.recategorised} from Other" else null,
                )
                messages.show(AppMessage(if (parts.isEmpty()) "Rule saved" else "Rule saved · ${parts.joinToString(", ")} existing transactions"))
                editor.update { it.copy(saving = false, done = true) }
            } catch (ex: IllegalArgumentException) {
                editor.update { it.copy(saving = false, error = ex.message ?: "Couldn't save") }
            }
        }
    }

    fun delete() = viewModelScope.launch {
        rules.delete(id)
        messages.show(AppMessage("Rule deleted"))
        editor.update { it.copy(done = true) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MerchantRuleEditorScreen(onDone: () -> Unit, viewModel: MerchantRuleEditorViewModel = hiltViewModel()) {
    val e = viewModel.editor.value
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    viewModel.allRules.collectAsStateWithLifecycle() // keeps the "try it" check current
    val snackbar = remember { SnackbarHostState() }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(e.done) { if (e.done) onDone() }
    LaunchedEffect(e.error) { e.error?.let { snackbar.showSnackbar(it); viewModel.errorShown() } }

    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete this rule?",
            message = if (e.origin == RuleOrigin.BUILT_IN) "Merchants it matched go back to Other unless another rule matches. Transactions already filed keep their category."
            else "Transactions already filed keep their category.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = viewModel::delete,
            onDismiss = { confirmDelete = false },
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            HisaabTopBar(if (e.id == 0L) "New rule" else "Edit rule", onDone, actions = {
                if (e.id != 0L) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, contentDescription = "Delete rule") }
            })
        },
    ) { padding ->
        if (e.loading) return@Scaffold
        val f = e.form
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (e.origin != RuleOrigin.USER) {
                Text(
                    if (e.origin == RuleOrigin.BUILT_IN) "A built-in rule. Saving a change makes it one of your rules."
                    else "Learned when you changed a category. Saving a change makes it one of your rules.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SectionLabel("When the merchant name")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                val options = listOf(MatchType.CONTAINS, MatchType.EXACT, MatchType.PREFIX, MatchType.REGEX)
                options.forEachIndexed { i, t ->
                    SegmentedButton(
                        selected = f.matchType == t,
                        onClick = { viewModel.setMatchType(t) },
                        shape = SegmentedButtonDefaults.itemShape(i, options.size),
                        label = { Text(when (t) { MatchType.CONTAINS -> "Contains"; MatchType.EXACT -> "Is"; MatchType.PREFIX -> "Starts"; MatchType.REGEX -> "Regex" }, maxLines = 1) },
                    )
                }
            }
            OutlinedTextField(
                value = f.pattern,
                onValueChange = viewModel::setPattern,
                label = { Text(if (f.matchType == MatchType.REGEX) "Regular expression" else "Merchant name or word") },
                supportingText = {
                    Text(
                        if (f.matchType == MatchType.REGEX) "Checked against the lowercase name with punctuation removed."
                        else "Whole words only, ignoring case and punctuation: “ola” doesn't match “Coca Cola”.",
                    )
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            var expanded by remember { mutableStateOf(false) }
            val selected = categories.firstOrNull { it.id == f.categoryId }
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                OutlinedTextField(
                    value = selected?.name ?: "",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Category") },
                    placeholder = { Text("Choose") },
                    leadingIcon = selected?.let { c -> { Icon(AppIcons.forKey(c.icon), contentDescription = null, tint = tonePair(c.color).content) } },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
                )
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    CategoryKind.entries.forEach { kind ->
                        val list = categories.filter { it.kind == kind && (!it.isArchived || it.id == f.categoryId) }
                        if (list.isNotEmpty()) {
                            Text(
                                if (kind == CategoryKind.EXPENSE) "Spending" else "Income",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
                            )
                        }
                        list.forEach { c ->
                            DropdownMenuItem(
                                text = { Text(if (c.parentId != null) "    ${c.name}" else c.name) },
                                leadingIcon = { Icon(AppIcons.forKey(c.icon), contentDescription = null, tint = tonePair(c.color).content) },
                                onClick = { viewModel.setCategory(c.id); expanded = false },
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = f.displayName,
                onValueChange = viewModel::setDisplayName,
                label = { Text("Show as (optional)") },
                supportingText = { Text("A clearer name, e.g. “Amazon” for “AMZN MKTP IN”. Also renames existing transactions this rule decides.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            SectionLabel("Try it")
            OutlinedTextField(
                value = e.tryName,
                onValueChange = viewModel::setTryName,
                label = { Text("A merchant name from a transaction") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            viewModel.tryResult()?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

            Text(
                "Saving also files existing transactions this rule decides that are still in Other. Ones you've filed yourself are left alone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = viewModel::save, enabled = !e.saving && f.pattern.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text("Save rule")
            }
        }
    }
}
