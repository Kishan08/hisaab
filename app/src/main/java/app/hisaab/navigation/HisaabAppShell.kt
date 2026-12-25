package app.hisaab.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItemColors
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navDeepLink
import android.content.Intent
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.Flow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.remember
import app.hisaab.core.ui.AppMessages
import app.hisaab.feature.groups.GroupDetailScreen
import app.hisaab.feature.groups.GroupEditorScreen
import app.hisaab.feature.recurring.RecurringEditorScreen
import app.hisaab.feature.recurring.RecurringScreen
import app.hisaab.feature.groups.GroupsScreen
import app.hisaab.feature.onboarding.OnboardingScreen
import app.hisaab.feature.review.ReviewScreen
import app.hisaab.feature.sms.ParserRuleEditorScreen
import app.hisaab.feature.sms.ParserRulesScreen
import app.hisaab.feature.sms.PasteSmsScreen
import app.hisaab.feature.sms.SmsSettingsScreen
import app.hisaab.feature.sms.SmsMessagesScreen
import androidx.compose.foundation.layout.consumeWindowInsets
import app.hisaab.feature.accounts.AccountEditorScreen
import app.hisaab.feature.accounts.AccountsScreen
import app.hisaab.feature.categories.CategoriesScreen
import app.hisaab.feature.categories.MerchantRuleEditorScreen
import app.hisaab.feature.categories.MerchantRulesScreen
import app.hisaab.feature.categories.CategoryEditorScreen
import app.hisaab.feature.transactions.detail.TransactionDetailScreen
import app.hisaab.feature.transactions.editor.TransactionEditorScreen
import app.hisaab.feature.home.HomeScreen
import app.hisaab.feature.insights.CategoryDetailScreen
import app.hisaab.feature.insights.InsightsScreen
import app.hisaab.feature.insights.MonthDetailScreen
import app.hisaab.feature.reports.ReportDetailScreen
import app.hisaab.feature.reports.ReportsScreen
import app.hisaab.feature.scan.ScanScreen
import app.hisaab.feature.settings.AboutScreen
import app.hisaab.feature.settings.BackupScreen
import app.hisaab.feature.settings.SettingsScreen
import app.hisaab.feature.transactions.TransactionsScreen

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

    val itemColors = NavigationSuiteItemColors(
        navigationBarItemColors = NavigationBarItemDefaults.colors(
            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
            selectedTextColor = MaterialTheme.colorScheme.primary,
        ),
        navigationRailItemColors = NavigationRailItemDefaults.colors(
            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        navigationDrawerItemColors = androidx.compose.material3.NavigationDrawerItemDefaults.colors(),
    )

    val layoutType = if (onTopLevel) {
        NavigationSuiteScaffoldDefaultsLayout()
    } else {
        androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType.None
    }

    NavigationSuiteScaffold(
        layoutType = layoutType,
        navigationSuiteColors = NavigationSuiteDefaults.colors(
            navigationBarContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            navigationRailContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        navigationSuiteItems = {
            TopLevelDestination.entries.forEach { top ->
                val selected = top == current
                item(
                    selected = selected,
                    onClick = { navigateTopLevel(top) },
                    icon = { Icon(if (selected) top.selectedIcon else top.unselectedIcon, contentDescription = null) },
                    // Tab labels grow with font size up to 1.5x and stay on one line; beyond that they'd wrap mid-word.
                    label = {
                        val d = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.5f))) {
                            Text(top.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    colors = itemColors,
                )
            }
        },
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) },
            floatingActionButton = {
                AnimatedVisibility(
                    visible = onTopLevel && current != TopLevelDestination.SETTINGS && current != TopLevelDestination.SCAN,
                    enter = scaleIn() + fadeIn(),
                    exit = scaleOut() + fadeOut(),
                ) {
                    ExtendedFloatingActionButton(
                        onClick = { navController.navigate(TransactionEditorRoute()) },
                        // Screen readers otherwise find no name on the extended FAB.
                        modifier = Modifier.semantics { contentDescription = "Add transaction" },
                        icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        text = { Text("Add") },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            },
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
                composable<InsightsRoute> {
                    InsightsScreen(
                        onCategory = { id, m -> navController.navigate(CategoryDetailRoute(id, m.toString())) },
                        onMonth = { navController.navigate(MonthDetailRoute(it.toString())) },
                        onReports = { navController.navigate(ReportsRoute) },
                        onGroup = { id, m -> navController.navigate(GroupDetailRoute(id, m?.toString().orEmpty())) },
                    )
                }
                composable<CategoryDetailRoute> {
                    CategoryDetailScreen(
                        onBack = { navController.popBackStack() },
                        onOpenTransaction = { navController.navigate(TransactionDetailRoute(it)) },
                    )
                }
                composable<MonthDetailRoute> {
                    MonthDetailScreen(
                        onBack = { navController.popBackStack() },
                        onCategory = { id, m -> navController.navigate(CategoryDetailRoute(id, m.toString())) },
                        onOpenTransaction = { navController.navigate(TransactionDetailRoute(it)) },
                        onReport = { navController.navigate(ReportDetailRoute(it.toString())) },
                    )
                }
                composable<ReportsRoute> {
                    ReportsScreen(
                        onBack = { navController.popBackStack() },
                        onOpen = { navController.navigate(ReportDetailRoute(it.toString())) },
                    )
                }
                composable<ReportDetailRoute>(deepLinks = listOf(navDeepLink<ReportDetailRoute>(basePath = DeepLinks.REPORT))) {
                    ReportDetailScreen(
                        onBack = { if (!navController.popBackStack()) navigateTopLevel(TopLevelDestination.INSIGHTS) },
                        onMonth = { navController.navigate(MonthDetailRoute(it.toString())) },
                    )
                }
                composable<SettingsRoute> {
                    SettingsScreen(
                        onCategories = { navController.navigate(CategoriesRoute) },
                        onGroups = { navController.navigate(GroupsRoute) },
                        onRecurring = { navController.navigate(RecurringRoute) },
                        onAccounts = { navController.navigate(AccountsRoute) },
                        onSms = { navController.navigate(SmsSettingsRoute) },
                        onBackup = { navController.navigate(BackupRoute) },
                        onAbout = { navController.navigate(AboutRoute) },
                        onMerchantRules = { navController.navigate(MerchantRulesRoute) },
                    )
                }
                composable<MerchantRulesRoute> {
                    MerchantRulesScreen(
                        onBack = { navController.popBackStack() },
                        onEdit = { navController.navigate(MerchantRuleEditorRoute(it)) },
                    )
                }
                composable<MerchantRuleEditorRoute> { MerchantRuleEditorScreen(onDone = { navController.popBackStack() }) }
                composable<BackupRoute> { BackupScreen(onBack = { navController.popBackStack() }) }
                composable<AboutRoute> { AboutScreen(onBack = { navController.popBackStack() }) }
                composable<TransactionEditorRoute>(
                    deepLinks = listOf(
                        navDeepLink<TransactionEditorRoute>(basePath = DeepLinks.EDIT),
                        navDeepLink<TransactionEditorRoute>(basePath = DeepLinks.ADD),
                    ),
                    enterTransition = { slideInHorizontally(tween(260)) { it / 3 } + fadeIn(tween(260)) },
                    popExitTransition = { slideOutHorizontally(tween(220)) { it / 3 } + fadeOut(tween(220)) },
                ) {
                    TransactionEditorScreen(onDone = { if (!navController.popBackStack()) navigateTopLevel(TopLevelDestination.HOME) })
                }
                composable<TransactionDetailRoute>(deepLinks = listOf(navDeepLink<TransactionDetailRoute>(basePath = DeepLinks.TRANSACTION))) {
                    TransactionDetailScreen(
                        onBack = { navController.popBackStack() },
                        onEdit = { navController.navigate(TransactionEditorRoute(id = it)) },
                        onMakeRecurring = { navController.navigate(RecurringEditorRoute(fromTransactionId = it)) },
                        onOpenRecurring = { navController.navigate(RecurringEditorRoute(id = it)) },
                    )
                }
                composable<RecurringRoute>(deepLinks = listOf(navDeepLink { uriPattern = DeepLinks.RECURRING })) {
                    RecurringScreen(
                        onBack = { navController.popBackStack() },
                        onEdit = { navController.navigate(RecurringEditorRoute(id = it)) },
                    )
                }
                composable<RecurringEditorRoute> { RecurringEditorScreen(onDone = { navController.popBackStack() }) }
                composable<CategoriesRoute> {
                    CategoriesScreen(
                        onBack = { navController.popBackStack() },
                        onEdit = { kind, id -> navController.navigate(CategoryEditorRoute(kind = kind.name, id = id)) },
                    )
                }
                composable<CategoryEditorRoute> { CategoryEditorScreen(onDone = { navController.popBackStack() }) }
                composable<GroupsRoute> {
                    GroupsScreen(
                        onBack = { navController.popBackStack() },
                        onOpen = { navController.navigate(GroupDetailRoute(it)) },
                        onNew = { navController.navigate(GroupEditorRoute()) },
                    )
                }
                composable<GroupEditorRoute> {
                    GroupEditorScreen(
                        onDone = { deleted ->
                            // A deleted group's detail page has nothing left to show, so leave it too.
                            if (!(deleted && navController.popBackStack<GroupDetailRoute>(inclusive = true))) navController.popBackStack()
                        },
                    )
                }
                composable<GroupDetailRoute> {
                    GroupDetailScreen(
                        onBack = { navController.popBackStack() },
                        onEdit = { navController.navigate(GroupEditorRoute(it)) },
                        onAdd = { navController.navigate(TransactionEditorRoute(groupId = it)) },
                        onOpenTransaction = { navController.navigate(TransactionDetailRoute(it)) },
                    )
                }
                composable<AccountsRoute> {
                    AccountsScreen(
                        onBack = { navController.popBackStack() },
                        onEdit = { navController.navigate(AccountEditorRoute(it)) },
                    )
                }
                composable<AccountEditorRoute> { AccountEditorScreen(onDone = { navController.popBackStack() }) }
                composable<OnboardingRoute> {
                    val leave: (Any) -> Unit = { target ->
                        navController.navigate(HomeRoute) { popUpTo(OnboardingRoute) { inclusive = true } }
                        if (target != HomeRoute) navController.navigate(target)
                    }
                    OnboardingScreen(onFinished = { leave(HomeRoute) }, onReview = { leave(ReviewRoute) })
                }
                composable<ReviewRoute>(deepLinks = listOf(navDeepLink { uriPattern = DeepLinks.REVIEW })) {
                    ReviewScreen(
                        onBack = { if (!navController.popBackStack()) navigateTopLevel(TopLevelDestination.HOME) },
                        onOpen = { navController.navigate(TransactionDetailRoute(it)) },
                    )
                }
                composable<SmsSettingsRoute> {
                    SmsSettingsScreen(
                        onBack = { navController.popBackStack() },
                        onReview = { navController.navigate(ReviewRoute) },
                        onPaste = { navController.navigate(PasteSmsRoute) },
                        onRules = { navController.navigate(ParserRulesRoute) },
                        onMessages = { navController.navigate(SmsMessagesRoute) },
                    )
                }
                composable<SmsMessagesRoute> {
                    SmsMessagesScreen(
                        onBack = { navController.popBackStack() },
                        onTransaction = { navController.navigate(TransactionDetailRoute(it)) },
                        onMakeRule = { navController.navigate(ParserRuleEditorRoute(sampleLogId = it)) },
                    )
                }
                composable<PasteSmsRoute> {
                    PasteSmsScreen(
                        onBack = { navController.popBackStack() },
                        onSaved = { id -> navController.navigate(TransactionDetailRoute(id)) { popUpTo<PasteSmsRoute> { inclusive = true } } },
                    )
                }
                composable<ParserRulesRoute> {
                    ParserRulesScreen(onBack = { navController.popBackStack() }, onEdit = { navController.navigate(ParserRuleEditorRoute(it)) })
                }
                composable<ParserRuleEditorRoute> { ParserRuleEditorScreen(onDone = { navController.popBackStack() }) }
            }
            }
        }
    }
}

@Composable
private fun NavigationSuiteScaffoldDefaultsLayout() =
    NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(
        androidx.compose.material3.adaptive.currentWindowAdaptiveInfo(),
    )

private typealias NavigationSuiteScaffoldDefaults =
    androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
