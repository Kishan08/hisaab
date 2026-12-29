package app.hisaab.navigation

import app.hisaab.feature.budgets.BudgetsScreen
import android.content.Intent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDeepLink
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navDeepLink
import app.hisaab.core.ui.AppMessages
import app.hisaab.feature.accounts.AccountEditorScreen
import app.hisaab.feature.accounts.AccountsScreen
import app.hisaab.feature.categories.CategoriesScreen
import app.hisaab.feature.categories.CategoryEditorScreen
import app.hisaab.feature.categories.MerchantRuleEditorScreen
import app.hisaab.feature.categories.MerchantRulesScreen
import app.hisaab.feature.groups.GroupDetailScreen
import app.hisaab.feature.groups.GroupEditorScreen
import app.hisaab.feature.groups.GroupsScreen
import app.hisaab.feature.home.HomeScreen
import app.hisaab.feature.insights.CategoryDetailScreen
import app.hisaab.feature.insights.InsightsScreen
import app.hisaab.feature.insights.MonthDetailScreen
import app.hisaab.feature.onboarding.OnboardingScreen
import app.hisaab.feature.recurring.RecurringEditorScreen
import app.hisaab.feature.recurring.RecurringScreen
import app.hisaab.feature.reports.ReportDetailScreen
import app.hisaab.feature.reports.ReportsScreen
import app.hisaab.feature.review.ReviewScreen
import app.hisaab.feature.scan.ScanScreen
import app.hisaab.feature.settings.AboutScreen
import app.hisaab.feature.settings.BackupScreen
import app.hisaab.feature.settings.SettingsScreen
import app.hisaab.feature.sms.ParserRuleEditorScreen
import app.hisaab.feature.sms.ParserRulesScreen
import app.hisaab.feature.sms.PasteSmsScreen
import app.hisaab.feature.sms.SmsMessagesScreen
import app.hisaab.feature.sms.SmsSettingsScreen
import app.hisaab.feature.transactions.TransactionsScreen
import app.hisaab.feature.transactions.detail.TransactionDetailScreen
import app.hisaab.feature.transactions.editor.TransactionEditorScreen
import kotlinx.coroutines.flow.Flow

@Composable
fun HisaabAppShell(
    startDestination: Any,
    intents: Flow<Intent>,
    appMessages: AppMessages,
    /** True when an image scanned here or shared by another app is waiting and the app is unlocked. */
    receiptWaiting: Boolean = false,
    navController: NavHostController = rememberNavController(),
) {
    val snackbar = remember { SnackbarHostState() }
    // One at a time: a newer message waits until the current one is dismissed or times out.
    LaunchedEffect(appMessages) {
        appMessages.messages.collect { m ->
            val result = snackbar.showSnackbar(m.text, actionLabel = m.actionLabel, withDismissAction = m.actionLabel != null, duration = if (m.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) appMessages.runAction(m)
        }
    }
    // Notification taps while the app is already open arrive as new intents.
    LaunchedEffect(navController) { intents.collect { navController.handleDeepLink(it) } }
    val backStack by navController.currentBackStackEntryAsState()
    val destination = backStack?.destination
    val current = TopLevelDestination.entries.firstOrNull { top ->
        destination?.hierarchy?.any { it.hasRoute(top.route::class) } == true
    }
    val onTopLevel = current != null

    // First-run setup comes first; the receipt waits until it's done.
    val ready = destination != null && !destination.hasRoute(OnboardingRoute::class)
    LaunchedEffect(receiptWaiting, ready) {
        if (receiptWaiting && ready) navController.navigate(TransactionEditorRoute(shared = true))
    }

    val navigateTopLevel: (TopLevelDestination) -> Unit = { top ->
        navController.navigate(top.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    var moreOpen by rememberSaveable { mutableStateOf(false) }
    val bottomSpace = floatingBarSpace

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        // Pages under the floating bar draw to the bottom edge; the others keep clear of the system bar themselves (see page).
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        snackbarHost = { SnackbarHost(snackbar, if (onTopLevel) Modifier.padding(bottom = bottomSpace) else Modifier.navigationBarsPadding()) },
    ) { padding ->
            // Tabs cross-fade; detail screens slide in a little from the end and back out on return.
            // Android's "Remove animations" setting scales these to zero.
            val isTop: (NavDestination) -> Boolean = { d ->
                TopLevelDestination.entries.any { top -> d.hierarchy.any { it.hasRoute(top.route::class) } }
            }
            // On tablets and in landscape, keep content to a readable width instead of stretching edge to edge.
            Box(
                Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
                contentAlignment = Alignment.TopCenter,
            ) {
                NavHost(
                navController = navController,
                startDestination = startDestination,
                modifier = Modifier.widthIn(max = 840.dp).fillMaxSize(),
                enterTransition = {
                    if (isTop(targetState.destination)) fadeIn(tween(220))
                    else slideInHorizontally(tween(260)) { it / 6 } + fadeIn(tween(220))
                },
                exitTransition = {
                    if (isTop(targetState.destination)) fadeOut(tween(160))
                    else fadeOut(tween(180)) + slideOutHorizontally(tween(260)) { -it / 12 }
                },
                popEnterTransition = {
                    if (isTop(initialState.destination) && isTop(targetState.destination)) fadeIn(tween(220))
                    else slideInHorizontally(tween(260)) { -it / 12 } + fadeIn(tween(220))
                },
                popExitTransition = {
                    if (isTop(initialState.destination) && isTop(targetState.destination)) fadeOut(tween(160))
                    else slideOutHorizontally(tween(240)) { it / 6 } + fadeOut(tween(200))
                },
            ) {
                composable<HomeRoute> {
                    HomeScreen(
                        onAddIncome = { navController.navigate(TransactionEditorRoute(type = "INCOME")) },
                        onOpenTransaction = { navController.navigate(TransactionDetailRoute(it)) },
                        onSeeAll = { navigateTopLevel(TopLevelDestination.TRANSACTIONS) },
                        onReview = { navController.navigate(ReviewRoute) },
                        onCategory = { id, m -> navController.navigate(CategoryDetailRoute(id, m.toString())) },
                        onMonth = { navController.navigate(MonthDetailRoute(it.toString())) },
                        onInsights = { navController.navigate(InsightsRoute) },
                        onRecurring = { navController.navigate(RecurringRoute) },
                        onBudgets = { navController.navigate(BudgetsRoute) },
                    )
                }
                composable<TransactionsRoute>(deepLinks = listOf(navDeepLink { uriPattern = DeepLinks.TRANSACTIONS })) {
                    TransactionsScreen(
                        onOpen = { navController.navigate(TransactionDetailRoute(it)) },
                        onMonth = { navController.navigate(MonthDetailRoute(it.toString())) },
                        onOpenGroup = { navController.navigate(GroupDetailRoute(it)) },
                    )
                }
                composable<ScanRoute> { ScanScreen() }
                page<InsightsRoute> {
                    InsightsScreen(
                        onBack = { navController.popBackStack() },
                        onCategory = { id, m -> navController.navigate(CategoryDetailRoute(id, m.toString())) },
                        onMonth = { navController.navigate(MonthDetailRoute(it.toString())) },
                        onReports = { navController.navigate(ReportsRoute) },
                        onGroup = { id, m -> navController.navigate(GroupDetailRoute(id, m?.toString().orEmpty())) },
                    )
                }
                page<CategoryDetailRoute> {
                    CategoryDetailScreen(
                        onBack = { navController.popBackStack() },
                        onOpenTransaction = { navController.navigate(TransactionDetailRoute(it)) },
                    )
                }
                page<MonthDetailRoute> {
                    MonthDetailScreen(
                        onBack = { navController.popBackStack() },
                        onCategory = { id, m -> navController.navigate(CategoryDetailRoute(id, m.toString())) },
                        onOpenTransaction = { navController.navigate(TransactionDetailRoute(it)) },
                        onReport = { navController.navigate(ReportDetailRoute(it.toString())) },
                    )
                }
                page<ReportsRoute> {
                    ReportsScreen(
                        onBack = { navController.popBackStack() },
                        onOpen = { navController.navigate(ReportDetailRoute(it.toString())) },
                    )
                }
                page<ReportDetailRoute>(deepLinks = listOf(navDeepLink<ReportDetailRoute>(basePath = DeepLinks.REPORT))) {
                    ReportDetailScreen(
                        onBack = { if (!navController.popBackStack()) navigateTopLevel(TopLevelDestination.HOME) },
                        onMonth = { navController.navigate(MonthDetailRoute(it.toString())) },
                    )
                }
                page<SettingsRoute> {
                    SettingsScreen(onBack = { navController.popBackStack() }, onAbout = { navController.navigate(AboutRoute) })
                }
                page<MerchantRulesRoute> {
                    MerchantRulesScreen(
                        onBack = { navController.popBackStack() },
                        onEdit = { navController.navigate(MerchantRuleEditorRoute(it)) },
                    )
                }
                page<MerchantRuleEditorRoute> { MerchantRuleEditorScreen(onDone = { navController.popBackStack() }) }
                page<BackupRoute> { BackupScreen(onBack = { navController.popBackStack() }) }
                page<AboutRoute> { AboutScreen(onBack = { navController.popBackStack() }) }
                page<TransactionEditorRoute>(
                    deepLinks = listOf(
                        navDeepLink<TransactionEditorRoute>(basePath = DeepLinks.EDIT),
                        navDeepLink<TransactionEditorRoute>(basePath = DeepLinks.ADD),
                    ),
                    enterTransition = { slideInHorizontally(tween(260)) { it / 3 } + fadeIn(tween(260)) },
                    popExitTransition = { slideOutHorizontally(tween(220)) { it / 3 } + fadeOut(tween(220)) },
                ) {
                    TransactionEditorScreen(
                        onDone = { if (!navController.popBackStack()) navigateTopLevel(TopLevelDestination.HOME) },
                        onPasteSms = { navController.navigate(PasteSmsRoute) },
                    )
                }
                page<TransactionDetailRoute>(deepLinks = listOf(navDeepLink<TransactionDetailRoute>(basePath = DeepLinks.TRANSACTION))) {
                    TransactionDetailScreen(
                        onBack = { navController.popBackStack() },
                        onEdit = { navController.navigate(TransactionEditorRoute(id = it)) },
                        onMakeRecurring = { navController.navigate(RecurringEditorRoute(fromTransactionId = it)) },
                        onOpenRecurring = { navController.navigate(RecurringEditorRoute(id = it)) },
                    )
                }
                page<BudgetsRoute>(deepLinks = listOf(navDeepLink { uriPattern = DeepLinks.BUDGETS })) {
                    BudgetsScreen(onBack = { navController.popBackStack() })
                }
                page<RecurringRoute>(deepLinks = listOf(navDeepLink { uriPattern = DeepLinks.RECURRING })) {
                    RecurringScreen(
                        onBack = { navController.popBackStack() },
                        onEdit = { navController.navigate(RecurringEditorRoute(id = it)) },
                    )
                }
                page<RecurringEditorRoute> { RecurringEditorScreen(onDone = { navController.popBackStack() }) }
                page<CategoriesRoute> {
                    CategoriesScreen(
                        onBack = { navController.popBackStack() },
                        onEdit = { kind, id -> navController.navigate(CategoryEditorRoute(kind = kind.name, id = id)) },
                    )
                }
                page<CategoryEditorRoute> { CategoryEditorScreen(onDone = { navController.popBackStack() }) }
                page<GroupsRoute> {
                    GroupsScreen(
                        onBack = { navController.popBackStack() },
                        onOpen = { navController.navigate(GroupDetailRoute(it)) },
                        onNew = { navController.navigate(GroupEditorRoute()) },
                    )
                }
                page<GroupEditorRoute> {
                    GroupEditorScreen(
                        onDone = { deleted ->
                            // A deleted group's detail page has nothing left to show, so leave it too.
                            if (!(deleted && navController.popBackStack<GroupDetailRoute>(inclusive = true))) navController.popBackStack()
                        },
                    )
                }
                page<GroupDetailRoute> {
                    GroupDetailScreen(
                        onBack = { navController.popBackStack() },
                        onEdit = { navController.navigate(GroupEditorRoute(it)) },
                        onAdd = { navController.navigate(TransactionEditorRoute(groupId = it)) },
                        onOpenTransaction = { navController.navigate(TransactionDetailRoute(it)) },
                    )
                }
                page<AccountsRoute> {
                    AccountsScreen(
                        onBack = { navController.popBackStack() },
                        onEdit = { navController.navigate(AccountEditorRoute(it)) },
                    )
                }
                page<AccountEditorRoute> { AccountEditorScreen(onDone = { navController.popBackStack() }) }
                page<OnboardingRoute> {
                    val leave: (Any) -> Unit = { target ->
                        navController.navigate(HomeRoute) { popUpTo(OnboardingRoute) { inclusive = true } }
                        if (target != HomeRoute) navController.navigate(target)
                    }
                    OnboardingScreen(onFinished = { leave(HomeRoute) }, onReview = { leave(ReviewRoute) })
                }
                page<ReviewRoute>(deepLinks = listOf(navDeepLink { uriPattern = DeepLinks.REVIEW })) {
                    ReviewScreen(
                        onBack = { if (!navController.popBackStack()) navigateTopLevel(TopLevelDestination.HOME) },
                        onOpen = { navController.navigate(TransactionDetailRoute(it)) },
                    )
                }
                page<SmsSettingsRoute> {
                    SmsSettingsScreen(
                        onBack = { navController.popBackStack() },
                        onReview = { navController.navigate(ReviewRoute) },
                        onPaste = { navController.navigate(PasteSmsRoute) },
                        onRules = { navController.navigate(ParserRulesRoute) },
                        onMessages = { navController.navigate(SmsMessagesRoute) },
                    )
                }
                page<SmsMessagesRoute> {
                    SmsMessagesScreen(
                        onBack = { navController.popBackStack() },
                        onTransaction = { navController.navigate(TransactionDetailRoute(it)) },
                        onMakeRule = { navController.navigate(ParserRuleEditorRoute(sampleLogId = it)) },
                    )
                }
                page<PasteSmsRoute> {
                    PasteSmsScreen(
                        onBack = { navController.popBackStack() },
                        onSaved = { id ->
                            // Opened from a new entry: that empty form goes too, as the SMS has been saved instead.
                            val fromEditor = navController.previousBackStackEntry?.destination?.hasRoute<TransactionEditorRoute>() == true
                            navController.navigate(TransactionDetailRoute(id)) {
                                if (fromEditor) popUpTo<TransactionEditorRoute> { inclusive = true } else popUpTo<PasteSmsRoute> { inclusive = true }
                            }
                        },
                    )
                }
                page<ParserRulesRoute> {
                    ParserRulesScreen(onBack = { navController.popBackStack() }, onEdit = { navController.navigate(ParserRuleEditorRoute(it)) })
                }
                page<ParserRuleEditorRoute> { ParserRuleEditorScreen(onDone = { navController.popBackStack() }) }
                }
                AnimatedVisibility(
                    visible = onTopLevel,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut(),
                ) {
                    FloatingBar(
                        // Kept while the bar slides away, so the highlight doesn't jump.
                        current = current,
                        moreOpen = moreOpen,
                        onSelect = navigateTopLevel,
                        onMore = { moreOpen = true },
                        onAdd = { navController.navigate(TransactionEditorRoute()) },
                    )
                }
            }
    }
    if (moreOpen) {
        MoreSheet(onOpen = { navController.navigate(it.route) { launchSingleTop = true } }, onDismiss = { moreOpen = false })
    }
}

/** A page without the floating bar: it keeps its content clear of the system navigation bar. */
private inline fun <reified T : Any> NavGraphBuilder.page(
    deepLinks: List<NavDeepLink> = emptyList(),
    noinline enterTransition: (AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition?)? = null,
    noinline popExitTransition: (AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition?)? = null,
    noinline content: @Composable () -> Unit,
) = composable<T>(deepLinks = deepLinks, enterTransition = enterTransition, popExitTransition = popExitTransition) {
    Box(Modifier.navigationBarsPadding()) { content() }
}
