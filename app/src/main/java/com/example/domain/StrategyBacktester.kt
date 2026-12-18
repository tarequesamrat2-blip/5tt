package com.example.domain

import kotlin.math.abs
import kotlin.math.max

enum class StrategyType(val displayName: String) {
    TREND_FOLLOWING("Trend Following"),
    MEAN_REVERSION("Mean Reversion"),
    BREAKOUT("Breakout Detection")
}

enum class SignalAction(val displayLabel: String) {
    BUY("BUY"),
    SELL("SELL"),
    HOLD("WAIT")
}

data class StrategyParameters(
    val strategyType: StrategyType,
    val fastPeriod: Int = 20,
    val slowPeriod: Int = 50,
    val rsiPeriod: Int = 14,
    val rsiOversold: Double = 32.0,
    val rsiOverbought: Double = 68.0,
    val stopLossAtrMult: Double = 1.5,
    val takeProfitAtrMult: Double = 2.5,
    val feeRateBps: Double = 10.0,
    val slippageBps: Double = 3.0,
    val spreadBps: Double = 2.0
)

data class StrategySignal(
    val action: SignalAction,
    val suggestedStopLoss: Double,
    val suggestedTakeProfit: Double,
    val rationale: String,
    val entryZoneLow: Double = 0.0,
    val entryZoneHigh: Double = 0.0,
    val higherTimeframeSummary: String = "",
    val confidenceScore: Int = 50,
    val dataTimestampMs: Long = 0L,
    val isBlockedByValidation: Boolean = false
)

data class BacktestTrade(
    val side: SignalAction,
    val entryPrice: Double,
    val exitPrice: Double,
    val grossPnlUsd: Double,
    val feeUsd: Double,
    val netPnlUsd: Double,
    val splitPhase: String
)

data class BacktestReport(
    val strategyName: String,
    val symbol: String,
    val timeframe: String,
    val totalBars: Int,
    val totalTrades: Int,
    val winningTrades: Int,
    val losingTrades: Int,
    val winRatePct: Double,
    val netPnlUsd: Double,
    val grossProfitUsd: Double,
    val grossLossUsd: Double,
    val totalFeesUsd: Double,
    val profitFactor: Double,
    val maxDrawdownPct: Double,
    val outOfSampleTrades: Int,
    val outOfSampleWinRatePct: Double,
    val outOfSampleNetPnlUsd: Double,
    val equityCurve: List<Double>,
    val trades: List<BacktestTrade>
)

/**
 * Deterministic strategy signal evaluation & walk-forward backtester.
 * Prevents look-ahead bias: signal at bar `i` sees ONLY `candles[0..i]`,
 * and simulated execution fills at `candles[i+1].open` plus spread/slippage.
 */
object StrategyBacktester {

    fun evaluateSignal(
        candlesSlice: List<Candle>,
        params: StrategyParameters
    ): StrategySignal {
        if (candlesSlice.size < max(params.slowPeriod, 30)) {
            val price = candlesSlice.lastOrNull()?.close ?: 0.0
            val band = price * 0.002
            return StrategySignal(
                action = SignalAction.HOLD,
                suggestedStopLoss = if (price > 0.0) price * 0.98 else 0.0,
                suggestedTakeProfit = if (price > 0.0) price * 1.02 else 0.0,
                rationale = "Insufficient historical bars (${candlesSlice.size} < ${max(params.slowPeriod, 30)})",
                entryZoneLow = max(0.0, price - band),
                entryZoneHigh = price + band,
                confidenceScore = 20,
                dataTimestampMs = candlesSlice.lastOrNull()?.timestampMs ?: 0L
            )
        }

        val closes = candlesSlice.map { it.close }
        val emaFast = TechnicalIndicators.emaSeries(closes, params.fastPeriod)
        val emaSlow = TechnicalIndicators.emaSeries(closes, params.slowPeriod)
        val rsiVal = TechnicalIndicators.rsi(closes, params.rsiPeriod)
        val macd = TechnicalIndicators.macd(closes)
        val bb = TechnicalIndicators.bollingerBands(closes, 20, 2.0)
        val stoch = TechnicalIndicators.stochastic(candlesSlice)
        val atrVal = max(TechnicalIndicators.atr(candlesSlice, 14), closes.last() * 0.001)
        val sr = TechnicalIndicators.supportAndResistance(candlesSlice.dropLast(1), 25)
        val vol = TechnicalIndicators.volumeAnalysis(candlesSlice)

        val price = closes.last()
        val fastNow = emaFast.last()
        val slowNow = emaSlow.last()
        val fastPrev = emaFast[emaFast.size - 2]
        val slowPrev = emaSlow[emaSlow.size - 2]

        val action: SignalAction
        val rationale: String
        var confidence = 48

        when (params.strategyType) {
            StrategyType.TREND_FOLLOWING -> {
                val bullCross = fastNow > slowNow && (fastPrev <= slowPrev || macd.histogram > 0.0) && rsiVal in 42.0..72.0
                val bearCross = fastNow < slowNow && (fastPrev >= slowPrev || macd.histogram < 0.0) && rsiVal in 28.0..58.0
                action = when {
                    bullCross && price > fastNow -> SignalAction.BUY
                    bearCross && price < fastNow -> SignalAction.SELL
                    else -> SignalAction.HOLD
                }
                if (action != SignalAction.HOLD) confidence = 68 else if (fastNow > slowNow || fastNow < slowNow) confidence = 52
                rationale = "EMA(${params.fastPeriod}/${params.slowPeriod}) + MACD(${"%.4f".format(macd.histogram)}) + RSI(${"%.1f".format(rsiVal)})"
            }
            StrategyType.MEAN_REVERSION -> {
                action = when {
                    price <= bb.lower && rsiVal <= params.rsiOversold && stoch.percentK <= 30.0 -> SignalAction.BUY
                    price >= bb.upper && rsiVal >= params.rsiOverbought && stoch.percentK >= 70.0 -> SignalAction.SELL
                    else -> SignalAction.HOLD
                }
                if (action != SignalAction.HOLD) confidence = 66
                rationale = "BB(${"%.2f".format(bb.lower)}..${"%.2f".format(bb.upper)}) + RSI(${"%.1f".format(rsiVal)}) + Stoch(${"%.1f".format(stoch.percentK)})"
            }
            StrategyType.BREAKOUT -> {
                val nearestResistance = sr.resistances.firstOrNull() ?: price * 1.05
                val nearestSupport = sr.supports.firstOrNull() ?: price * 0.95
                val volConfirmed = vol.averageVolume == 0.0 || vol.volumeRatio >= 1.15
                action = when {
                    price > nearestResistance && volConfirmed && rsiVal > 52.0 -> SignalAction.BUY
                    price < nearestSupport && volConfirmed && rsiVal < 48.0 -> SignalAction.SELL
                    else -> SignalAction.HOLD
                }
                if (action != SignalAction.HOLD) confidence = 64
                rationale = "S/R(${"%.4f".format(nearestSupport)} / ${"%.4f".format(nearestResistance)}) + Vol(${"%.2f".format(vol.volumeRatio)}x)"
            }
        }

        val slDist = atrVal * params.stopLossAtrMult
        val tpDist = atrVal * params.takeProfitAtrMult
        val zoneHalf = atrVal * 0.25
        val (sl, tp) = when (action) {
            SignalAction.SELL -> (price + slDist) to max(price * 0.0001, price - tpDist)
            else -> max(price * 0.0001, price - slDist) to (price + tpDist)
        }
        val (ezLow, ezHigh) = when (action) {
            SignalAction.BUY -> max(price * 0.0001, price - zoneHalf * 1.2) to (price + zoneHalf * 0.5)
            SignalAction.SELL -> (price - zoneHalf * 0.5) to (price + zoneHalf * 1.2)
            SignalAction.HOLD -> max(price * 0.0001, price - zoneHalf) to (price + zoneHalf)
        }

        return StrategySignal(
            action = action,
            suggestedStopLoss = sl,
            suggestedTakeProfit = tp,
            rationale = rationale,
            entryZoneLow = ezLow,
            entryZoneHigh = ezHigh,
            confidenceScore = confidence,
            dataTimestampMs = candlesSlice.last().timestampMs
        )
    }

    /**
     * Evaluates signal across primary + higher confluence timeframe with strict live-data gating.
     */
    fun evaluateMultiTimeframeSignal(
        primarySnapshot: MarketSnapshot,
        higherSnapshot: MarketSnapshot?,
        params: StrategyParameters,
        allowDemoData: Boolean
    ): StrategySignal {
        if (primarySnapshot.status == MarketDataStatus.ERROR || primarySnapshot.candles.size < 10) {
            return StrategySignal(
                action = SignalAction.HOLD,
                suggestedStopLoss = 0.0,
                suggestedTakeProfit = 0.0,
                rationale = primarySnapshot.errorMessage ?: "Market data unavailable or incomplete; signal generation blocked.",
                higherTimeframeSummary = "MTF: Blocked (no primary candles)",
                confidenceScore = 0,
                dataTimestampMs = primarySnapshot.updatedAtMs,
                isBlockedByValidation = true
            )
        }

        if (primarySnapshot.status == MarketDataStatus.STALE ||
            (!allowDemoData && primarySnapshot.status == MarketDataStatus.HISTORICAL_SAMPLE)
        ) {
            return StrategySignal(
                action = SignalAction.HOLD,
                suggestedStopLoss = 0.0,
                suggestedTakeProfit = 0.0,
                rationale = "Data validation gate: ${primarySnapshot.status.label}. Refresh live market feed before trading.",
                higherTimeframeSummary = "MTF: Validation gate triggered (${primarySnapshot.status.label})",
                confidenceScore = 15,
                dataTimestampMs = primarySnapshot.updatedAtMs,
                isBlockedByValidation = true
            )
        }

        val base = evaluateSignal(primarySnapshot.candles, params)
        if (higherSnapshot == null || higherSnapshot.candles.size < 30 || higherSnapshot.status == MarketDataStatus.ERROR) {
            return base.copy(
                higherTimeframeSummary = "HTF (${primarySnapshot.timeframe.higherConfluenceTimeframe().code}): Unavailable",
                dataTimestampMs = primarySnapshot.updatedAtMs
            )
        }

        val htfTech = TechnicalIndicators.computeFullSnapshot(higherSnapshot.candles)
        val alignedWithHtf = when (base.action) {
            SignalAction.BUY -> htfTech.trendDirection == "UPTREND" || htfTech.macd.histogram > 0.0
            SignalAction.SELL -> htfTech.trendDirection == "DOWNTREND" || htfTech.macd.histogram < 0.0
            SignalAction.HOLD -> false
        }
        val counterTrendConflict = when (base.action) {
            SignalAction.BUY -> htfTech.trendDirection == "DOWNTREND" && htfTech.rsi14 < 45.0
            SignalAction.SELL -> htfTech.trendDirection == "UPTREND" && htfTech.rsi14 > 55.0
            SignalAction.HOLD -> false
        }

        val finalAction = if (counterTrendConflict) SignalAction.HOLD else base.action
        val adjustedConf = when {
            finalAction != SignalAction.HOLD && alignedWithHtf -> (base.confidenceScore + 14).coerceAtMost(88)
            counterTrendConflict -> 35
            else -> base.confidenceScore
        }
        val htfLabel = "${higherSnapshot.timeframe.code}: ${htfTech.trendDirection} (RSI ${"%.1f".format(htfTech.rsi14)}, Vol ${htfTech.volatilityRegime})" +
            when {
                counterTrendConflict -> " — Counter-trend conflict, holding WAIT"
                alignedWithHtf -> " — Multi-timeframe confluence confirmed"
                else -> ""
            }

        return base.copy(
            action = finalAction,
            higherTimeframeSummary = htfLabel,
            confidenceScore = adjustedConf,
            dataTimestampMs = primarySnapshot.updatedAtMs
        )
    }

    fun runBacktest(
        symbol: String,
        timeframe: Timeframe,
        candles: List<Candle>,
        params: StrategyParameters,
        initialCapitalUsd: Double = 10_000.0,
        positionNotionalUsd: Double = 1_000.0
    ): BacktestReport {
        require(candles.size >= 40) { "At least 40 historical candles are required for backtesting." }

        val trainEndIdx = (candles.size * 0.60).toInt()
        val valEndIdx = (candles.size * 0.80).toInt()

        var equity = initialCapitalUsd
        var peakEquity = equity
        var maxDrawdownPct = 0.0
        val equityCurve = mutableListOf(equity)
        val trades = mutableListOf<BacktestTrade>()

        var openSide: SignalAction? = null
        var entryPrice = 0.0
        var stopLoss = 0.0
        var takeProfit = 0.0
        var entrySplit = "IN_SAMPLE_TRAIN"

        val startBar = max(30, params.slowPeriod)
        val costRatio = (params.slippageBps + params.spreadBps) / 10_000.0
        val feeRatio = params.feeRateBps / 10_000.0

        for (i in startBar until candles.size - 1) {
            val bar = candles[i]
            val nextBar = candles[i + 1]
            val splitPhase = when {
                i < trainEndIdx -> "IN_SAMPLE_TRAIN"
                i < valEndIdx -> "VALIDATION"
                else -> "OUT_OF_SAMPLE"
            }

            if (openSide != null) {
                var exitPrice: Double? = null
                if (openSide == SignalAction.BUY) {
                    if (bar.low <= stopLoss) exitPrice = stopLoss * (1.0 - costRatio)
                    else if (bar.high >= takeProfit) exitPrice = takeProfit * (1.0 - costRatio)
                } else if (openSide == SignalAction.SELL) {
                    if (bar.high >= stopLoss) exitPrice = stopLoss * (1.0 + costRatio)
                    else if (bar.low <= takeProfit) exitPrice = takeProfit * (1.0 + costRatio)
                }

                if (exitPrice != null) {
                    val qty = positionNotionalUsd / entryPrice
                    val gross = if (openSide == SignalAction.BUY) {
                        (exitPrice - entryPrice) * qty
                    } else {
                        (entryPrice - exitPrice) * qty
                    }
                    val fees = positionNotionalUsd * feeRatio * 2.0
                    val net = gross - fees
                    equity += net
                    peakEquity = max(peakEquity, equity)
                    if (peakEquity > 0.0) {
                        maxDrawdownPct = max(maxDrawdownPct, ((peakEquity - equity) / peakEquity) * 100.0)
                    }
                    equityCurve.add(equity)
                    trades.add(BacktestTrade(openSide, entryPrice, exitPrice, gross, fees, net, entrySplit))
                    openSide = null
                }
            }

            if (openSide == null) {
                val signal = evaluateSignal(candles.subList(0, i + 1), params)
                if (signal.action != SignalAction.HOLD) {
                    openSide = signal.action
                    entryPrice = if (signal.action == SignalAction.BUY) {
                        nextBar.open * (1.0 + costRatio)
                    } else {
                        nextBar.open * (1.0 - costRatio)
                    }
                    val slDist = abs(bar.close - signal.suggestedStopLoss)
                    val tpDist = abs(signal.suggestedTakeProfit - bar.close)
                    if (signal.action == SignalAction.BUY) {
                        stopLoss = max(0.0001, entryPrice - slDist)
                        takeProfit = entryPrice + tpDist
                    } else {
                        stopLoss = entryPrice + slDist
                        takeProfit = max(0.0001, entryPrice - tpDist)
                    }
                    entrySplit = splitPhase
                }
            }
        }

        if (openSide != null) {
            val lastClose = candles.last().close
            val exitPrice = if (openSide == SignalAction.BUY) lastClose * (1.0 - costRatio) else lastClose * (1.0 + costRatio)
            val qty = positionNotionalUsd / entryPrice
            val gross = if (openSide == SignalAction.BUY) (exitPrice - entryPrice) * qty else (entryPrice - exitPrice) * qty
            val fees = positionNotionalUsd * feeRatio * 2.0
            val net = gross - fees
            equity += net
            peakEquity = max(peakEquity, equity)
            if (peakEquity > 0.0) {
                maxDrawdownPct = max(maxDrawdownPct, ((peakEquity - equity) / peakEquity) * 100.0)
            }
            equityCurve.add(equity)
            trades.add(BacktestTrade(openSide, entryPrice, exitPrice, gross, fees, net, entrySplit))
        }

        val wins = trades.filter { it.netPnlUsd > 0.0 }
        val losses = trades.filter { it.netPnlUsd <= 0.0 }
        val grossProfit = wins.sumOf { it.netPnlUsd }
        val grossLoss = losses.sumOf { abs(it.netPnlUsd) }
        val totalFees = trades.sumOf { it.feeUsd }
        val netPnl = trades.sumOf { it.netPnlUsd }
        val winRate = if (trades.isNotEmpty()) (wins.size.toDouble() / trades.size) * 100.0 else 0.0
        val profitFactor = when {
            grossLoss > 0.0 -> grossProfit / grossLoss
            grossProfit > 0.0 -> 9.99
            else -> 0.0
        }

        val oosTrades = trades.filter { it.splitPhase == "OUT_OF_SAMPLE" }
        val oosWins = oosTrades.count { it.netPnlUsd > 0.0 }
        val oosWinRate = if (oosTrades.isNotEmpty()) (oosWins.toDouble() / oosTrades.size) * 100.0 else 0.0
        val oosNetPnl = oosTrades.sumOf { it.netPnlUsd }

        return BacktestReport(
            strategyName = params.strategyType.displayName,
            symbol = symbol,
            timeframe = timeframe.code,
            totalBars = candles.size,
            totalTrades = trades.size,
            winningTrades = wins.size,
            losingTrades = losses.size,
            winRatePct = winRate,
            netPnlUsd = netPnl,
            grossProfitUsd = grossProfit,
            grossLossUsd = grossLoss,
            totalFeesUsd = totalFees,
            profitFactor = profitFactor,
            maxDrawdownPct = maxDrawdownPct,
            outOfSampleTrades = oosTrades.size,
            outOfSampleWinRatePct = oosWinRate,
            outOfSampleNetPnlUsd = oosNetPnl,
            equityCurve = equityCurve,
            trades = trades
        )
    }
}
