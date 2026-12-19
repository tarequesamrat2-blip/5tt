package com.example

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.AiAnalysisDoc
import com.example.data.AiAnalysisProvider
import com.example.data.AiChatContext
import com.example.data.AiChatMessage
import com.example.data.AiErrorClassifier
import com.example.data.AiResearchResult
import com.example.data.AppCheckHelper
import com.example.data.AuditLogDoc
import com.example.data.BackendSyncClient
import com.example.data.BrowserBookmarkDoc
import com.example.data.BrowserHistoryDoc
import com.example.data.LedgerTransactionDoc
import com.example.data.MarketDataProvider
import com.example.data.PriceAlertDoc
import com.example.data.SimulatedOrderDoc
import com.example.data.StrategyConfigDoc
import com.example.data.UserWorkspaceDoc
import com.example.data.WebSocketState
import com.example.data.WorkspaceRepository
import com.example.data.configureAppCheck
import com.example.domain.Candle
import com.example.domain.MarketAsset
import com.example.domain.MarketDataStatus
import com.example.domain.MarketSnapshot
import com.example.domain.StrategySignal
import com.example.domain.SupportedMarkets
import com.example.domain.TechnicalSnapshot
import com.example.domain.Timeframe
import com.example.domain.WatchlistQuote
import com.example.ui.EngineActivityState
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
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Automated verification suite covering all 13 required scenarios:
 * 1. App Check authorization & secret-safe diagnostics
 * 2. Successful AI request
 * 3. AI provider failure (403/App Check & transient outage)
 * 4. Live market data failure
 * 5. BUY signal execution
 * 6. SELL signal execution
 * 7. WAIT signal does not execute an order
 * 8. Duplicate order prevention
 * 9. Stop loss
 * 10. Take profit
 * 11. Virtual balance calculation
 * 12. Automatic trading Start and Stop
 * 13. Backend disconnection and recovery
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NexusAutoTradingAndAppCheckTest {

    private val testDispatcher = StandardTestDispatcher()

    private data class RecordedOrder(
        val id: String,
        val side: String,
        val symbol: String,
        val notionalUsd: Double,
        val entryPrice: Double,
        val sl: Double,
        val tp: Double,
        val idempotencyKey: String
    )

    private class InMemoryPaperWorkspaceRepo(
        db: FirebaseFirestore,
        auth: FirebaseAuth,
        initialBalance: Double = 10_000.0
    ) : WorkspaceRepository(db, auth) {
        val workspaceFlow = MutableStateFlow<UserWorkspaceDoc?>(
            UserWorkspaceDoc(
                userId = "test_uid",
                marketDataMode = "LIVE_ONLY",
                virtualBalanceUsd = initialBalance,
                startingBalanceUsd = initialBalance,
                maxPositionSizeUsd = 1_500.0,
                maxOpenPositions = 4L,
                maxPortfolioExposurePct = 50.0,
                maxDailyLossUsd = 500.0,
                maxConsecutiveLosses = 3L
            )
        )
        val ordersFlow = MutableStateFlow<List<SimulatedOrderDoc>>(emptyList())
        val submittedOrders = mutableListOf<RecordedOrder>()
        val closedOrders = mutableListOf<Pair<String, String>>()
        val auditEvents = mutableListOf<Pair<String, String>>()
        var closeDelayMs: Long = 0L

        override fun observeWorkspace(userId: String): Flow<UserWorkspaceDoc?> = workspaceFlow
        override fun observeOrders(userId: String): Flow<List<SimulatedOrderDoc>> = ordersFlow
        override fun observeTransactions(userId: String): Flow<List<LedgerTransactionDoc>> = flowOf(emptyList())
        override fun observeAnalyses(userId: String): Flow<List<AiAnalysisDoc>> = flowOf(emptyList())
        override fun observeStrategies(userId: String): Flow<List<StrategyConfigDoc>> = flowOf(emptyList())
        override fun observeBookmarks(userId: String): Flow<List<BrowserBookmarkDoc>> = flowOf(emptyList())
        override fun observeBrowserHistory(userId: String): Flow<List<BrowserHistoryDoc>> = flowOf(emptyList())
        override fun observeAuditLogs(userId: String): Flow<List<AuditLogDoc>> = flowOf(emptyList())
        override fun observePriceAlerts(userId: String): Flow<List<PriceAlertDoc>> = flowOf(emptyList())
        override suspend fun ensureInitialized(displayName: String?, email: String?): Result<Unit> = Result.success(Unit)
        override suspend fun updateWorkspaceFields(fields: Map<String, Any>): Result<Unit> {
            val cur = workspaceFlow.value ?: return Result.success(Unit)
            val nextAuto = fields["paperAutoModeActive"] as? Boolean ?: cur.paperAutoModeActive
            workspaceFlow.value = cur.copy(paperAutoModeActive = nextAuto)
            return Result.success(Unit)
        }
        override suspend fun setEmergencyStop(active: Boolean): Result<Unit> {
            val cur = workspaceFlow.value ?: return Result.success(Unit)
            workspaceFlow.value = cur.copy(emergencyStopActive = active, paperAutoModeActive = false)
            return Result.success(Unit)
        }
        private var analysisSeq = 0
        override suspend fun saveAnalysis(analysis: AiAnalysisDoc): Result<String> = Result.success("ana_${++analysisSeq}")
        override suspend fun logAuditEvent(eventType: String, severity: String, message: String): Result<Unit> {
            auditEvents.add(eventType to message)
            return Result.success(Unit)
        }

        override suspend fun submitSimulatedOrder(
            workspace: UserWorkspaceDoc,
            asset: MarketAsset,
            side: String,
            orderType: String,
            notionalUsd: Double,
            entryPrice: Double,
            stopLossPrice: Double,
            takeProfitPrice: Double,
            strategyName: String,
            strategyEnabled: Boolean,
            analysisId: String,
            idempotencyKey: String,
            existingOrders: List<SimulatedOrderDoc>,
            marketStatus: MarketDataStatus,
            marketDataAgeMs: Long,
            maxStaleMs: Long,
            notes: String
        ): Result<String> {
            if (existingOrders.any { it.idempotencyKey == idempotencyKey }) {
                return Result.failure(IllegalStateException("Duplicate idempotency key"))
            }
            val entryFee = notionalUsd * 0.001
            val qty = notionalUsd / entryPrice
            val id = "ord_${submittedOrders.size + 1}"
            val doc = SimulatedOrderDoc(
                id = id,
                userId = workspace.userId,
                symbol = asset.symbol,
                side = side,
                status = "OPEN",
                quantity = qty,
                notionalUsd = notionalUsd,
                entryPrice = entryPrice,
                stopLossPrice = stopLossPrice,
                takeProfitPrice = takeProfitPrice,
                feeUsd = entryFee,
                idempotencyKey = idempotencyKey
            )
            submittedOrders.add(RecordedOrder(id, side, asset.symbol, notionalUsd, entryPrice, stopLossPrice, takeProfitPrice, idempotencyKey))
            ordersFlow.value = ordersFlow.value + doc
            workspaceFlow.value = workspace.copy(virtualBalanceUsd = workspace.virtualBalanceUsd - entryFee)
            return Result.success(id)
        }

        override suspend fun closeSimulatedOrder(
            workspace: UserWorkspaceDoc,
            order: SimulatedOrderDoc,
            markPrice: Double,
            reasonNote: String
        ): Result<Double> {
            if (closeDelayMs > 0L) delay(closeDelayMs)
            val exitFee = order.notionalUsd * 0.001
            val grossPnl = if (order.side == "BUY") {
                (markPrice - order.entryPrice) * order.quantity
            } else {
                (order.entryPrice - markPrice) * order.quantity
            }
            val netCloseDelta = grossPnl - exitFee
            val netOrderPnl = grossPnl - (order.feeUsd + exitFee)
            closedOrders.add(order.id to reasonNote)
            ordersFlow.value = ordersFlow.value.map {
                if (it.id == order.id) it.copy(status = "CLOSED", exitPrice = markPrice, realizedPnlUsd = netOrderPnl) else it
            }
            workspaceFlow.value = workspace.copy(
                virtualBalanceUsd = workspace.virtualBalanceUsd + netCloseDelta,
                realizedPnlUsd = workspace.realizedPnlUsd + netOrderPnl
            )
            return Result.success(netOrderPnl)
        }
    }

    private class DirectionalMarketProvider : MarketDataProvider {
        override val wsState: StateFlow<WebSocketState> = MutableStateFlow(WebSocketState.CONNECTED)
        var risingTrend: Boolean = true
        var failWithError: Boolean = false
        var fetchCounter: Int = 0

        override suspend fun fetchSnapshot(asset: MarketAsset, timeframe: Timeframe, forceDemo: Boolean): MarketSnapshot {
            fetchCounter++
            if (failWithError) {
                return MarketSnapshot(
                    asset = asset,
                    timeframe = timeframe,
                    candles = emptyList(),
                    lastPrice = 0.0,
                    bid = 0.0,
                    ask = 0.0,
                    spreadBps = 0.0,
                    changePct = 0.0,
                    updatedAtMs = System.currentTimeMillis(),
                    status = MarketDataStatus.ERROR,
                    sourceName = "Unavailable",
                    errorMessage = "Upstream HTTP 503"
                )
            }
            val now = System.currentTimeMillis()
            val candles = (0 until 80).map { i ->
                // Realistic oscillating trend so RSI stays in healthy momentum range (BUY: 42..72, SELL: 28..58)
                val wave = kotlin.math.sin(i * 0.9) * 3.8 + if (i % 3 == 0) -1.6 else 0.9
                val close = if (risingTrend) {
                    100.0 + i * 0.75 + wave
                } else {
                    220.0 - i * 0.75 - wave
                }
                Candle(
                    timestampMs = now - (79 - i) * timeframe.durationMs,
                    open = close - if (risingTrend) 0.25 else -0.25,
                    high = close + 1.1,
                    low = close - 1.1,
                    close = close,
                    volume = 1_500.0 + i * 10,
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
                changePct = if (risingTrend) 5.0 else -5.0,
                updatedAtMs = now,
                status = MarketDataStatus.LIVE_API,
                sourceName = "Binance Spot REST"
            )
        }

        override suspend fun fetchWatchlistQuotes(assets: List<MarketAsset>, forceDemo: Boolean): Map<String, WatchlistQuote> = emptyMap()
        override fun observeLiveCryptoTicker(asset: MarketAsset, timeframe: Timeframe, forceDemo: Boolean): Flow<Candle> = emptyFlow()
        override fun observePollingMarketMonitor(asset: MarketAsset, timeframe: Timeframe, forceDemo: Boolean, intervalMs: Long): Flow<MarketSnapshot> = emptyFlow()
    }

    private class ScriptedAiProvider : AiAnalysisProvider {
        var signalAction: String = "BUY"
        var bias: String = "BULLISH"
        var errorToReturn: Throwable? = null
        var analyzeCalls: Int = 0

        override suspend fun verifyAiConnection(): Result<String> =
            errorToReturn?.let { Result.failure(it) } ?: Result.success("gemini-4-hydrogen")

        override suspend fun analyzeMarket(
            snapshot: MarketSnapshot,
            technicals: TechnicalSnapshot,
            strategySignal: StrategySignal,
            strategyName: String,
            higherTimeframeSummary: String
        ): Result<AiResearchResult> {
            analyzeCalls++
            errorToReturn?.let { return Result.failure(it) }
            return Result.success(
                AiResearchResult(
                    symbol = snapshot.asset.symbol,
                    timeframe = snapshot.timeframe.code,
                    trend = technicals.trendDirection,
                    bias = bias,
                    confidenceScore = 76,
                    uncertaintyPct = 24,
                    signalAction = signalAction,
                    reasoning = "Structured test signal $signalAction.",
                    volatility = technicals.volatilityRegime,
                    indicatorSummary = "RSI=${technicals.rsi14}",
                    supportLevels = listOf("95.0"),
                    resistanceLevels = listOf("210.0"),
                    scenarios = listOf("Scenario A"),
                    riskWarnings = listOf("Market risk"),
                    calibrationNote = "No profit guarantee.",
                    dataSource = snapshot.sourceName,
                    providerUsed = "Gemini 4 Hydrogen",
                    dataTimestampMs = snapshot.updatedAtMs,
                    rsi14 = technicals.rsi14,
                    ema20 = technicals.ema20,
                    marketPrice = snapshot.lastPrice,
                    entryPrice = if (signalAction == "WAIT") 0.0 else snapshot.lastPrice,
                    stopLossPrice = if (signalAction == "WAIT") 0.0 else strategySignal.suggestedStopLoss,
                    takeProfitPrice = if (signalAction == "WAIT") 0.0 else strategySignal.suggestedTakeProfit,
                    confidenceBasis = "EMA + RSI confluence"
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
                    .setProjectId("gen-lang-client-0037385509")
                    .build()
            )
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `01 app check config diagnostics and secret-safe 403 classification`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val secretUuid = "12345678-1234-1234-1234-123456789abc"
        val intent = Intent().putExtra("FIREBASE_APPCHECK_DEBUG_TOKEN", secretUuid)
        configureAppCheck(context, intent)

        val diag = AppCheckHelper.diagnostics.value
        assertTrue(diag.initialized)
        assertEquals("intent_extra", diag.tokenSource)
        assertFalse(diag.note.contains(secretUuid))

        val formatted = AiErrorClassifier.formatFriendlyAiError(
            IllegalStateException("HTTP 403 App Check token $secretUuid rejected with AIzaSecretKey999999")
        )
        assertTrue(formatted.message.orEmpty().contains("App Check/403"))
        assertFalse(formatted.message.orEmpty().contains(secretUuid))
        assertFalse(formatted.message.orEmpty().contains("AIzaSecretKey999999"))
        assertTrue(AiErrorClassifier.isNonTransientAuthError(formatted.message))
    }

    @Test
    fun `02 03 04 07 12 wait skips order, app check 403 halts auto loop immediately, and market outage halts after 3 failures`() = runTest(testDispatcher) {
        val repo = InMemoryPaperWorkspaceRepo(FirebaseFirestore.getInstance(), FirebaseAuth.getInstance())
        val market = DirectionalMarketProvider().apply { risingTrend = true }
        val ai = ScriptedAiProvider().apply { signalAction = "WAIT"; bias = "BULLISH" }
        val vm = NexusViewModel(repo, market, ai, BackendSyncClient(), "test_uid", "Tester", "tester@example.com")
        val wsJob = backgroundScope.launch { vm.workspaceState.collect {} }
        val ordJob = backgroundScope.launch { vm.ordersState.collect {} }
        try {
            vm.toggleLiveMonitoring()
            advanceUntilIdle()

            // WAIT signal even with BULLISH bias MUST NOT place an order
            vm.startPaperAutoMode()
            runCurrent()
            assertEquals(0, repo.submittedOrders.size)
            assertNotNull(vm.uiState.value.latestAiResearch)
            assertEquals(EngineActivityState.PAPER_AUTO, vm.uiState.value.engineState)
            assertTrue(repo.workspaceFlow.value?.paperAutoModeActive == true)

            // Stop cancels loop cleanly
            vm.stopEngine()
            runCurrent()
            assertEquals(EngineActivityState.STOPPED, vm.uiState.value.engineState)
            assertFalse(repo.workspaceFlow.value?.paperAutoModeActive == true)

            // App Check 403 halts auto mode immediately without infinite retries
            ai.errorToReturn = IllegalStateException("AI service authorization error (App Check/403).")
            val callsBefore403 = ai.analyzeCalls
            vm.startPaperAutoMode()
            runCurrent()
            advanceTimeBy(60_000L)
            runCurrent()
            assertEquals(callsBefore403 + 1, ai.analyzeCalls)
            assertEquals(EngineActivityState.ERROR, vm.uiState.value.engineState)
            assertFalse(repo.workspaceFlow.value?.paperAutoModeActive == true)

            // Market outage halts safely after 3 consecutive failures
            ai.errorToReturn = null
            market.failWithError = true
            val fetchesBefore = market.fetchCounter
            vm.startPaperAutoMode()
            runCurrent()
            advanceTimeBy(23_000L)
            runCurrent()
            advanceTimeBy(23_000L)
            runCurrent()
            advanceTimeBy(60_000L)
            runCurrent()
            assertEquals(fetchesBefore + 3, market.fetchCounter)
            assertEquals(EngineActivityState.ERROR, vm.uiState.value.engineState)
            assertFalse(repo.workspaceFlow.value?.paperAutoModeActive == true)
        } finally {
            vm.stopEngine()
            wsJob.cancel()
            ordJob.cancel()
        }
    }

    @Test
    fun `05 06 08 09 10 11 buy and sell execution, duplicate prevention, sl tp guard, and virtual balance math`() = runTest(testDispatcher) {
        val repo = InMemoryPaperWorkspaceRepo(FirebaseFirestore.getInstance(), FirebaseAuth.getInstance(), initialBalance = 10_000.0)
        val market = DirectionalMarketProvider().apply { risingTrend = true }
        val ai = ScriptedAiProvider().apply { signalAction = "BUY"; bias = "BULLISH" }
        val vm = NexusViewModel(repo, market, ai, BackendSyncClient(), "test_uid", "Tester", "tester@example.com")
        val wsJob = backgroundScope.launch { vm.workspaceState.collect {} }
        val ordJob = backgroundScope.launch { vm.ordersState.collect {} }
        try {
            vm.toggleLiveMonitoring()
            advanceUntilIdle()

            // BUY execution
            vm.startPaperAutoMode()
            runCurrent()
            assertEquals("Expected BUY order, note=${vm.uiState.value.currentActivityNote}, sig=${vm.uiState.value.latestSignal}", 1, repo.submittedOrders.size)
            assertEquals("BUY", repo.submittedOrders.first().side)
            val buyOrder = repo.submittedOrders.first()
            val expectedEntryFee = buyOrder.notionalUsd * 0.001
            assertEquals(10_000.0 - expectedEntryFee, repo.workspaceFlow.value!!.virtualBalanceUsd, 0.01)

            // Duplicate prevention on next cycle while open
            advanceTimeBy(23_000L)
            runCurrent()
            assertEquals(1, repo.submittedOrders.size)

            // Take-profit hit with rapid duplicate tick guard (only ONE close call!)
            repo.closeDelayMs = 500L
            val tpTriggerPrice = buyOrder.tp + 5.0
            vm.evaluateSlTpForPrice(buyOrder.symbol, tpTriggerPrice)
            vm.evaluateSlTpForPrice(buyOrder.symbol, tpTriggerPrice)
            advanceTimeBy(600L)
            runCurrent()
            assertEquals(1, repo.closedOrders.size)
            assertTrue(repo.closedOrders.first().second.contains("Take-Profit"))
            assertTrue(repo.workspaceFlow.value!!.virtualBalanceUsd > 10_000.0)
            vm.stopEngine()
            runCurrent()

            // SELL execution & Stop-Loss close
            repo.closeDelayMs = 0L
            market.risingTrend = false
            ai.signalAction = "SELL"
            ai.bias = "BEARISH"
            vm.startPaperAutoMode()
            runCurrent()
            assertEquals("Expected SELL order, note=${vm.uiState.value.currentActivityNote}, sig=${vm.uiState.value.latestSignal}", 2, repo.submittedOrders.size)
            val sellOrder = repo.submittedOrders.last()
            assertEquals("SELL", sellOrder.side)
            val balBeforeSl = repo.workspaceFlow.value!!.virtualBalanceUsd
            vm.evaluateSlTpForPrice(sellOrder.symbol, sellOrder.sl + 5.0)
            runCurrent()
            assertEquals(2, repo.closedOrders.size)
            assertTrue(repo.closedOrders.last().second.contains("Stop-Loss"))
            assertTrue(repo.workspaceFlow.value!!.virtualBalanceUsd < balBeforeSl)
        } finally {
            vm.stopEngine()
            wsJob.cancel()
            ordJob.cancel()
        }
    }

    @Test
    fun `13 backend disconnect and recovery plus X-Firebase-AppCheck header propagation`() = runTest {
        var attempt = 0
        var seenAppCheckHeader: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                attempt++
                seenAppCheckHeader = chain.request().header("X-Firebase-AppCheck")
                if (attempt == 1) {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(503)
                        .message("Service Unavailable")
                        .body("""{"detail":"Backend disconnected"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"reply":"Recovered response"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

        val syncClient = BackendSyncClient(
            httpClient = client,
            idTokenProvider = { "id-tok" },
            appCheckTokenProvider = { "appcheck-tok" }
        )
        val fail = syncClient.sendAiChat("https://nexus.example.com", "u1", "BTC/USDT", "1h", "Hi", emptyList())
        assertTrue(fail.isFailure)
        assertEquals("appcheck-tok", seenAppCheckHeader)

        val recovered = syncClient.sendAiChat("https://nexus.example.com", "u1", "BTC/USDT", "1h", "Hi again", emptyList())
        assertTrue(recovered.isSuccess)
        assertEquals("Recovered response", recovered.getOrNull())
    }

    @Test
    fun `05 enhanced app check error classification jwt redaction and debug secret reader`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val secretUuid = "abcdef01-2345-6789-abcd-ef0123456789"
        val fakeJwt = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.signaturePart123456"
        val fakeKey = "AIzaSyFakeKeyForUnitTesting1234567890"

        configureAppCheck(context, Intent().putExtra("FIREBASE_APPCHECK_DEBUG_TOKEN", secretUuid))
        assertTrue(AppCheckHelper.hasLocalDebugSecret(context))
        assertEquals(secretUuid, AppCheckHelper.readLocalDebugSecretForDeviceSetup(context))
        assertTrue(AppCheckHelper.diagnostics.value.hasLocalDebugSecret)
        // Diagnostics state must never hold the secret UUID or any JWT
        assertFalse(AppCheckHelper.diagnostics.value.toString().contains(secretUuid))
        assertFalse(AppCheckHelper.diagnostics.value.toString().contains("eyJ"))

        val ex403 = AiErrorClassifier.classify(
            IllegalStateException("HTTP 403 PERMISSION_DENIED: App attestation failed. debugToken=$secretUuid token=$fakeJwt key=$fakeKey")
        )
        assertEquals("APP_CHECK_EXCHANGE_403", ex403.category)
        assertEquals(403, ex403.httpCode)
        assertEquals("PERMISSION_DENIED", ex403.statusLabel)
        assertTrue(ex403.endpointHint.contains("firebaseappcheck.googleapis.com"))
        assertTrue(ex403.isNonTransientAuth)
        assertFalse(ex403.diagnosticDetail.contains(secretUuid))
        assertFalse(ex403.diagnosticDetail.contains(fakeJwt))
        assertFalse(ex403.diagnosticDetail.contains(fakeKey))
        assertFalse(ex403.userMessage.contains(fakeJwt))

        val ex401 = AiErrorClassifier.classify(
            IllegalStateException("HTTP 401 UNAUTHENTICATED: Firebase App Check token is invalid.")
        )
        assertEquals("APP_CHECK_TOKEN_401", ex401.category)
        assertEquals(401, ex401.httpCode)
        assertEquals("UNAUTHENTICATED", ex401.statusLabel)
        assertTrue(ex401.endpointHint.contains("firebasevertexai.googleapis.com"))
        assertTrue(ex401.isNonTransientAuth)

        val exDisabled = AiErrorClassifier.classify(
            IllegalStateException("HTTP 403 SERVICE_DISABLED: API has not been enabled.")
        )
        assertEquals("SERVICE_DISABLED_403", exDisabled.category)
        assertEquals("SERVICE_DISABLED", exDisabled.statusLabel)
        assertTrue(exDisabled.isNonTransientAuth)

        val exApiKey = AiErrorClassifier.classify(
            IllegalStateException("HTTP 403 API_KEY_ANDROID_APP_BLOCKED: Requests from this Android client application are blocked.")
        )
        assertEquals("API_KEY_BLOCKED", exApiKey.category)
        assertEquals("API_KEY_ANDROID_APP_BLOCKED", exApiKey.statusLabel)

        val exGeneric403 = AiErrorClassifier.classify(
            IllegalStateException("HTTP 403 PERMISSION_DENIED: Caller does not have permission on model.")
        )
        assertEquals("PERMISSION_DENIED_403", exGeneric403.category)
        assertEquals(403, exGeneric403.httpCode)
        assertTrue(exGeneric403.userMessage.contains("permission denied"))
    }
}
