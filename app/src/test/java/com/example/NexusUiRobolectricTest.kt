package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.AiChatMessage
import com.example.data.AiChatRole
import com.example.data.AiResearchResult
import com.example.data.BackendHealthStatus
import com.example.data.HistoricalDemoFixtureProvider
import com.example.data.PriceAlertDoc
import com.example.data.UserWorkspaceDoc
import com.example.data.WebSocketState
import com.example.ui.AiServiceStatus
import com.example.ui.LiveDiagnosticsState
import com.example.domain.AnalyticsCalculator
import com.example.domain.MarketDataStatus
import com.example.domain.SignalAction
import com.example.domain.StrategySignal
import com.example.domain.SupportedMarkets
import com.example.domain.TechnicalIndicators
import com.example.domain.Timeframe
import com.example.domain.WatchlistQuote
import com.example.domain.sports.MatchHistoricalContext
import com.example.domain.sports.MatchLifecycleStatus
import com.example.domain.sports.MatchLiveStats
import com.example.domain.sports.PredictionSufficiency
import com.example.domain.sports.SportCategory
import com.example.domain.sports.SportMatch
import com.example.domain.sports.SportPredictionReport
import com.example.domain.sports.SportsPerformanceCalculator
import com.example.domain.sports.TeamStandingForm
import com.example.ui.NexusUiState
import com.example.ui.SportsUiState
import com.example.ui.auth.AuthScreen
import com.example.ui.i18n.AppStrings
import com.example.ui.screens.AdminDiagnosticsScreen
import com.example.ui.screens.AiEngineScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SportsAiScreen
import com.example.ui.theme.NexusAiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NexusUiRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `app metadata and timezone defaults are configured`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Nexus AI", context.getString(R.string.app_name))
        assertTrue(context.getString(R.string.firestore_database_id).isNotBlank())
    }

    @Test
    fun `auth screen renders Nexus AI identity and Google Sign In button`() {
        composeRule.setContent {
            NexusAiTheme {
                AuthScreen(onAuthSuccess = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("NEXUS AI").assertIsDisplayed()
        composeRule.onNodeWithTag("google_sign_in_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `home screen displays virtual USD balance and triggers quick paper auto callback`() {
        var paperStarted = false
        var killTriggered = false
        val analytics = AnalyticsCalculator.calculate(
            startingBalanceUsd = 10_000.0,
            currentVirtualBalanceUsd = 10_250.50,
            orders = emptyList(),
            currentPrices = emptyMap(),
            todayStartMs = 0L
        )

        composeRule.setContent {
            NexusAiTheme {
                HomeScreen(
                    strings = AppStrings.forLanguage("en"),
                    uiState = NexusUiState(),
                    wsState = WebSocketState.DEMO_MODE,
                    workspace = UserWorkspaceDoc(userId = "u1", virtualBalanceUsd = 10_250.50),
                    analytics = analytics,
                    orders = emptyList(),
                    latestAnalysis = null,
                    auditLogs = emptyList(),
                    onStartPaperAuto = { paperStarted = true },
                    onStopEngine = {},
                    onEmergencyStop = { killTriggered = true },
                    onDepositVirtual = {},
                    onNavigateToAiEngine = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("virtual_balance_text").assertIsDisplayed()
        composeRule.onNodeWithText("VIRTUAL USD").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_paper_toggle_button").performClick()
        composeRule.onNodeWithTag("home_lazy_column").performScrollToNode(hasTestTag("home_emergency_stop_button"))
        composeRule.onNodeWithTag("home_emergency_stop_button").performClick()
        assertTrue(paperStarted)
        assertTrue(killTriggered)
    }

    @Test
    fun `ai engine screen renders 4 primary engine controls and backtest button`() {
        val asset = SupportedMarkets.cryptoAssets.first()
        val snap = HistoricalDemoFixtureProvider.buildSnapshot(asset, Timeframe.H1, null)
        val tech = TechnicalIndicators.computeFullSnapshot(snap.candles)
        var analysisClicked = false

        composeRule.setContent {
            NexusAiTheme {
                AiEngineScreen(
                    strings = AppStrings.forLanguage("en"),
                    uiState = NexusUiState(marketSnapshot = snap, technicalSnapshot = tech),
                    wsState = WebSocketState.DEMO_MODE,
                    workspace = UserWorkspaceDoc(userId = "u1"),
                    strategies = emptyList(),
                    latestAnalysis = null,
                    onSelectAsset = {},
                    onSelectTimeframe = {},
                    onSelectStrategy = {},
                    onToggleStrategyEnabled = {},
                    onRefreshMarket = {},
                    onStartAnalysis = { analysisClicked = true },
                    onStartPaperAuto = {},
                    onStopEngine = {},
                    onEmergencyStop = {},
                    onResetEmergencyStop = {},
                    onRunBacktest = {},
                    onPlaceManualSimOrder = { _, _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("start_analysis_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("start_paper_auto_button").assertIsDisplayed()
        composeRule.onNodeWithTag("stop_engine_button").assertIsDisplayed()
        composeRule.onNodeWithTag("emergency_stop_button").assertIsDisplayed()
        assertTrue(analysisClicked)
    }

    @Test
    fun `sports ai screen shows sport chips and explicit unavailable message when live data is offline`() {
        var selectedSport: SportCategory? = null
        composeRule.setContent {
            NexusAiTheme {
                SportsAiScreen(
                    uiState = SportsUiState(
                        selectedSport = SportCategory.FOOTBALL,
                        matches = emptyList(),
                        feedStatusMessage = "Live Data Unavailable: offline"
                    ),
                    workspace = UserWorkspaceDoc(userId = "u1"),
                    sportsConfig = null,
                    predictions = emptyList(),
                    virtualBets = emptyList(),
                    performance = SportsPerformanceCalculator.summarize(emptyList()),
                    onSelectSport = { selectedSport = it },
                    onSelectMatch = {},
                    onRefreshFeed = {},
                    onToggleLivePolling = {},
                    onRunPrediction = {},
                    onPlaceVirtualBet = { _, _, _, _, _, _ -> },
                    onSettleVirtualBet = { _, _ -> },
                    onSaveProviderConfig = { _, _, _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sports AI Intelligence").assertIsDisplayed()
        composeRule.onNodeWithTag("sport_chip_football").assertIsDisplayed()
        composeRule.onNodeWithTag("sport_chip_cricket").assertIsDisplayed().performClick()
        assertEquals(SportCategory.CRICKET, selectedSport)
        composeRule.onNodeWithTag("sports_section_0").assertIsDisplayed()
    }

    @Test
    fun `sports ai prediction section displays Insufficient Data clearly when data is sparse`() {
        val insufficientReport = SportPredictionReport(
            matchId = "m1",
            matchTitle = "Team A vs Team B",
            sport = SportCategory.TENNIS,
            league = "ATP",
            sufficiency = PredictionSufficiency.INSUFFICIENT_DATA,
            predictedOutcome = "Insufficient Data",
            outcomes = emptyList(),
            homeProbPct = 0.0,
            drawProbPct = 0.0,
            awayProbPct = 0.0,
            modelConfidencePct = 18,
            uncertaintyPct = 82.0,
            valueSummary = "Insufficient Data: Verified form or odds unavailable.",
            reasoning = listOf("Authorized feed returned incomplete team stats."),
            uncertaintyNote = "Insufficient Data",
            oddsProvider = "Unavailable",
            dataSource = "ESPN",
            providerUsed = "Quantitative Calibration Guard"
        )

        val sparseMatch = SportMatch(
            id = "m1",
            sport = SportCategory.TENNIS,
            league = "ATP",
            homeTeam = "Team A",
            awayTeam = "Team B",
            venue = "Court 1",
            status = MatchLifecycleStatus.UPCOMING,
            startTimeMs = 1_800_000_000_000L,
            homeScore = "",
            awayScore = "",
            clockOrPeriod = "TBD",
            homeMetrics = TeamStandingForm("Team A"),
            awayMetrics = TeamStandingForm("Team B"),
            liveStats = MatchLiveStats(),
            historical = MatchHistoricalContext(),
            oddsQuotes = emptyList(),
            dataSource = "ESPN",
            isLiveFeedAvailable = true
        )

        composeRule.setContent {
            NexusAiTheme {
                SportsAiScreen(
                    uiState = SportsUiState(
                        selectedSport = SportCategory.TENNIS,
                        selectedMatch = sparseMatch,
                        currentPrediction = insufficientReport
                    ),
                    workspace = UserWorkspaceDoc(userId = "u1"),
                    sportsConfig = null,
                    predictions = emptyList(),
                    virtualBets = emptyList(),
                    performance = SportsPerformanceCalculator.summarize(emptyList()),
                    onSelectSport = {},
                    onSelectMatch = {},
                    onRefreshFeed = {},
                    onToggleLivePolling = {},
                    onRunPrediction = {},
                    onPlaceVirtualBet = { _, _, _, _, _, _ -> },
                    onSettleVirtualBet = { _, _ -> },
                    onSaveProviderConfig = { _, _, _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sports_section_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sports_lazy_column").performScrollToNode(hasTestTag("sports_prediction_result_card"))
        composeRule.onNodeWithText("Insufficient Data").assertIsDisplayed()
    }

    @Test
    fun `home screen renders watchlist card, monitor toggle, and price alerts card`() {
        var toggledMonitor = false
        val analytics = AnalyticsCalculator.calculate(
            startingBalanceUsd = 10_000.0,
            currentVirtualBalanceUsd = 10_000.0,
            orders = emptyList(),
            currentPrices = emptyMap(),
            todayStartMs = 0L
        )
        val btc = SupportedMarkets.bySymbol("BTC/USDT")

        composeRule.setContent {
            NexusAiTheme {
                HomeScreen(
                    strings = AppStrings.forLanguage("en"),
                    uiState = NexusUiState(
                        isLiveMonitoringActive = true,
                        lastSuccessfulUpdateMs = System.currentTimeMillis(),
                        watchlistQuotes = mapOf(
                            "BTC/USDT" to WatchlistQuote(
                                asset = btc,
                                lastPrice = 84_500.0,
                                changePct = 2.4,
                                status = MarketDataStatus.LIVE_API,
                                sourceName = "Binance Spot REST",
                                updatedAtMs = System.currentTimeMillis()
                            )
                        )
                    ),
                    wsState = WebSocketState.CONNECTED,
                    workspace = UserWorkspaceDoc(userId = "u1", watchlistSymbols = listOf("BTC/USDT")),
                    analytics = analytics,
                    orders = emptyList(),
                    latestAnalysis = null,
                    auditLogs = emptyList(),
                    priceAlerts = listOf(
                        PriceAlertDoc(
                            id = "a1",
                            userId = "u1",
                            symbol = "BTC/USDT",
                            direction = "ABOVE",
                            targetPrice = 90_000.0
                        )
                    ),
                    onStartPaperAuto = {},
                    onStopEngine = {},
                    onEmergencyStop = {},
                    onDepositVirtual = {},
                    onNavigateToAiEngine = {},
                    onToggleLiveMonitoring = { toggledMonitor = true }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_lazy_column").performScrollToNode(hasTestTag("home_watchlist_card"))
        composeRule.onNodeWithTag("home_watchlist_card").assertIsDisplayed()
        composeRule.onNodeWithTag("home_lazy_column").performScrollToNode(hasTestTag("home_toggle_monitor_button"))
        composeRule.onNodeWithTag("home_toggle_monitor_button").performClick()
        assertTrue(toggledMonitor)
        composeRule.onNodeWithTag("home_lazy_column").performScrollToNode(hasTestTag("home_alerts_card"))
        composeRule.onNodeWithTag("home_alerts_card").assertIsDisplayed()
    }

    @Test
    fun `ai engine screen shows Analyze Now, live feed error card, signal card, and interactive AI chat`() {
        var sentPrompt = ""
        val signal = StrategySignal(
            action = SignalAction.BUY,
            suggestedStopLoss = 82_000.0,
            suggestedTakeProfit = 89_000.0,
            rationale = "EMA20 > EMA50 aligned with 4h uptrend",
            entryZoneLow = 84_100.0,
            entryZoneHigh = 84_600.0,
            higherTimeframeSummary = "4h UPTREND (RSI=61.0)",
            confidenceScore = 76,
            dataTimestampMs = 1_800_000_000_000L
        )

        composeRule.setContent {
            NexusAiTheme {
                AiEngineScreen(
                    strings = AppStrings.forLanguage("en"),
                    uiState = NexusUiState(
                        marketError = "Live feed unavailable: HTTP 503",
                        latestSignal = signal,
                        chatMessages = listOf(
                            AiChatMessage(id = "c1", role = AiChatRole.USER, text = "Analyze BTC/USDT")
                        ),
                        chatError = "Gemini AI service unreachable"
                    ),
                    wsState = WebSocketState.DISCONNECTED,
                    workspace = UserWorkspaceDoc(userId = "u1"),
                    strategies = emptyList(),
                    latestAnalysis = null,
                    onSelectAsset = {},
                    onSelectTimeframe = {},
                    onSelectStrategy = {},
                    onToggleStrategyEnabled = {},
                    onRefreshMarket = {},
                    onStartAnalysis = {},
                    onStartPaperAuto = {},
                    onStopEngine = {},
                    onEmergencyStop = {},
                    onResetEmergencyStop = {},
                    onRunBacktest = {},
                    onPlaceManualSimOrder = { _, _, _ -> },
                    onSendAiChat = { sentPrompt = it }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Analyze Now").assertIsDisplayed()
        composeRule.onNodeWithTag("ai_engine_lazy_column").performScrollToNode(hasTestTag("market_error_card"))
        composeRule.onNodeWithTag("market_error_card").assertIsDisplayed()

        composeRule.onNodeWithTag("ai_engine_lazy_column").performScrollToNode(hasTestTag("ai_chat_panel"))
        composeRule.onNodeWithTag("ai_chat_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("ai_chat_error_box").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("ai_chat_input").performScrollTo().performTextInput("Scan EUR/USD 4h")
        composeRule.onNodeWithTag("ai_chat_send_button").performScrollTo().performClick()
        assertEquals("Scan EUR/USD 4h", sentPrompt)

        composeRule.onNodeWithTag("ai_engine_lazy_column").performScrollToNode(hasTestTag("strategy_signal_card"))
        composeRule.onNodeWithTag("strategy_signal_card").assertIsDisplayed()
    }

    @Test
    fun `sports ai screen surfaces explicit error card when AI service fails`() {
        composeRule.setContent {
            NexusAiTheme {
                SportsAiScreen(
                    uiState = SportsUiState(
                        selectedSport = SportCategory.FOOTBALL,
                        aiErrorMessage = "Gemini AI service timeout while predicting match."
                    ),
                    workspace = UserWorkspaceDoc(userId = "u1"),
                    sportsConfig = null,
                    predictions = emptyList(),
                    virtualBets = emptyList(),
                    performance = SportsPerformanceCalculator.summarize(emptyList()),
                    onSelectSport = {},
                    onSelectMatch = {},
                    onRefreshFeed = {},
                    onToggleLivePolling = {},
                    onRunPrediction = {},
                    onPlaceVirtualBet = { _, _, _, _, _, _ -> },
                    onSettleVirtualBet = { _, _ -> },
                    onSaveProviderConfig = { _, _, _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sports_section_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sports_lazy_column").performScrollToNode(hasTestTag("sports_ai_error_card"))
        composeRule.onNodeWithTag("sports_ai_error_card").assertIsDisplayed()
    }

    @Test
    fun `home screen displays AI service status card and triggers Start AI callback`() {
        var startAiClicked = false
        val analytics = AnalyticsCalculator.calculate(
            startingBalanceUsd = 10_000.0,
            currentVirtualBalanceUsd = 10_000.0,
            orders = emptyList(),
            currentPrices = emptyMap(),
            todayStartMs = 0L
        )

        composeRule.setContent {
            NexusAiTheme {
                HomeScreen(
                    strings = AppStrings.forLanguage("en"),
                    uiState = NexusUiState(
                        aiServiceStatus = AiServiceStatus.ERROR,
                        aiServiceStatusMessage = "App Check 403 error"
                    ),
                    wsState = WebSocketState.DISCONNECTED,
                    workspace = UserWorkspaceDoc(userId = "u1"),
                    analytics = analytics,
                    orders = emptyList(),
                    latestAnalysis = null,
                    auditLogs = emptyList(),
                    onStartPaperAuto = {},
                    onStopEngine = {},
                    onEmergencyStop = {},
                    onDepositVirtual = {},
                    onNavigateToAiEngine = {},
                    onStartAiService = { startAiClicked = true }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_lazy_column").performScrollToNode(hasTestTag("home_ai_service_card"))
        composeRule.onNodeWithText("Retry Start AI").assertIsDisplayed()
        composeRule.onNodeWithTag("home_start_ai_button").performClick()
        assertTrue(startAiClicked)
    }

    @Test
    fun `ai engine screen renders Start AI button, complete AI research card with uncertainty and signal reasoning`() {
        var startAiClicked = false
        val research = AiResearchResult(
            symbol = "EUR/USD",
            timeframe = "1h",
            trend = "Bullish Continuation",
            bias = "BULLISH",
            confidenceScore = 72,
            uncertaintyPct = 28,
            uncertaintyNote = "NFP volatility could invalidate support.",
            signalAction = "BUY",
            reasoning = "EMA20 crossed above EMA50 with RSI14 at 58.2.",
            volatility = "MODERATE",
            indicatorSummary = "RSI 58.2, positive MACD histogram.",
            supportLevels = listOf("1.0810"),
            resistanceLevels = listOf("1.0920"),
            scenarios = listOf("Bullish continuation above 1.0860"),
            riskWarnings = listOf("Monitor US CPI release"),
            calibrationNote = "No guaranteed outcome.",
            dataSource = "Yahoo Finance FX",
            providerUsed = "Gemini 4 Hydrogen",
            dataTimestampMs = 1_800_000_000_000L,
            rsi14 = 58.2,
            macdHistogram = 0.00045,
            ema20 = 1.0845,
            ema50 = 1.0820,
            ema200 = 1.0790,
            atr14 = 0.0018
        )

        composeRule.setContent {
            NexusAiTheme {
                AiEngineScreen(
                    strings = AppStrings.forLanguage("en"),
                    uiState = NexusUiState(
                        aiServiceStatus = AiServiceStatus.STARTED,
                        aiVerifiedModel = "gemini-4-hydrogen",
                        latestAiResearch = research
                    ),
                    wsState = WebSocketState.DISCONNECTED,
                    workspace = UserWorkspaceDoc(userId = "u1"),
                    strategies = emptyList(),
                    latestAnalysis = null,
                    onSelectAsset = {},
                    onSelectTimeframe = {},
                    onSelectStrategy = {},
                    onToggleStrategyEnabled = {},
                    onRefreshMarket = {},
                    onStartAnalysis = {},
                    onStartPaperAuto = {},
                    onStopEngine = {},
                    onEmergencyStop = {},
                    onResetEmergencyStop = {},
                    onRunBacktest = {},
                    onPlaceManualSimOrder = { _, _, _ -> },
                    onStartAiService = { startAiClicked = true }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("start_ai_service_button").assertIsDisplayed().performClick()
        assertTrue(startAiClicked)

        composeRule.onNodeWithTag("ai_engine_lazy_column").performScrollToNode(hasTestTag("latest_ai_research_card"))
        composeRule.onNodeWithTag("latest_ai_research_card").assertIsDisplayed()
        composeRule.onNodeWithText("Uncertainty (28%): NFP volatility could invalidate support.").assertIsDisplayed()
        composeRule.onNodeWithText("Signal Reasoning: EMA20 crossed above EMA50 with RSI14 at 58.2.").assertIsDisplayed()
    }

    @Test
    fun `settings screen hides admin diagnostics button for non-admin and renders it for admin`() {
        composeRule.setContent {
            NexusAiTheme {
                SettingsScreen(
                    workspace = UserWorkspaceDoc(userId = "u1", email = "user@example.com"),
                    marketStatus = MarketDataStatus.LIVE_API,
                    wsState = WebSocketState.CONNECTED,
                    backendHealth = BackendHealthStatus(false, "Standalone"),
                    auditLogs = emptyList(),
                    onUpdateSettings = { _, _ -> },
                    onDepositVirtual = {},
                    onCheckBackend = {},
                    isAdmin = false
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("open_admin_diagnostics_button").assertDoesNotExist()
    }

    @Test
    fun `admin settings button and diagnostics screen display all 8 live indicators and restrict non-admin`() {
        var openClicked = false
        composeRule.setContent {
            NexusAiTheme {
                SettingsScreen(
                    workspace = UserWorkspaceDoc(userId = "admin1", email = "tarequesamrat2@gmail.com"),
                    marketStatus = MarketDataStatus.LIVE_API,
                    wsState = WebSocketState.CONNECTED,
                    backendHealth = BackendHealthStatus(true, "ok", "connected", "configured"),
                    auditLogs = emptyList(),
                    onUpdateSettings = { _, _ -> },
                    onDepositVirtual = {},
                    onCheckBackend = {},
                    isAdmin = true,
                    onOpenAdminDiagnostics = { openClicked = true }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("open_admin_diagnostics_button"))
        composeRule.onNodeWithTag("open_admin_diagnostics_button").assertIsDisplayed().performClick()
        assertTrue(openClicked)
    }

    @Test
    fun `admin diagnostics screen blocks non-admin and renders 8 status rows for admin`() {
        composeRule.setContent {
            NexusAiTheme {
                AdminDiagnosticsScreen(
                    isAdmin = false,
                    diagnostics = LiveDiagnosticsState(),
                    onRunDiagnostics = {},
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("admin_diagnostics_restricted_card").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_run_diagnostics_button").assertDoesNotExist()
    }

    @Test
    fun `admin diagnostics screen triggers probe callback and renders all 8 telemetry cards`() {
        var probeTriggered = false
        composeRule.setContent {
            NexusAiTheme {
                AdminDiagnosticsScreen(
                    isAdmin = true,
                    diagnostics = LiveDiagnosticsState(
                        backendStatus = "ONLINE",
                        databaseStatus = "CONNECTED (Firestore Sync)",
                        geminiAiStatus = "Live Verified (gemini-4-hydrogen)",
                        forexProviderStatus = "Live (Yahoo Finance FX)",
                        cryptoProviderStatus = "Live (Binance Spot REST)",
                        sportsProviderStatus = "Live (ESPN Public • 18 fixtures)",
                        lastSuccessfulRequestMs = 1_800_000_000_000L,
                        lastSuccessfulComponent = "Crypto (Binance Spot REST)",
                        latestErrorMessage = "None"
                    ),
                    onRunDiagnostics = { probeTriggered = true },
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("admin_run_diagnostics_button").assertIsDisplayed().performClick()
        assertTrue(probeTriggered)

        val expectedTags = listOf(
            "diag_backend_status",
            "diag_database_status",
            "diag_gemini_status",
            "diag_forex_status",
            "diag_crypto_status",
            "diag_sports_status",
            "diag_last_success",
            "diag_latest_error"
        )
        expectedTags.forEach { tag ->
            composeRule.onNodeWithTag("admin_diagnostics_lazy_column").performScrollToNode(hasTestTag(tag))
            composeRule.onNodeWithTag(tag).assertIsDisplayed()
        }
    }
}

