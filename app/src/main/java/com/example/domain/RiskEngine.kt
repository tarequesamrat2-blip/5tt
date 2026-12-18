package com.example.domain

data class RiskLimits(
    val maxDailyLossUsd: Double = 500.0,
    val maxPositionSizeUsd: Double = 1_500.0,
    val maxOpenPositions: Int = 5,
    val maxPortfolioExposurePct: Double = 40.0,
    val maxConsecutiveLosses: Int = 3,
    val requireStopLoss: Boolean = true,
    val emergencyStopActive: Boolean = false
)

data class ProposedOrder(
    val symbol: String,
    val side: String,
    val notionalUsd: Double,
    val entryPrice: Double,
    val stopLossPrice: Double?,
    val takeProfitPrice: Double?,
    val idempotencyKey: String,
    val strategyEnabled: Boolean
)

data class PortfolioRiskState(
    val virtualBalanceUsd: Double,
    val openPositionsCount: Int,
    val currentOpenExposureUsd: Double,
    val todayRealizedLossUsd: Double,
    val consecutiveLosses: Int,
    val existingIdempotencyKeys: Set<String>
)

sealed interface RiskDecision {
    data object Approved : RiskDecision
    data class Rejected(val reasons: List<String>) : RiskDecision
}

/**
 * Strict, non-bypassable simulated order risk management engine.
 * Never silently overrides a risk rule.
 */
object RiskEngine {

    fun validateOrder(
        order: ProposedOrder,
        limits: RiskLimits,
        portfolio: PortfolioRiskState,
        marketStatus: MarketDataStatus,
        marketDataAgeMs: Long,
        maxStaleMs: Long
    ): RiskDecision {
        val rejections = mutableListOf<String>()

        if (limits.emergencyStopActive) {
            rejections.add("Emergency Kill-Switch is active.")
        }
        if (marketStatus == MarketDataStatus.STALE || marketStatus == MarketDataStatus.ERROR) {
            rejections.add("Market data status is ${marketStatus.label}.")
        }
        if (marketDataAgeMs > maxStaleMs) {
            rejections.add("Market data is stale (${marketDataAgeMs / 1000}s old).")
        }
        if (!order.strategyEnabled) {
            rejections.add("Selected strategy is disabled.")
        }
        if (order.idempotencyKey.isBlank() || portfolio.existingIdempotencyKeys.contains(order.idempotencyKey)) {
            rejections.add("Duplicate order prevented (idempotency key already processed).")
        }
        if (order.notionalUsd <= 0.0 || order.entryPrice <= 0.0) {
            rejections.add("Order notional and entry price must be positive.")
        }
        if (order.notionalUsd > portfolio.virtualBalanceUsd) {
            rejections.add("Insufficient virtual portfolio balance.")
        }
        if (order.notionalUsd > limits.maxPositionSizeUsd) {
            rejections.add("Order exceeds max simulated position size ($${"%.2f".format(limits.maxPositionSizeUsd)}).")
        }
        if (portfolio.openPositionsCount >= limits.maxOpenPositions) {
            rejections.add("Max open positions limit (${limits.maxOpenPositions}) reached.")
        }
        val maxExposureUsd = portfolio.virtualBalanceUsd * (limits.maxPortfolioExposurePct / 100.0)
        if ((portfolio.currentOpenExposureUsd + order.notionalUsd) > maxExposureUsd) {
            rejections.add("Portfolio exposure limit (${"%.0f".format(limits.maxPortfolioExposurePct)}%) exceeded.")
        }
        if (portfolio.todayRealizedLossUsd >= limits.maxDailyLossUsd) {
            rejections.add("Max daily simulated loss ($${"%.2f".format(limits.maxDailyLossUsd)}) reached.")
        }
        if (portfolio.consecutiveLosses >= limits.maxConsecutiveLosses) {
            rejections.add("Max consecutive simulated losses (${limits.maxConsecutiveLosses}) reached.")
        }
        if (limits.requireStopLoss) {
            val sl = order.stopLossPrice
            if (sl == null || sl <= 0.0) {
                rejections.add("Stop-loss is required by risk profile.")
            } else if (order.side == "BUY" && sl >= order.entryPrice) {
                rejections.add("BUY stop-loss must be strictly below entry price.")
            } else if (order.side == "SELL" && sl <= order.entryPrice) {
                rejections.add("SELL stop-loss must be strictly above entry price.")
            }
        }

        return if (rejections.isEmpty()) RiskDecision.Approved else RiskDecision.Rejected(rejections)
    }
}
