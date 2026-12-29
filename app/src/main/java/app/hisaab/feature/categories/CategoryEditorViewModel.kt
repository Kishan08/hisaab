package app.hisaab.feature.categories

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.theme.CategoryTone
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.data.repository.BudgetRepository
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.domain.repository.DuplicateNameException
import app.hisaab.domain.repository.InUseException
import app.hisaab.notifications.BudgetAlerts
import dagger.hilt.android.lifecycle.HiltViewModel
import app.hisaab.core.ui.SnapshotValue
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the delete button leads to, decided after counting what still uses the category. */
sealed interface DeletePrompt {
    data object Confirm : DeletePrompt
    data class Reassign(val transactionCount: Int, val choices: List<Category>) : DeletePrompt
    data object HasSubcategories : DeletePrompt
}

data class CategoryForm(
    val name: String = "",
    val icon: String = "category",
    val color: String = CategoryTone.SLATE.name,
    val parentId: Long? = null,
    /** Top-level expense categories only: money put aside (SIP, PPF), not counted as spending. */
    val isInvestment: Boolean = false,
)

data class CategoryEditorUiState(
    val loading: Boolean = true,
    val kind: CategoryKind = CategoryKind.EXPENSE,
    val original: Category? = null,
    val form: CategoryForm = CategoryForm(),
    val nameError: String? = null,
    val deletePrompt: DeletePrompt? = null,
    /** Its budget, which is removed with it. Looked up when deleting. */
    val budgetId: Long? = null,
    val message: String? = null,
    val done: Boolean = false,
) {
    val isEdit get() = original != null
}

data class CategoryChoices(
    /** Top-level categories of the same kind this one may be placed under. */
    val parentChoices: List<Category> = emptyList(),
    /** A category with subcategories can't become a subcategory itself. */
    val hasChildren: Boolean = false,
)

@HiltViewModel
class CategoryEditorViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: CategoryRepository,
    private val budgets: BudgetRepository,
    private val budgetAlerts: BudgetAlerts,
) : ViewModel() {

    private val id: Long = savedState.get<Long>("id") ?: 0L
    private val routeKind: CategoryKind = savedState.get<String>("kind")
        ?.let { k -> CategoryKind.entries.firstOrNull { it.name == k } } ?: CategoryKind.EXPENSE
    private val presetParent: Long? = savedState.get<Long>("parentId")?.takeIf { it != 0L }

    /** Snapshot state so the name field types reliably (see SnapshotValue). */
    private val local = SnapshotValue(CategoryEditorUiState(kind = routeKind))
    val state: CategoryEditorUiState get() = local.value

    val choices: StateFlow<CategoryChoices> = repo.observeAll().map { all ->
        val kind = local.value.original?.kind ?: routeKind
        CategoryChoices(
            parentChoices = all.filter { it.kind == kind && it.parentId == null && !it.isArchived && it.id != id },
            hasChildren = id != 0L && all.any { it.parentId == id },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, CategoryChoices())

    init {
        viewModelScope.launch {
            if (id == 0L) {
                val default = if (routeKind == CategoryKind.INCOME) CategoryTone.GREEN else CategoryTone.VIOLET
                local.update { it.copy(loading = false, form = CategoryForm(color = default.name, parentId = presetParent)) }
            } else {
                val c = repo.get(id)
                if (c == null) {
                    local.update { it.copy(loading = false, done = true) }
                } else {
                    local.update {
                        it.copy(loading = false, kind = c.kind, original = c, form = CategoryForm(c.name, c.icon, c.color, c.parentId, c.isInvestment))
                    }
                }
            }
        }
    }

    private fun edit(block: (CategoryForm) -> CategoryForm) = local.update { it.copy(form = block(it.form), nameError = null) }

    fun setName(v: String) = edit { it.copy(name = v.take(40)) }
    fun setIcon(v: String) = edit { it.copy(icon = v) }
    fun setColor(v: String) = edit { it.copy(color = v) }
    fun setParent(v: Long?) = edit { it.copy(parentId = v) }
    fun setInvestment(v: Boolean) = edit { it.copy(isInvestment = v) }
    fun messageShown() = local.update { it.copy(message = null) }
    fun dismissDelete() = local.update { it.copy(deletePrompt = null) }

    fun save() {
        val s = state
        val name = s.form.name.trim()
        if (name.isEmpty()) {
            local.update { it.copy(nameError = "Enter a name") }
            return
        }
        // Only a top-level expense category can be an investment; its subcategories follow it.
        val investment = s.form.isInvestment && s.kind == CategoryKind.EXPENSE && s.form.parentId == null
        viewModelScope.launch {
            try {
                val original = s.original
                if (original == null) {
                    repo.add(Category(name = name, kind = s.kind, parentId = s.form.parentId, icon = s.form.icon, color = s.form.color, isInvestment = investment))
                } else {
                    repo.update(original.copy(name = name, parentId = s.form.parentId, icon = s.form.icon, color = s.form.color, isInvestment = investment))
                }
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
        val s = state
        val original = s.original ?: return
        viewModelScope.launch {
            val prompt = when {
                choices.value.hasChildren -> DeletePrompt.HasSubcategories
                else -> {
                    val count = repo.transactionCount(original.id)
                    if (count == 0) DeletePrompt.Confirm
                    else DeletePrompt.Reassign(
                        transactionCount = count,
                        choices = repo.observeAll().first().filter { it.kind == original.kind && it.id != original.id && !it.isArchived },
                    )
                }
            }
            val budget = budgets.observeAll().first().firstOrNull { it.categoryId == original.id }
            local.update { it.copy(deletePrompt = prompt, budgetId = budget?.id) }
        }
    }

    fun delete(replacementId: Long? = null) {
        val original = state.original ?: return
        local.update { it.copy(deletePrompt = null) }
        viewModelScope.launch {
            try {
                if (replacementId == null) repo.delete(original.id) else repo.reassignAndDelete(original.id, replacementId)
                state.budgetId?.let(budgetAlerts::clear)
                local.update { it.copy(done = true) }
            } catch (e: InUseException) {
                local.update { it.copy(message = e.message) }
            } catch (e: IllegalArgumentException) {
                local.update { it.copy(message = e.message) }
            }
        }
    }
}
