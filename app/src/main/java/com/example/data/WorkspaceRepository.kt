package com.example.data

import android.content.Context
import com.example.R
import com.example.domain.BacktestReport
import com.example.domain.MarketAsset
import com.example.domain.RiskDecision
import com.example.domain.RiskEngine
import com.example.domain.MarketDataStatus
import com.example.domain.PortfolioRiskState
import com.example.domain.ProposedOrder
import com.example.domain.sports.SportPredictionReport
import com.example.domain.sports.SportsBankrollRiskEngine
import com.example.domain.sports.VirtualBetRiskDecision
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID
import kotlin.math.abs

open class WorkspaceRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    private fun userDoc(uid: String) = db.collection("users").document(uid)

    private fun <T> Flow<T>.guardFirestoreStream(uid: String, op: OperationType, path: String): Flow<T> =
        this.catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val toLog = firestoreError ?: (error as? Exception)
            if (toLog != null && auth.currentUser?.uid == uid) {
                handleFirestoreError(toLog, op, path)
            }
            throw error
        }

    open fun observeWorkspace(userId: String): Flow<UserWorkspaceDoc?> = flow {
        val path = "users/$userId"
        emitAll(
            userDoc(userId).snapshots()
                .map { snap -> snap.toObject(UserWorkspaceDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .guardFirestoreStream(userId, OperationType.GET, path)
        )
    }

    open fun observeOrders(userId: String): Flow<List<SimulatedOrderDoc>> = flow {
        val path = "users/$userId/orders"
        emitAll(
            userDoc(userId).collection("orders")
                .orderBy("executedAtMs", Query.Direction.DESCENDING)
                .limit(100)
                .snapshots()
                .map { snap -> snap.toObjects(SimulatedOrderDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .guardFirestoreStream(userId, OperationType.LIST, path)
        )
    }

    open fun observeTransactions(userId: String): Flow<List<LedgerTransactionDoc>> = flow {
        val path = "users/$userId/transactions"
        emitAll(
            userDoc(userId).collection("transactions")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(100)
                .snapshots()
                .map { snap -> snap.toObjects(LedgerTransactionDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .guardFirestoreStream(userId, OperationType.LIST, path)
        )
    }

    open fun observeAnalyses(userId: String): Flow<List<AiAnalysisDoc>> = flow {
        val path = "users/$userId/analyses"
        emitAll(
            userDoc(userId).collection("analyses")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(30)
                .snapshots()
                .map { snap -> snap.toObjects(AiAnalysisDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .guardFirestoreStream(userId, OperationType.LIST, path)
        )
    }

    open fun observeStrategies(userId: String): Flow<List<StrategyConfigDoc>> = flow {
        val path = "users/$userId/strategies"
        emitAll(
            userDoc(userId).collection("strategies")
                .snapshots()
                .map { snap -> snap.toObjects(StrategyConfigDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .guardFirestoreStream(userId, OperationType.LIST, path)
        )
    }

    open fun observeBookmarks(userId: String): Flow<List<BrowserBookmarkDoc>> = flow {
        val path = "users/$userId/bookmarks"
        emitAll(
            userDoc(userId).collection("bookmarks")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snap -> snap.toObjects(BrowserBookmarkDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .guardFirestoreStream(userId, OperationType.LIST, path)
        )
    }

    open fun observeBrowserHistory(userId: String): Flow<List<BrowserHistoryDoc>> = flow {
        val path = "users/$userId/browserHistory"
        emitAll(
            userDoc(userId).collection("browserHistory")
                .orderBy("visitedAtMs", Query.Direction.DESCENDING)
                .limit(50)
                .snapshots()
                .map { snap -> snap.toObjects(BrowserHistoryDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .guardFirestoreStream(userId, OperationType.LIST, path)
        )
    }

    open fun observeAuditLogs(userId: String): Flow<List<AuditLogDoc>> = flow {
        val path = "users/$userId/auditLogs"
        emitAll(
            userDoc(userId).collection("auditLogs")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(60)
                .snapshots()
                .map { snap -> snap.toObjects(AuditLogDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .guardFirestoreStream(userId, OperationType.LIST, path)
        )
    }

    open fun observeSportsConfig(userId: String): Flow<SportsConfigDoc?> = flow {
        val path = "users/$userId/sportsConfig/default"
        emitAll(
            userDoc(userId).collection("sportsConfig").document("default").snapshots()
                .map { snap -> snap.toObject(SportsConfigDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .guardFirestoreStream(userId, OperationType.GET, path)
        )
    }

    open fun observeSportsPredictions(userId: String): Flow<List<SportsPredictionDoc>> = flow {
        val path = "users/$userId/sportsPredictions"
        emitAll(
            userDoc(userId).collection("sportsPredictions")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(40)
                .snapshots()
                .map { snap -> snap.toObjects(SportsPredictionDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .guardFirestoreStream(userId, OperationType.LIST, path)
        )
    }

    open fun observeVirtualBets(userId: String): Flow<List<VirtualBetDoc>> = flow {
        val path = "users/$userId/virtualBets"
        emitAll(
            userDoc(userId).collection("virtualBets")
                .orderBy("placedAtMs", Query.Direction.DESCENDING)
                .limit(100)
                .snapshots()
                .map { snap -> snap.toObjects(VirtualBetDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .guardFirestoreStream(userId, OperationType.LIST, path)
        )
    }

    open fun observePriceAlerts(userId: String): Flow<List<PriceAlertDoc>> = flow {
        val path = "users/$userId/priceAlerts"
        emitAll(
            userDoc(userId).collection("priceAlerts")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(50)
                .snapshots()
                .map { snap -> snap.toObjects(PriceAlertDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .guardFirestoreStream(userId, OperationType.LIST, path)
        )
    }

    open suspend fun ensureInitialized(displayName: String?, email: String?): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid)
            path = ref.path
            val snap = ref.get().await()
            if (!snap.exists()) {
                val initial = UserWorkspaceDoc(
                    userId = uid,
                    displayName = displayName?.takeIf { it.isNotBlank() }?.take(80) ?: "Nexus Trader",
                    email = email?.takeIf { it.isNotBlank() }?.take(120)
                )
                ref.set(initial.toCreateMap()).await()

                val txRef = ref.collection("transactions").document("tx_initial_deposit")
                txRef.set(
                    mapOf(
                        "userId" to uid,
                        "txType" to "VIRTUAL_DEPOSIT",
                        "amountUsd" to 10_000.0,
                        "balanceAfterUsd" to 10_000.0,
                        "referenceId" to "genesis",
                        "description" to "Initial 10,000.00 Virtual USD Paper Trading Capital",
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()

                seedDefaultStrategies(uid)
                seedDefaultBookmarks(uid)
                appendAuditLogInternal(uid, "WORKSPACE_INIT", "INFO", "Initialized Nexus AI virtual workspace (10,000 USD).")
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    private suspend fun seedDefaultStrategies(uid: String) {
        val defaults = listOf(
            Triple("strat_trend", "Trend Following (EMA/MACD)", "TREND_FOLLOWING"),
            Triple("strat_mean", "Mean Reversion (BB/RSI)", "MEAN_REVERSION"),
            Triple("strat_breakout", "Breakout Detection (S/R)", "BREAKOUT")
        )
        for ((id, name, type) in defaults) {
            userDoc(uid).collection("strategies").document(id).set(
                mapOf(
                    "userId" to uid,
                    "name" to name,
                    "strategyType" to type,
                    "enabled" to true,
                    "fastPeriod" to 20L,
                    "slowPeriod" to 50L,
                    "rsiPeriod" to 14L,
                    "rsiOversold" to 32.0,
                    "rsiOverbought" to 68.0,
                    "stopLossAtrMult" to 1.5,
                    "takeProfitAtrMult" to 2.5,
                    "lastBacktestWinRate" to 0.0,
                    "lastBacktestNetPnl" to 0.0,
                    "lastBacktestMaxDrawdown" to 0.0,
                    "lastBacktestTrades" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }
    }

    private suspend fun seedDefaultBookmarks(uid: String) {
        val bookmarks = listOf(
            Triple("bm_tradingview", "TradingView Charts", "https://www.tradingview.com/markets/"),
            Triple("bm_coingecko", "CoinGecko Markets", "https://www.coingecko.com/"),
            Triple("bm_forexfactory", "Forex Factory Calendar", "https://www.forexfactory.com/"),
            Triple("bm_ecb", "ECB Exchange Rates", "https://www.ecb.europa.eu/stats/policy_and_exchange_rates/euro_reference_exchange_rates/html/index.en.html")
        )
        for ((id, title, url) in bookmarks) {
            userDoc(uid).collection("bookmarks").document(id).set(
                mapOf(
                    "userId" to uid,
                    "title" to title,
                    "url" to url,
                    "category" to "Market Research",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }
    }

    open suspend fun updateWorkspaceFields(fields: Map<String, Any>): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid)
            path = ref.path
            val payload = fields.toMutableMap()
            payload["updatedAt"] = FieldValue.serverTimestamp()
            ref.update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    open suspend fun setEmergencyStop(active: Boolean): Result<Unit> {
        val res = updateWorkspaceFields(
            mapOf(
                "emergencyStopActive" to active,
                "paperAutoModeActive" to if (active) false else false
            )
        )
        if (res.isSuccess) {
            logAuditEvent(
                "KILL_SWITCH",
                if (active) "CRITICAL" else "INFO",
                if (active) "Emergency Kill-Switch activated. Automated Paper Trading halted." else "Emergency Kill-Switch reset by user."
            )
        }
        return res
    }

    suspend fun addVirtualDeposit(amountUsd: Double, currentBalanceUsd: Double): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            require(amountUsd in 10.0..100_000.0) { "Virtual deposit must be between 10 and 100,000 USD." }
            val newBalance = currentBalanceUsd + amountUsd
            val txId = "tx_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            path = "users/$uid/transactions/$txId"

            val batch = db.batch()
            batch.update(
                userDoc(uid),
                mapOf(
                    "virtualBalanceUsd" to newBalance,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                userDoc(uid).collection("transactions").document(txId),
                mapOf(
                    "userId" to uid,
                    "txType" to "VIRTUAL_DEPOSIT",
                    "amountUsd" to amountUsd,
                    "balanceAfterUsd" to newBalance,
                    "referenceId" to "topup",
                    "description" to "Simulated Virtual Deposit (+$${"%.2f".format(amountUsd)} Virtual USD)",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            logAuditEvent("VIRTUAL_DEPOSIT", "INFO", "Added $${"%.2f".format(amountUsd)} Virtual USD to simulation account.")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    open suspend fun saveAnalysis(analysis: AiAnalysisDoc): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/analyses"
        return try {
            val uid = requireUserId()
            val docId = "ana_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val ref = userDoc(uid).collection("analyses").document(docId)
            path = ref.path
            ref.set(
                mapOf(
                    "userId" to uid,
                    "symbol" to analysis.symbol.take(20),
                    "timeframe" to analysis.timeframe.take(10),
                    "trend" to analysis.trend.take(40),
                    "bias" to analysis.bias,
                    "confidenceScore" to analysis.confidenceScore.coerceIn(0L, 100L),
                    "volatility" to analysis.volatility.take(30),
                    "indicatorSummary" to analysis.indicatorSummary.take(1500),
                    "supportLevels" to analysis.supportLevels.take(10).map { it.take(200) },
                    "resistanceLevels" to analysis.resistanceLevels.take(10).map { it.take(200) },
                    "scenarios" to analysis.scenarios.take(10).map { it.take(200) },
                    "riskWarnings" to analysis.riskWarnings.take(10).map { it.take(200) },
                    "calibrationNote" to analysis.calibrationNote.take(500),
                    "dataSource" to analysis.dataSource.take(100),
                    "provider" to analysis.provider.take(80),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun submitSimulatedOrder(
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
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/orders"
        return try {
            val uid = requireUserId()
            val openOrders = existingOrders.filter { it.status == "OPEN" }
            val todayStartMs = System.currentTimeMillis() - 86_400_000L
            val todayLoss = existingOrders
                .filter { it.status == "CLOSED" && it.closedAtMs >= todayStartMs && it.realizedPnlUsd < 0.0 }
                .sumOf { abs(it.realizedPnlUsd) }

            val riskState = PortfolioRiskState(
                virtualBalanceUsd = workspace.virtualBalanceUsd,
                openPositionsCount = openOrders.size,
                currentOpenExposureUsd = openOrders.sumOf { it.notionalUsd },
                todayRealizedLossUsd = todayLoss,
                consecutiveLosses = workspace.consecutiveLosses.toInt(),
                existingIdempotencyKeys = existingOrders.map { it.idempotencyKey }.toSet()
            )
            val proposed = ProposedOrder(
                symbol = asset.symbol,
                side = side,
                notionalUsd = notionalUsd,
                entryPrice = entryPrice,
                stopLossPrice = stopLossPrice,
                takeProfitPrice = takeProfitPrice,
                idempotencyKey = idempotencyKey,
                strategyEnabled = strategyEnabled
            )
            val decision = RiskEngine.validateOrder(
                order = proposed,
                limits = workspace.toRiskLimits(),
                portfolio = riskState,
                marketStatus = marketStatus,
                marketDataAgeMs = marketDataAgeMs,
                maxStaleMs = maxStaleMs
            )
            if (decision is RiskDecision.Rejected) {
                val reasonMsg = decision.reasons.joinToString("; ")
                appendAuditLogInternal(uid, "RISK_REJECT", "WARNING", "Blocked $side ${asset.symbol}: $reasonMsg")
                return Result.failure(IllegalStateException(reasonMsg))
            }

            val spreadBps = asset.defaultSpreadBps
            val slippageBps = 2.0
            val fillMultiplier = if (side == "BUY") {
                1.0 + (spreadBps + slippageBps) / 10_000.0
            } else {
                1.0 - (spreadBps + slippageBps) / 10_000.0
            }
            val filledPrice = entryPrice * fillMultiplier
            val quantity = notionalUsd / filledPrice
            val entryFee = notionalUsd * 0.001 // 10 bps virtual fee
            val newBalance = (workspace.virtualBalanceUsd - entryFee).coerceAtLeast(0.0)

            val orderId = "ord_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val txId = "tx_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            path = "users/$uid/orders/$orderId"

            val nowMs = System.currentTimeMillis()
            val batch = db.batch()
            batch.set(
                userDoc(uid).collection("orders").document(orderId),
                mapOf(
                    "userId" to uid,
                    "symbol" to asset.symbol,
                    "category" to asset.category.name,
                    "side" to side,
                    "orderType" to orderType,
                    "status" to "OPEN",
                    "quantity" to quantity,
                    "notionalUsd" to notionalUsd,
                    "entryPrice" to filledPrice,
                    "exitPrice" to 0.0,
                    "stopLossPrice" to stopLossPrice,
                    "takeProfitPrice" to takeProfitPrice,
                    "feeUsd" to entryFee,
                    "spreadBps" to spreadBps,
                    "slippageBps" to slippageBps,
                    "realizedPnlUsd" to 0.0,
                    "strategyName" to strategyName.take(60),
                    "analysisId" to analysisId.take(128),
                    "idempotencyKey" to idempotencyKey.take(128),
                    "notes" to notes.take(300),
                    "executedAtMs" to nowMs,
                    "closedAtMs" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                userDoc(uid).collection("transactions").document(txId),
                mapOf(
                    "userId" to uid,
                    "txType" to "ORDER_OPEN",
                    "amountUsd" to -entryFee,
                    "balanceAfterUsd" to newBalance,
                    "referenceId" to orderId,
                    "description" to "Open Sim $side ${asset.symbol} ($${"%.2f".format(notionalUsd)}, Fee $${"%.2f".format(entryFee)})",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                userDoc(uid),
                mapOf(
                    "virtualBalanceUsd" to newBalance,
                    "totalFeesUsd" to (workspace.totalFeesUsd + entryFee),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            appendAuditLogInternal(uid, "PAPER_ORDER_OPEN", "INFO", "Executed simulated $side ${asset.symbol} @ ${"%.4f".format(filledPrice)}")
            Result.success(orderId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun closeSimulatedOrder(
        workspace: UserWorkspaceDoc,
        order: SimulatedOrderDoc,
        markPrice: Double,
        reasonNote: String = "Closed at market"
    ): Result<Double> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/orders/${order.id}"
        return try {
            val uid = requireUserId()
            require(order.status == "OPEN") { "Only OPEN simulated positions can be closed." }
            require(markPrice > 0.0) { "Exit price must be positive." }

            val exitFee = order.notionalUsd * 0.001
            val grossPnl = if (order.side == "BUY") {
                (markPrice - order.entryPrice) * order.quantity
            } else {
                (order.entryPrice - markPrice) * order.quantity
            }
            val totalOrderFees = order.feeUsd + exitFee
            val netCloseDelta = grossPnl - exitFee
            val netOrderPnl = grossPnl - totalOrderFees
            val newBalance = (workspace.virtualBalanceUsd + netCloseDelta).coerceAtLeast(0.0)
            val newConsecutiveLosses = if (netOrderPnl <= 0.0) workspace.consecutiveLosses + 1L else 0L

            val txId = "tx_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val nowMs = System.currentTimeMillis()
            val batch = db.batch()
            batch.update(
                userDoc(uid).collection("orders").document(order.id),
                mapOf(
                    "status" to "CLOSED",
                    "exitPrice" to markPrice,
                    "feeUsd" to totalOrderFees,
                    "realizedPnlUsd" to netOrderPnl,
                    "notes" to reasonNote.take(300),
                    "closedAtMs" to nowMs,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                userDoc(uid).collection("transactions").document(txId),
                mapOf(
                    "userId" to uid,
                    "txType" to "ORDER_CLOSE",
                    "amountUsd" to netCloseDelta,
                    "balanceAfterUsd" to newBalance,
                    "referenceId" to order.id,
                    "description" to "Close Sim ${order.side} ${order.symbol} (Net P/L $${"%.2f".format(netOrderPnl)})",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                userDoc(uid),
                mapOf(
                    "virtualBalanceUsd" to newBalance,
                    "realizedPnlUsd" to (workspace.realizedPnlUsd + netOrderPnl),
                    "totalFeesUsd" to (workspace.totalFeesUsd + exitFee),
                    "consecutiveLosses" to newConsecutiveLosses,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            appendAuditLogInternal(uid, "PAPER_ORDER_CLOSE", "INFO", "Closed ${order.symbol} P/L $${"%.2f".format(netOrderPnl)}")
            Result.success(netOrderPnl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun saveStrategyUpdate(
        strategyId: String,
        enabled: Boolean? = null,
        backtest: BacktestReport? = null
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/strategies/$strategyId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("strategies").document(strategyId)
            path = ref.path
            val updates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
            if (enabled != null) updates["enabled"] = enabled
            if (backtest != null) {
                updates["lastBacktestWinRate"] = backtest.winRatePct
                updates["lastBacktestNetPnl"] = backtest.netPnlUsd
                updates["lastBacktestMaxDrawdown"] = backtest.maxDrawdownPct
                updates["lastBacktestTrades"] = backtest.totalTrades.toLong()
            }
            ref.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun addBookmark(title: String, url: String, category: String = "Research"): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/bookmarks"
        return try {
            val uid = requireUserId()
            require(url.startsWith("https://")) { "Only HTTPS bookmarks are permitted." }
            val id = "bm_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val ref = userDoc(uid).collection("bookmarks").document(id)
            path = ref.path
            ref.set(
                mapOf(
                    "userId" to uid,
                    "title" to title.take(120).ifBlank { url.take(40) },
                    "url" to url.take(500),
                    "category" to category.take(40),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteBookmark(bookmarkId: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/bookmarks/$bookmarkId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("bookmarks").document(bookmarkId)
            path = ref.path
            ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun recordBrowserHistory(title: String, url: String, host: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/browserHistory"
        return try {
            val uid = requireUserId()
            if (url.length < 8) return Result.success(Unit)
            val id = "hist_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val ref = userDoc(uid).collection("browserHistory").document(id)
            path = ref.path
            ref.set(
                mapOf(
                    "userId" to uid,
                    "title" to title.take(160).ifBlank { host.take(60) },
                    "url" to url.take(500),
                    "host" to host.take(120).ifBlank { "unknown" },
                    "visitedAtMs" to System.currentTimeMillis(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    open suspend fun logAuditEvent(eventType: String, severity: String, message: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/auditLogs"
        return try {
            val uid = requireUserId()
            path = "users/$uid/auditLogs"
            appendAuditLogInternal(uid, eventType, severity, message)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun saveSportsConfig(
        selectedProviders: List<String>,
        preferredSports: List<String>,
        maxBetStakeUsd: Double,
        maxOpenVirtualBets: Long,
        maxSportsDailyLossUsd: Double,
        liveAutoRefresh: Boolean
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sportsConfig/default"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("sportsConfig").document("default")
            path = ref.path
            val exists = ref.get().await().exists()
            val cleanProviders = selectedProviders.take(10).map { it.take(80) }.ifEmpty { listOf("ESPN_PUBLIC") }
            val cleanSports = preferredSports.take(10).map { it.take(40) }.ifEmpty { listOf("FOOTBALL") }
            val cleanStake = maxBetStakeUsd.coerceIn(1.0, 100_000.0)
            val cleanOpen = maxOpenVirtualBets.coerceIn(1L, 50L)
            val cleanLoss = maxSportsDailyLossUsd.coerceIn(10.0, 100_000.0)

            if (!exists) {
                ref.set(
                    mapOf(
                        "userId" to uid,
                        "selectedProviders" to cleanProviders,
                        "preferredSports" to cleanSports,
                        "maxBetStakeUsd" to cleanStake,
                        "maxOpenVirtualBets" to cleanOpen,
                        "maxSportsDailyLossUsd" to cleanLoss,
                        "liveAutoRefresh" to liveAutoRefresh,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                ref.update(
                    mapOf(
                        "selectedProviders" to cleanProviders,
                        "preferredSports" to cleanSports,
                        "maxBetStakeUsd" to cleanStake,
                        "maxOpenVirtualBets" to cleanOpen,
                        "maxSportsDailyLossUsd" to cleanLoss,
                        "liveAutoRefresh" to liveAutoRefresh,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveSportsPrediction(report: SportPredictionReport): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sportsPredictions"
        return try {
            val uid = requireUserId()
            val predId = "sp_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val ref = userDoc(uid).collection("sportsPredictions").document(predId)
            path = ref.path
            ref.set(
                mapOf(
                    "userId" to uid,
                    "matchId" to report.matchId.take(128).ifBlank { "match_unknown" },
                    "matchTitle" to report.matchTitle.take(160).ifBlank { "Match" },
                    "sport" to report.sport.code,
                    "league" to report.league.take(100).ifBlank { report.sport.displayName },
                    "predictedOutcome" to report.predictedOutcome.take(80).ifBlank { "Insufficient Data" },
                    "homeProbPct" to report.homeProbPct.coerceIn(0.0, 89.9),
                    "drawProbPct" to report.drawProbPct.coerceIn(0.0, 89.9),
                    "awayProbPct" to report.awayProbPct.coerceIn(0.0, 89.9),
                    "modelConfidencePct" to report.modelConfidencePct.toLong().coerceIn(0L, 89L),
                    "uncertaintyPct" to report.uncertaintyPct.coerceIn(0.0, 100.0),
                    "sufficiencyStatus" to report.sufficiency.name,
                    "valueSummary" to report.valueSummary.take(400).ifBlank { "No value summary" },
                    "reasoning" to report.reasoning.take(10).map { it.take(200) },
                    "uncertaintyNote" to report.uncertaintyNote.take(300).ifBlank { "Outcomes are never guaranteed." },
                    "oddsProvider" to report.oddsProvider.take(80).ifBlank { "Unavailable" },
                    "dataSource" to report.dataSource.take(100).ifBlank { "Authorized Feed" },
                    "providerUsed" to report.providerUsed.take(80).ifBlank { "Quantitative Model" },
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(predId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun placeVirtualBet(
        workspace: UserWorkspaceDoc,
        sportsConfig: SportsConfigDoc?,
        matchId: String,
        matchTitle: String,
        sportCode: String,
        market: String,
        selectedOutcome: String,
        oddsProvider: String,
        oddsDecimal: Double,
        stakeUsd: Double,
        predictedProbPct: Double,
        predictionId: String,
        idempotencyKey: String,
        existingBets: List<VirtualBetDoc>,
        predictionSufficiency: com.example.domain.sports.PredictionSufficiency?,
        todayStartMs: Long,
        notes: String
    ): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/virtualBets"
        return try {
            val uid = requireUserId()
            val decision = SportsBankrollRiskEngine.validateVirtualBet(
                workspace = workspace,
                sportsConfig = sportsConfig,
                stakeUsd = stakeUsd,
                oddsDecimal = oddsDecimal,
                idempotencyKey = idempotencyKey,
                existingBets = existingBets,
                predictionSufficiency = predictionSufficiency,
                todayStartMs = todayStartMs
            )
            if (decision is VirtualBetRiskDecision.Rejected) {
                val msg = decision.reasons.joinToString("; ")
                appendAuditLogInternal(uid, "SPORTS_RISK_REJECT", "WARNING", "Blocked virtual bet on $matchTitle: $msg")
                return Result.failure(IllegalStateException(msg))
            }

            val potentialReturn = stakeUsd * oddsDecimal
            val newBalance = (workspace.virtualBalanceUsd - stakeUsd).coerceAtLeast(0.0)
            val betId = "vbet_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val txId = "tx_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            path = "users/$uid/virtualBets/$betId"
            val nowMs = System.currentTimeMillis()

            val batch = db.batch()
            batch.set(
                userDoc(uid).collection("virtualBets").document(betId),
                mapOf(
                    "userId" to uid,
                    "matchId" to matchId.take(128),
                    "matchTitle" to matchTitle.take(160),
                    "sport" to sportCode,
                    "market" to market.take(60),
                    "selectedOutcome" to selectedOutcome.take(80),
                    "oddsProvider" to oddsProvider.take(80).ifBlank { "Authorized Feed" },
                    "oddsDecimal" to oddsDecimal.coerceIn(1.02, 1000.0),
                    "stakeUsd" to stakeUsd,
                    "potentialReturnUsd" to potentialReturn,
                    "predictedProbPct" to predictedProbPct.coerceIn(0.0, 89.9),
                    "status" to "OPEN",
                    "settledPnlUsd" to 0.0,
                    "predictionId" to predictionId.take(128),
                    "idempotencyKey" to idempotencyKey.take(128),
                    "notes" to notes.take(300),
                    "placedAtMs" to nowMs,
                    "settledAtMs" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                userDoc(uid).collection("transactions").document(txId),
                mapOf(
                    "userId" to uid,
                    "txType" to "SPORTS_BET_OPEN",
                    "amountUsd" to -stakeUsd,
                    "balanceAfterUsd" to newBalance,
                    "referenceId" to betId,
                    "description" to "Sim Bet: $selectedOutcome ($matchTitle) @ ${"%.2f".format(oddsDecimal)}",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                userDoc(uid),
                mapOf(
                    "virtualBalanceUsd" to newBalance,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            appendAuditLogInternal(uid, "VIRTUAL_BET_OPEN", "INFO", "Simulated bet placed: $selectedOutcome ($matchTitle), Stake $${"%.2f".format(stakeUsd)}")
            Result.success(betId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun settleVirtualBet(
        workspace: UserWorkspaceDoc,
        bet: VirtualBetDoc,
        outcomeStatus: String,
        note: String = "Manual simulation settlement"
    ): Result<Double> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/virtualBets/${bet.id}"
        return try {
            val uid = requireUserId()
            require(bet.status == "OPEN") { "Only OPEN virtual bets can be settled." }
            require(outcomeStatus in setOf("WON", "LOST", "VOID")) { "Invalid settlement status." }

            val payout = when (outcomeStatus) {
                "WON" -> bet.potentialReturnUsd
                "VOID" -> bet.stakeUsd
                else -> 0.0
            }
            val netPnl = when (outcomeStatus) {
                "WON" -> bet.potentialReturnUsd - bet.stakeUsd
                "VOID" -> 0.0
                else -> -bet.stakeUsd
            }
            val txType = when (outcomeStatus) {
                "WON" -> "SPORTS_BET_WIN"
                "VOID" -> "SPORTS_BET_VOID"
                else -> "SPORTS_BET_LOSS"
            }
            val newBalance = (workspace.virtualBalanceUsd + payout).coerceAtLeast(0.0)
            val txId = "tx_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val nowMs = System.currentTimeMillis()

            val batch = db.batch()
            batch.update(
                userDoc(uid).collection("virtualBets").document(bet.id),
                mapOf(
                    "status" to outcomeStatus,
                    "settledPnlUsd" to netPnl,
                    "notes" to note.take(300),
                    "settledAtMs" to nowMs,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                userDoc(uid).collection("transactions").document(txId),
                mapOf(
                    "userId" to uid,
                    "txType" to txType,
                    "amountUsd" to payout,
                    "balanceAfterUsd" to newBalance,
                    "referenceId" to bet.id,
                    "description" to "Settle Sim Bet ($outcomeStatus): ${bet.matchTitle} (Net ${if (netPnl >= 0) "+" else ""}$${"%.2f".format(netPnl)})",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                userDoc(uid),
                mapOf(
                    "virtualBalanceUsd" to newBalance,
                    "realizedPnlUsd" to (workspace.realizedPnlUsd + netPnl),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            appendAuditLogInternal(uid, "VIRTUAL_BET_SETTLE", "INFO", "Settled virtual bet ${bet.matchTitle}: $outcomeStatus (Net $${"%.2f".format(netPnl)})")
            Result.success(netPnl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateWatchlistSymbols(symbols: List<String>): Result<Unit> {
        val clean = symbols.map { it.trim().take(20) }.filter { it.isNotBlank() }.distinct().take(20)
        return updateWorkspaceFields(mapOf("watchlistSymbols" to clean))
    }

    suspend fun createPriceAlert(
        symbol: String,
        direction: String,
        targetPrice: Double,
        note: String = ""
    ): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/priceAlerts"
        return try {
            val uid = requireUserId()
            require(targetPrice > 0.0) { "Target price must be positive." }
            val dir = if (direction.equals("BELOW", ignoreCase = true)) "BELOW" else "ABOVE"
            val id = "alert_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val ref = userDoc(uid).collection("priceAlerts").document(id)
            path = ref.path
            ref.set(
                mapOf(
                    "userId" to uid,
                    "symbol" to symbol.take(20),
                    "direction" to dir,
                    "targetPrice" to targetPrice,
                    "enabled" to true,
                    "triggered" to false,
                    "triggeredAtMs" to 0L,
                    "note" to note.take(200),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            appendAuditLogInternal(uid, "PRICE_ALERT_CREATED", "INFO", "Price alert set: $symbol $dir $targetPrice")
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun markPriceAlertTriggered(alertId: String, currentPrice: Double, symbol: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/priceAlerts/$alertId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("priceAlerts").document(alertId)
            path = ref.path
            ref.update(
                mapOf(
                    "triggered" to true,
                    "enabled" to false,
                    "triggeredAtMs" to System.currentTimeMillis(),
                    "note" to "Triggered at ${"%.5f".format(currentPrice)}",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            appendAuditLogInternal(uid, "PRICE_ALERT_TRIGGERED", "WARNING", "Alert triggered: $symbol crossed $currentPrice")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun resetPriceAlert(alertId: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/priceAlerts/$alertId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("priceAlerts").document(alertId)
            path = ref.path
            ref.update(
                mapOf(
                    "enabled" to true,
                    "triggered" to false,
                    "triggeredAtMs" to 0L,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deletePriceAlert(alertId: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/priceAlerts/$alertId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("priceAlerts").document(alertId)
            path = ref.path
            ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private suspend fun appendAuditLogInternal(uid: String, eventType: String, severity: String, message: String) {
        val id = "log_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        userDoc(uid).collection("auditLogs").document(id).set(
            mapOf(
                "userId" to uid,
                "eventType" to eventType.take(60),
                "severity" to severity,
                "message" to message.take(500),
                "createdAt" to FieldValue.serverTimestamp()
            )
        ).await()
    }
}
