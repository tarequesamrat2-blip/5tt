package com.example.domain

import kotlin.math.abs
import kotlin.math.max

data class OrderRecord(
    val id: String,
    val symbol: String,
    val category: String,
    val side: String,
    val status: String, // OPEN, CLOSED, CANCELLED, REJECTED
    val quantity: Double,
    val notionalUsd: Double,
    val entryPrice: Double,
    val exitPrice: Double,
    val stopLossPrice: Double,
    val takeProfitPrice: Double,
    val feeUsd: Double,
    val realizedPnlUsd: Double,
    val strategyName: String,
    val executedAtMs: Long,
    val closedAtMs: Long
)

data class PortfolioAnalytics(
    val startingBalanceUsd: Double,
    val currentVirtualBalanceUsd: Double,
    val realizedPnlUsd: Double,
    val unrealizedPnlUsd: Double,
    val todayRealizedPnlUsd: Double,
    val grossProfitUsd: Double,
    val grossLossUsd: Double,
    val totalFeesUsd: Double,
    val netPnlUsd: Double,
    val winRatePct: Double,
    val lossRatePct: Double,
    val profitFactor: Double,
    val maxDrawdownPct: Double,
    val averageWinUsd: Double,
    val averageLossUsd: Double,
    val totalClosedTrades: Int,
    val openPositionsCount: Int,
    val equityCurve: List<Double>
)

/**
 * Computes financial analytics strictly from persisted orders and current mark prices.
 * Never counts unrealized profit as realized profit.
 */
object AnalyticsCalculator {

    fun calculateUnrealizedPnl(
        openOrders: List<OrderRecord>,
        currentPrices: Map<String, Double>
    ): Double = openOrders
        .filter { it.status == "OPEN" }
        .sumOf { order ->
            val mark = currentPrices[order.symbol] ?: order.entryPrice
            if (order.side == "BUY") {
                (mark - order.entryPrice) * order.quantity
            } else {
                (order.entryPrice - mark) * order.quantity
            }
        }

    fun calculate(
        startingBalanceUsd: Double,
        currentVirtualBalanceUsd: Double,
        orders: List<OrderRecord>,
        currentPrices: Map<String, Double>,
        todayStartMs: Long,
        periodStartMs: Long = 0L,
        periodEndMs: Long = Long.MAX_VALUE
    ): PortfolioAnalytics {
        val openOrders = orders.filter { it.status == "OPEN" }
        val closedOrders = orders
            .filter { it.status == "CLOSED" && it.closedAtMs in periodStartMs..periodEndMs }
            .sortedBy { it.closedAtMs }

        val wins = closedOrders.filter { it.realizedPnlUsd > 0.0 }
        val losses = closedOrders.filter { it.realizedPnlUsd <= 0.0 }

        val realizedPnl = closedOrders.sumOf { it.realizedPnlUsd }
        val unrealizedPnl = calculateUnrealizedPnl(openOrders, currentPrices)
        val todayRealized = closedOrders
            .filter { it.closedAtMs >= todayStartMs }
            .sumOf { it.realizedPnlUsd }

        val grossProfit = wins.sumOf { it.realizedPnlUsd + it.feeUsd }
        val grossLoss = losses.sumOf { abs(it.realizedPnlUsd - it.feeUsd) }
        val totalFees = orders.filter { it.status == "OPEN" || it.status == "CLOSED" }.sumOf { it.feeUsd }
        val netPnl = realizedPnl

        val totalTrades = closedOrders.size
        val winRate = if (totalTrades > 0) (wins.size.toDouble() / totalTrades) * 100.0 else 0.0
        val lossRate = if (totalTrades > 0) (losses.size.toDouble() / totalTrades) * 100.0 else 0.0
        val avgWin = if (wins.isNotEmpty()) wins.sumOf { it.realizedPnlUsd } / wins.size else 0.0
        val avgLoss = if (losses.isNotEmpty()) losses.sumOf { abs(it.realizedPnlUsd) } / losses.size else 0.0
        val profitFactor = when {
            grossLoss > 0.0 -> grossProfit / grossLoss
            grossProfit > 0.0 -> 9.99
            else -> 0.0
        }

        var runningEquity = startingBalanceUsd
        var peak = runningEquity
        var maxDd = 0.0
        val curve = mutableListOf(runningEquity)
        for (trade in closedOrders) {
            runningEquity += trade.realizedPnlUsd
            peak = max(peak, runningEquity)
            if (peak > 0.0) {
                maxDd = max(maxDd, ((peak - runningEquity) / peak) * 100.0)
            }
            curve.add(runningEquity)
        }

        return PortfolioAnalytics(
            startingBalanceUsd = startingBalanceUsd,
            currentVirtualBalanceUsd = currentVirtualBalanceUsd,
            realizedPnlUsd = realizedPnl,
            unrealizedPnlUsd = unrealizedPnl,
            todayRealizedPnlUsd = todayRealized,
            grossProfitUsd = grossProfit,
            grossLossUsd = grossLoss,
            totalFeesUsd = totalFees,
            netPnlUsd = netPnl,
            winRatePct = winRate,
            lossRatePct = lossRate,
            profitFactor = profitFactor,
            maxDrawdownPct = maxDd,
            averageWinUsd = avgWin,
            averageLossUsd = avgLoss,
            totalClosedTrades = totalTrades,
            openPositionsCount = openOrders.size,
            equityCurve = curve
        )
    }
}
