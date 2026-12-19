package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AiAnalysisDoc
import com.example.data.AiAnalysisProvider
import com.example.data.AiChatContext
import com.example.data.AiChatMessage
import com.example.data.AiChatRole
import com.example.data.AiCommandInterpreter
import com.example.data.AiErrorClassifier
import com.example.data.AiResearchResult
import com.example.data.AlertNotifier
import com.example.data.AuditLogDoc
import com.example.data.BackendHealthStatus
import com.example.data.BackendSyncClient
import com.example.data.BrowserBookmarkDoc
import com.example.data.BrowserHistoryDoc
import com.example.data.LedgerTransactionDoc
import com.example.data.MarketDataProvider
import com.example.data.PriceAlertDoc
import com.example.data.SimulatedOrderDoc
import com.example.data.SportsDataRepository
import com.example.data.SportsFeedState
import com.example.data.StrategyConfigDoc
import com.example.data.UserWorkspaceDoc
import com.example.data.WebSocketState
import com.example.data.WorkspaceRepository
import com.example.domain.AnalyticsCalculator
import com.example.domain.BacktestReport
import com.example.domain.MarketAsset
import com.example.domain.MarketConditionAlertEvent
import com.example.domain.MarketDataStatus
import com.example.domain.MarketSnapshot
import com.example.domain.PortfolioAnalytics
import com.example.domain.SignalAction
import com.example.domain.StrategyBacktester
import com.example.domain.StrategyParameters
import com.example.domain.StrategySignal
import com.example.domain.StrategyType
import com.example.domain.SupportedMarkets
import com.example.domain.TechnicalIndicators
import com.example.domain.TechnicalSnapshot
import com.example.domain.Timeframe
import com.example.domain.WatchlistQuote
import com.example.domain.sports.SportCategory
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID
import kotlin.math.abs

sealed interface StreamState<out T> {
    data object Loading : StreamState<Nothing>
    data class Success<T>(val data: T) : StreamState<T>
    data class Error(val message: String) : StreamState<Nothing>
}

enum class EngineActivityState(val label: String) {
    IDLE("Engine Standby"),
    ANALYZING("Running AI & Technical Analysis"),
    PAPER_AUTO("Paper Auto Mode Active"),
    STOPPED("Engine Stopped"),
    EMERGENCY_STOP("EMERGENCY STOP ACTIVE"),
    ERROR("Engine Error")
}

enum class AiServiceStatus(val label: String) {
    NOT_INITIALIZED("AI Not Started"),
    INITIALIZING("Starting AI..."),
    STARTED("AI Started"),
    ERROR("AI Error")
}

data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "TradingView",
    val url: String = "https://www.tradingview.com/markets/",
    val isLoading: Boolean = false,
    val progress: Int = 0
)

object AdminAccessPolicy {
    const val PRIMARY_ADMIN_EMAIL = "tarequesamrat2@gmail.com"
    fun isAdmin(email: String?): Boolean =
        email?.trim()?.equals(PRIMARY_ADMIN_EMAIL, ignoreCase = true) == true
}

data class LiveDiagnosticsState(
    val backendStatus: String = "Standalone Cloud Mode (Firebase)",
    val databaseStatus: String = "Checking Firestore...",
    val appCheckStatus: String = "Unprobed",
    val appCheckDetail: String = "",
    val geminiAiStatus: String = "Not Started",
    val forexProviderStatus: String = "Pending",
    val cryptoProviderStatus: String = "Pending",
    val sportsProviderStatus: String = "Pending",
    val lastSuccessfulRequestMs: Long = 0L,
    val lastSuccessfulComponent: String = "",
    val latestErrorMessage: String = "",
    val latestErrorMs: Long = 0L,
    val isRunningDiagnostics: Boolean = false,
    val lastDiagnosticsRunMs: Long = 0L
)

data class NexusUiState(
    val isAdmin: Boolean = false,
    val selectedAsset: MarketAsset = SupportedMarkets.cryptoAssets.first(),
    val selectedTimeframe: Timeframe = Timeframe.H1,
    val selectedStrategyType: StrategyType = StrategyType.TREND_FOLLOWING,
    val marketSnapshot: MarketSnapshot? = null,
    val technicalSnapshot: TechnicalSnapshot? = null,
    val latestSignal: StrategySignal? = null,
    val latestAiResearch: AiResearchResult? = null,
    val higherTimeframeSummary: String = "",
    val isMarketLoading: Boolean = false,
    val marketError: String? = null,
    val isLiveMonitoringActive: Boolean = true,
    val lastSuccessfulUpdateMs: Long = 0L,
    val watchlistQuotes: Map<String, WatchlistQuote> = emptyMap(),
    val recentConditionAlerts: List<MarketConditionAlertEvent> = emptyList(),
    val engineState: EngineActivityState = EngineActivityState.IDLE,
    val aiServiceStatus: AiServiceStatus = AiServiceStatus.NOT_INITIALIZED,
    val aiServiceStatusMessage: String = "Tap Start AI to initialize and verify Gemini connectivity.",
    val aiVerifiedModel: String? = null,
    val isAiStarting: Boolean = false,
    val currentActivityNote: String = "Ready for live market research, AI chat, or Paper Auto Mode.",
    val aiError: String? = null,
    val isAiRunning: Boolean = false,
    val chatMessages: List<AiChatMessage> = emptyList(),
    val isChatStreaming: Boolean = false,
    val chatError: String? = null,
    val lastBacktestReport: BacktestReport? = null,
    val backtestError: String? = null,
    val actionBannerMessage: String? = null,
    val isActionError: Boolean = false,
    val backendHealth: BackendHealthStatus = BackendHealthStatus(false, "Standalone Cloud Mode (Firebase)"),
    val diagnostics: LiveDiagnosticsState = LiveDiagnosticsState(),
    val livePrices: Map<String, Double> = emptyMap(),
    val browserTabs: List<BrowserTab> = listOf(BrowserTab()),
    val activeTabIndex: Int = 0
)

class NexusViewModel(
    private val workspaceRepo: WorkspaceRepository,
    private val marketRepo: MarketDataProvider,
    private val aiProvider: AiAnalysisProvider,
    private val backendClient: BackendSyncClient,
    private val currentUserId: String,
    private val userDisplayName: String?,
    private val userEmail: String?,
    private val alertNotifier: AlertNotifier? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        NexusUiState(isAdmin = AdminAccessPolicy.isAdmin(userEmail))
    )
    val uiState: StateFlow<NexusUiState> = _uiState.asStateFlow()

    val wsState: StateFlow<WebSocketState> = marketRepo.wsState

    private fun <T> Flow<T>.toStreamState(
        tagName: String,
        fallbackError: String
    ): StateFlow<StreamState<T>> =
        this.map<T, StreamState<T>> { StreamState.Success(it) }
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                val root = fsErr ?: error
                Log.w(TAG, "$tagName stream error", root)
                emit(StreamState.Error(root.message ?: fallbackError))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = StreamState.Loading
            )

    val workspaceState: StateFlow<StreamState<UserWorkspaceDoc?>> =
        workspaceRepo.observeWorkspace(currentUserId)
            .toStreamState("workspace", "Failed to load workspace")

    val ordersState: StateFlow<StreamState<List<SimulatedOrderDoc>>> =
        workspaceRepo.observeOrders(currentUserId)
            .toStreamState("orders", "Failed to load simulated orders")

    val transactionsState: StateFlow<StreamState<List<LedgerTransactionDoc>>> =
        workspaceRepo.observeTransactions(currentUserId)
            .toStreamState("transactions", "Failed to load ledger transactions")

    val analysesState: StateFlow<StreamState<List<AiAnalysisDoc>>> =
        workspaceRepo.observeAnalyses(currentUserId)
            .toStreamState("analyses", "Failed to load AI analyses")

    val strategiesState: StateFlow<StreamState<List<StrategyConfigDoc>>> =
        workspaceRepo.observeStrategies(currentUserId)
            .toStreamState("strategies", "Failed to load strategies")

    val bookmarksState: StateFlow<StreamState<List<BrowserBookmarkDoc>>> =
        workspaceRepo.observeBookmarks(currentUserId)
            .toStreamState("bookmarks", "Failed to load bookmarks")

    val browserHistoryState: StateFlow<StreamState<List<BrowserHistoryDoc>>> =
        workspaceRepo.observeBrowserHistory(currentUserId)
            .toStreamState("browserHistory", "Failed to load browser history")

    val auditLogsState: StateFlow<StreamState<List<AuditLogDoc>>> =
        workspaceRepo.observeAuditLogs(currentUserId)
            .toStreamState("auditLogs", "Failed to load audit logs")

    val priceAlertsState: StateFlow<StreamState<List<PriceAlertDoc>>> =
        workspaceRepo.observePriceAlerts(currentUserId)
            .toStreamState("priceAlerts", "Failed to load price alerts")

    val analyticsState: StateFlow<PortfolioAnalytics> = combine(
        workspaceState,
        ordersState,
        _uiState
    ) { wsStream, ordStream, ui ->
        val ws = (wsStream as? StreamState.Success)?.data
        val orders = (ordStream as? StreamState.Success)?.data.orEmpty().map { it.toDomainOrder() }
        val tzId = ws?.timezone?.ifBlank { "Asia/Dhaka" } ?: "Asia/Dhaka"
        val todayStart = computeTodayStartMs(tzId)
        AnalyticsCalculator.calculate(
            startingBalanceUsd = ws?.startingBalanceUsd ?: 10_000.0,
            currentVirtualBalanceUsd = ws?.virtualBalanceUsd ?: 10_000.0,
            orders = orders,
            currentPrices = ui.livePrices,
            todayStartMs = todayStart
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AnalyticsCalculator.calculate(10_000.0, 10_000.0, emptyList(), emptyMap(), 0L)
    )

    private var wsJob: Job? = null
    private var pollingMonitorJob: Job? = null
    private var watchlistLoopJob: Job? = null
    private var paperAutoJob: Job? = null
    private var analysisJob: Job? = null
    private var startAiServiceJob: Job? = null
    private var marketRefreshJob: Job? = null
    private var chatStreamJob: Job? = null
    private val lastConditionAlertTimestamps = HashMap<String, Long>()
    private val lastRsiZoneBySymbol = HashMap<String, String>()
    private val closingOrderIds = mutableSetOf<String>()
    private var consecutiveAutoFailures = 0

    init {
        viewModelScope.launch {
            workspaceRepo.ensureInitialized(userDisplayName, userEmail)
                .onFailure { err ->
                    showBanner(err.localizedMessage ?: "Failed to initialize workspace", isError = true)
                }
        }
        refreshMarketData()
        startWatchlistPolling()
    }

    fun startAiService() {
        if (_uiState.value.isAiStarting) return
        _uiState.update {
            it.copy(
                isAiStarting = true,
                aiServiceStatus = AiServiceStatus.INITIALIZING,
                aiServiceStatusMessage = "Initializing Gemini AI & verifying connectivity...",
                aiError = null
            )
        }
        startAiServiceJob = viewModelScope.launch {
            val probe = try {
                aiProvider.verifyAiConnection()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }

            probe.onSuccess { modelLabel ->
                _uiState.update {
                    it.copy(
                        isAiStarting = false,
                        aiServiceStatus = AiServiceStatus.STARTED,
                        aiVerifiedModel = modelLabel,
                        aiServiceStatusMessage = "AI Started ($modelLabel)",
                        aiError = null,
                        currentActivityNote = "AI Started ($modelLabel). Ready for live market analysis.",
                        diagnostics = it.diagnostics.copy(
                            geminiAiStatus = "Live Verified ($modelLabel)",
                            lastSuccessfulRequestMs = System.currentTimeMillis(),
                            lastSuccessfulComponent = "Gemini AI ($modelLabel)"
                        )
                    )
                }
                showBanner("AI Started ($modelLabel)", isError = false)
            }.onFailure { err ->
                val msg = err.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "AI initialization failed. Check internet/App Check and retry."
                val sanitized = sanitizeDiagnosticText(msg)
                _uiState.update {
                    it.copy(
                        isAiStarting = false,
                        aiServiceStatus = AiServiceStatus.ERROR,
                        aiVerifiedModel = null,
                        aiServiceStatusMessage = msg,
                        aiError = msg,
                        currentActivityNote = "AI Startup Failed: $msg",
                        diagnostics = it.diagnostics.copy(
                            geminiAiStatus = "Error: $sanitized",
                            latestErrorMessage = sanitized,
                            latestErrorMs = System.currentTimeMillis()
                        )
                    )
                }
                showBanner(msg, isError = true)
            }
        }
    }

    fun selectAsset(asset: MarketAsset) {
        _uiState.update { it.copy(selectedAsset = asset, aiError = null, higherTimeframeSummary = "") }
        refreshMarketData()
    }

    fun selectTimeframe(timeframe: Timeframe) {
        _uiState.update { it.copy(selectedTimeframe = timeframe, aiError = null, higherTimeframeSummary = "") }
        refreshMarketData()
    }

    fun selectStrategyType(type: StrategyType) {
        _uiState.update { it.copy(selectedStrategyType = type) }
        recomputeTechnicalsAndSignal()
    }

    fun toggleLiveMonitoring() {
        val nextActive = !_uiState.value.isLiveMonitoringActive
        _uiState.update { it.copy(isLiveMonitoringActive = nextActive) }
        if (nextActive) {
            refreshMarketData()
            startWatchlistPolling()
            showBanner("Continuous live monitoring enabled.", isError = false)
        } else {
            wsJob?.cancel()
            pollingMonitorJob?.cancel()
            watchlistLoopJob?.cancel()
            showBanner("Live monitoring paused.", isError = false)
        }
    }

    fun refreshMarketData() {
        val asset = _uiState.value.selectedAsset
        val tf = _uiState.value.selectedTimeframe
        val ws = (workspaceState.value as? StreamState.Success)?.data
        val forceDemo = ws?.marketDataMode == "HISTORICAL_DEMO"

        marketRefreshJob?.cancel()
        marketRefreshJob = viewModelScope.launch {
            _uiState.update { it.copy(isMarketLoading = true, marketError = null) }
            try {
                val snapshot = marketRepo.fetchSnapshot(asset, tf, forceDemo)
                applySnapshotUpdate(snapshot, forceDemo, restartStreams = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to refresh market data", e)
                _uiState.update {
                    it.copy(
                        isMarketLoading = false,
                        marketError = e.localizedMessage ?: "Market feed error"
                    )
                }
            }
        }
    }

    private fun applySnapshotUpdate(
        snapshot: MarketSnapshot,
        forceDemo: Boolean,
        restartStreams: Boolean
    ) {
        val isHealthy = snapshot.status != MarketDataStatus.ERROR && snapshot.candles.isNotEmpty()
        val updatedPrices = _uiState.value.livePrices.toMutableMap()
        if (isHealthy && snapshot.lastPrice > 0.0) {
            updatedPrices[snapshot.asset.symbol] = snapshot.lastPrice
        }

        val now = System.currentTimeMillis()
        _uiState.update { state ->
            val errMsg = if (snapshot.status == MarketDataStatus.ERROR) {
                snapshot.errorMessage ?: "Live market feed unavailable for ${snapshot.asset.symbol}"
            } else null
            val isForex = snapshot.asset.binanceSymbol == null
            val provText = if (isHealthy) {
                "Live (${snapshot.sourceName})"
            } else {
                "Error: ${sanitizeDiagnosticText(errMsg)}"
            }
            state.copy(
                marketSnapshot = snapshot,
                isMarketLoading = false,
                marketError = errMsg,
                livePrices = updatedPrices,
                lastSuccessfulUpdateMs = if (isHealthy) snapshot.updatedAtMs else state.lastSuccessfulUpdateMs,
                technicalSnapshot = if (!isHealthy) null else state.technicalSnapshot,
                latestSignal = if (!isHealthy) null else state.latestSignal,
                diagnostics = state.diagnostics.copy(
                    forexProviderStatus = if (isForex) provText else state.diagnostics.forexProviderStatus,
                    cryptoProviderStatus = if (!isForex) provText else state.diagnostics.cryptoProviderStatus,
                    lastSuccessfulRequestMs = if (isHealthy) now else state.diagnostics.lastSuccessfulRequestMs,
                    lastSuccessfulComponent = if (isHealthy) "${snapshot.asset.symbol} (${snapshot.sourceName})" else state.diagnostics.lastSuccessfulComponent,
                    latestErrorMessage = if (errMsg != null) sanitizeDiagnosticText(errMsg) else state.diagnostics.latestErrorMessage,
                    latestErrorMs = if (errMsg != null) now else state.diagnostics.latestErrorMs
                )
            )
        }

        if (isHealthy) {
            recomputeTechnicalsAndSignal()
            val tech = _uiState.value.technicalSnapshot
            evaluateAlerts(snapshot.asset.symbol, snapshot.lastPrice, snapshot.changePct, tech)
            checkOpenPositionsSlTp(snapshot.asset.symbol, snapshot.lastPrice)
        }

        if (restartStreams && _uiState.value.isLiveMonitoringActive) {
            restartLiveStreams(snapshot.asset, snapshot.timeframe, forceDemo)
        }
    }

    private fun restartLiveStreams(asset: MarketAsset, timeframe: Timeframe, forceDemo: Boolean) {
        wsJob?.cancel()
        pollingMonitorJob?.cancel()

        if (!forceDemo && asset.binanceSymbol != null) {
            wsJob = viewModelScope.launch {
                marketRepo.observeLiveCryptoTicker(asset, timeframe, forceDemo = false).collect { liveCandle ->
                    val curSnap = _uiState.value.marketSnapshot ?: return@collect
                    if (curSnap.asset.symbol != asset.symbol || curSnap.timeframe != timeframe) return@collect

                    val candles = curSnap.candles.toMutableList()
                    if (candles.isNotEmpty() && candles.last().timestampMs == liveCandle.timestampMs) {
                        candles[candles.lastIndex] = liveCandle
                    } else {
                        candles.add(liveCandle)
                        if (candles.size > 150) candles.removeAt(0)
                    }
                    val firstClose = candles.firstOrNull()?.close ?: liveCandle.close
                    val chgPct = if (firstClose > 0.0) ((liveCandle.close - firstClose) / firstClose) * 100.0 else 0.0
                    val now = System.currentTimeMillis()
                    val newSnap = curSnap.copy(
                        candles = candles,
                        lastPrice = liveCandle.close,
                        bid = liveCandle.bid,
                        ask = liveCandle.ask,
                        changePct = chgPct,
                        updatedAtMs = now,
                        status = MarketDataStatus.WEBSOCKET_LIVE,
                        sourceName = "Binance Live WebSocket",
                        errorMessage = null,
                        volume24hOrLast = liveCandle.volume
                    )
                    val prices = _uiState.value.livePrices.toMutableMap().apply {
                        put(asset.symbol, liveCandle.close)
                    }
                    _uiState.update {
                        it.copy(
                            marketSnapshot = newSnap,
                            livePrices = prices,
                            marketError = null,
                            lastSuccessfulUpdateMs = now
                        )
                    }
                    recomputeTechnicalsAndSignal()
                    evaluateAlerts(asset.symbol, liveCandle.close, chgPct, _uiState.value.technicalSnapshot)
                    checkOpenPositionsSlTp(asset.symbol, liveCandle.close)
                }
            }
        }

        // Continuous REST polling loop: primary live monitor for Forex, resilient fallback for Crypto
        val pollInterval = if (asset.binanceSymbol == null) 15_000L else 25_000L
        pollingMonitorJob = viewModelScope.launch {
            marketRepo.observePollingMarketMonitor(asset, timeframe, forceDemo, pollInterval).collect { polledSnap ->
                val cur = _uiState.value
                if (cur.selectedAsset.symbol != asset.symbol || cur.selectedTimeframe != timeframe) return@collect
                // Skip overwriting active WebSocket ticks unless snapshot had an error
                val wsConnected = wsState.value == WebSocketState.CONNECTED && cur.marketSnapshot?.status == MarketDataStatus.WEBSOCKET_LIVE
                if (!wsConnected || polledSnap.status == MarketDataStatus.ERROR) {
                    applySnapshotUpdate(polledSnap, forceDemo, restartStreams = false)
                }
            }
        }
    }

    private fun startWatchlistPolling() {
        watchlistLoopJob?.cancel()
        watchlistLoopJob = viewModelScope.launch {
            while (true) {
                refreshWatchlistQuotes()
                delay(30_000L)
            }
        }
    }

    fun refreshWatchlistQuotes() {
        val ws = (workspaceState.value as? StreamState.Success)?.data
        val forceDemo = ws?.marketDataMode == "HISTORICAL_DEMO"
        val symbols = ws?.watchlistSymbols?.takeIf { it.isNotEmpty() }
            ?: listOf("BTC/USDT", "ETH/USDT", "SOL/USDT", "EUR/USD", "GBP/USD", "USD/JPY")
        val assets = symbols.map { SupportedMarkets.bySymbol(it) }.distinctBy { it.symbol }

        viewModelScope.launch {
            try {
                val quotes = marketRepo.fetchWatchlistQuotes(assets, forceDemo)
                val updatedPrices = _uiState.value.livePrices.toMutableMap()
                quotes.forEach { (sym, q) ->
                    if (q.lastPrice > 0.0) updatedPrices[sym] = q.lastPrice
                    evaluateAlerts(sym, q.lastPrice, q.changePct, null)
                }
                _uiState.update { it.copy(watchlistQuotes = quotes, livePrices = updatedPrices) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Watchlist quote refresh skipped: ${e.message}")
            }
        }
    }

    fun toggleWatchlistSymbol(symbol: String) {
        val ws = (workspaceState.value as? StreamState.Success)?.data ?: return
        val current = ws.watchlistSymbols.toMutableList()
        if (symbol in current) current.remove(symbol) else current.add(symbol)
        viewModelScope.launch {
            workspaceRepo.updateWatchlistSymbols(current)
                .onSuccess {
                    refreshWatchlistQuotes()
                    showBanner(
                        if (symbol in current) "Added $symbol to Watchlist." else "Removed $symbol from Watchlist.",
                        isError = false
                    )
                }
                .onFailure { err -> showBanner(err.localizedMessage ?: "Watchlist update failed", isError = true) }
        }
    }

    fun createPriceAlert(symbol: String, direction: String, targetPrice: Double, note: String = "") {
        viewModelScope.launch {
            workspaceRepo.createPriceAlert(symbol, direction, targetPrice, note)
                .onSuccess { showBanner("Price alert armed: $symbol $direction $targetPrice", isError = false) }
                .onFailure { err -> showBanner(err.message ?: "Could not create alert", isError = true) }
        }
    }

    fun deletePriceAlert(alertId: String) {
        viewModelScope.launch {
            workspaceRepo.deletePriceAlert(alertId)
        }
    }

    fun resetPriceAlert(alertId: String) {
        viewModelScope.launch {
            workspaceRepo.resetPriceAlert(alertId)
                .onSuccess { showBanner("Price alert re-armed.", isError = false) }
        }
    }

    private fun evaluateAlerts(
        symbol: String,
        price: Double,
        changePct: Double,
        tech: TechnicalSnapshot?
    ) {
        if (price <= 0.0) return
        val now = System.currentTimeMillis()
        val alerts = (priceAlertsState.value as? StreamState.Success)?.data.orEmpty()

        for (alert in alerts) {
            if (!alert.enabled || alert.triggered || !alert.symbol.equals(symbol, ignoreCase = true)) continue
            val hit = when (alert.direction) {
                "ABOVE" -> price >= alert.targetPrice
                "BELOW" -> price <= alert.targetPrice
                else -> false
            }
            if (hit) {
                val title = "Price Alert: $symbol ${alert.direction} ${alert.targetPrice}"
                val msg = "$symbol reached ${"%.5f".format(price)} (target ${alert.targetPrice})."
                recordConditionAlert("price_${alert.id}", symbol, title, msg, "WARNING")
                alertNotifier?.notifyMarketAlert(title, msg, alert.id.hashCode())
                viewModelScope.launch {
                    workspaceRepo.markPriceAlertTriggered(alert.id, price, symbol)
                }
            }
        }

        // Detect significant RSI regime shift or large period swing (debounced 5 min per symbol+kind)
        if (tech != null) {
            val zone = when {
                tech.rsi14 >= 70.0 -> "OVERBOUGHT"
                tech.rsi14 <= 30.0 -> "OVERSOLD"
                else -> "NEUTRAL"
            }
            val prevZone = lastRsiZoneBySymbol.put(symbol, zone)
            if (zone != "NEUTRAL" && prevZone != null && prevZone != zone) {
                val cooldownKey = "rsi_$symbol"
                val lastAt = lastConditionAlertTimestamps[cooldownKey] ?: 0L
                if (now - lastAt > 300_000L) {
                    lastConditionAlertTimestamps[cooldownKey] = now
                    val title = "$symbol $zone Condition"
                    val msg = "RSI(14) entered $zone at ${"%.1f".format(tech.rsi14)} (${tech.trendDirection})."
                    recordConditionAlert(cooldownKey, symbol, title, msg, "INFO")
                    alertNotifier?.notifyMarketAlert(title, msg, cooldownKey.hashCode())
                }
            }
        }

        if (abs(changePct) >= 2.5) {
            val cooldownKey = "move_$symbol"
            val lastAt = lastConditionAlertTimestamps[cooldownKey] ?: 0L
            if (now - lastAt > 600_000L) {
                lastConditionAlertTimestamps[cooldownKey] = now
                val dirLabel = if (changePct > 0) "Surge" else "Drop"
                val title = "$symbol Volatility $dirLabel (${"%.2f".format(changePct)}%)"
                val msg = "$symbol moved ${"%.2f".format(changePct)}% across current lookback window."
                recordConditionAlert(cooldownKey, symbol, title, msg, "WARNING")
                alertNotifier?.notifyMarketAlert(title, msg, cooldownKey.hashCode())
            }
        }
    }

    private fun recordConditionAlert(id: String, symbol: String, title: String, message: String, severity: String) {
        val ev = MarketConditionAlertEvent(
            id = "${id}_${System.currentTimeMillis()}",
            symbol = symbol,
            title = title,
            message = message,
            severity = severity,
            timestampMs = System.currentTimeMillis()
        )
        _uiState.update { state ->
            state.copy(recentConditionAlerts = (listOf(ev) + state.recentConditionAlerts).take(15))
        }
    }

    private fun recomputeTechnicalsAndSignal() {
        val snap = _uiState.value.marketSnapshot ?: return
        if (snap.status == MarketDataStatus.ERROR || snap.candles.size < 5) {
            _uiState.update { it.copy(technicalSnapshot = null, latestSignal = null) }
            return
        }
        val tech = TechnicalIndicators.computeFullSnapshot(snap.candles)
        val stratDoc = currentStrategyDoc()
        val params = StrategyParameters(
            strategyType = _uiState.value.selectedStrategyType,
            fastPeriod = stratDoc?.fastPeriod?.toInt() ?: 20,
            slowPeriod = stratDoc?.slowPeriod?.toInt() ?: 50,
            rsiPeriod = stratDoc?.rsiPeriod?.toInt() ?: 14,
            rsiOversold = stratDoc?.rsiOversold ?: 32.0,
            rsiOverbought = stratDoc?.rsiOverbought ?: 68.0,
            stopLossAtrMult = stratDoc?.stopLossAtrMult ?: 1.5,
            takeProfitAtrMult = stratDoc?.takeProfitAtrMult ?: 2.5
        )
        val ws = (workspaceState.value as? StreamState.Success)?.data
        val allowDemo = ws?.marketDataMode == "HISTORICAL_DEMO"
        val sig = StrategyBacktester.evaluateMultiTimeframeSignal(snap, null, params, allowDemo)
        _uiState.update { it.copy(technicalSnapshot = tech, latestSignal = sig) }
    }

    private fun currentStrategyDoc(): StrategyConfigDoc? {
        val list = (strategiesState.value as? StreamState.Success)?.data.orEmpty()
        val targetType = _uiState.value.selectedStrategyType.name
        return list.firstOrNull { it.strategyType == targetType }
    }

    fun startAiAnalysis() {
        val ws = (workspaceState.value as? StreamState.Success)?.data
        if (ws?.emergencyStopActive == true) {
            showBanner("Cannot start analysis while Emergency Stop is active.", isError = true)
            return
        }
        if (_uiState.value.isAiRunning) {
            return
        }
        _uiState.update {
            it.copy(
                isAiRunning = true,
                aiError = null,
                marketError = null
            )
        }
        analysisJob = viewModelScope.launch {
            runSingleAnalysisCycle(executePaperOrder = false)
        }
    }

    fun startPaperAutoMode() {
        val ws = (workspaceState.value as? StreamState.Success)?.data
        if (ws?.emergencyStopActive == true) {
            showBanner("Reset Emergency Stop in Settings or Control Center before starting Paper Auto Mode.", isError = true)
            return
        }
        // Prevent duplicate concurrent analysis or auto-trading loops.
        analysisJob?.cancel()
        analysisJob = null
        paperAutoJob?.cancel()
        consecutiveAutoFailures = 0
        viewModelScope.launch {
            workspaceRepo.updateWorkspaceFields(mapOf("paperAutoModeActive" to true))
            workspaceRepo.logAuditEvent("PAPER_AUTO_START", "INFO", "Started Paper Auto Mode on ${_uiState.value.selectedAsset.symbol} (${_uiState.value.selectedTimeframe.code}).")
        }
        _uiState.update {
            it.copy(
                engineState = EngineActivityState.PAPER_AUTO,
                aiError = null,
                marketError = null,
                currentActivityNote = "Paper Auto Mode loop active (validating market, multi-timeframe indicators, AI, strategy, and risk limits)."
            )
        }
        paperAutoJob = viewModelScope.launch {
            while (true) {
                val currentWs = (workspaceState.value as? StreamState.Success)?.data
                if (currentWs?.emergencyStopActive == true) {
                    viewModelScope.launch {
                        workspaceRepo.updateWorkspaceFields(mapOf("paperAutoModeActive" to false))
                    }
                    _uiState.update {
                        it.copy(
                            engineState = EngineActivityState.EMERGENCY_STOP,
                            isAiRunning = false,
                            currentActivityNote = "Halted by Emergency Kill-Switch."
                        )
                    }
                    break
                }
                val shouldContinue = runSingleAnalysisCycle(executePaperOrder = true)
                if (!shouldContinue) {
                    paperAutoJob = null
                    break
                }
                delay(AUTO_LOOP_INTERVAL_MS)
            }
        }
    }

    fun stopEngine() {
        paperAutoJob?.cancel()
        paperAutoJob = null
        analysisJob?.cancel()
        analysisJob = null
        viewModelScope.launch {
            workspaceRepo.updateWorkspaceFields(mapOf("paperAutoModeActive" to false))
            workspaceRepo.logAuditEvent("ENGINE_STOP", "INFO", "Paper Trading & AI engine stopped by user.")
        }
        _uiState.update {
            it.copy(
                engineState = EngineActivityState.STOPPED,
                isAiRunning = false,
                currentActivityNote = "Engine stopped. Built-in Browser and Analytics remain available."
            )
        }
    }

    fun triggerEmergencyStop() {
        paperAutoJob?.cancel()
        paperAutoJob = null
        analysisJob?.cancel()
        analysisJob = null
        viewModelScope.launch {
            workspaceRepo.setEmergencyStop(true)
        }
        _uiState.update {
            it.copy(
                engineState = EngineActivityState.EMERGENCY_STOP,
                isAiRunning = false,
                currentActivityNote = "EMERGENCY STOP ACTIVE. All automated paper orders blocked."
            )
        }
        showBanner("Emergency Stop activated. Automated execution halted.", isError = true)
    }

    fun resetEmergencyStop() {
        viewModelScope.launch {
            workspaceRepo.setEmergencyStop(false)
        }
        _uiState.update {
            it.copy(
                engineState = EngineActivityState.IDLE,
                currentActivityNote = "Emergency Stop cleared. Engine ready in standby."
            )
        }
        showBanner("Emergency Stop cleared.", isError = false)
    }

    private fun haltAutoModeSafely(reason: String) {
        viewModelScope.launch {
            workspaceRepo.updateWorkspaceFields(mapOf("paperAutoModeActive" to false))
            workspaceRepo.logAuditEvent("PAPER_AUTO_HALT", "WARNING", sanitizeDiagnosticText(reason))
        }
        _uiState.update {
            it.copy(
                isAiRunning = false,
                engineState = EngineActivityState.ERROR,
                aiError = reason,
                currentActivityNote = "Auto Mode halted safely: $reason"
            )
        }
        showBanner("Auto Mode stopped safely: $reason", isError = true)
    }

    private suspend fun runSingleAnalysisCycle(executePaperOrder: Boolean): Boolean {
        val asset = _uiState.value.selectedAsset
        val tf = _uiState.value.selectedTimeframe
        val higherTf = tf.higherConfluenceTimeframe()
        val ws = (workspaceState.value as? StreamState.Success)?.data
        val forceDemo = ws?.marketDataMode == "HISTORICAL_DEMO"

        _uiState.update {
            it.copy(
                isAiRunning = true,
                aiError = null,
                marketError = null,
                engineState = if (executePaperOrder) EngineActivityState.PAPER_AUTO else EngineActivityState.ANALYZING,
                currentActivityNote = "Validating ${asset.symbol} (${tf.code} & ${higherTf.code}) live market data..."
            )
        }

        val snap = try {
            marketRepo.fetchSnapshot(asset, tf, forceDemo)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = sanitizeDiagnosticText(e.localizedMessage ?: "Market feed unreachable")
            _uiState.update {
                it.copy(
                    isAiRunning = false,
                    marketError = msg,
                    aiError = "Analysis aborted: $msg",
                    engineState = EngineActivityState.ERROR,
                    currentActivityNote = "Market validation failed: $msg"
                )
            }
            if (executePaperOrder) {
                consecutiveAutoFailures++
                if (consecutiveAutoFailures >= MAX_CONSECUTIVE_AUTO_FAILURES) {
                    haltAutoModeSafely("Market data unavailable ($consecutiveAutoFailures consecutive failures): $msg")
                    return false
                }
                _uiState.update {
                    it.copy(
                        engineState = EngineActivityState.PAPER_AUTO,
                        currentActivityNote = "Market feed error ($consecutiveAutoFailures/$MAX_CONSECUTIVE_AUTO_FAILURES). Retrying safely..."
                    )
                }
                return true
            }
            return false
        }

        // Strict Validation Gate: refuse to emit live signals or run AI on empty, errored, stale, or mismatched demo data
        if (snap.status == MarketDataStatus.ERROR || snap.candles.size < 10) {
            val errMsg = snap.errorMessage ?: "Live market data unavailable for ${asset.symbol} (${tf.code})."
            applySnapshotUpdate(snap, forceDemo, restartStreams = false)
            _uiState.update {
                it.copy(
                    isAiRunning = false,
                    aiError = "Data Validation Failed: $errMsg",
                    engineState = if (executePaperOrder) EngineActivityState.PAPER_AUTO else EngineActivityState.ERROR,
                    currentActivityNote = errMsg
                )
            }
            if (executePaperOrder) {
                consecutiveAutoFailures++
                if (consecutiveAutoFailures >= MAX_CONSECUTIVE_AUTO_FAILURES) {
                    haltAutoModeSafely("Data validation failed $consecutiveAutoFailures times: $errMsg")
                    return false
                }
                return true
            }
            return false
        }
        if (snap.status == MarketDataStatus.STALE || (!forceDemo && snap.status == MarketDataStatus.HISTORICAL_SAMPLE)) {
            val staleMsg = "Data Validation Gate: ${snap.status.label}. Live trading signals blocked until fresh candles arrive."
            applySnapshotUpdate(snap, forceDemo, restartStreams = false)
            _uiState.update {
                it.copy(
                    isAiRunning = false,
                    aiError = staleMsg,
                    engineState = if (executePaperOrder) EngineActivityState.PAPER_AUTO else EngineActivityState.IDLE,
                    currentActivityNote = staleMsg
                )
            }
            if (executePaperOrder) {
                consecutiveAutoFailures++
                if (consecutiveAutoFailures >= MAX_CONSECUTIVE_AUTO_FAILURES) {
                    haltAutoModeSafely(staleMsg)
                    return false
                }
                return true
            }
            return false
        }

        // Keep SL/TP checks running on fresh prices fetched during the cycle.
        checkOpenPositionsSlTp(snap.asset.symbol, snap.lastPrice)

        val higherSnap = if (higherTf != tf) {
            try {
                marketRepo.fetchSnapshot(asset, higherTf, forceDemo)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } else null

        val tech = TechnicalIndicators.computeFullSnapshot(snap.candles)
        val stratDoc = currentStrategyDoc()
        val stratType = _uiState.value.selectedStrategyType
        val params = StrategyParameters(
            strategyType = stratType,
            fastPeriod = stratDoc?.fastPeriod?.toInt() ?: 20,
            slowPeriod = stratDoc?.slowPeriod?.toInt() ?: 50,
            rsiPeriod = stratDoc?.rsiPeriod?.toInt() ?: 14,
            rsiOversold = stratDoc?.rsiOversold ?: 32.0,
            rsiOverbought = stratDoc?.rsiOverbought ?: 68.0,
            stopLossAtrMult = stratDoc?.stopLossAtrMult ?: 1.5,
            takeProfitAtrMult = stratDoc?.takeProfitAtrMult ?: 2.5
        )
        val signal = StrategyBacktester.evaluateMultiTimeframeSignal(snap, higherSnap, params, allowDemoData = forceDemo)

        val updatedPrices = _uiState.value.livePrices.toMutableMap().apply {
            put(asset.symbol, snap.lastPrice)
        }
        _uiState.update {
            it.copy(
                marketSnapshot = snap,
                technicalSnapshot = tech,
                latestSignal = signal,
                higherTimeframeSummary = signal.higherTimeframeSummary,
                livePrices = updatedPrices,
                lastSuccessfulUpdateMs = snap.updatedAtMs,
                currentActivityNote = "Running Gemini AI multi-timeframe analysis on ${asset.symbol}..."
            )
        }

        val aiRes = aiProvider.analyzeMarket(snap, tech, signal, stratType.displayName, signal.higherTimeframeSummary)
        if (aiRes.isFailure) {
            val msg = aiRes.exceptionOrNull()?.localizedMessage ?: "AI provider unavailable"
            val sanitized = sanitizeDiagnosticText(msg)
            val isAuthError = AiErrorClassifier.isNonTransientAuthError(msg)
            _uiState.update {
                it.copy(
                    isAiRunning = false,
                    aiError = msg,
                    aiServiceStatus = if (it.aiServiceStatus == AiServiceStatus.NOT_INITIALIZED || isAuthError) AiServiceStatus.ERROR else it.aiServiceStatus,
                    aiServiceStatusMessage = msg,
                    engineState = if (executePaperOrder && !isAuthError) EngineActivityState.PAPER_AUTO else EngineActivityState.ERROR,
                    currentActivityNote = "AI failed: $msg",
                    diagnostics = it.diagnostics.copy(
                        geminiAiStatus = "Error: $sanitized",
                        latestErrorMessage = sanitized,
                        latestErrorMs = System.currentTimeMillis()
                    )
                )
            }
            if (executePaperOrder) {
                if (isAuthError) {
                    haltAutoModeSafely(msg)
                    return false
                }
                consecutiveAutoFailures++
                if (consecutiveAutoFailures >= MAX_CONSECUTIVE_AUTO_FAILURES) {
                    haltAutoModeSafely("AI provider failed $consecutiveAutoFailures times: $sanitized")
                    return false
                }
                return true
            }
            return false
        }

        consecutiveAutoFailures = 0
        val rawResearch = aiRes.getOrThrow()
        val research = rawResearch.copy(
            marketPrice = if (rawResearch.marketPrice > 0.0) rawResearch.marketPrice else snap.lastPrice,
            entryPrice = if (rawResearch.entryPrice > 0.0 || rawResearch.signalAction == "WAIT") rawResearch.entryPrice else snap.lastPrice,
            entryZoneLow = if (rawResearch.entryZoneLow > 0.0 || rawResearch.signalAction == "WAIT") rawResearch.entryZoneLow else signal.entryZoneLow,
            entryZoneHigh = if (rawResearch.entryZoneHigh > 0.0 || rawResearch.signalAction == "WAIT") rawResearch.entryZoneHigh else signal.entryZoneHigh,
            stopLossPrice = if (rawResearch.stopLossPrice > 0.0 || rawResearch.signalAction == "WAIT") rawResearch.stopLossPrice else signal.suggestedStopLoss,
            takeProfitPrice = if (rawResearch.takeProfitPrice > 0.0 || rawResearch.signalAction == "WAIT") rawResearch.takeProfitPrice else signal.suggestedTakeProfit,
            confidenceBasis = rawResearch.confidenceBasis.ifBlank {
                "Indicator alignment across RSI(14)=${"%.1f".format(tech.rsi14)}, MACD hist=${"%.5f".format(tech.macd.histogram)}, EMA trend (${tech.trendDirection}), and volatility (${tech.volatilityRegime})."
            }
        )
        _uiState.update {
            it.copy(
                latestAiResearch = research,
                aiError = null,
                aiServiceStatus = AiServiceStatus.STARTED,
                aiVerifiedModel = research.providerUsed,
                aiServiceStatusMessage = "AI Started (${research.providerUsed})",
                isAiRunning = false,
                currentActivityNote = "AI research complete (${research.signalAction}, ${research.confidenceScore}% conf / ${research.uncertaintyPct}% uncertainty).",
                diagnostics = it.diagnostics.copy(
                    geminiAiStatus = "Live Verified (${research.providerUsed})",
                    lastSuccessfulRequestMs = System.currentTimeMillis(),
                    lastSuccessfulComponent = "AI Analysis (${research.symbol})"
                )
            )
        }

        val slTpSummary = if (research.signalAction in setOf("BUY", "SELL") && research.stopLossPrice > 0.0 && research.takeProfitPrice > 0.0) {
            " | Entry=${"%.5f".format(research.entryPrice)} SL=${"%.5f".format(research.stopLossPrice)} TP=${"%.5f".format(research.takeProfitPrice)}"
        } else ""
        val savedAnalysisId = workspaceRepo.saveAnalysis(
            AiAnalysisDoc(
                symbol = research.symbol,
                timeframe = research.timeframe,
                trend = research.trend,
                bias = research.bias,
                confidenceScore = research.confidenceScore.toLong(),
                volatility = research.volatility,
                indicatorSummary = "${research.indicatorSummary} Price=${"%.5f".format(research.marketPrice)} Signal=${research.signalAction}: ${research.reasoning}$slTpSummary (Basis: ${research.confidenceBasis} | Uncertainty ${research.uncertaintyPct}%: ${research.uncertaintyNote})",
                supportLevels = research.supportLevels,
                resistanceLevels = research.resistanceLevels,
                scenarios = research.scenarios,
                riskWarnings = research.riskWarnings,
                calibrationNote = research.calibrationNote,
                dataSource = research.dataSource,
                provider = research.providerUsed
            )
        ).getOrElse { "" }

        if (!executePaperOrder) {
            _uiState.update { it.copy(engineState = EngineActivityState.IDLE) }
            return false
        }

        if (ws == null) {
            _uiState.update {
                it.copy(currentActivityNote = "Auto Mode: Waiting for virtual paper trading account to finish loading.")
            }
            return true
        }

        if (signal.isBlockedByValidation) {
            _uiState.update {
                it.copy(currentActivityNote = "Auto Mode: Signal blocked by data validation gate.")
            }
            return true
        }

        val normalizedAiSignal = research.signalAction.uppercase()
        if (normalizedAiSignal == "WAIT" || signal.action == SignalAction.HOLD) {
            _uiState.update {
                it.copy(currentActivityNote = "Auto Mode: Holding on WAIT signal (${stratType.displayName}=${signal.action.displayLabel}, AI=$normalizedAiSignal/${research.bias}).")
            }
            return true
        }

        val strategyEnabled = stratDoc?.enabled ?: true
        val alignedSide = when {
            signal.action == SignalAction.BUY && normalizedAiSignal == "BUY" && research.bias != "BEARISH" -> "BUY"
            signal.action == SignalAction.SELL && normalizedAiSignal == "SELL" && research.bias != "BULLISH" -> "SELL"
            else -> null
        }

        if (alignedSide == null) {
            _uiState.update {
                it.copy(currentActivityNote = "Auto Mode: Holding (${stratType.displayName}=${signal.action.displayLabel}, AI=$normalizedAiSignal/${research.bias}). Waiting for aligned BUY/SELL setup.")
            }
            return true
        }

        val orders = (ordersState.value as? StreamState.Success)?.data.orEmpty()
        val alreadyOpenOnSymbol = orders.any { it.status == "OPEN" && it.symbol == asset.symbol }
        if (alreadyOpenOnSymbol) {
            _uiState.update {
                it.copy(currentActivityNote = "Auto Mode: Monitoring existing open ${asset.symbol} virtual position.")
            }
            return true
        }

        if (ws.virtualBalanceUsd <= 0.0) {
            _uiState.update {
                it.copy(currentActivityNote = "Auto Mode: Insufficient virtual balance ($0.00) to open a paper order.")
            }
            return true
        }

        val baseNotional = minOf(ws.maxPositionSizeUsd, ws.virtualBalanceUsd * 0.10)
        val notional = if (ws.virtualBalanceUsd >= 100.0) {
            baseNotional.coerceAtLeast(100.0).coerceAtMost(ws.virtualBalanceUsd)
        } else {
            baseNotional.coerceAtMost(ws.virtualBalanceUsd)
        }
        if (notional <= 0.0) {
            _uiState.update {
                it.copy(currentActivityNote = "Auto Mode: Computed virtual order size is zero; skipping order.")
            }
            return true
        }

        val candleAge = System.currentTimeMillis() - snap.updatedAtMs
        val idempotencyKey = "auto_${asset.symbol}_${tf.code}_${snap.candles.last().timestampMs}_$alignedSide"

        val orderResult = workspaceRepo.submitSimulatedOrder(
            workspace = ws,
            asset = asset,
            side = alignedSide,
            orderType = "MARKET",
            notionalUsd = notional,
            entryPrice = snap.lastPrice,
            stopLossPrice = signal.suggestedStopLoss,
            takeProfitPrice = signal.suggestedTakeProfit,
            strategyName = stratType.displayName,
            strategyEnabled = strategyEnabled,
            analysisId = savedAnalysisId,
            idempotencyKey = idempotencyKey,
            existingOrders = orders,
            marketStatus = snap.status,
            marketDataAgeMs = candleAge,
            maxStaleMs = tf.staleThresholdMs,
            notes = "Paper Auto Mode • ${signal.rationale}"
        )

        orderResult.onSuccess {
            _uiState.update {
                it.copy(currentActivityNote = "Auto Mode executed Sim $alignedSide ${asset.symbol} ($${"%.2f".format(notional)}).")
            }
        }.onFailure { err ->
            _uiState.update {
                it.copy(currentActivityNote = "Risk Engine blocked auto order: ${err.message}")
            }
        }
        return true
    }

    fun sendAiChatMessage(rawPrompt: String) {
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank()) return

        val cmd = AiCommandInterpreter.parseCommand(trimmed)
        if (cmd.switchAsset != null || cmd.switchTimeframe != null) {
            val nextAsset = cmd.switchAsset ?: _uiState.value.selectedAsset
            val nextTf = cmd.switchTimeframe ?: _uiState.value.selectedTimeframe
            _uiState.update { it.copy(selectedAsset = nextAsset, selectedTimeframe = nextTf) }
            refreshMarketData()
            if (cmd.triggerAnalysis) {
                startAiAnalysis()
            }
        } else if (cmd.triggerAnalysis) {
            startAiAnalysis()
        }

        val userMsg = AiChatMessage(
            id = "u_${UUID.randomUUID().toString().take(8)}",
            role = AiChatRole.USER,
            text = trimmed
        )
        val assistantMsgId = "a_${UUID.randomUUID().toString().take(8)}"
        val historySnapshot = _uiState.value.chatMessages

        _uiState.update {
            it.copy(
                chatMessages = it.chatMessages + userMsg + AiChatMessage(
                    id = assistantMsgId,
                    role = AiChatRole.ASSISTANT,
                    text = "",
                    providerLabel = "Gemini Streaming"
                ),
                isChatStreaming = true,
                chatError = null
            )
        }

        val ws = (workspaceState.value as? StreamState.Success)?.data
        val orders = (ordersState.value as? StreamState.Success)?.data.orEmpty()
        val openSummary = orders.filter { it.status == "OPEN" }
            .joinToString("; ") { "${it.side} ${it.symbol} @ ${it.entryPrice}" }
        val wlSummary = _uiState.value.watchlistQuotes.values
            .joinToString(", ") { "${it.asset.symbol}=${"%.4f".format(it.lastPrice)}(${"%.2f".format(it.changePct)}%)" }

        val ctx = AiChatContext(
            snapshot = _uiState.value.marketSnapshot,
            technicals = _uiState.value.technicalSnapshot,
            strategySignal = _uiState.value.latestSignal,
            strategyName = _uiState.value.selectedStrategyType.displayName,
            higherTimeframeSummary = _uiState.value.higherTimeframeSummary,
            virtualBalanceUsd = ws?.virtualBalanceUsd ?: 10_000.0,
            openPositionsSummary = openSummary,
            watchlistSummary = wlSummary
        )

        chatStreamJob?.cancel()
        chatStreamJob = viewModelScope.launch {
            val acc = StringBuilder()
            try {
                aiProvider.streamChat(historySnapshot, trimmed, ctx).collect { chunk ->
                    acc.append(chunk)
                    val snapshotText = acc.toString()
                    _uiState.update { state ->
                        val updated = state.chatMessages.map { msg ->
                            if (msg.id == assistantMsgId) msg.copy(text = snapshotText) else msg
                        }
                        state.copy(chatMessages = updated)
                    }
                }
                _uiState.update {
                    it.copy(
                        isChatStreaming = false,
                        diagnostics = it.diagnostics.copy(
                            geminiAiStatus = "Live Verified (Gemini Streaming)",
                            lastSuccessfulRequestMs = System.currentTimeMillis(),
                            lastSuccessfulComponent = "Gemini AI Chat"
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = e.localizedMessage ?: "AI chat service unavailable"
                val sanitized = sanitizeDiagnosticText(errMsg)
                _uiState.update { state ->
                    // Remove empty placeholder assistant bubble on failure so fake text never appears
                    val cleaned = state.chatMessages.filterNot { it.id == assistantMsgId && it.text.isBlank() }
                    state.copy(
                        chatMessages = cleaned,
                        isChatStreaming = false,
                        chatError = errMsg,
                        diagnostics = state.diagnostics.copy(
                            geminiAiStatus = "Error: $sanitized",
                            latestErrorMessage = sanitized,
                            latestErrorMs = System.currentTimeMillis()
                        )
                    )
                }
            }
        }
    }

    fun clearAiChat() {
        chatStreamJob?.cancel()
        _uiState.update { it.copy(chatMessages = emptyList(), isChatStreaming = false, chatError = null) }
    }

    fun placeManualSimulatedOrder(side: String, orderType: String, notionalUsd: Double) {
        val ws = (workspaceState.value as? StreamState.Success)?.data ?: return
        val snap = _uiState.value.marketSnapshot ?: run {
            showBanner("Load market data first.", isError = true)
            return
        }
        val tech = _uiState.value.technicalSnapshot
        val atr = (tech?.atr14 ?: (snap.lastPrice * 0.01)).coerceAtLeast(snap.lastPrice * 0.002)
        val sl = if (side == "BUY") (snap.lastPrice - atr * 1.5).coerceAtLeast(0.0001) else snap.lastPrice + atr * 1.5
        val tp = if (side == "BUY") snap.lastPrice + atr * 2.5 else (snap.lastPrice - atr * 2.5).coerceAtLeast(0.0001)
        val orders = (ordersState.value as? StreamState.Success)?.data.orEmpty()
        val latestAnalysisId = (analysesState.value as? StreamState.Success)?.data?.firstOrNull()?.id.orEmpty()
        val stratDoc = currentStrategyDoc()

        viewModelScope.launch {
            val res = workspaceRepo.submitSimulatedOrder(
                workspace = ws,
                asset = snap.asset,
                side = side,
                orderType = orderType,
                notionalUsd = notionalUsd,
                entryPrice = snap.lastPrice,
                stopLossPrice = sl,
                takeProfitPrice = tp,
                strategyName = _uiState.value.selectedStrategyType.displayName,
                strategyEnabled = stratDoc?.enabled ?: true,
                analysisId = latestAnalysisId,
                idempotencyKey = "man_${UUID.randomUUID().toString().take(12)}",
                existingOrders = orders,
                marketStatus = snap.status,
                marketDataAgeMs = System.currentTimeMillis() - snap.updatedAtMs,
                maxStaleMs = snap.timeframe.staleThresholdMs,
                notes = "Manual Paper $orderType Order"
            )
            res.onSuccess {
                showBanner("Simulated $side ${snap.asset.symbol} opened.", isError = false)
            }.onFailure { err ->
                showBanner(err.message ?: "Risk Engine rejected order", isError = true)
            }
        }
    }

    fun closeOrder(order: SimulatedOrderDoc) {
        val ws = (workspaceState.value as? StreamState.Success)?.data ?: return
        val mark = _uiState.value.livePrices[order.symbol] ?: order.entryPrice
        viewModelScope.launch {
            workspaceRepo.closeSimulatedOrder(ws, order, mark, "Manual simulated close")
                .onSuccess { pnl ->
                    showBanner("Closed ${order.symbol}: Net P/L ${if (pnl >= 0) "+" else ""}$${"%.2f".format(pnl)}", isError = false)
                }
                .onFailure { err ->
                    showBanner(err.localizedMessage ?: "Failed to close position", isError = true)
                }
        }
    }

    internal fun evaluateSlTpForPrice(symbol: String, currentPrice: Double) =
        checkOpenPositionsSlTp(symbol, currentPrice)

    private fun checkOpenPositionsSlTp(symbol: String, currentPrice: Double) {
        if (currentPrice <= 0.0) return
        val ws = (workspaceState.value as? StreamState.Success)?.data ?: return
        val orders = (ordersState.value as? StreamState.Success)?.data.orEmpty()
        val matchingOpen = orders.filter { it.status == "OPEN" && it.symbol == symbol }
        if (matchingOpen.isEmpty()) return

        for (order in matchingOpen) {
            if (order.id in closingOrderIds) continue
            val hitReason = when (order.side) {
                "BUY" -> when {
                    order.stopLossPrice > 0.0 && currentPrice <= order.stopLossPrice -> "Simulated Stop-Loss triggered"
                    order.takeProfitPrice > 0.0 && currentPrice >= order.takeProfitPrice -> "Simulated Take-Profit triggered"
                    else -> null
                }
                "SELL" -> when {
                    order.stopLossPrice > 0.0 && currentPrice >= order.stopLossPrice -> "Simulated Stop-Loss triggered"
                    order.takeProfitPrice > 0.0 && currentPrice <= order.takeProfitPrice -> "Simulated Take-Profit triggered"
                    else -> null
                }
                else -> null
            }
            if (hitReason != null) {
                closingOrderIds.add(order.id)
                viewModelScope.launch {
                    try {
                        workspaceRepo.closeSimulatedOrder(ws, order, currentPrice, hitReason)
                            .onSuccess { pnl ->
                                _uiState.update {
                                    it.copy(
                                        currentActivityNote = "$hitReason on ${order.symbol} (Net P/L ${if (pnl >= 0) "+" else ""}$${"%.2f".format(pnl)})."
                                    )
                                }
                            }
                    } finally {
                        closingOrderIds.remove(order.id)
                    }
                }
            }
        }
    }

    fun runBacktestForSelectedStrategy() {
        val snap = _uiState.value.marketSnapshot
        if (snap == null || snap.candles.size < 40) {
            _uiState.update { it.copy(backtestError = "At least 40 historical candles are needed to backtest.") }
            return
        }
        val stratDoc = currentStrategyDoc()
        val stratType = _uiState.value.selectedStrategyType
        val params = StrategyParameters(
            strategyType = stratType,
            fastPeriod = stratDoc?.fastPeriod?.toInt() ?: 20,
            slowPeriod = stratDoc?.slowPeriod?.toInt() ?: 50,
            rsiPeriod = stratDoc?.rsiPeriod?.toInt() ?: 14,
            rsiOversold = stratDoc?.rsiOversold ?: 32.0,
            rsiOverbought = stratDoc?.rsiOverbought ?: 68.0,
            stopLossAtrMult = stratDoc?.stopLossAtrMult ?: 1.5,
            takeProfitAtrMult = stratDoc?.takeProfitAtrMult ?: 2.5
        )
        try {
            val report = StrategyBacktester.runBacktest(
                symbol = snap.asset.symbol,
                timeframe = snap.timeframe,
                candles = snap.candles,
                params = params
            )
            _uiState.update { it.copy(lastBacktestReport = report, backtestError = null) }
            if (stratDoc != null && stratDoc.id.isNotBlank()) {
                viewModelScope.launch {
                    workspaceRepo.saveStrategyUpdate(stratDoc.id, backtest = report)
                }
            }
        } catch (e: Exception) {
            _uiState.update { it.copy(backtestError = e.localizedMessage ?: "Backtest failed") }
        }
    }

    fun toggleStrategyEnabled(strategy: StrategyConfigDoc) {
        viewModelScope.launch {
            workspaceRepo.saveStrategyUpdate(strategy.id, enabled = !strategy.enabled)
        }
    }

    fun addVirtualDeposit(amountUsd: Double) {
        val ws = (workspaceState.value as? StreamState.Success)?.data ?: return
        viewModelScope.launch {
            workspaceRepo.addVirtualDeposit(amountUsd, ws.virtualBalanceUsd)
                .onSuccess { showBanner("Added +$${"%.0f".format(amountUsd)} Virtual USD.", isError = false) }
                .onFailure { err -> showBanner(err.message ?: "Deposit failed", isError = true) }
        }
    }

    fun updateWorkspaceSettings(fields: Map<String, Any>, successMsg: String = "Settings saved.") {
        viewModelScope.launch {
            workspaceRepo.updateWorkspaceFields(fields)
                .onSuccess {
                    showBanner(successMsg, isError = false)
                    if (fields.containsKey("marketDataMode")) {
                        refreshMarketData()
                        refreshWatchlistQuotes()
                    }
                }
                .onFailure { err -> showBanner(err.localizedMessage ?: "Failed to save settings", isError = true) }
        }
    }

    fun checkBackendHealth(url: String) {
        viewModelScope.launch {
            val health = backendClient.checkHealth(url)
            val now = System.currentTimeMillis()
            _uiState.update {
                it.copy(
                    backendHealth = health,
                    diagnostics = it.diagnostics.copy(
                        backendStatus = if (health.reachable) "Online (${health.statusText})" else health.statusText,
                        databaseStatus = if (health.reachable) "Backend DB: ${health.databaseStatus} • Firestore Active" else it.diagnostics.databaseStatus,
                        lastSuccessfulRequestMs = if (health.reachable) now else it.diagnostics.lastSuccessfulRequestMs,
                        lastSuccessfulComponent = if (health.reachable) "FastAPI /health" else it.diagnostics.lastSuccessfulComponent,
                        latestErrorMessage = if (!health.reachable && url.trim().isNotBlank()) sanitizeDiagnosticText(health.statusText) else it.diagnostics.latestErrorMessage,
                        latestErrorMs = if (!health.reachable && url.trim().isNotBlank()) now else it.diagnostics.latestErrorMs
                    )
                )
            }
        }
    }

    fun runAdminDiagnostics(sportsRepo: SportsDataRepository = SportsDataRepository()) {
        if (!AdminAccessPolicy.isAdmin(userEmail)) {
            _uiState.update {
                it.copy(
                    diagnostics = it.diagnostics.copy(
                        latestErrorMessage = "Admin access required for live diagnostics.",
                        latestErrorMs = System.currentTimeMillis()
                    )
                )
            }
            return
        }
        if (_uiState.value.diagnostics.isRunningDiagnostics) return

        _uiState.update {
            it.copy(
                diagnostics = it.diagnostics.copy(
                    isRunningDiagnostics = true,
                    forexProviderStatus = "Checking...",
                    cryptoProviderStatus = "Checking...",
                    sportsProviderStatus = "Checking...",
                    geminiAiStatus = "Checking..."
                )
            )
        }

        viewModelScope.launch {
            val now = System.currentTimeMillis()
            var lastSuccessMs = _uiState.value.diagnostics.lastSuccessfulRequestMs
            var lastSuccessComp = _uiState.value.diagnostics.lastSuccessfulComponent
            var latestErrMsg = _uiState.value.diagnostics.latestErrorMessage
            var latestErrMs = _uiState.value.diagnostics.latestErrorMs

            fun markSuccess(component: String) {
                val ts = System.currentTimeMillis()
                lastSuccessMs = ts
                lastSuccessComp = component
            }

            fun markError(component: String, raw: String?) {
                val ts = System.currentTimeMillis()
                latestErrMs = ts
                latestErrMsg = "$component: ${sanitizeDiagnosticText(raw).ifBlank { "Error" }}"
            }

            val wsStream = workspaceState.value
            val ws = (wsStream as? StreamState.Success)?.data
            val dbStatus = when (wsStream) {
                is StreamState.Success -> {
                    markSuccess("Firestore Database")
                    "Connected (Firestore Sync)"
                }
                is StreamState.Error -> {
                    markError("Firestore", wsStream.message)
                    "Error: ${sanitizeDiagnosticText(wsStream.message)}"
                }
                StreamState.Loading -> {
                    val initRes = workspaceRepo.ensureInitialized(userDisplayName, userEmail)
                    if (initRes.isSuccess) {
                        markSuccess("Firestore Database")
                        "Connected (Firestore Sync)"
                    } else {
                        val msg = initRes.exceptionOrNull()?.message ?: "Firestore unavailable"
                        markError("Firestore", msg)
                        "Error: ${sanitizeDiagnosticText(msg)}"
                    }
                }
            }

            // 1. Live Crypto probe
            val btcAsset = SupportedMarkets.bySymbol("BTC/USDT")
            val cryptoSnap = runCatching { marketRepo.fetchSnapshot(btcAsset, Timeframe.H1, forceDemo = false) }
            val cryptoStatus = cryptoSnap.fold(
                onSuccess = { snap ->
                    if (snap.status != MarketDataStatus.ERROR && snap.candles.isNotEmpty()) {
                        markSuccess("Crypto (${snap.sourceName})")
                        "Live (${snap.sourceName}) • BTC=$${"%.2f".format(snap.lastPrice)}"
                    } else {
                        val err = snap.errorMessage ?: "Unavailable"
                        markError("Crypto", err)
                        "Error: ${sanitizeDiagnosticText(err)}"
                    }
                },
                onFailure = { err ->
                    markError("Crypto", err.message)
                    "Error: ${sanitizeDiagnosticText(err.message)}"
                }
            )

            // 2. Live Forex probe
            val eurAsset = SupportedMarkets.bySymbol("EUR/USD")
            val forexSnap = runCatching { marketRepo.fetchSnapshot(eurAsset, Timeframe.H1, forceDemo = false) }
            val forexStatus = forexSnap.fold(
                onSuccess = { snap ->
                    if (snap.status != MarketDataStatus.ERROR && snap.candles.isNotEmpty()) {
                        markSuccess("Forex (${snap.sourceName})")
                        "Live (${snap.sourceName}) • EUR/USD=${"%.5f".format(snap.lastPrice)}"
                    } else {
                        val err = snap.errorMessage ?: "Unavailable"
                        markError("Forex", err)
                        "Error: ${sanitizeDiagnosticText(err)}"
                    }
                },
                onFailure = { err ->
                    markError("Forex", err.message)
                    "Error: ${sanitizeDiagnosticText(err.message)}"
                }
            )

            // 3. Live Sports probe
            val sportsRes = runCatching { sportsRepo.fetchMatches(SportCategory.FOOTBALL, setOf("ESPN_PUBLIC")) }
            val sportsStatus = sportsRes.fold(
                onSuccess = { feed ->
                    when (feed.feedState) {
                        SportsFeedState.LIVE_CONNECTED -> {
                            markSuccess("Sports (ESPN Public)")
                            "Live (ESPN Public • ${feed.matches.size} fixtures)"
                        }
                        SportsFeedState.PARTIAL_FEED -> {
                            markSuccess("Sports (ESPN Public Empty)")
                            "Connected (No active fixtures right now)"
                        }
                        SportsFeedState.UNAVAILABLE -> {
                            markError("Sports", feed.statusMessage)
                            "Error: ${sanitizeDiagnosticText(feed.statusMessage)}"
                        }
                    }
                },
                onFailure = { err ->
                    markError("Sports", err.message)
                    "Error: ${sanitizeDiagnosticText(err.message)}"
                }
            )

            // 4. Gemini AI Logic connectivity check
            val aiProbe = runCatching { aiProvider.verifyAiConnection() }
                .getOrElse { Result.failure(it) }
            val geminiStatus = aiProbe.fold(
                onSuccess = { model ->
                    markSuccess("Gemini AI ($model)")
                    "Live Verified ($model)"
                },
                onFailure = { err ->
                    markError("Gemini AI", err.message)
                    "Error: ${sanitizeDiagnosticText(err.message)}"
                }
            )

            // 5. Optional Companion FastAPI Backend Diagnostics
            val backendUrl = ws?.backendBaseUrl?.trim().orEmpty()
            var finalBackendStatus = "Standalone Firebase Mode (No Backend URL configured)"
            var finalDbStatus = dbStatus
            if (backendUrl.isNotBlank()) {
                val remoteDiag = backendClient.fetchAdminDiagnostics(backendUrl, runLiveProbes = true)
                if (remoteDiag.isSuccess) {
                    val r = remoteDiag.getOrThrow()
                    markSuccess("FastAPI Admin Diagnostics")
                    finalBackendStatus = "${r.backendStatus} ($backendUrl)"
                    finalDbStatus = "Backend ${r.databaseStatus} (${r.databaseDetail}) • Firestore Active"
                } else {
                    val health = backendClient.checkHealth(backendUrl)
                    if (health.reachable) {
                        markSuccess("FastAPI /health")
                        finalBackendStatus = "Online (${health.statusText}; admin route error: ${sanitizeDiagnosticText(remoteDiag.exceptionOrNull()?.message)})"
                        finalDbStatus = "Backend ${health.databaseStatus} • Firestore Active"
                    } else {
                        markError("Backend", health.statusText)
                        finalBackendStatus = "Error: ${sanitizeDiagnosticText(health.statusText)}"
                    }
                }
            }

            val appCheckDiag = com.example.data.AppCheckHelper.diagnostics.value
            val appCheckStatusText = buildString {
                append(appCheckDiag.providerType)
                append(" • ")
                append(appCheckDiag.tokenProbeState)
                if (appCheckDiag.tokenProbeStatusCode.isNotBlank()) {
                    append(" (")
                    append(appCheckDiag.tokenProbeStatusCode)
                    append(")")
                }
            }
            val appCheckDetailText = appCheckDiag.tokenProbeSummary.ifBlank { appCheckDiag.note }

            _uiState.update { state ->
                state.copy(
                    diagnostics = LiveDiagnosticsState(
                        backendStatus = finalBackendStatus,
                        databaseStatus = finalDbStatus,
                        appCheckStatus = appCheckStatusText,
                        appCheckDetail = appCheckDetailText,
                        geminiAiStatus = geminiStatus,
                        forexProviderStatus = forexStatus,
                        cryptoProviderStatus = cryptoStatus,
                        sportsProviderStatus = sportsStatus,
                        lastSuccessfulRequestMs = lastSuccessMs,
                        lastSuccessfulComponent = lastSuccessComp,
                        latestErrorMessage = latestErrMsg,
                        latestErrorMs = latestErrMs,
                        isRunningDiagnostics = false,
                        lastDiagnosticsRunMs = now
                    )
                )
            }
        }
    }

    fun openNewBrowserTab(url: String = "https://www.coingecko.com/") {
        val tab = BrowserTab(title = "New Tab", url = url)
        _uiState.update {
            val updated = it.browserTabs + tab
            it.copy(browserTabs = updated, activeTabIndex = updated.lastIndex)
        }
    }

    fun selectBrowserTab(index: Int) {
        _uiState.update {
            if (index in it.browserTabs.indices) it.copy(activeTabIndex = index) else it
        }
    }

    fun closeBrowserTab(index: Int) {
        _uiState.update {
            if (it.browserTabs.size <= 1) return@update it
            val updated = it.browserTabs.toMutableList().apply { removeAt(index) }
            val newIndex = it.activeTabIndex.coerceIn(0, updated.lastIndex)
            it.copy(browserTabs = updated, activeTabIndex = newIndex)
        }
    }

    fun updateActiveTab(url: String? = null, title: String? = null, isLoading: Boolean? = null, progress: Int? = null) {
        _uiState.update { state ->
            val idx = state.activeTabIndex
            if (idx !in state.browserTabs.indices) return@update state
            val cur = state.browserTabs[idx]
            val next = cur.copy(
                url = url ?: cur.url,
                title = title ?: cur.title,
                isLoading = isLoading ?: cur.isLoading,
                progress = progress ?: cur.progress
            )
            val list = state.browserTabs.toMutableList().apply { set(idx, next) }
            state.copy(browserTabs = list)
        }
    }

    fun addBookmark(title: String, url: String) {
        viewModelScope.launch {
            workspaceRepo.addBookmark(title, url)
                .onSuccess { showBanner("Bookmark saved.", isError = false) }
                .onFailure { err -> showBanner(err.message ?: "Could not save bookmark", isError = true) }
        }
    }

    fun deleteBookmark(id: String) {
        viewModelScope.launch {
            workspaceRepo.deleteBookmark(id)
        }
    }

    fun recordHistory(title: String, url: String, host: String) {
        viewModelScope.launch {
            workspaceRepo.recordBrowserHistory(title, url, host)
        }
    }

    fun clearBanner() {
        _uiState.update { it.copy(actionBannerMessage = null, isActionError = false) }
    }

    private fun showBanner(message: String, isError: Boolean) {
        _uiState.update { it.copy(actionBannerMessage = message, isActionError = isError) }
    }

    private fun computeTodayStartMs(tzId: String): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone(tzId))
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    override fun onCleared() {
        super.onCleared()
        wsJob?.cancel()
        pollingMonitorJob?.cancel()
        watchlistLoopJob?.cancel()
        paperAutoJob?.cancel()
        analysisJob?.cancel()
        startAiServiceJob?.cancel()
        marketRefreshJob?.cancel()
        chatStreamJob?.cancel()
    }

    companion object {
        private const val TAG = "NexusViewModel"
        private const val AUTO_LOOP_INTERVAL_MS = 22_000L
        private const val MAX_CONSECUTIVE_AUTO_FAILURES = 3

        fun sanitizeDiagnosticText(raw: String?): String =
            AiErrorClassifier.sanitize(raw).take(280)
    }
}
