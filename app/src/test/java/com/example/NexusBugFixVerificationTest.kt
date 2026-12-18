package com.example

import com.example.data.AiCommandInterpreter
import com.example.data.MarketDataRepository
import com.example.data.WebSocketState
import com.example.domain.AssetCategory
import com.example.domain.Candle
import com.example.domain.MarketDataStatus
import com.example.domain.MarketSnapshot
import com.example.domain.SignalAction
import com.example.domain.StrategyBacktester
import com.example.domain.StrategyParameters
import com.example.domain.StrategyType
import com.example.domain.SupportedMarkets
import com.example.domain.Timeframe
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusBugFixVerificationTest {

    private fun buildTrendCandles(
        count: Int = 80,
        startPrice: Double = 100.0,
        step: Double = 1.1,
        nowMs: Long = System.currentTimeMillis()
    ): List<Candle> {
        val spacing = 3_600_000L
        return (0 until count).map { i ->
            val op = startPrice + i * step
            val cl = (op + step * 0.85).coerceAtLeast(0.001)
            val hi = maxOf(op, cl) + 0.5
            val lo = (minOf(op, cl) - 0.5).coerceAtLeast(0.0005)
            Candle(
                timestampMs = nowMs - (count - 1 - i) * spacing,
                open = op,
                high = hi,
                low = lo,
                close = cl,
                volume = 1_500.0 + i * 10.0,
                isDemoFixture = false
            )
        }
    }

    private fun buildSnapshot(
        candles: List<Candle>,
        timeframe: Timeframe,
        status: MarketDataStatus,
        nowMs: Long = System.currentTimeMillis()
    ): MarketSnapshot {
        val asset = SupportedMarkets.bySymbol("BTC/USDT")
        val last = candles.last().close
        return MarketSnapshot(
            asset = asset,
            timeframe = timeframe,
            candles = candles,
            lastPrice = last,
            bid = last * 0.9999,
            ask = last * 1.0001,
            spreadBps = 2.0,
            changePct = 1.5,
            updatedAtMs = nowMs,
            status = status,
            sourceName = if (status == MarketDataStatus.LIVE_API) "Binance Spot REST" else "Unavailable"
        )
    }

    @Test
    fun `supported markets expose all 7 required forex pairs and 5 crypto pairs`() {
        val requiredForex = listOf("EUR/USD", "GBP/USD", "USD/JPY", "USD/CHF", "AUD/USD", "USD/CAD", "NZD/USD")
        val requiredCrypto = listOf("BTC/USDT", "ETH/USDT", "BNB/USDT", "SOL/USDT", "XRP/USDT")

        assertEquals(requiredForex.size, SupportedMarkets.forexAssets.size)
        assertEquals(requiredCrypto.size, SupportedMarkets.cryptoAssets.size)

        requiredForex.forEach { sym ->
            val found = SupportedMarkets.findExactOrNull(sym)
            assertNotNull("Missing Forex symbol $sym", found)
            assertEquals(AssetCategory.FOREX, found?.category)
            assertTrue(found?.yahooSymbol?.endsWith("=X") == true)
        }
        requiredCrypto.forEach { sym ->
            val found = SupportedMarkets.findExactOrNull(sym)
            assertNotNull("Missing Crypto symbol $sym", found)
            assertEquals(AssetCategory.CRYPTO, found?.category)
            assertFalse(found?.binanceSymbol.isNullOrBlank())
        }
        assertNull(SupportedMarkets.findExactOrNull("UNKNOWN/PAIR"))
    }

    @Test
    fun `multi timeframe signal evaluator enforces validation gate, entry zone, and HTF confluence`() {
        val now = System.currentTimeMillis()
        val uptrendPrimary = buildSnapshot(
            candles = buildTrendCandles(count = 80, startPrice = 100.0, step = 1.0, nowMs = now),
            timeframe = Timeframe.H1,
            status = MarketDataStatus.LIVE_API,
            nowMs = now
        )
        val uptrendHigher = buildSnapshot(
            candles = buildTrendCandles(count = 80, startPrice = 95.0, step = 0.8, nowMs = now),
            timeframe = Timeframe.H4,
            status = MarketDataStatus.LIVE_API,
            nowMs = now
        )
        val downtrendHigher = buildSnapshot(
            candles = buildTrendCandles(count = 80, startPrice = 220.0, step = -1.2, nowMs = now),
            timeframe = Timeframe.H4,
            status = MarketDataStatus.LIVE_API,
            nowMs = now
        )

        val alignedSignal = StrategyBacktester.evaluateMultiTimeframeSignal(
            primarySnapshot = uptrendPrimary,
            higherSnapshot = uptrendHigher,
            params = StrategyParameters(strategyType = StrategyType.TREND_FOLLOWING),
            allowDemoData = false
        )
        assertFalse(alignedSignal.isBlockedByValidation)
        assertTrue(alignedSignal.entryZoneLow <= alignedSignal.entryZoneHigh)
        assertTrue(alignedSignal.higherTimeframeSummary.contains("4h"))
        assertTrue(alignedSignal.confidenceScore in 20..88)
        assertEquals(now, alignedSignal.dataTimestampMs)

        // HTF disagreement vetoes directional trade into WAIT (SignalAction.HOLD with displayLabel == "WAIT")
        val conflictSignal = StrategyBacktester.evaluateMultiTimeframeSignal(
            primarySnapshot = uptrendPrimary,
            higherSnapshot = downtrendHigher,
            params = StrategyParameters(strategyType = StrategyType.TREND_FOLLOWING),
            allowDemoData = false
        )
        assertEquals(SignalAction.HOLD, conflictSignal.action)
        assertEquals("WAIT", conflictSignal.action.displayLabel)

        // Live-mode ERROR/STALE blocks signal generation
        val errorPrimary = uptrendPrimary.copy(status = MarketDataStatus.ERROR, candles = emptyList(), errorMessage = "Offline")
        val blockedError = StrategyBacktester.evaluateMultiTimeframeSignal(
            primarySnapshot = errorPrimary,
            higherSnapshot = uptrendHigher,
            params = StrategyParameters(strategyType = StrategyType.TREND_FOLLOWING),
            allowDemoData = false
        )
        assertTrue(blockedError.isBlockedByValidation)
        assertEquals(SignalAction.HOLD, blockedError.action)
    }

    @Test
    fun `ai command interpreter resolves crypto, forex, timeframes, and analyze trigger`() {
        val cmd1 = AiCommandInterpreter.parseCommand("Analyze NZD/USD on 4h")
        assertEquals("NZD/USD", cmd1.switchAsset?.symbol)
        assertEquals(Timeframe.H4, cmd1.switchTimeframe)
        assertTrue(cmd1.triggerAnalysis)

        val cmd2 = AiCommandInterpreter.parseCommand("Switch to ETH 15m")
        assertEquals("ETH/USDT", cmd2.switchAsset?.symbol)
        assertEquals(Timeframe.M15, cmd2.switchTimeframe)
        assertTrue(cmd2.triggerAnalysis)

        val cmd3 = AiCommandInterpreter.parseCommand("Explain what ATR means")
        assertNull(cmd3.switchAsset)
        assertFalse(cmd3.triggerAnalysis)
    }

    @Test
    fun `market data repository returns explicit ERROR in live mode when upstream APIs fail`() = runTest {
        val failingClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Service Unavailable")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = MarketDataRepository(httpClient = failingClient)
        val snap = repo.fetchSnapshot(
            asset = SupportedMarkets.bySymbol("EUR/USD"),
            timeframe = Timeframe.H1,
            forceDemo = false
        )

        assertEquals(MarketDataStatus.ERROR, snap.status)
        assertTrue("Live mode failure must NOT substitute demo candles", snap.candles.isEmpty())
        assertEquals(WebSocketState.DISCONNECTED, repo.wsState.value)
        assertFalse(snap.errorMessage.isNullOrBlank())
    }
}
