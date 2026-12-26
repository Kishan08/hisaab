package app.hisaab.feature.sms

import app.hisaab.core.designsystem.component.SegmentedChoice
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Rule
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import app.hisaab.core.designsystem.component.HisaabTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.EmptyState
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.ui.ConfirmDialog
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.SnapshotValue
import app.hisaab.data.repository.ParserRule
import app.hisaab.data.repository.ParserRuleRepository
import app.hisaab.parser.ParseOutcome
import app.hisaab.parser.SmsMessage
import app.hisaab.parser.SmsParser
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import javax.inject.Inject

@HiltViewModel
class ParserRulesViewModel @Inject constructor(repo: ParserRuleRepository) : ViewModel() {
    val rules: StateFlow<List<ParserRule>?> = repo.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun ParserRulesScreen(onBack: () -> Unit, onEdit: (Long) -> Unit, viewModel: ParserRulesViewModel = hiltViewModel()) {
    val rules by viewModel.rules.collectAsStateWithLifecycle()
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { HisaabTopBar("Custom parser rules", onBack) },
        floatingActionButton = {
            AddFab("New rule", onClick = { onEdit(0) })
        },
    ) { padding ->
        val list = rules ?: return@Scaffold
        if (list.isEmpty()) {
            EmptyState(
                icon = Icons.Outlined.Rule,
                title = "No custom rules",
                message = "Hisaab knows the common Indian banks. If your bank's messages aren't detected, add a rule that describes their format.",
                modifier = Modifier.padding(padding),
            )
            return@Scaffold
        }
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            cardItems(list, key = { it.id }) { r ->
                Column(Modifier.fillMaxWidth().clickable { onEdit(r.id) }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(r.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        listOfNotNull(if (r.moneyIn) "Money in" else "Money out", r.senderRegex.takeIf { it.isNotBlank() }?.let { "from $it" }, if (!r.enabled) "off" else null)
                            .joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

data class RuleEditorState(
    val loading: Boolean = true,
    val rule: ParserRule = ParserRule(name = "", senderRegex = "", bodyRegex = "", moneyIn = false),
    val sample: String = "",
    val done: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class ParserRuleEditorViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: ParserRuleRepository,
    private val clock: Clock,
    private val db: app.hisaab.data.database.HisaabDatabase,
) : ViewModel() {
    private val id: Long = savedState.get<Long>("id") ?: 0L
    /** A stored message to start a new rule from (Bank messages → Make a rule). */
    private val sampleLogId: Long = savedState.get<Long>("sampleLogId") ?: 0L
    val state = SnapshotValue(RuleEditorState())

    init {
        viewModelScope.launch {
            val existing = if (id != 0L) repo.get(id) else null
            val sample = if (sampleLogId != 0L) db.smsLogDao().getById(sampleLogId) else null
            state.update { s ->
                s.copy(
                    loading = false,
                    rule = existing ?: sample?.let { log -> s.rule.copy(senderRegex = log.sender.takeIf { c -> c.matches(Regex("[A-Za-z0-9]+")) }.orEmpty()) } ?: s.rule,
                    sample = sample?.body?.take(1_000) ?: s.sample,
                )
            }
        }
    }

    private fun edit(block: (ParserRule) -> ParserRule) = state.update { it.copy(rule = block(it.rule), error = null) }
    fun setName(v: String) = edit { it.copy(name = v.take(40)) }
    fun setSender(v: String) = edit { it.copy(senderRegex = v.take(200)) }
    fun setBody(v: String) = edit { it.copy(bodyRegex = v.take(1_000)) }
    fun setMoneyIn(v: Boolean) = edit { it.copy(moneyIn = v) }
    fun setEnabled(v: Boolean) = edit { it.copy(enabled = v) }
    fun setSample(v: String) = state.update { it.copy(sample = v.take(1_000)) }
    fun errorShown() = state.update { it.copy(error = null) }

    /** Runs only this rule against the sample, so the user sees exactly what it extracts. */
    fun test(): ParseOutcome? {
        val s = state.value
        if (s.sample.isBlank() || s.rule.toCustomRule().problem() != null) return null
        return SmsParser(listOf(s.rule.toCustomRule())).parse(SmsMessage("", s.sample, clock.millis()), clock.zone, allowUnknownSender = true)
    }

    fun save() = viewModelScope.launch {
        try {
            repo.save(state.value.rule)
            state.update { it.copy(done = true) }
        } catch (e: IllegalArgumentException) {
            state.update { it.copy(error = e.message) }
        }
    }

    fun delete() = viewModelScope.launch {
        if (id != 0L) repo.delete(id)
        state.update { it.copy(done = true) }
    }
}

@Composable
fun ParserRuleEditorScreen(onDone: () -> Unit, viewModel: ParserRuleEditorViewModel = hiltViewModel()) {
    val s = viewModel.state.value
    val snackbar = remember { SnackbarHostState() }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(s.done) { if (s.done) onDone() }
    LaunchedEffect(s.error) { s.error?.let { snackbar.showSnackbar(it); viewModel.errorShown() } }
    val r = s.rule
    val mono = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { HisaabTopBar(if (r.id == 0L) "New rule" else "Edit rule", onDone, actions = { TextButton(onClick = { viewModel.save() }) { Text("Save") } }) },
    ) { padding ->
        if (s.loading) return@Scaffold
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            HisaabTextField(
                r.name, viewModel::setName, label = { Text("Name (shown as the bank)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words), modifier = Modifier.fillMaxWidth(),
            )
            SegmentedChoice(
                options = listOf(false, true),
                selected = r.moneyIn,
                label = { if (it) "Money in" else "Money out" },
                onSelect = viewModel::setMoneyIn,
                modifier = Modifier.fillMaxWidth(),
                fill = true,
            )
            HisaabTextField(
                r.senderRegex, viewModel::setSender, label = { Text("Sender pattern (optional)") }, placeholder = { Text("e.g. COOPBK") },
                singleLine = true, textStyle = mono, modifier = Modifier.fillMaxWidth(),
            )
            HisaabTextField(
                r.bodyRegex, viewModel::setBody, label = { Text("Message pattern") }, textStyle = mono, minLines = 3, modifier = Modifier.fillMaxWidth(),
                isError = r.bodyRegex.isNotBlank() && r.toCustomRule().problem() != null,
                supportingText = { Text(r.toCustomRule().problem()?.takeIf { r.bodyRegex.isNotBlank() } ?: "A regular expression. Spaces in messages are collapsed to single spaces.") },
            )
            HisaabTile(Modifier.fillMaxWidth()) {
                Text("Named groups", style = MaterialTheme.typography.titleSmall)
                Text(
                    "(?<amount>…) is required. Optional: (?<merchant>…), (?<account>…), (?<ref>…), (?<date>…).\n" +
                        "Example: paid (?<amount>[\\d,.]+) to (?<merchant>\\w+) from (?<account>\\d{4})",
                    style = mono.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            HisaabTextField(s.sample, viewModel::setSample, label = { Text("Test with a sample message") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            if (s.sample.isNotBlank()) {
                when (val result = viewModel.test()) {
                    null -> Text("Fix the pattern to test it.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    is ParseOutcome.Parsed ->
                        if (result.sms.templateId.startsWith("custom:")) ParsedPreview(result.sms)
                        else Text("The pattern doesn't match this message.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    is ParseOutcome.NotFinancial -> Text(reasonText(result.reason), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(
                Modifier.fillMaxWidth().toggleable(value = r.enabled, role = Role.Switch, onValueChange = viewModel::setEnabled),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Rule is on", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = r.enabled, onCheckedChange = null)
            }
            Button(onClick = { viewModel.save() }, modifier = Modifier.fillMaxWidth()) { Text("Save rule") }
            if (r.id != 0L) {
                OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.DeleteOutline, null, tint = MaterialTheme.colorScheme.error)
                    Text("  Delete rule", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    if (confirmDelete) {
        ConfirmDialog("Delete this rule?", "Transactions it already found are kept.", "Delete", onConfirm = { viewModel.delete() }, onDismiss = { confirmDelete = false }, destructive = true)
    }
}
