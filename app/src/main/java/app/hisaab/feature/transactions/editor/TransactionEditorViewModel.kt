package app.hisaab.feature.transactions.editor

import app.hisaab.notifications.BudgetAlerts
import android.database.sqlite.SQLiteConstraintException
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.hisaab.core.model.Account
import app.hisaab.core.model.BillLine
import app.hisaab.core.model.Category
import app.hisaab.core.model.InvalidTransactionException
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnGroup
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.core.model.TxnValidationError
import app.hisaab.core.model.requiredCategoryKind
import app.hisaab.core.ui.SnapshotValue
import app.hisaab.data.database.DefaultSeed
import app.hisaab.domain.receipt.ReceiptDraft
import app.hisaab.domain.repository.AccountRepository
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.domain.repository.DuplicateNameException
import app.hisaab.domain.repository.InsertResult
import app.hisaab.domain.repository.MerchantRuleRepository
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.domain.repository.TxnGroupRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import app.hisaab.domain.transactions.EntryHistory
import app.hisaab.domain.transactions.Recorded
import app.hisaab.domain.transactions.ScannedPayment
import app.hisaab.receipt.ReceiptProgress
import app.hisaab.receipt.ReceiptReader
import app.hisaab.receipt.SharedReceipt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
    /** Set while a scanned receipt is being read or checked. */
    val receipt: ReceiptCheck? = null,
    /** Asks before saving a scanned payment that looks already recorded as this. */
    val askAbout: Recorded? = null,
)

/** A scanned receipt shown beside the form it filled in. */
data class ReceiptCheck(
    val scanning: Boolean = true,
    /** Null until the image has been opened. */
    val progress: ReceiptProgress? = null,
    val preview: Bitmap? = null,
    val draft: ReceiptDraft? = null,
    /** What is already recorded and looks like the same payment. */
    val duplicate: Recorded? = null,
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

private const val MAX_NOTES = 500

/** A faster scan would only flash past. */
private const val MIN_SCAN_MS = 800L

@HiltViewModel
class TransactionEditorViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val transactions: TransactionRepository,
    private val categoryRepository: CategoryRepository,
    accountRepository: AccountRepository,
    private val rules: MerchantRuleRepository,
    private val groupRepository: TxnGroupRepository,
    private val clock: Clock,
    private val receipts: ReceiptReader,
    sharedReceipt: SharedReceipt,
    private val budgetAlerts: BudgetAlerts,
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
    private var dateTouched = false
    private var timeTouched = false
    private var scanJob: Job? = null
    private var duplicateJob: Job? = null

    /** What the last scan wrote, so a second scan replaces it but never what the user typed. */
    private var scannedAmount = ""
    private var scannedMerchant = ""
    private var methodScanned = false
    private var scannedRef: String? = null
    private var filledByScan = false
    private var linesScanned = false

    /** Set once the user files an item themselves; learned categories no longer replace theirs. */
    private var lineCategoriesTouched = false
    private var taxCategoryId: Long? = null
    private var activeCategoryIds: Set<Long> = emptySet()

    val state: StateFlow<EditorUiState> = combine(
        // Only what the lists depend on: a scan updates its progress for every line it reads.
        editor.asFlow().map { it.form to it.original }.distinctUntilChanged(),
        categoryRepository.observeAll(),
        accountRepository.observeAll(includeArchived = true),
        groupRepository.observeAll(),
    ) { (form, original), allCategories, allAccounts, allGroups ->
        val kind = form?.type?.requiredCategoryKind()
        EditorUiState(
            categories = if (kind == null) emptyList() else allCategories.filter {
                it.kind == kind && (!it.isArchived || it.id == form.categoryId || form.lines.any { l -> l.categoryId == it.id })
            },
            accounts = allAccounts.filter { !it.isArchived || it.id == form?.accountId || it.id == form?.toAccountId },
            // An archived group stays listed while it's the transaction's own, so switching away and back is possible.
            groups = allGroups.filter { !it.isArchived || it.id == form?.groupId || it.id == original?.groupId || it.id == initialGroupId },
            today = LocalDate.now(clock),
            frequentCategoryIds = form?.let { history.frequentCategories(it.type) }.orEmpty(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EditorUiState(today = LocalDate.now(clock)))

    init {
        viewModelScope.launch {
            history = transactions.entryHistory()
            activeCategoryIds = categoryRepository.observeAll().first().filter { !it.isArchived }.map { it.id }.toSet()
            taxCategoryId = DefaultSeed.TAXES.takeIf { it in activeCategoryIds }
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
                if (savedState.get<Boolean>("shared") == true) sharedReceipt.take()?.let(::scanReceipt)
            }
        }
    }

    /** Reads the receipt and fills in the form for the user to check. */
    fun scanReceipt(image: Uri) {
        scanJob?.cancel()
        editor.update { it.copy(receipt = ReceiptCheck()) }
        scanJob = viewModelScope.launch {
            val minimum = launch { delay(MIN_SCAN_MS) }
            // Launched here, so updates arrive in order on the main thread and none follow a cancelled scan.
            val scanned = receipts.read(image) { progress -> launch { editor.update { it.copy(receipt = ReceiptCheck(progress = progress)) } } }
            if (scanned == null || scanned.draft.isEmpty) {
                editor.update {
                    it.copy(
                        receipt = null,
                        message = if (scanned == null) "Couldn't open that image" else "Couldn't read this receipt. Try a sharper, closer photo",
                    )
                }
                return@launch
            }
            minimum.join()
            editor.update { it.copy(receipt = ReceiptCheck(scanning = false, preview = scanned.preview, draft = scanned.draft)) }
            fillFrom(scanned.draft)
            checkDuplicate()
        }
    }

    /** Does nothing once the form is filled in: the button can still be tapped while the scan fades out. */
    fun stopScan() {
        if (editor.value.receipt?.scanning == true) closeReceipt()
    }

    fun closeReceipt() {
        scanJob?.cancel()
        duplicateJob?.cancel()
        editor.update { it.copy(receipt = null) }
    }

    fun pickReceiptAmount(amount: Money) {
        scannedAmount = amountText(amount)
        edit { it.copy(amountText = scannedAmount) }
        checkDuplicate()
    }

    private fun amountText(amount: Money) = MoneyFormat.format(amount, showSymbol = false).replace(",", "")

    private fun fillFrom(draft: ReceiptDraft) {
        val old = editor.value.form ?: return
        filledByScan = true
        val fillAmount = old.amountText.isBlank() || old.amountText == scannedAmount
        val fillMerchant = old.merchant.isBlank() || old.merchant == scannedMerchant
        if (fillAmount) scannedAmount = draft.amount?.let(::amountText).orEmpty()
        if (fillMerchant) scannedMerchant = draft.merchant.orEmpty()
        val now = ZonedDateTime.now(clock)
        val date = draft.date ?: now.toLocalDate()
        // A past day without a time is noon, not the time of scanning.
        val time = draft.time ?: if (date == now.toLocalDate()) LocalTime.of(now.hour, now.minute) else LocalTime.NOON
        val fillMethod = !methodTouched || methodScanned
        if (fillMethod) {
            methodScanned = draft.paymentMethod != null
            methodTouched = methodScanned
        }
        scannedRef = draft.upiRef
        // Items from an earlier scan are replaced; ones the user added by hand stay.
        val fillLines = old.lines.isEmpty() || linesScanned
        if (fillLines) {
            linesScanned = draft.lines.isNotEmpty()
            lineCategoriesTouched = false
        }
        editLearning {
            it.copy(
                amountText = if (fillAmount) scannedAmount else it.amountText,
                merchant = if (fillMerchant) scannedMerchant else it.merchant,
                date = if (dateTouched) it.date else date,
                time = if (timeTouched || dateTouched) it.time else time,
                paymentMethod = draft.paymentMethod?.takeIf { fillMethod } ?: it.paymentMethod,
                lines = if (fillLines) draft.lines else it.lines,
            )
        }
        if (fillLines) learnLineCategories()
        if (fillMerchant) suggestCategory(scannedMerchant, debounceMs = 0)
    }

    /** Often the bank's SMS was recorded first. Only warns: two equal payments on one day are possible. */
    private fun checkDuplicate() {
        duplicateJob?.cancel()
        if (editor.value.receipt?.draft == null) return
        duplicateJob = viewModelScope.launch {
            val form = editor.value.form ?: return@launch
            val match = alreadyRecorded(form)
            editor.update { it.copy(receipt = it.receipt?.copy(duplicate = match)) }
        }
    }

    private suspend fun alreadyRecorded(form: TransactionForm): Recorded? {
        val day = form.date.atStartOfDay(clock.zone)
        // A day wider on each side, for entries made in another time zone.
        val near = transactions.observeBetween(
            day.minusDays(ScannedPayment.NEARBY_DAYS + 1).toInstant(),
            day.plusDays(ScannedPayment.NEARBY_DAYS + 2).toInstant(),
        ).first()
        return ScannedPayment(form.type, MoneyFormat.parse(form.amountText, form.currency), form.currency, form.date, form.merchant, scannedRef, form.lines).findIn(near)
            ?.let { found -> found.copy(groupName = found.groupId?.let { groupRepository.get(it) }?.name) }
    }

    // --- bill items ---

    /** [index] past the end adds a line. */
    fun setLine(index: Int, line: BillLine) {
        val old = editor.value.form?.lines?.getOrNull(index)
        if (old?.categoryId != line.categoryId) lineCategoriesTouched = true
        edit { f -> f.copy(lines = if (index in f.lines.indices) f.lines.mapIndexed { i, l -> if (i == index) line else l } else f.lines + line) }
    }

    fun removeLine(index: Int) = edit { f -> f.copy(lines = f.lines.filterIndexed { i, _ -> i != index }) }

    /** Null files them under the expense's own category. */
    fun setLineCategory(indices: Set<Int>, categoryId: Long?) {
        lineCategoriesTouched = true
        edit { f -> f.copy(lines = f.lines.mapIndexed { i, l -> if (i in indices) l.copy(categoryId = categoryId) else l }) }
    }

    /** Files the items of a new bill the way the user filed them before, at this shop first. */
    private fun learnLineCategories() {
        if (lineCategoriesTouched || !linesScanned) return
        edit { f -> f.copy(lines = f.lines.map { it.copy(categoryId = history.lineCategory(it, f.merchant, taxCategoryId)?.takeIf { id -> id in activeCategoryIds }) }) }
    }

    /** The payment is already recorded, usually from the bank's SMS: gives that one the items instead of adding another. */
    fun addItemsToDuplicate() {
        val e = editor.value
        val form = e.form ?: return
        val id = (e.askAbout ?: e.receipt?.duplicate)?.single?.id ?: return
        if (e.saving || form.lines.isEmpty()) return
        editor.update { it.copy(saving = true, askAbout = null) }
        viewModelScope.launch {
            try {
                val old = requireNotNull(transactions.get(id)) { "That transaction no longer exists" }
                val notes = listOfNotNull(old.notes, form.notes.trim().ifEmpty { null }).distinct().joinToString("\n").take(MAX_NOTES)
                val filled = old.copy(
                    lines = form.lines,
                    categoryId = form.categoryId.takeIf { categoryTouched || old.categoryId == null || old.categoryId == DefaultSeed.OTHER_EXPENSE } ?: old.categoryId,
                    merchant = old.merchant ?: form.merchant.trim().ifEmpty { null },
                    notes = notes.ifEmpty { null },
                    groupId = old.groupId ?: form.groupId,
                    // A possible duplicate still waits for its own Merge or Keep both.
                    status = if (old.isPendingDuplicate) old.status else TxnStatus.VERIFIED,
                )
                try {
                    // With the reference, a bank SMS that arrives later is recognised as this payment.
                    transactions.update(filled.copy(upiRef = old.upiRef ?: refFor(e)))
                } catch (_: SQLiteConstraintException) {
                    transactions.update(filled) // Another entry already has that reference.
                }
                budgetAlerts.checkSoon()
                editor.update { it.copy(saving = false, done = true) }
            } catch (ex: InvalidTransactionException) {
                editor.update { it.copy(saving = false, message = describe(ex.errors)) }
            } catch (ex: IllegalArgumentException) {
                editor.update { it.copy(saving = false, message = ex.message ?: "Couldn't save") }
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
        checkDuplicate()
    }

    fun setAmount(text: String) {
        // Digits, one dot and grouping commas only; MoneyFormat.parse does the real validation.
        val cleaned = text.filter { it.isDigit() || it == '.' || it == ',' }.take(18)
        edit { it.copy(amountText = cleaned) }
        checkDuplicate()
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
        methodScanned = false
        editLearning { it.copy(paymentMethod = method) }
    }

    fun setMerchant(text: String) {
        editLearning { it.copy(merchant = text.take(80)) }
        learnLineCategories()
        editor.update { e -> e.copy(merchantSuggestions = e.form?.let { history.merchants(it.type, text) }.orEmpty()) }
        suggestCategory(text)
    }

    /** A past name was tapped: fill in everything known about it right away. */
    fun pickMerchant(name: String) {
        editLearning { it.copy(merchant = name) }
        learnLineCategories()
        editor.update { it.copy(merchantSuggestions = emptyList()) }
        suggestCategory(name, debounceMs = 0)
    }

    fun setNotes(text: String) = edit { it.copy(notes = text.take(MAX_NOTES)) }
    fun setDate(date: LocalDate) {
        dateTouched = true
        edit { it.copy(date = date) }
        checkDuplicate()
    }

    fun setTime(time: LocalTime) {
        timeTouched = true
        edit { it.copy(time = time) }
    }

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

    fun save() = save(asked = false)

    /** The user was asked and it is a separate payment. */
    fun saveAsNew() = save(asked = true)

    fun dismissAsk() = editor.update { it.copy(askAbout = null) }

    private fun save(asked: Boolean) {
        val e = editor.value
        val form = e.form ?: return
        if (e.saving) return
        if (form.errors().isNotEmpty()) {
            editor.update { it.copy(showErrors = true) }
            return
        }
        editor.update { it.copy(saving = true, showErrors = true, askAbout = null) }
        viewModelScope.launch {
            try {
                // Looked up again: the warning on the receipt card may have been scrolled away or closed.
                val recorded = if (filledByScan && !asked) alreadyRecorded(form) else null
                if (recorded != null) {
                    editor.update { it.copy(saving = false, askAbout = recorded) }
                    return@launch
                }
                val txn = form.toTransaction(clock.zone, e.original)
                if (e.original != null) transactions.update(txn) else add(txn, refFor(e))
                learnIfCorrected(form, e.suggestedCategoryId)
                budgetAlerts.checkSoon()
                editor.update { it.copy(saving = false, done = true) }
            } catch (ex: InvalidTransactionException) {
                editor.update { it.copy(saving = false, message = describe(ex.errors)) }
            } catch (ex: IllegalArgumentException) {
                editor.update { it.copy(saving = false, message = ex.message ?: "Couldn't save") }
            }
        }
    }

    /** Closing the receipt card doesn't undo the scan: the reference still belongs to a form that holds its amount. */
    private fun refFor(e: EditorState): String? = scannedRef?.takeIf { e.receipt != null || e.form?.amountText == scannedAmount }

    /** The UPI reference lets a bank SMS that arrives later be recognised as this same payment. */
    private suspend fun add(txn: Transaction, upiRef: String?) {
        val result = transactions.add(if (txn.type == TxnType.EXPENSE) txn.copy(upiRef = upiRef) else txn)
        // The user was warned and still wants it; a reference can only be stored once.
        if (result is InsertResult.Duplicate) transactions.add(txn)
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
