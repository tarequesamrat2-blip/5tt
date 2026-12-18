package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.AiAnalysisDoc
import com.example.data.AiAnalysisProvider
import com.example.data.AiChatContext
import com.example.data.AiChatMessage
import com.example.data.AiResearchResult
import com.example.data.AuditLogDoc
import com.example.data.BackendSyncClient
import com.example.data.BrowserBookmarkDoc
import com.example.data.BrowserHistoryDoc
import com.example.data.LedgerTransactionDoc
import com.example.data.MarketDataProvider
import com.example.data.PriceAlertDoc
import com.example.data.SimulatedOrderDoc
import com.example.data.SportsDataRepository
import com.example.data.StrategyConfigDoc
import com.example.data.UserWorkspaceDoc
import com.example.data.WebSocketState
import com.example.data.WorkspaceRepository
import com.example.domain.Candle
import com.example.domain.MarketAsset
import com.example.domain.MarketDataStatus
import com.example.domain.MarketSnapshot
import com.example.domain.StrategySignal
import com.example.domain.SupportedMarkets
import com.example.domain.TechnicalSnapshot
import com.example.domain.Timeframe
import com.example.domain.WatchlistQuote
import com.example.ui.AdminAccessPolicy
import com.example.ui.AiServiceStatus
import com.example.ui.NexusViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NexusAiRepairRobolectricTest {

    private val testDispatcher = StandardTestDispatcher()

    private class FakeWorkspaceRepo(
        db: FirebaseFirestore,
        auth: FirebaseAuth
    ) : WorkspaceRepository(db, auth) {
        override fun observeWorkspace(userId: String): Flow<UserWorkspaceDoc?> =
            flowOf(UserWorkspaceDoc(userId = userId, marketDataMode = "LIVE_ONLY"))

        override fun observeOrders(userId: String): Flow<List<SimulatedOrderDoc>> = flowOf(emptyList())
        override fun observeTransactions(userId: String): Flow<List<LedgerTransactionDoc>> = flowOf(emptyList())
        override fun observeAnalyses(userId: String): Flow<List<AiAnalysisDoc>> = flowOf(emptyList())
        override fun observeStrategies(userId: String): Flow<List<StrategyConfigDoc>> = flowOf(emptyList())
        override fun observeBookmarks(userId: String): Flow<List<BrowserBookmarkDoc>> = flowOf(emptyList())
        override fun observeBrowserHistory(userId: String): Flow<List<BrowserHistoryDoc>> = flowOf(emptyList())
        override fun observeAuditLogs(userId: String): Flow<List<AuditLogDoc>> = flowOf(emptyList())
        override fun observePriceAlerts(userId: String): Flow<List<PriceAlertDoc>> = flowOf(emptyList())
        override suspend fun ensureInitialized(displayName: String?, email: String?): Result<Unit> = Result.success(Unit)
        override suspend fun updateWorkspaceFields(fields: Map<String, Any>): Result<Unit> = Result.success(Unit)
        override suspend fun setEmergencyStop(active: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun saveAnalysis(analysis: AiAnalysisDoc): Result<String> = Result.success("ana_1")
        override suspend fun logAuditEvent(eventType: String, severity: String, message: String): Result<Unit> = Result.success(Unit)
    }

    private class FakeMarketProvider : MarketDataProvider {
        override val wsState: StateFlow<WebSocketState> = MutableStateFlow(WebSocketState.CONNECTED)

        override suspend fun fetchSnapshot(asset: MarketAsset, timeframe: Timeframe, forceDemo: Boolean): MarketSnapshot {
            val now = 1_800_000_000_000L
            val candles = (0 until 60).map { i ->
                val close = if (asset.symbol == "EUR/USD") 1.08 + i * 0.0005 else 80_000.0 + i * 120.0
                Candle(
                    timestampMs = now - (59 - i) * 3_600_000L,
                    open = close - 0.0002,
                    high = close + 0.0005,
                    low = close - 0.0004,
                    close = close,
                    volume = 1000.0 + i,
                    isDemoFixture = false
                )
            }
            val last = candles.last().close
            return MarketSnapshot(
                asset = asset,
                timeframe = timeframe,
                candles = candles,
                lastPrice = last,
                bid = last * 0.9999,
                ask = last * 1.0001,
                spreadBps = 2.0,
                changePct = 1.4,
                updatedAtMs = now,
                status = MarketDataStatus.LIVE_API,
                sourceName = "Yahoo Finance FX"
            )
        }

        override suspend fun fetchWatchlistQuotes(assets: List<MarketAsset>, forceDemo: Boolean): Map<String, WatchlistQuote> = emptyMap()
        override fun observeLiveCryptoTicker(asset: MarketAsset, timeframe: Timeframe, forceDemo: Boolean): Flow<Candle> = emptyFlow()
        override fun observePollingMarketMonitor(asset: MarketAsset, timeframe: Timeframe, forceDemo: Boolean, intervalMs: Long): Flow<MarketSnapshot> = emptyFlow()
    }

    private class ControlledAiProvider : AiAnalysisProvider {
        var verifyCalls = 0
        var analyzeCalls = 0
        var shouldFailVerify = true
        var artificialDelayMs = 200L

        override suspend fun verifyAiConnection(): Result<String> {
            verifyCalls++
            delay(artificialDelayMs)
            return if (shouldFailVerify) {
                Result.failure(IllegalStateException("App Check 403 unauthorized"))
            } else {
                Result.success("gemini-4-hydrogen")
            }
        }

        override suspend fun analyzeMarket(
            snapshot: MarketSnapshot,
            technicals: TechnicalSnapshot,
            strategySignal: StrategySignal,
            strategyName: String,
            higherTimeframeSummary: String
        ): Result<AiResearchResult> {
            analyzeCalls++
            delay(artificialDelayMs)
            return Result.success(
                AiResearchResult(
                    symbol = snapshot.asset.symbol,
                    timeframe = snapshot.timeframe.code,
                    trend = technicals.trendDirection,
                    bias = "BULLISH",
                    confidenceScore = 74,
                    uncertaintyPct = 26,
                    uncertaintyNote = "Macro data releases can invalidate trend continuation.",
                    signalAction = "BUY",
                    reasoning = "Aligned upward trend with healthy RSI(14).",
                    volatility = technicals.volatilityRegime,
                    indicatorSummary = "RSI=${"%.1f".format(technicals.rsi14)}",
                    supportLevels = listOf("1.1020"),
                    resistanceLevels = listOf("1.1140"),
                    scenarios = listOf("Hold above EMA20 for continuation."),
                    riskWarnings = listOf("Volatility risk."),
                    calibrationNote = "No guaranteed returns.",
                    dataSource = snapshot.sourceName,
                    providerUsed = "Gemini 4 Hydrogen",
                    dataTimestampMs = snapshot.updatedAtMs,
                    rsi14 = technicals.rsi14,
                    macdHistogram = technicals.macd.histogram,
                    ema20 = technicals.ema20,
                    ema50 = technicals.ema50,
                    ema200 = technicals.ema200,
                    atr14 = technicals.atr14
                )
            )
        }

        override fun streamChat(history: List<AiChatMessage>, userPrompt: String, context: AiChatContext): Flow<String> = emptyFlow()
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:123456:android:abc")
                    .setApiKey("AIzaFakeKeyForRobolectricTest")
                    .setProjectId("test-project-id")
                    .build()
            )
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `startAiService prevents duplicate calls, never shows AI Started on error, and allows retry`() = runTest(testDispatcher) {
        val fakeRepo = FakeWorkspaceRepo(FirebaseFirestore.getInstance(), FirebaseAuth.getInstance())
        val aiProvider = ControlledAiProvider()
        val vm = NexusViewModel(
            workspaceRepo = fakeRepo,
            marketRepo = FakeMarketProvider(),
            aiProvider = aiProvider,
            backendClient = BackendSyncClient(),
            currentUserId = "test_uid",
            userDisplayName = "Tester",
            userEmail = "tester@example.com"
        )
        vm.toggleLiveMonitoring() // stop infinite background polling loops before advancing virtual time
        advanceUntilIdle()

        // Duplicate clicks while initializing trigger only ONE probe
        vm.startAiService()
        vm.startAiService()
        testScheduler.advanceTimeBy(50L)
        assertEquals(AiServiceStatus.INITIALIZING, vm.uiState.value.aiServiceStatus)
        assertTrue(vm.uiState.value.isAiStarting)
        advanceUntilIdle()

        assertEquals(1, aiProvider.verifyCalls)
        assertEquals(AiServiceStatus.ERROR, vm.uiState.value.aiServiceStatus)
        assertNotEquals("AI Started", vm.uiState.value.aiServiceStatus.label)
        assertTrue(vm.uiState.value.aiError?.contains("App Check") == true)

        // Retry succeeds now
        aiProvider.shouldFailVerify = false
        vm.startAiService()
        advanceUntilIdle()

        assertEquals(2, aiProvider.verifyCalls)
        assertEquals(AiServiceStatus.STARTED, vm.uiState.value.aiServiceStatus)
        assertEquals("gemini-4-hydrogen", vm.uiState.value.aiVerifiedModel)
        assertEquals("AI Started (gemini-4-hydrogen)", vm.uiState.value.aiServiceStatusMessage)
    }

    @Test
    fun `startAiAnalysis deduplicates concurrent requests and populates full structured result`() = runTest(testDispatcher) {
        val fakeRepo = FakeWorkspaceRepo(FirebaseFirestore.getInstance(), FirebaseAuth.getInstance())
        val aiProvider = ControlledAiProvider().apply { shouldFailVerify = false }
        val vm = NexusViewModel(
            workspaceRepo = fakeRepo,
            marketRepo = FakeMarketProvider(),
            aiProvider = aiProvider,
            backendClient = BackendSyncClient(),
            currentUserId = "test_uid",
            userDisplayName = "Tester",
            userEmail = "tester@example.com"
        )
        vm.toggleLiveMonitoring() // stop infinite background polling loops before advancing virtual time
        vm.selectAsset(SupportedMarkets.bySymbol("EUR/USD"))
        advanceUntilIdle()

        vm.startAiAnalysis()
        vm.startAiAnalysis() // duplicate tap ignored while running
        testScheduler.advanceTimeBy(50L)
        assertTrue(vm.uiState.value.isAiRunning)
        advanceUntilIdle()

        assertEquals(1, aiProvider.analyzeCalls)
        assertFalse(vm.uiState.value.isAiRunning)
        val res = vm.uiState.value.latestAiResearch
        assertNotNull(res)
        assertEquals("EUR/USD", res?.symbol)
        assertEquals("BUY", res?.signalAction)
        assertEquals(26, res?.uncertaintyPct)
        assertTrue((res?.rsi14 ?: 0.0) > 0.0)
        assertTrue((res?.ema20 ?: 0.0) > 0.0)
        assertEquals(1_800_000_000_000L, res?.dataTimestampMs)
    }

    @Test
    fun `backend sync client sends Firebase Bearer token and X-User-Id and blocks missing token`() = runTest {
        var capturedAuth: String? = null
        var capturedUid: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                capturedAuth = chain.request().header("Authorization")
                capturedUid = chain.request().header("X-User-Id")
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"reply":"Market analysis ready."}""".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val authedClient = BackendSyncClient(
            httpClient = client,
            idTokenProvider = { "firebase-id-token-123" }
        )
        val okRes = authedClient.sendAiChat(
            baseUrl = "https://nexus.example.com",
            userId = "uid_42",
            symbol = "EUR/USD",
            timeframe = "1h",
            prompt = "Analyze EUR/USD",
            history = emptyList()
        )
        assertTrue(okRes.isSuccess)
        assertEquals("Bearer firebase-id-token-123", capturedAuth)
        assertEquals("uid_42", capturedUid)

        val noTokenClient = BackendSyncClient(
            httpClient = client,
            idTokenProvider = { null }
        )
        val failRes = noTokenClient.sendAiChat(
            baseUrl = "https://nexus.example.com",
            userId = "uid_42",
            symbol = "EUR/USD",
            timeframe = "1h",
            prompt = "Analyze EUR/USD",
            history = emptyList()
        )
        assertTrue(failRes.isFailure)
        assertTrue(failRes.exceptionOrNull()?.message?.contains("token", ignoreCase = true) == true)
    }

    @Test
    fun `runAdminDiagnostics enforces admin email gate, updates live telemetry, and redacts secrets`() = runTest(testDispatcher) {
        val fakeRepo = FakeWorkspaceRepo(FirebaseFirestore.getInstance(), FirebaseAuth.getInstance())
        val mockSportsHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"events":[]}""".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()
        val mockSportsRepo = SportsDataRepository(httpClient = mockSportsHttp)

        // 1. Non-admin blocked
        val nonAdminVm = NexusViewModel(
            workspaceRepo = fakeRepo,
            marketRepo = FakeMarketProvider(),
            aiProvider = ControlledAiProvider(),
            backendClient = BackendSyncClient(),
            currentUserId = "std_uid",
            userDisplayName = "Standard User",
            userEmail = "trader@example.com"
        )
        nonAdminVm.toggleLiveMonitoring()
        advanceUntilIdle()
        assertFalse(nonAdminVm.uiState.value.isAdmin)
        nonAdminVm.runAdminDiagnostics(mockSportsRepo)
        advanceUntilIdle()
        assertTrue(nonAdminVm.uiState.value.diagnostics.latestErrorMessage.contains("Admin access required"))

        // 2. Secret redaction helper strips API keys and Bearer tokens
        val sanitized = NexusViewModel.sanitizeDiagnosticText(
            "Failed with AIzaSyDummySecret1234567 and Bearer eyJhbGciOi.payload.sig"
        )
        assertFalse(sanitized.contains("AIzaSyDummySecret1234567"))
        assertFalse(sanitized.contains("eyJhbGciOi"))
        assertTrue(sanitized.contains("[REDACTED]"))

        // 3. Admin runs live probes successfully
        val adminAi = ControlledAiProvider().apply { shouldFailVerify = false }
        val adminVm = NexusViewModel(
            workspaceRepo = fakeRepo,
            marketRepo = FakeMarketProvider(),
            aiProvider = adminAi,
            backendClient = BackendSyncClient(),
            currentUserId = "admin_uid",
            userDisplayName = "Admin",
            userEmail = AdminAccessPolicy.PRIMARY_ADMIN_EMAIL
        )
        val wsJob = backgroundScope.launch { adminVm.workspaceState.collect {} }
        adminVm.toggleLiveMonitoring()
        advanceUntilIdle()
        assertTrue(adminVm.uiState.value.isAdmin)

        adminVm.runAdminDiagnostics(mockSportsRepo)
        repeat(250) {
            advanceUntilIdle()
            if (!adminVm.uiState.value.diagnostics.isRunningDiagnostics) return@repeat
            Thread.sleep(20L)
        }
        wsJob.cancel()

        val diag = adminVm.uiState.value.diagnostics
        assertFalse("Expected diagnostics finished, got $diag", diag.isRunningDiagnostics)
        assertTrue("Expected Connected DB status, got ${diag.databaseStatus}", diag.databaseStatus.contains("Connected"))
        assertTrue("Expected Live Verified AI, got ${diag.geminiAiStatus}", diag.geminiAiStatus.contains("Live Verified"))
        assertTrue("Expected Live Crypto, got ${diag.cryptoProviderStatus}", diag.cryptoProviderStatus.contains("Live"))
        assertTrue("Expected Live Forex, got ${diag.forexProviderStatus}", diag.forexProviderStatus.contains("Live"))
        assertTrue("Expected lastSuccessfulRequestMs > 0", diag.lastSuccessfulRequestMs > 0L)
    }
}
