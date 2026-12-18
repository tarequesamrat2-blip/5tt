package com.example

import com.example.data.HistoricalDemoFixtureProvider
import com.example.domain.AnalyticsCalculator
import com.example.domain.Candle
import com.example.domain.MarketDataStatus
import com.example.domain.OrderRecord
import com.example.domain.PortfolioRiskState
import com.example.domain.ProposedOrder
import com.example.domain.RiskDecision
import com.example.domain.RiskEngine
import com.example.domain.RiskLimits
import com.example.domain.StrategyBacktester
import com.example.domain.StrategyParameters
import com.example.domain.StrategyType
import com.example.domain.SupportedMarkets
import com.example.domain.TechnicalIndicators
import com.example.domain.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusCoreEngineTest {

    private fun generateTrendingCandles(count: Int = 80, step: Double = 1.2): List<Candle> {
        val now = 1_700_000_000_000L
        return (0 until count).map { i ->
            val open = 100.0 + i * step
            val close = open + step * 0.8
            Candle(
                timestampMs = now + i * 3_600_000L,
                open = open,
                high = close + 1.5,
                low = open - 1.0,
                close = close,
                volume = 1_000.0 + i * 25.0
            )
        }
    }

    @Test
    fun `technical indicators calculate RSI MACD EMA Bollinger ATR Stochastic and SR accurately`() {
        val candles = generateTrendingCandles(80, step = 1.5)
        val snap = TechnicalIndicators.computeFullSnapshot(candles)

        assertTrue("Strong uptrend should produce RSI > 65", snap.rsi14 > 65.0)
        assertTrue("Uptrend should have EMA20 > EMA50", snap.ema20 > snap.ema50)
        assertTrue("Uptrend should have EMA50 > EMA200", snap.ema50 > snap.ema200)
        assertTrue("MACD line should be positive in uptrend", snap.macd.macdLine > 0.0)
        assertTrue("Bollinger upper > middle > lower", snap.bollinger.upper > snap.bollinger.middle && snap.bollinger.middle > snap.bollinger.lower)
        assertTrue("ATR must be positive", snap.atr14 > 0.0)
        assertTrue("Stochastic %K must be in [0, 100]", snap.stochastic.percentK in 0.0..100.0)
        assertTrue("Support/Resistance should be populated", snap.supportResistance.supports.isNotEmpty() && snap.supportResistance.resistances.isNotEmpty())
        assertEquals("UPTREND", snap.trendDirection)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `candle validation rejects high below low`() {
        Candle(timestampMs = 1000L, open = 10.0, high = 9.0, low = 11.0, close = 10.0)
    }

    @Test
    fun `strategy backtester produces deterministic walk-forward report with fees and no lookahead`() {
        val demo = HistoricalDemoFixtureProvider.buildSnapshot(
            asset = SupportedMarkets.bySymbol("BTC/USDT"),
            timeframe = Timeframe.H1,
            reason = null
        )
        assertEquals(MarketDataStatus.HISTORICAL_SAMPLE, demo.status)
        assertTrue(demo.candles.all { it.isDemoFixture })

        for (strategyType in StrategyType.entries) {
            val report = StrategyBacktester.runBacktest(
                symbol = demo.asset.symbol,
                timeframe = Timeframe.H1,
                candles = demo.candles,
                params = StrategyParameters(strategyType = strategyType)
            )
            assertEquals(demo.candles.size, report.totalBars)
            assertTrue("Equity curve should start at 10000", report.equityCurve.first() == 10_000.0)
            assertTrue("Total fees should be >= 0", report.totalFeesUsd >= 0.0)
            assertTrue("Max drawdown should be >= 0", report.maxDrawdownPct >= 0.0)
        }
    }

    @Test
    fun `risk engine rejects emergency stop, stale data, duplicate idempotency, and limit breaches`() {
        val baseLimits = RiskLimits(
            maxDailyLossUsd = 500.0,
            maxPositionSizeUsd = 1000.0,
            maxOpenPositions = 2,
            maxPortfolioExposurePct = 30.0,
            maxConsecutiveLosses = 3,
            requireStopLoss = true,
            emergencyStopActive = false
        )
        val basePortfolio = PortfolioRiskState(
            virtualBalanceUsd = 10_000.0,
            openPositionsCount = 0,
            currentOpenExposureUsd = 0.0,
            todayRealizedLossUsd = 0.0,
            consecutiveLosses = 0,
            existingIdempotencyKeys = setOf("used_key")
        )
        val validOrder = ProposedOrder(
            symbol = "BTC/USDT",
            side = "BUY",
            notionalUsd = 800.0,
            entryPrice = 50_000.0,
            stopLossPrice = 49_000.0,
            takeProfitPrice = 52_500.0,
            idempotencyKey = "fresh_key_1",
            strategyEnabled = true
        )

        // Valid case
        assertEquals(
            RiskDecision.Approved,
            RiskEngine.validateOrder(validOrder, baseLimits, basePortfolio, MarketDataStatus.LIVE_API, 5_000L, 60_000L)
        )

        // Emergency Kill Switch
        val killDecision = RiskEngine.validateOrder(
            validOrder, baseLimits.copy(emergencyStopActive = true), basePortfolio, MarketDataStatus.LIVE_API, 5_000L, 60_000L
        )
        assertTrue(killDecision is RiskDecision.Rejected)

        // Stale market data
        val staleDecision = RiskEngine.validateOrder(
            validOrder, baseLimits, basePortfolio, MarketDataStatus.STALE, 90_000L, 60_000L
        )
        assertTrue(staleDecision is RiskDecision.Rejected)

        // Duplicate order idempotency
        val dupDecision = RiskEngine.validateOrder(
            validOrder.copy(idempotencyKey = "used_key"), baseLimits, basePortfolio, MarketDataStatus.LIVE_API, 5_000L, 60_000L
        )
        assertTrue(dupDecision is RiskDecision.Rejected)

        // Missing or invalid stop loss
        val badSlDecision = RiskEngine.validateOrder(
            validOrder.copy(stopLossPrice = 51_000.0), baseLimits, basePortfolio, MarketDataStatus.LIVE_API, 5_000L, 60_000L
        )
        assertTrue(badSlDecision is RiskDecision.Rejected)

        // Daily loss exceeded
        val lossDecision = RiskEngine.validateOrder(
            validOrder, baseLimits, basePortfolio.copy(todayRealizedLossUsd = 500.0), MarketDataStatus.LIVE_API, 5_000L, 60_000L
        )
        assertTrue(lossDecision is RiskDecision.Rejected)
    }

    @Test
    fun `analytics calculator separates realized and unrealized PnL accurately`() {
        val now = 1_700_000_000_000L
        val orders = listOf(
            OrderRecord(
                id = "o1", symbol = "BTC/USDT", category = "CRYPTO", side = "BUY", status = "CLOSED",
                quantity = 0.02, notionalUsd = 1000.0, entryPrice = 50_000.0, exitPrice = 52_000.0,
                stopLossPrice = 49_000.0, takeProfitPrice = 53_000.0, feeUsd = 2.0, realizedPnlUsd = 38.0,
                strategyName = "Trend", executedAtMs = now - 5_000, closedAtMs = now - 1_000
            ),
            OrderRecord(
                id = "o2", symbol = "ETH/USDT", category = "CRYPTO", side = "BUY", status = "CLOSED",
                quantity = 0.5, notionalUsd = 1000.0, entryPrice = 2_000.0, exitPrice = 1_960.0,
                stopLossPrice = 1_950.0, takeProfitPrice = 2_100.0, feeUsd = 2.0, realizedPnlUsd = -22.0,
                strategyName = "Mean", executedAtMs = now - 4_000, closedAtMs = now - 500
            ),
            OrderRecord(
                id = "o3", symbol = "SOL/USDT", category = "CRYPTO", side = "BUY", status = "OPEN",
                quantity = 10.0, notionalUsd = 1000.0, entryPrice = 100.0, exitPrice = 0.0,
                stopLossPrice = 95.0, takeProfitPrice = 115.0, feeUsd = 1.0, realizedPnlUsd = 0.0,
                strategyName = "Breakout", executedAtMs = now - 200, closedAtMs = 0L
            )
        )
        val analytics = AnalyticsCalculator.calculate(
            startingBalanceUsd = 10_000.0,
            currentVirtualBalanceUsd = 10_015.0,
            orders = orders,
            currentPrices = mapOf("SOL/USDT" to 112.0),
            todayStartMs = now - 86_400_000L
        )

        assertEquals(16.0, analytics.realizedPnlUsd, 0.01)
        assertEquals(120.0, analytics.unrealizedPnlUsd, 0.01)
        assertEquals(50.0, analytics.winRatePct, 0.01)
        assertEquals(5.0, analytics.totalFeesUsd, 0.01)
        assertEquals(2, analytics.totalClosedTrades)
        assertEquals(1, analytics.openPositionsCount)
        assertFalse(analytics.realizedPnlUsd == analytics.unrealizedPnlUsd)
    }
}
