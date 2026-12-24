package app.hisaab.feature.transactions.editor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.hisaab.core.model.Account
import app.hisaab.core.model.Category
import app.hisaab.core.model.InvalidTransactionException
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnGroup
import app.hisaab.core.model.TxnType
import app.hisaab.core.model.TxnValidationError
import app.hisaab.core.model.requiredCategoryKind
import app.hisaab.core.ui.SnapshotValue
import app.hisaab.domain.repository.AccountRepository
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.domain.repository.DuplicateNameException
import app.hisaab.domain.repository.MerchantRuleRepository
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.domain.repository.TxnGroupRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import app.hisaab.domain.transactions.EntryHistory
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import javax.inject.Inject

data class EditorState(
    val loading: Boolean = true,
    val isEdit: Boolean = false,
    /** Null while loading. */
    val form: TransactionForm? = null,
    /** Errors are only shown after the first save attempt, so an empty form isn't covered in red. */
    val showErrors: Boolean = false,
    val suggestedCategoryId: Long? = null,
    /** Past names matching what is typed in the merchant field. */
    val merchantSuggestions: List<String> = emptyList(),
    val saving: Boolean = false,
    val done: Boolean = false,
    val message: String? = null,
    val original: Transaction? = null,
)

/** Lists the form chooses from. These may arrive asynchronously; the form itself lives in [TransactionEditorViewModel.editor]. */
data class EditorUiState(
    /** Categories of the kind the current type needs (plus the current one even if archived). */
    val categories: List<Category> = emptyList(),
    val accounts: List<Account> = emptyList(),
    /** Active groups, plus the transaction's own group even if archived. */
    val groups: List<TxnGroup> = emptyList(),
    val today: LocalDate = LocalDate.MIN,
    /** Category ids by how often they're used for the current type. */
    val frequentCategoryIds: List<Long> = emptyList(),
)

@HiltViewModel
class TransactionEditorViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val transactions: TransactionRepository,
    categoryRepository: CategoryRepository,
    accountRepository: AccountRepository,
    private val rules: MerchantRuleRepository,
    private val groupRepository: TxnGroupRepository,
    private val clock: Clock,
) : ViewModel() {

    private val editId: Long = savedState.get<Long>("id") ?: 0L
    private val initialType: TxnType = savedState.get<String>("type")
        ?.let { name -> TxnType.entries.firstOrNull { it.name == name } }
        ?.takeIf { it in EditableTypes } ?: TxnType.EXPENSE
    private val initialGroupId: Long? = savedState.get<Long>("groupId")?.takeIf { it != 0L }

    /** Read directly by the screen: text fields need synchronous state (see SnapshotValue). */
    val editor = SnapshotValue(EditorState(isEdit = editId != 0L))
    private var categoryTouched = false
    private var methodTouched = false
    private var accountTouched = false
    private var history = EntryHistory()
    private var suggestJob: Job? = null

    val state: StateFlow<EditorUiState> = combine(
        editor.asFlow(),
        categoryRepository.observeAll(),
        accountRepository.observeAll(includeArchived = true),
        groupRepository.observeAll(),
    ) { e, allCategories, allAccounts, allGroups ->
        val form = e.form
        val kind = form?.type?.requiredCategoryKind()
        EditorUiState(
            categories = if (kind == null) emptyList() else allCategories.filter {
                it.kind == kind && (!it.isArchived || it.id == form.categoryId)
            },
            accounts = allAccounts.filter { !it.isArchived || it.id == form?.accountId || it.id == form?.toAccountId },
            // An archived group stays listed while it's the transaction's own, so switching away and back is possible.
            groups = allGroups.filter { !it.isArchived || it.id == form?.groupId || it.id == e.original?.groupId || it.id == initialGroupId },
            today = LocalDate.now(clock),
            frequentCategoryIds = form?.let { history.frequentCategories(it.type) }.orEmpty(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EditorUiState(today = LocalDate.now(clock)))

    init {
        viewModelScope.launch {
            history = transactions.entryHistory()
            if (editId != 0L) {
                val t = transactions.get(editId)
                if (t == null) {
                    editor.update { it.copy(loading = false, done = true, message = "That transaction no longer exists") }
                    return@launch
                }
                // An existing choice counts as the user's: don't replace it with a suggestion.
                categoryTouched = true
                methodTouched = true
                accountTouched = true
                editor.update { it.copy(loading = false, form = TransactionForm.from(t), original = t) }
            } else {
                val now = ZonedDateTime.now(clock)
                val presetGroup = initialGroupId?.takeIf { groupRepository.get(it) != null }
                editor.update {
                    it.copy(
                        loading = false,
                        form = withLearnedPayment(
                            TransactionForm(
                                type = initialType,
                                date = now.toLocalDate(),
                                time = LocalTime.of(now.hour, now.minute),
                                paymentMethod = PaymentMethod.UPI,
                                groupId = presetGroup,
                            ),
                        ),
                    )
                }
            }
        }
    }

    private fun edit(block: (TransactionForm) -> TransactionForm) {
        editor.update { e -> e.form?.let { e.copy(form = block(it)) } ?: e }
    }

    fun setType(type: TxnType) {
        val old = editor.value.form ?: return
        if (old.type == type) return
        val keepCategory = old.type.requiredCategoryKind() == type.requiredCategoryKind()
        if (!keepCategory) categoryTouched = false
        editLearning {
            it.copy(
                type = type,
                categoryId = if (keepCategory) it.categoryId else null,
                // An account the user didn't choose shouldn't become the source of a transfer.
                accountId = if (type == TxnType.TRANSFER && !accountTouched) null else it.accountId,
                toAccountId = if (type == TxnType.TRANSFER) it.toAccountId else null,
                countInNextMonth = type == TxnType.INCOME && it.countInNextMonth,
            )
        }
        editor.update { it.copy(suggestedCategoryId = null, merchantSuggestions = emptyList()) }
        if (!keepCategory) suggestCategory(old.merchant)
    }

    fun setAmount(text: String) {
        // Digits, one dot and grouping commas only; MoneyFormat.parse does the real validation.
        val cleaned = text.filter { it.isDigit() || it == '.' || it == ',' }.take(18)
        edit { it.copy(amountText = cleaned) }
    }

    fun setCategory(id: Long) {
        categoryTouched = true
        editLearning { it.copy(categoryId = id) }
    }

    fun setAccount(id: Long?) {
        accountTouched = true
        editLearning { it.copy(accountId = id) }
    }

    fun setToAccount(id: Long?) = edit { it.copy(toAccountId = id) }

    fun setGroup(id: Long?) = edit { it.copy(groupId = id) }

    /** "+ New group" from the editor: creates it with defaults and selects it. Returns an error to show, if any. */
    fun createGroup(name: String, icon: String, color: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                val id = groupRepository.add(TxnGroup(name = name, icon = icon, color = color))
                setGroup(id)
                onResult(null)
            } catch (ex: DuplicateNameException) {
                onResult(ex.message)
            } catch (ex: IllegalArgumentException) {
                onResult(ex.message ?: "Couldn't create the group")
            }
        }
    }

    fun setPaymentMethod(method: PaymentMethod) {
        methodTouched = true
        editLearning { it.copy(paymentMethod = method) }
    }

    fun setMerchant(text: String) {
        editLearning { it.copy(merchant = text.take(80)) }
        editor.update { e -> e.copy(merchantSuggestions = e.form?.let { history.merchants(it.type, text) }.orEmpty()) }
        suggestCategory(text)
    }

    /** A past name was tapped: fill in everything known about it right away. */
    fun pickMerchant(name: String) {
        editLearning { it.copy(merchant = name) }
        editor.update { it.copy(merchantSuggestions = emptyList()) }
        suggestCategory(name, debounceMs = 0)
    }

    fun setNotes(text: String) = edit { it.copy(notes = text.take(500)) }
    fun setDate(date: LocalDate) = edit { it.copy(date = date) }
    fun setTime(time: LocalTime) = edit { it.copy(time = time) }
    fun setCountInNextMonth(value: Boolean) = edit { it.copy(countInNextMonth = value) }
    fun messageShown() = editor.update { it.copy(message = null) }

    /**
     * Fills the category from merchant rules, or else from the last time this merchant was used, while the user
     * hasn't picked one. Read-only: no hit recorded.
     */
    private fun suggestCategory(merchant: String, debounceMs: Long = SUGGEST_DEBOUNCE_MS) {
        suggestJob?.cancel()
        if (merchant.isBlank()) {
            applySuggestion(null)
            return
        }
        suggestJob = viewModelScope.launch {
            delay(debounceMs)
            val type = editor.value.form?.type ?: return@launch
            val kind = type.requiredCategoryKind() ?: return@launch
            val suggestion = listOf(rules.suggest(merchant)?.categoryId, history.categoryFor(type, merchant))
                .firstOrNull { id -> id != null && state.value.categories.any { it.id == id && it.kind == kind } }
            applySuggestion(suggestion)
        }
    }

    /** A category filled in for an earlier merchant goes away with it; one the user picked stays. */
    private fun applySuggestion(categoryId: Long?) {
        editor.update { it.copy(suggestedCategoryId = categoryId) }
        if (!categoryTouched) editLearning { it.copy(categoryId = categoryId) }
    }

    /** Edits the form, then refreshes the payment defaults that depend on it. */
    private fun editLearning(block: (TransactionForm) -> TransactionForm) = edit { withLearnedPayment(block(it)) }

    /** Fills payment method and account from past entries, leaving whatever the user picked. */
    private fun withLearnedPayment(form: TransactionForm): TransactionForm {
        if (!form.usesCategory || (methodTouched && accountTouched)) return form
        val learned = history.payment(
            type = form.type,
            merchant = form.merchant,
            categoryId = form.categoryId,
            parentCategoryId = state.value.categories.firstOrNull { it.id == form.categoryId }?.parentId,
        ) { (!methodTouched || it.method == form.paymentMethod) && (!accountTouched || it.accountId == form.accountId) }
        return form.copy(
            paymentMethod = when {
                methodTouched -> form.paymentMethod
                learned != null -> learned.method
                accountTouched -> TransactionForm.defaultMethodFor(state.value.accounts.firstOrNull { it.id == form.accountId }?.type)
                else -> PaymentMethod.UPI
            },
            accountId = if (accountTouched) form.accountId else learned?.accountId,
        )
    }

    fun save() {
        val e = editor.value
        val form = e.form ?: return
        if (e.saving) return
        if (form.errors().isNotEmpty()) {
            editor.update { it.copy(showErrors = true) }
            return
        }
        editor.update { it.copy(saving = true, showErrors = true) }
        viewModelScope.launch {
            try {
                val txn = form.toTransaction(clock.zone, e.original)
                if (e.original != null) transactions.update(txn) else transactions.add(txn)
                learnIfCorrected(form, e.suggestedCategoryId)
                editor.update { it.copy(saving = false, done = true) }
            } catch (ex: InvalidTransactionException) {
                editor.update { it.copy(saving = false, message = describe(ex.errors)) }
            } catch (ex: IllegalArgumentException) {
                editor.update { it.copy(saving = false, message = ex.message ?: "Couldn't save") }
            }
        }
    }

    /** When the user picks a different category than the rules suggested, remember it for this merchant. */
    private suspend fun learnIfCorrected(form: TransactionForm, suggested: Long?) {
        val merchant = form.merchant.trim()
        val categoryId = form.categoryId ?: return
        if (merchant.isEmpty() || !form.usesCategory || !categoryTouched || categoryId == suggested) return
        if (merchantAndCategoryUnchanged(form)) return
        rules.learn(merchant, categoryId)
    }

    /** Editing an old row without touching merchant or category shouldn't create rules. */
    private fun merchantAndCategoryUnchanged(form: TransactionForm): Boolean {
        val original = editor.value.original ?: return false
        return original.merchant.orEmpty().trim() == form.merchant.trim() && original.categoryId == form.categoryId
    }

    fun delete() {
        val id = editor.value.original?.id ?: return
        viewModelScope.launch {
            transactions.delete(id)
            editor.update { it.copy(done = true) }
        }
    }

    companion object {
        const val SUGGEST_DEBOUNCE_MS = 300L

        fun describe(errors: List<TxnValidationError>): String = errors.joinToString("\n") {
            when (it) {
                TxnValidationError.AMOUNT_NOT_POSITIVE -> "Amount must be more than zero"
                TxnValidationError.CATEGORY_REQUIRED -> "Choose a category"
                TxnValidationError.CATEGORY_NOT_FOUND -> "That category was deleted. Choose another"
                TxnValidationError.CATEGORY_KIND_MISMATCH -> "That category doesn't fit this type"
                TxnValidationError.TRANSFER_NEEDS_TWO_ACCOUNTS -> "A transfer needs both accounts"
                TxnValidationError.TRANSFER_SAME_ACCOUNT -> "Choose two different accounts"
                TxnValidationError.TRANSFER_HAS_CATEGORY -> "Transfers don't have a category"
                TxnValidationError.TO_ACCOUNT_ONLY_FOR_TRANSFER -> "Only transfers have a destination account"
                TxnValidationError.CONFIDENCE_OUT_OF_RANGE -> "Invalid detection confidence"
                TxnValidationError.GROUP_NOT_FOUND -> "That group was deleted. Choose another"
            }
        }
    }
}
