package com.example.data

import androidx.annotation.Keep
import com.example.domain.OrderRecord
import com.example.domain.RiskLimits
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserWorkspaceDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "Trader",
    val email: String? = null,
    val startingBalanceUsd: Double = 10_000.0,
    val virtualBalanceUsd: Double = 10_000.0,
    val realizedPnlUsd: Double = 0.0,
    val totalFeesUsd: Double = 0.0,
    val emergencyStopActive: Boolean = false,
    val paperAutoModeActive: Boolean = false,
    val consecutiveLosses: Long = 0L,
    val timezone: String = "Asia/Dhaka",
    val language: String = "en",
    val themeMode: String = "DARK",
    val backendBaseUrl: String = "",
    val aiProviderLabel: String = "Gemini AI Logic",
    val marketDataMode: String = "LIVE_PUBLIC_API",
    val httpsOnlyBrowser: Boolean = true,
    val domainPolicyMode: String = "ALLOW_ALL_HTTPS",
    val allowedDomains: List<String> = listOf("tradingview.com", "coingecko.com", "forexfactory.com", "binance.com"),
    val blockedDomains: List<String> = emptyList(),
    val watchlistSymbols: List<String> = listOf("BTC/USDT", "ETH/USDT", "SOL/USDT", "EUR/USD", "GBP/USD", "USD/JPY"),
    val maxDailyLossUsd: Double = 500.0,
    val maxPositionSizeUsd: Double = 1_500.0,
    val maxOpenPositions: Long = 5L,
    val maxPortfolioExposurePct: Double = 40.0,
    val maxConsecutiveLosses: Long = 3L,
    val requireStopLoss: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toRiskLimits(): RiskLimits = RiskLimits(
        maxDailyLossUsd = maxDailyLossUsd,
        maxPositionSizeUsd = maxPositionSizeUsd,
        maxOpenPositions = maxOpenPositions.toInt(),
        maxPortfolioExposurePct = maxPortfolioExposurePct,
        maxConsecutiveLosses = maxConsecutiveLosses.toInt(),
        requireStopLoss = requireStopLoss,
        emergencyStopActive = emergencyStopActive
    )

    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "displayName" to displayName.take(80).ifBlank { "Trader" },
        "email" to email?.take(120),
        "startingBalanceUsd" to startingBalanceUsd,
        "virtualBalanceUsd" to virtualBalanceUsd,
        "realizedPnlUsd" to realizedPnlUsd,
        "totalFeesUsd" to totalFeesUsd,
        "emergencyStopActive" to emergencyStopActive,
        "paperAutoModeActive" to paperAutoModeActive,
        "consecutiveLosses" to consecutiveLosses,
        "timezone" to timezone.take(60).ifBlank { "Asia/Dhaka" },
        "language" to if (language == "bn") "bn" else "en",
        "themeMode" to if (themeMode == "SYSTEM") "SYSTEM" else "DARK",
        "backendBaseUrl" to backendBaseUrl.take(300),
        "aiProviderLabel" to aiProviderLabel.take(80).ifBlank { "Gemini AI Logic" },
        "marketDataMode" to if (marketDataMode == "HISTORICAL_DEMO") "HISTORICAL_DEMO" else "LIVE_PUBLIC_API",
        "httpsOnlyBrowser" to httpsOnlyBrowser,
        "domainPolicyMode" to if (domainPolicyMode == "ALLOWLIST_ONLY") "ALLOWLIST_ONLY" else "ALLOW_ALL_HTTPS",
        "allowedDomains" to allowedDomains.take(50).map { it.take(200) },
        "blockedDomains" to blockedDomains.take(50).map { it.take(200) },
        "watchlistSymbols" to watchlistSymbols.take(20).map { it.take(20) },
        "maxDailyLossUsd" to maxDailyLossUsd.coerceIn(10.0, 1_000_000.0),
        "maxPositionSizeUsd" to maxPositionSizeUsd.coerceIn(10.0, 1_000_000.0),
        "maxOpenPositions" to maxOpenPositions.coerceIn(1L, 50L),
        "maxPortfolioExposurePct" to maxPortfolioExposurePct.coerceIn(1.0, 100.0),
        "maxConsecutiveLosses" to maxConsecutiveLosses.coerceIn(1L, 20L),
        "requireStopLoss" to requireStopLoss,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null }.mapValues { it.value!! }
}

@Keep
@IgnoreExtraProperties
data class BrowserBookmarkDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val url: String = "",
    val category: String = "Research",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class BrowserHistoryDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val url: String = "",
    val host: String = "",
    val visitedAtMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AiAnalysisDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val symbol: String = "",
    val timeframe: String = "1h",
    val trend: String = "NEUTRAL",
    val bias: String = "NEUTRAL",
    val confidenceScore: Long = 50L,
    val volatility: String = "MODERATE",
    val indicatorSummary: String = "",
    val supportLevels: List<String> = emptyList(),
    val resistanceLevels: List<String> = emptyList(),
    val scenarios: List<String> = emptyList(),
    val riskWarnings: List<String> = emptyList(),
    val calibrationNote: String = "",
    val dataSource: String = "",
    val provider: String = "Gemini AI Logic",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SimulatedOrderDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val symbol: String = "",
    val category: String = "CRYPTO",
    val side: String = "BUY",
    val orderType: String = "MARKET",
    val status: String = "OPEN",
    val quantity: Double = 0.0,
    val notionalUsd: Double = 0.0,
    val entryPrice: Double = 0.0,
    val exitPrice: Double = 0.0,
    val stopLossPrice: Double = 0.0,
    val takeProfitPrice: Double = 0.0,
    val feeUsd: Double = 0.0,
    val spreadBps: Double = 0.0,
    val slippageBps: Double = 0.0,
    val realizedPnlUsd: Double = 0.0,
    val strategyName: String = "Manual",
    val analysisId: String = "",
    val idempotencyKey: String = "",
    val notes: String = "",
    val executedAtMs: Long = 0L,
    val closedAtMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toDomainOrder(): OrderRecord = OrderRecord(
        id = id,
        symbol = symbol,
        category = category,
        side = side,
        status = status,
        quantity = quantity,
        notionalUsd = notionalUsd,
        entryPrice = entryPrice,
        exitPrice = exitPrice,
        stopLossPrice = stopLossPrice,
        takeProfitPrice = takeProfitPrice,
        feeUsd = feeUsd,
        realizedPnlUsd = realizedPnlUsd,
        strategyName = strategyName,
        executedAtMs = executedAtMs,
        closedAtMs = closedAtMs
    )
}

@Keep
@IgnoreExtraProperties
data class LedgerTransactionDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val txType: String = "VIRTUAL_DEPOSIT",
    val amountUsd: Double = 0.0,
    val balanceAfterUsd: Double = 0.0,
    val referenceId: String = "",
    val description: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class StrategyConfigDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val strategyType: String = "TREND_FOLLOWING",
    val enabled: Boolean = true,
    val fastPeriod: Long = 20L,
    val slowPeriod: Long = 50L,
    val rsiPeriod: Long = 14L,
    val rsiOversold: Double = 32.0,
    val rsiOverbought: Double = 68.0,
    val stopLossAtrMult: Double = 1.5,
    val takeProfitAtrMult: Double = 2.5,
    val lastBacktestWinRate: Double = 0.0,
    val lastBacktestNetPnl: Double = 0.0,
    val lastBacktestMaxDrawdown: Double = 0.0,
    val lastBacktestTrades: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AuditLogDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val eventType: String = "",
    val severity: String = "INFO",
    val message: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SportsConfigDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val selectedProviders: List<String> = listOf("ESPN_PUBLIC", "THE_ODDS_API"),
    val preferredSports: List<String> = listOf("FOOTBALL", "CRICKET", "TENNIS", "BASKETBALL", "OTHER"),
    val maxBetStakeUsd: Double = 250.0,
    val maxOpenVirtualBets: Long = 6L,
    val maxSportsDailyLossUsd: Double = 500.0,
    val liveAutoRefresh: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SportsPredictionDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val matchId: String = "",
    val matchTitle: String = "",
    val sport: String = "FOOTBALL",
    val league: String = "",
    val predictedOutcome: String = "",
    val homeProbPct: Double = 0.0,
    val drawProbPct: Double = 0.0,
    val awayProbPct: Double = 0.0,
    val modelConfidencePct: Long = 0L,
    val uncertaintyPct: Double = 100.0,
    val sufficiencyStatus: String = "INSUFFICIENT_DATA",
    val valueSummary: String = "",
    val reasoning: List<String> = emptyList(),
    val uncertaintyNote: String = "",
    val oddsProvider: String = "",
    val dataSource: String = "",
    val providerUsed: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class VirtualBetDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val matchId: String = "",
    val matchTitle: String = "",
    val sport: String = "FOOTBALL",
    val market: String = "Moneyline / 1X2",
    val selectedOutcome: String = "",
    val oddsProvider: String = "",
    val oddsDecimal: Double = 2.0,
    val stakeUsd: Double = 0.0,
    val potentialReturnUsd: Double = 0.0,
    val predictedProbPct: Double = 0.0,
    val status: String = "OPEN",
    val settledPnlUsd: Double = 0.0,
    val predictionId: String = "",
    val idempotencyKey: String = "",
    val notes: String = "",
    val placedAtMs: Long = 0L,
    val settledAtMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PriceAlertDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val symbol: String = "BTC/USDT",
    val direction: String = "ABOVE",
    val targetPrice: Double = 0.0,
    val enabled: Boolean = true,
    val triggered: Boolean = false,
    val triggeredAtMs: Long = 0L,
    val note: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

