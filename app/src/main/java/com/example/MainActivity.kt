package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SportsScore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.AndroidAlertNotifier
import com.example.data.BackendSyncClient
import com.example.data.FirebaseGeminiAiProvider
import com.example.data.FirebaseGeminiSportsProvider
import com.example.data.MarketDataRepository
import com.example.data.SportsDataRepository
import com.example.data.WorkspaceRepository
import com.example.data.configureAppCheck
import com.example.ui.NexusViewModel
import com.example.ui.SportsViewModel
import com.example.ui.StartupDiagnostics
import com.example.ui.StartupErrorScreen
import com.example.ui.StartupIssue
import com.example.ui.StreamState
import com.example.ui.auth.AuthScreen
import com.example.ui.i18n.AppStrings
import com.example.ui.screens.AdminDiagnosticsScreen
import com.example.ui.screens.AiEngineScreen
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SportsAiScreen
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GraphiteSurface
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.NexusAiTheme
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.SlateCard
import com.example.ui.theme.TextSecondary
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

const val ROUTE_HOME = "home"
const val ROUTE_BROWSER = "browser"
const val ROUTE_AI_ENGINE = "ai_engine"
const val ROUTE_SPORTS_AI = "sports_ai"
const val ROUTE_HISTORY = "history"
const val ROUTE_SETTINGS = "settings"
const val ROUTE_ADMIN_DIAGNOSTICS = "admin_diagnostics"

private data class NavDestinationItem(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        StartupDiagnostics.installCrashLogger(this)
        Log.i(StartupDiagnostics.TAG, "MainActivity.onCreate started (savedInstanceState=${savedInstanceState != null})")

        runCatching { configureAppCheck(this, intent) }
            .onFailure { Log.e(StartupDiagnostics.TAG, "configureAppCheck threw unexpected error", it) }

        enableEdgeToEdge()
        setContent {
            NexusAiTheme(darkTheme = true) {
                AppNavigation()
            }
        }
    }
}

internal fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    trySend(currentUser)
    val listener = FirebaseAuth.AuthStateListener { auth ->
        val u = auth.currentUser
        Log.i("Auth", "AuthStateListener changed: signedIn=${u != null}, uid=${u?.uid?.take(6) ?: "none"}")
        trySend(u)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

@Composable
fun AppNavigation(auth: FirebaseAuth? = null) {
    val context = LocalContext.current
    var retryTick by remember { mutableIntStateOf(0) }
    var previousCrash by remember { mutableStateOf(StartupDiagnostics.readLastCrash(context)) }
    var runtimeIssue by remember { mutableStateOf<StartupIssue?>(null) }

    val (resolvedAuth, startupIssue) = remember(auth, context, retryTick) {
        if (auth != null) {
            auth to null
        } else {
            StartupDiagnostics.resolveFirebaseAuthOrIssue(context)
        }
    }

    val activeIssue = runtimeIssue ?: startupIssue
    if (activeIssue != null) {
        StartupErrorScreen(
            issue = activeIssue,
            onRetry = {
                runtimeIssue = null
                retryTick++
            }
        )
        return
    }

    val crashToShow = previousCrash
    if (crashToShow != null) {
        StartupErrorScreen(
            issue = crashToShow,
            onRetry = {
                StartupDiagnostics.clearLastCrash(context)
                previousCrash = null
                retryTick++
            },
            onDismissPreviousCrash = {
                StartupDiagnostics.clearLastCrash(context)
                previousCrash = null
            }
        )
        return
    }

    val safeAuth = resolvedAuth ?: return
    val currentUser by safeAuth.authStateFlow().collectAsStateWithLifecycle(initialValue = safeAuth.currentUser)
    var directSignedInUser by remember(safeAuth) { mutableStateOf<FirebaseUser?>(null) }
    LaunchedEffect(currentUser) {
        if (currentUser != null || safeAuth.currentUser == null) {
            directSignedInUser = currentUser
        }
    }
    val user = currentUser ?: directSignedInUser ?: safeAuth.currentUser
    if (user == null) {
        AuthScreen(
            onAuthSuccess = {
                safeAuth.currentUser?.let { directSignedInUser = it }
            },
            onAuthUser = { signedInUser ->
                directSignedInUser = signedInUser
            }
        )
    } else {
        key(user.uid) {
            NexusMainShell(
                currentUserId = user.uid,
                userDisplayName = user.displayName,
                userEmail = user.email,
                onStartupError = { issue -> runtimeIssue = issue }
            )
        }
    }
}

@Composable
fun NexusMainShell(
    currentUserId: String,
    userDisplayName: String?,
    userEmail: String?,
    onStartupError: (StartupIssue) -> Unit = {}
) {
    val context = LocalContext.current
    val dbResult = remember(context) {
        runCatching {
            val databaseId = context.getString(R.string.firestore_database_id)
            FirebaseFirestore.getInstance(databaseId)
        }
    }
    val firestoreDb = dbResult.getOrElse { err ->
        LaunchedEffect(err) {
            Log.e(StartupDiagnostics.TAG, "Failed to initialize Firestore instance", err)
            onStartupError(
                StartupIssue(
                    title = "Database Initialization Error",
                    message = "TAS AI could not connect to the cloud database configuration on startup. Copy the details below or retry.",
                    technicalDetails = "${err::class.java.name}: ${err.message ?: "No message"}"
                )
            )
        }
        return
    }
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* handled gracefully by AndroidAlertNotifier */ }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val vm: NexusViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                NexusViewModel(
                    workspaceRepo = WorkspaceRepository(firestoreDb),
                    marketRepo = MarketDataRepository(),
                    aiProvider = FirebaseGeminiAiProvider(),
                    backendClient = BackendSyncClient(),
                    currentUserId = currentUserId,
                    userDisplayName = userDisplayName,
                    userEmail = userEmail,
                    alertNotifier = AndroidAlertNotifier(app)
                )
            }
        }
    )

    val sportsVm: SportsViewModel = viewModel(
        key = "sports_$currentUserId",
        factory = viewModelFactory {
            initializer {
                SportsViewModel(
                    workspaceRepo = WorkspaceRepository(firestoreDb),
                    sportsRepo = SportsDataRepository(),
                    sportsAiProvider = FirebaseGeminiSportsProvider(),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val wsState by vm.wsState.collectAsStateWithLifecycle()
    val workspaceStream by vm.workspaceState.collectAsStateWithLifecycle()
    val ordersStream by vm.ordersState.collectAsStateWithLifecycle()
    val transactionsStream by vm.transactionsState.collectAsStateWithLifecycle()
    val analysesStream by vm.analysesState.collectAsStateWithLifecycle()
    val strategiesStream by vm.strategiesState.collectAsStateWithLifecycle()
    val bookmarksStream by vm.bookmarksState.collectAsStateWithLifecycle()
    val historyStream by vm.browserHistoryState.collectAsStateWithLifecycle()
    val auditLogsStream by vm.auditLogsState.collectAsStateWithLifecycle()
    val priceAlertsStream by vm.priceAlertsState.collectAsStateWithLifecycle()
    val analytics by vm.analyticsState.collectAsStateWithLifecycle()

    val sportsUiState by sportsVm.uiState.collectAsStateWithLifecycle()
    val sportsConfigStream by sportsVm.sportsConfigState.collectAsStateWithLifecycle()
    val sportsPredictionsStream by sportsVm.predictionsState.collectAsStateWithLifecycle()
    val virtualBetsStream by sportsVm.virtualBetsState.collectAsStateWithLifecycle()
    val sportsPerformance by sportsVm.performanceState.collectAsStateWithLifecycle()

    val workspace = (workspaceStream as? StreamState.Success)?.data
    val orders = (ordersStream as? StreamState.Success)?.data.orEmpty()
    val transactions = (transactionsStream as? StreamState.Success)?.data.orEmpty()
    val analyses = (analysesStream as? StreamState.Success)?.data.orEmpty()
    val strategies = (strategiesStream as? StreamState.Success)?.data.orEmpty()
    val bookmarks = (bookmarksStream as? StreamState.Success)?.data.orEmpty()
    val browserHistory = (historyStream as? StreamState.Success)?.data.orEmpty()
    val auditLogs = (auditLogsStream as? StreamState.Success)?.data.orEmpty()
    val priceAlerts = (priceAlertsStream as? StreamState.Success)?.data.orEmpty()

    val sportsConfig = (sportsConfigStream as? StreamState.Success)?.data
    val sportsPredictions = (sportsPredictionsStream as? StreamState.Success)?.data.orEmpty()
    val virtualBets = (virtualBetsStream as? StreamState.Success)?.data.orEmpty()

    val useDark = when (workspace?.themeMode) {
        "SYSTEM" -> isSystemInDarkTheme()
        else -> true
    }
    val strings = AppStrings.forLanguage(workspace?.language ?: "en")

    val navItems = remember(strings) {
        listOf(
            NavDestinationItem(ROUTE_HOME, strings.homeTab, Icons.Filled.Dashboard, Icons.Outlined.Dashboard, "nav_home"),
            NavDestinationItem(ROUTE_BROWSER, strings.browserTab, Icons.Filled.Language, Icons.Outlined.Language, "nav_browser"),
            NavDestinationItem(ROUTE_AI_ENGINE, strings.aiEngineTab, Icons.Filled.Psychology, Icons.Outlined.Psychology, "nav_ai_engine"),
            NavDestinationItem(ROUTE_SPORTS_AI, strings.sportsTab, Icons.Filled.SportsScore, Icons.Outlined.SportsScore, "nav_sports"),
            NavDestinationItem(ROUTE_HISTORY, strings.historyTab, Icons.Filled.History, Icons.Outlined.History, "nav_history"),
            NavDestinationItem(ROUTE_SETTINGS, strings.settingsTab, Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
        )
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.actionBannerMessage) {
        val msg = uiState.actionBannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            vm.clearBanner()
        }
    }

    LaunchedEffect(sportsUiState.bannerMessage) {
        val msg = sportsUiState.bannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            sportsVm.clearBanner()
        }
    }

    LaunchedEffect(workspaceStream) {
        if (workspaceStream is StreamState.Error) {
            snackbarHostState.showSnackbar((workspaceStream as StreamState.Error).message)
        }
    }

    NexusAiTheme(darkTheme = useDark) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().background(ObsidianBlack)) {
            val isWideScreen = maxWidth >= 600.dp

            Scaffold(
                containerColor = ObsidianBlack,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = {
                    SnackbarHost(hostState = snackbarHostState) { data ->
                        Snackbar(
                            snackbarData = data,
                            containerColor = if (uiState.isActionError || sportsUiState.isBannerError) LossCrimson else SlateCard,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                bottomBar = {
                    if (!isWideScreen) {
                        NavigationBar(
                            containerColor = GraphiteSurface,
                            windowInsets = WindowInsets.navigationBars
                        ) {
                            navItems.forEach { item ->
                                val selected = currentDest?.hierarchy?.any { it.route == item.route } == true
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = {
                                        navController.navigate(item.route) {
                                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = item.label
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = item.label,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = ElectricCyan,
                                        selectedTextColor = ElectricCyan,
                                        indicatorColor = SlateCard,
                                        unselectedIconColor = TextSecondary,
                                        unselectedTextColor = TextSecondary
                                    ),
                                    modifier = Modifier.testTag(item.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (isWideScreen) {
                        NavigationRail(containerColor = GraphiteSurface) {
                            navItems.forEach { item ->
                                val selected = currentDest?.hierarchy?.any { it.route == item.route } == true
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = {
                                        navController.navigate(item.route) {
                                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = item.label
                                        )
                                    },
                                    label = { Text(item.label) },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = ElectricCyan,
                                        selectedTextColor = ElectricCyan,
                                        indicatorColor = SlateCard,
                                        unselectedIconColor = TextSecondary,
                                        unselectedTextColor = TextSecondary
                                    ),
                                    modifier = Modifier.testTag(item.testTag)
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                        NavHost(
                            navController = navController,
                            startDestination = ROUTE_HOME
                        ) {
                            composable(ROUTE_HOME) {
                                HomeScreen(
                                    strings = strings,
                                    uiState = uiState,
                                    wsState = wsState,
                                    workspace = workspace,
                                    analytics = analytics,
                                    orders = orders,
                                    latestAnalysis = analyses.firstOrNull(),
                                    auditLogs = auditLogs,
                                    onStartPaperAuto = vm::startPaperAutoMode,
                                    onStopEngine = vm::stopEngine,
                                    onEmergencyStop = vm::triggerEmergencyStop,
                                    onDepositVirtual = vm::addVirtualDeposit,
                                    onNavigateToAiEngine = {
                                        navController.navigate(ROUTE_AI_ENGINE) {
                                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    sportsPerformance = sportsPerformance,
                                    onNavigateToSportsAi = {
                                        navController.navigate(ROUTE_SPORTS_AI) {
                                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    priceAlerts = priceAlerts,
                                    onSelectWatchlistAsset = vm::selectAsset,
                                    onToggleLiveMonitoring = vm::toggleLiveMonitoring,
                                    onRefreshWatchlist = vm::refreshWatchlistQuotes,
                                    onStartAiService = vm::startAiService
                                )
                            }

                            composable(ROUTE_BROWSER) {
                                BrowserScreen(
                                    tabs = uiState.browserTabs,
                                    activeTabIndex = uiState.activeTabIndex,
                                    workspace = workspace,
                                    bookmarks = bookmarks,
                                    history = browserHistory,
                                    onNewTab = { vm.openNewBrowserTab() },
                                    onSelectTab = vm::selectBrowserTab,
                                    onCloseTab = vm::closeBrowserTab,
                                    onUpdateTab = vm::updateActiveTab,
                                    onAddBookmark = vm::addBookmark,
                                    onDeleteBookmark = vm::deleteBookmark,
                                    onRecordHistory = vm::recordHistory
                                )
                            }

                            composable(ROUTE_AI_ENGINE) {
                                AiEngineScreen(
                                    strings = strings,
                                    uiState = uiState,
                                    wsState = wsState,
                                    workspace = workspace,
                                    strategies = strategies,
                                    latestAnalysis = analyses.firstOrNull(),
                                    onSelectAsset = vm::selectAsset,
                                    onSelectTimeframe = vm::selectTimeframe,
                                    onSelectStrategy = vm::selectStrategyType,
                                    onToggleStrategyEnabled = vm::toggleStrategyEnabled,
                                    onRefreshMarket = vm::refreshMarketData,
                                    onStartAnalysis = vm::startAiAnalysis,
                                    onStartPaperAuto = vm::startPaperAutoMode,
                                    onStopEngine = vm::stopEngine,
                                    onEmergencyStop = vm::triggerEmergencyStop,
                                    onResetEmergencyStop = vm::resetEmergencyStop,
                                    onRunBacktest = vm::runBacktestForSelectedStrategy,
                                    onPlaceManualSimOrder = vm::placeManualSimulatedOrder,
                                    priceAlerts = priceAlerts,
                                    onSendAiChat = vm::sendAiChatMessage,
                                    onClearAiChat = vm::clearAiChat,
                                    onToggleWatchlist = vm::toggleWatchlistSymbol,
                                    onCreatePriceAlert = { sym, dir, tgt -> vm.createPriceAlert(sym, dir, tgt) },
                                    onDeletePriceAlert = vm::deletePriceAlert,
                                    onToggleLiveMonitoring = vm::toggleLiveMonitoring,
                                    onStartAiService = vm::startAiService
                                )
                            }

                            composable(ROUTE_SPORTS_AI) {
                                SportsAiScreen(
                                    uiState = sportsUiState,
                                    workspace = workspace,
                                    sportsConfig = sportsConfig,
                                    predictions = sportsPredictions,
                                    virtualBets = virtualBets,
                                    performance = sportsPerformance,
                                    onSelectSport = sportsVm::selectSport,
                                    onSelectMatch = sportsVm::selectMatch,
                                    onRefreshFeed = sportsVm::refreshSportsFeed,
                                    onToggleLivePolling = sportsVm::toggleLiveAutoRefresh,
                                    onRunPrediction = sportsVm::runAiPredictionForSelectedMatch,
                                    onPlaceVirtualBet = { match, market, outcome, provider, odds, stakeUsd ->
                                        sportsVm.placeVirtualBet(
                                            workspace = workspace,
                                            match = match,
                                            market = market,
                                            selectedOutcome = outcome,
                                            oddsProvider = provider,
                                            oddsDecimal = odds,
                                            stakeUsd = stakeUsd
                                        )
                                    },
                                    onSettleVirtualBet = { bet, outcomeStatus ->
                                        sportsVm.settleVirtualBet(workspace, bet, outcomeStatus)
                                    },
                                    onSaveProviderConfig = sportsVm::updateProviderAndBankrollConfig
                                )
                            }

                            composable(ROUTE_HISTORY) {
                                HistoryScreen(
                                    orders = orders,
                                    transactions = transactions,
                                    livePrices = uiState.livePrices,
                                    startingBalanceUsd = workspace?.startingBalanceUsd ?: 10_000.0,
                                    virtualBalanceUsd = workspace?.virtualBalanceUsd ?: 10_000.0,
                                    timezoneId = workspace?.timezone ?: "Asia/Dhaka",
                                    onCloseOrder = vm::closeOrder
                                )
                            }

                            composable(ROUTE_SETTINGS) {
                                SettingsScreen(
                                    workspace = workspace,
                                    marketStatus = uiState.marketSnapshot?.status,
                                    wsState = wsState,
                                    backendHealth = uiState.backendHealth,
                                    auditLogs = auditLogs,
                                    onUpdateSettings = vm::updateWorkspaceSettings,
                                    onDepositVirtual = vm::addVirtualDeposit,
                                    onCheckBackend = vm::checkBackendHealth,
                                    isAdmin = uiState.isAdmin,
                                    onOpenAdminDiagnostics = {
                                        navController.navigate(ROUTE_ADMIN_DIAGNOSTICS) {
                                            launchSingleTop = true
                                        }
                                    }
                                )
                            }

                            composable(ROUTE_ADMIN_DIAGNOSTICS) {
                                AdminDiagnosticsScreen(
                                    isAdmin = uiState.isAdmin,
                                    diagnostics = uiState.diagnostics,
                                    onRunDiagnostics = { vm.runAdminDiagnostics(SportsDataRepository()) },
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
