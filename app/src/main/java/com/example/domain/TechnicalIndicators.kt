package com.example.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class MacdResult(
    val macdLine: Double,
    val signalLine: Double,
    val histogram: Double
)

data class BollingerBandsResult(
    val upper: Double,
    val middle: Double,
    val lower: Double,
    val bandwidthPct: Double
)

data class StochasticResult(
    val percentK: Double,
    val percentD: Double
)

data class SupportResistanceResult(
    val supports: List<Double>,
    val resistances: List<Double>
)

data class VolumeAnalysisResult(
    val latestVolume: Double,
    val averageVolume: Double,
    val volumeRatio: Double,
    val isVolumeSpike: Boolean
)

data class TechnicalSnapshot(
    val rsi14: Double,
    val macd: MacdResult,
    val ema20: Double,
    val ema50: Double,
    val ema200: Double,
    val sma20: Double,
    val bollinger: BollingerBandsResult,
    val atr14: Double,
    val stochastic: StochasticResult,
    val supportResistance: SupportResistanceResult,
    val volumeAnalysis: VolumeAnalysisResult,
    val trendDirection: String,
    val trendStrengthAdxProxy: Double,
    val volatilityRegime: String,
    val ema20Series: List<Double>,
    val ema50Series: List<Double>,
    val upperBandSeries: List<Double>,
    val lowerBandSeries: List<Double>
)

/**
 * Pure, deterministic technical analysis engine operating on historical OHLCV candles.
 * Validates inputs and prevents look-ahead bias by computing indicators strictly from past/current bars.
 */
object TechnicalIndicators {

    fun sma(values: List<Double>, period: Int): Double {
        require(period > 0) { "SMA period must be > 0" }
        if (values.isEmpty()) return 0.0
        val window = values.takeLast(min(period, values.size))
        return window.average()
    }

    fun smaSeries(values: List<Double>, period: Int): List<Double> {
        require(period > 0) { "SMA period must be > 0" }
        if (values.isEmpty()) return emptyList()
        val result = MutableList(values.size) { values[0] }
        var sum = 0.0
        for (i in values.indices) {
            sum += values[i]
            if (i >= period) sum -= values[i - period]
            val count = min(i + 1, period)
            result[i] = sum / count
        }
        return result
    }

    fun emaSeries(values: List<Double>, period: Int): List<Double> {
        require(period > 0) { "EMA period must be > 0" }
        if (values.isEmpty()) return emptyList()
        val k = 2.0 / (period + 1.0)
        val out = MutableList(values.size) { values[0] }
        var ema = values[0]
        for (i in values.indices) {
            ema = if (i == 0) values[0] else values[i] * k + ema * (1.0 - k)
            out[i] = ema
        }
        return out
    }

    fun ema(values: List<Double>, period: Int): Double =
        emaSeries(values, period).lastOrNull() ?: 0.0

    fun rsi(closes: List<Double>, period: Int = 14): Double {
        require(period > 0) { "RSI period must be > 0" }
        if (closes.size < 2) return 50.0
        val diffs = (1 until closes.size).map { closes[it] - closes[it - 1] }
        val initWindow = diffs.take(min(period, diffs.size))
        var avgGain = initWindow.filter { it > 0.0 }.sum() / period
        var avgLoss = initWindow.filter { it < 0.0 }.sumOf { abs(it) } / period

        for (i in period until diffs.size) {
            val change = diffs[i]
            val gain = if (change > 0.0) change else 0.0
            val loss = if (change < 0.0) abs(change) else 0.0
            avgGain = ((avgGain * (period - 1)) + gain) / period
            avgLoss = ((avgLoss * (period - 1)) + loss) / period
        }
        if (avgLoss == 0.0) return if (avgGain == 0.0) 50.0 else 100.0
        val rs = avgGain / avgLoss
        return (100.0 - (100.0 / (1.0 + rs))).coerceIn(0.0, 100.0)
    }

    fun macd(
        closes: List<Double>,
        fastPeriod: Int = 12,
        slowPeriod: Int = 26,
        signalPeriod: Int = 9
    ): MacdResult {
        require(fastPeriod in 1 until slowPeriod) { "MACD fastPeriod must be < slowPeriod" }
        if (closes.isEmpty()) return MacdResult(0.0, 0.0, 0.0)
        val fast = emaSeries(closes, fastPeriod)
        val slow = emaSeries(closes, slowPeriod)
        val macdSeries = fast.indices.map { fast[it] - slow[it] }
        val signalSeries = emaSeries(macdSeries, signalPeriod)
        val macdLine = macdSeries.last()
        val signalLine = signalSeries.last()
        return MacdResult(
            macdLine = macdLine,
            signalLine = signalLine,
            histogram = macdLine - signalLine
        )
    }

    fun bollingerBands(
        closes: List<Double>,
        period: Int = 20,
        stdDevMultiplier: Double = 2.0
    ): BollingerBandsResult {
        require(period > 1) { "Bollinger period must be > 1" }
        if (closes.isEmpty()) return BollingerBandsResult(0.0, 0.0, 0.0, 0.0)
        val window = closes.takeLast(min(period, closes.size))
        val middle = window.average()
        val variance = window.sumOf { (it - middle) * (it - middle) } / window.size
        val stdDev = sqrt(max(0.0, variance))
        val upper = middle + stdDevMultiplier * stdDev
        val lower = middle - stdDevMultiplier * stdDev
        val bandwidthPct = if (middle > 0.0) ((upper - lower) / middle) * 100.0 else 0.0
        return BollingerBandsResult(upper, middle, lower, bandwidthPct)
    }

    fun atr(candles: List<Candle>, period: Int = 14): Double {
        require(period > 0) { "ATR period must be > 0" }
        if (candles.isEmpty()) return 0.0
        if (candles.size == 1) return candles[0].high - candles[0].low
        val trs = mutableListOf<Double>()
        for (i in candles.indices) {
            val c = candles[i]
            val tr = if (i == 0) {
                c.high - c.low
            } else {
                val prevClose = candles[i - 1].close
                maxOf(
                    c.high - c.low,
                    abs(c.high - prevClose),
                    abs(c.low - prevClose)
                )
            }
            trs.add(tr)
        }
        val initial = trs.take(min(period, trs.size)).average()
        var currentAtr = initial
        for (i in period until trs.size) {
            currentAtr = ((currentAtr * (period - 1)) + trs[i]) / period
        }
        return currentAtr
    }

    fun stochastic(
        candles: List<Candle>,
        kPeriod: Int = 14,
        dPeriod: Int = 3
    ): StochasticResult {
        require(kPeriod > 0 && dPeriod > 0) { "Stochastic periods must be > 0" }
        if (candles.isEmpty()) return StochasticResult(50.0, 50.0)
        val kSeries = mutableListOf<Double>()
        for (i in candles.indices) {
            val start = max(0, i - kPeriod + 1)
            val slice = candles.subList(start, i + 1)
            val lowestLow = slice.minOf { it.low }
            val highestHigh = slice.maxOf { it.high }
            val range = highestHigh - lowestLow
            val k = if (range <= 1e-12) 50.0 else ((candles[i].close - lowestLow) / range) * 100.0
            kSeries.add(k.coerceIn(0.0, 100.0))
        }
        val latestK = kSeries.last()
        val d = kSeries.takeLast(min(dPeriod, kSeries.size)).average()
        return StochasticResult(latestK, d)
    }

    fun supportAndResistance(
        candles: List<Candle>,
        lookback: Int = 40
    ): SupportResistanceResult {
        if (candles.isEmpty()) return SupportResistanceResult(emptyList(), emptyList())
        val recent = candles.takeLast(min(lookback, candles.size))
        val swingLows = mutableListOf<Double>()
        val swingHighs = mutableListOf<Double>()

        for (i in 1 until recent.size - 1) {
            if (recent[i].low <= recent[i - 1].low && recent[i].low <= recent[i + 1].low) {
                swingLows.add(recent[i].low)
            }
            if (recent[i].high >= recent[i - 1].high && recent[i].high >= recent[i + 1].high) {
                swingHighs.add(recent[i].high)
            }
        }
        val minLow = recent.minOf { it.low }
        val maxHigh = recent.maxOf { it.high }
        if (swingLows.isEmpty()) swingLows.add(minLow)
        if (swingHighs.isEmpty()) swingHighs.add(maxHigh)

        val currentClose = recent.last().close
        val supports = (swingLows + minLow)
            .filter { it <= currentClose * 1.002 }
            .distinct()
            .sortedDescending()
            .take(3)
            .ifEmpty { listOf(minLow) }
        val resistances = (swingHighs + maxHigh)
            .filter { it >= currentClose * 0.998 }
            .distinct()
            .sorted()
            .take(3)
            .ifEmpty { listOf(maxHigh) }

        return SupportResistanceResult(supports, resistances)
    }

    fun volumeAnalysis(candles: List<Candle>, lookback: Int = 20): VolumeAnalysisResult {
        if (candles.isEmpty()) return VolumeAnalysisResult(0.0, 0.0, 1.0, false)
        val nonZero = candles.filter { it.volume > 0.0 }
        if (nonZero.isEmpty()) return VolumeAnalysisResult(0.0, 0.0, 1.0, false)
        val latest = candles.last().volume
        val avg = nonZero.takeLast(min(lookback, nonZero.size)).map { it.volume }.average()
        val ratio = if (avg > 0.0) latest / avg else 1.0
        return VolumeAnalysisResult(latest, avg, ratio, ratio >= 1.5)
    }

    fun computeFullSnapshot(candles: List<Candle>): TechnicalSnapshot {
        require(candles.size >= 5) { "At least 5 candles required for technical analysis." }
        val closes = candles.map { it.close }
        val ema20List = emaSeries(closes, 20)
        val ema50List = emaSeries(closes, 50)
        val ema200Val = ema(closes, 200)
        val sma20Val = sma(closes, 20)
        val rsiVal = rsi(closes, 14)
        val macdVal = macd(closes)
        val bbVal = bollingerBands(closes, 20, 2.0)
        val atrVal = atr(candles, 14)
        val stochVal = stochastic(candles)
        val srVal = supportAndResistance(candles)
        val volVal = volumeAnalysis(candles)

        // Rolling upper/lower Bollinger series for chart overlay
        val upperSeries = mutableListOf<Double>()
        val lowerSeries = mutableListOf<Double>()
        for (i in closes.indices) {
            val start = max(0, i - 19)
            val slice = closes.subList(start, i + 1)
            val mean = slice.average()
            val sd = sqrt(max(0.0, slice.sumOf { (it - mean) * (it - mean) } / slice.size))
            upperSeries.add(mean + 2.0 * sd)
            lowerSeries.add(mean - 2.0 * sd)
        }

        val lastClose = closes.last()
        val ema20Val = ema20List.last()
        val ema50Val = ema50List.last()
        val emaSpreadPct = if (lastClose > 0.0) ((ema20Val - ema50Val) / lastClose) * 100.0 else 0.0
        val trendStrength = (abs(emaSpreadPct) * 28.0 + abs(macdVal.histogram / max(lastClose * 0.001, 1e-9)) * 8.0)
            .coerceIn(5.0, 95.0)

        val trendDirection = when {
            ema20Val > ema50Val && lastClose > ema20Val -> "UPTREND"
            ema20Val < ema50Val && lastClose < ema20Val -> "DOWNTREND"
            else -> "CONSOLIDATION"
        }

        val atrPct = if (lastClose > 0.0) (atrVal / lastClose) * 100.0 else 0.0
        val volatilityRegime = when {
            atrPct >= 2.2 || bbVal.bandwidthPct >= 8.0 -> "HIGH"
            atrPct >= 0.6 || bbVal.bandwidthPct >= 2.5 -> "MODERATE"
            else -> "LOW"
        }

        return TechnicalSnapshot(
            rsi14 = rsiVal,
            macd = macdVal,
            ema20 = ema20Val,
            ema50 = ema50Val,
            ema200 = ema200Val,
            sma20 = sma20Val,
            bollinger = bbVal,
            atr14 = atrVal,
            stochastic = stochVal,
            supportResistance = srVal,
            volumeAnalysis = volVal,
            trendDirection = trendDirection,
            trendStrengthAdxProxy = trendStrength,
            volatilityRegime = volatilityRegime,
            ema20Series = ema20List,
            ema50Series = ema50List,
            upperBandSeries = upperSeries,
            lowerBandSeries = lowerSeries
        )
    }
}
