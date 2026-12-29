package app.hisaab.navigation

import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.Icons
import app.hisaab.core.designsystem.theme.CategoryTone
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Home
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.serialization.Serializable

@Serializable data object HomeRoute
@Serializable data object TransactionsRoute
@Serializable data object ScanRoute
@Serializable data object InsightsRoute
@Serializable data object SettingsRoute

/** Add when [id] is 0, otherwise edit. [type] is a TxnType name; property names are read by the view model. */
/** [groupId] preselects a group for a new transaction ("Add to this group"). [shared] reads the waiting image, scanned here or shared by another app. */
@Serializable data class TransactionEditorRoute(val type: String = "EXPENSE", val id: Long = 0, val groupId: Long = 0, val shared: Boolean = false)
@Serializable data class TransactionDetailRoute(val id: Long)
@Serializable data object CategoriesRoute
@Serializable data class CategoryEditorRoute(val kind: String = "EXPENSE", val id: Long = 0, val parentId: Long = 0)
@Serializable data object GroupsRoute
@Serializable data class GroupEditorRoute(val id: Long = 0)
/** [month] "yyyy-MM" limits the totals to that month; empty means the whole group. */
@Serializable data class GroupDetailRoute(val id: Long, val month: String = "")
@Serializable data object BudgetsRoute
@Serializable data object RecurringRoute
/** Add when [id] is 0, otherwise edit. [fromTransactionId] prefills a new rule from a transaction ("Make recurring"). */
@Serializable data class RecurringEditorRoute(val id: Long = 0, val fromTransactionId: Long = 0)
@Serializable data object AccountsRoute
@Serializable data class AccountEditorRoute(val id: Long = 0)
@Serializable data object OnboardingRoute
@Serializable data object ReviewRoute
@Serializable data object SmsSettingsRoute
@Serializable data object PasteSmsRoute
@Serializable data object ParserRulesRoute
@Serializable data class ParserRuleEditorRoute(val id: Long = 0, val sampleLogId: Long = 0)
@Serializable data object SmsMessagesRoute
@Serializable data object MerchantRulesRoute
@Serializable data class MerchantRuleEditorRoute(val id: Long = 0)

/** [month] is "yyyy-MM"; empty means the current month. Property names are read by the view models. */
@Serializable data class CategoryDetailRoute(val id: Long, val month: String = "")
@Serializable data class MonthDetailRoute(val month: String = "")
@Serializable data object ReportsRoute
@Serializable data object BackupRoute
@Serializable data object AboutRoute
/** [month] is "yyyy-MM". */
@Serializable data class ReportDetailRoute(val month: String)

/** Notification links (explicit intents only; there is no exported intent filter). */
object DeepLinks {
    const val TRANSACTION = "hisaab://transaction"
    const val EDIT = "hisaab://edit"
    const val REVIEW = "hisaab://review"
    const val TRANSACTIONS = "hisaab://transactions"
    const val ADD = "hisaab://add"
    const val ADD_INCOME = "hisaab://add?type=INCOME"
    const val REPORT = "hisaab://report"
    const val RECURRING = "hisaab://recurring"
    const val BUDGETS = "hisaab://budgets"
}

/** Pages with their own place in the floating bar. The rest open from the More sheet ([MoreDestination]). */
enum class TopLevelDestination(
    val route: Any,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    HOME(HomeRoute, "Home", Icons.Rounded.Home, Icons.Outlined.Home),
    TRANSACTIONS(TransactionsRoute, "Activity", Icons.AutoMirrored.Rounded.ReceiptLong, Icons.AutoMirrored.Outlined.ReceiptLong),
    SCAN(ScanRoute, "Scan", Icons.Rounded.DocumentScanner, Icons.Outlined.DocumentScanner),
}

enum class MoreDestination(val route: Any, val label: String, val icon: ImageVector, val tone: CategoryTone) {
    INSIGHTS(InsightsRoute, "Insights", Icons.Outlined.Insights, CategoryTone.VIOLET),
    REPORTS(ReportsRoute, "Reports", Icons.Outlined.Description, CategoryTone.PINK),
    ACCOUNTS(AccountsRoute, "Accounts", Icons.Outlined.AccountBalance, CategoryTone.BLUE),
    BUDGETS(BudgetsRoute, "Budgets", Icons.Outlined.Savings, CategoryTone.VIOLET),
    GROUPS(GroupsRoute, "Groups", Icons.Outlined.Folder, CategoryTone.ORANGE),
    RECURRING(RecurringRoute, "Recurring", Icons.Outlined.EventRepeat, CategoryTone.GREEN),
    CATEGORIES(CategoriesRoute, "Categories", Icons.Outlined.Category, CategoryTone.YELLOW),
    RULES(MerchantRulesRoute, "Merchant rules", Icons.Outlined.Storefront, CategoryTone.PINK),
    SMS(SmsSettingsRoute, "Bank SMS", Icons.Outlined.Sms, CategoryTone.GREEN),
    BACKUP(BackupRoute, "Backup", Icons.Outlined.Backup, CategoryTone.TEAL),
    SETTINGS(SettingsRoute, "Settings", Icons.Outlined.Settings, CategoryTone.SLATE),
}
