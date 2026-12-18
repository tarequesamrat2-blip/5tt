package com.example.data

import android.util.Log
import com.example.domain.MarketAsset
import com.example.domain.MarketSnapshot
import com.example.domain.StrategySignal
import com.example.domain.SupportedMarkets
import com.example.domain.TechnicalSnapshot
import com.example.domain.Timeframe
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class AiResearchResult(
    val symbol: String,
    val timeframe: String,
    val trend: String,
    val bias: String,
    val confidenceScore: Int,
    val uncertaintyPct: Int = (100 - confidenceScore).coerceIn(10, 100),
    val uncertaintyNote: String = "Market regimes can shift rapidly; confidence reflects technical alignment only, not guaranteed accuracy.",
    val signalAction: String = "WAIT",
    val reasoning: String = "",
    val volatility: String,
    val indicatorSummary: String,
    val supportLevels: List<String>,
    val resistanceLevels: List<String>,
    val scenarios: List<String>,
    val riskWarnings: List<String>,
    val calibrationNote: String,
    val dataSource: String,
    val providerUsed: String,
    val dataTimestampMs: Long = System.currentTimeMillis(),
    val rsi14: Double = 0.0,
    val macdHistogram: Double = 0.0,
    val ema20: Double = 0.0,
    val ema50: Double = 0.0,
    val ema200: Double = 0.0,
    val atr14: Double = 0.0
)

enum class AiChatRole {
    USER,
    ASSISTANT
}

data class AiChatMessage(
    val id: String,
    val role: AiChatRole,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val providerLabel: String = ""
)

data class AiChatContext(
    val snapshot: MarketSnapshot?,
    val technicals: TechnicalSnapshot?,
    val strategySignal: StrategySignal?,
    val strategyName: String,
    val higherTimeframeSummary: String,
    val virtualBalanceUsd: Double,
    val openPositionsSummary: String,
    val watchlistSummary: String
)

data class ParsedAiTerminalCommand(
    val switchAsset: MarketAsset? = null,
    val switchTimeframe: Timeframe? = null,
    val triggerAnalysis: Boolean = false
)

object AiCommandInterpreter {
    fun parseCommand(rawPrompt: String): ParsedAiTerminalCommand {
        val lower = rawPrompt.lowercase().trim()
        // Pass 1: exact pair or compact symbol match (e.g., "nzd/usd", "nzdusd")
        var matchedAsset: MarketAsset? = SupportedMarkets.allAssets.firstOrNull { asset ->
            val full = asset.symbol.lowercase()
            val compact = full.replace("/", "")
            full in lower || Regex("\\b${Regex.escape(compact)}\\b").containsMatchIn(lower)
        }
        // Pass 2: base currency token fallback only when not part of a slash currency pair
        if (matchedAsset == null) {
            matchedAsset = SupportedMarkets.allAssets.firstOrNull { asset ->
                val base = asset.baseCurrency.lowercase()
                Regex("(?<![a-z/])\\b${Regex.escape(base)}\\b(?![a-z/])").containsMatchIn(lower)
            }
        }
        val matchedTf = Timeframe.entries.firstOrNull { tf ->
            Regex("\\b${Regex.escape(tf.code.lowercase())}\\b").containsMatchIn(lower)
        }
        val isAnalyzeAction = listOf("analyze", "scan", "signal", "entry", "report", "switch to", "open ")
            .any { it in lower } && (matchedAsset != null || matchedTf != null || "analyze now" in lower)

        return ParsedAiTerminalCommand(
            switchAsset = matchedAsset,
            switchTimeframe = matchedTf,
            triggerAnalysis = isAnalyzeAction
        )
    }
}

interface AiAnalysisProvider {
    suspend fun verifyAiConnection(): Result<String>

    suspend fun analyzeMarket(
        snapshot: MarketSnapshot,
        technicals: TechnicalSnapshot,
        strategySignal: StrategySignal,
        strategyName: String,
        higherTimeframeSummary: String = ""
    ): Result<AiResearchResult>

    fun streamChat(
        history: List<AiChatMessage>,
        userPrompt: String,
        context: AiChatContext
    ): Flow<String>
}

/**
 * Gemini-powered AI research & interactive assistant routed through Firebase AI Logic + App Check.
 * Uses gemini-4-hydrogen (ThinkingLevel.LOW) primary with automatic failover to
 * gemini-3.5-flash-lite (ThinkingLevel.MINIMAL).
 * Never emits hardcoded or fake fallback AI text when the service is unavailable.
 */
class FirebaseGeminiAiProvider : AiAnalysisProvider {

    private val analysisSchema = Schema.obj(
        properties = mapOf(
            "trend" to Schema.string(description = "Overall market trend label (e.g., Bullish Continuation, Bearish Pullback, Range Consolidation)"),
            "bias" to Schema.enumeration(listOf("BULLISH", "BEARISH", "NEUTRAL"), description = "Directional research bias"),
            "signalAction" to Schema.enumeration(listOf("BUY", "SELL", "WAIT"), description = "Calibrated simulated signal action strictly aligned with trend, momentum, and higher-timeframe confluence"),
            "confidenceScore" to Schema.integer(description = "Calibrated analytical alignment score from 10 to 89, never a guaranteed win probability"),
            "uncertaintyPct" to Schema.integer(description = "Explicit analytical uncertainty percentage (100 minus confidenceScore, 11 to 90)"),
            "uncertaintyNote" to Schema.string(description = "Explicit uncertainty and invalidation risk explanation"),
            "volatility" to Schema.enumeration(listOf("LOW", "MODERATE", "HIGH", "EXTREME"), description = "Current volatility regime"),
            "indicatorSummary" to Schema.string(description = "Concise quantitative summary referencing RSI, MACD, EMA 20/50/200, Bollinger Bands, ATR, Stochastic, and multi-timeframe alignment"),
            "reasoning" to Schema.string(description = "Clear reasoning behind the BUY / SELL / WAIT signal"),
            "supportLevels" to Schema.array(items = Schema.string(), description = "Key support price levels"),
            "resistanceLevels" to Schema.array(items = Schema.string(), description = "Key resistance price levels"),
            "scenarios" to Schema.array(items = Schema.string(), description = "2-3 objective bull/bear/invalidation scenarios including entry zone, stop-loss, and take-profit rationale"),
            "riskWarnings" to Schema.array(items = Schema.string(), description = "Key risk warnings including spread, volatility, or delayed-data caveats"),
            "calibrationNote" to Schema.string(description = "Explicit statement that confidence reflects indicator alignment only and carries no guarantee of profit")
        )
    )

    private fun buildStructuredConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = analysisSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun buildChatConfig(level: ThinkingLevel) = generationConfig {
        maxOutputTokens = 2048
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val systemPrompt = content {
        text(
            "You are Nexus AI, a disciplined quantitative market research assistant inside a paper-trading terminal. " +
                "Analyze only the provided market candles, multi-timeframe technical indicators, virtual positions, and watchlist telemetry. " +
                "Never guarantee profits, never fabricate prices, and never claim certainty. " +
                "Clearly calibrate confidenceScore as indicator alignment strength (10-89), never 100%, and state explicit uncertainty."
        )
    }

    private val primaryStructuredModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildStructuredConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackStructuredModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildStructuredConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    private val primaryChatModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildChatConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackChatModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildChatConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    private fun isTransientFailure(e: Throwable): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || Regex("\\b(?:400|401|403)\\b").containsMatchIn(msg)) return false
            return Regex("\\b(?:429|503|504)\\b").containsMatchIn(msg) ||
                listOf("unavailable", "overloaded", "high demand", "resource exhausted", "quota", "rate limit", "too many requests", "deadline exceeded")
                    .any { it in msg }
        }
        return false
    }

    private fun formatFriendlyAiError(e: Throwable): IllegalStateException {
        if (e is IllegalStateException && e.message?.startsWith("AI ") == true) {
            return e
        }
        val raw = e.message.orEmpty()
        val msg = when {
            "app check" in raw.lowercase() || "403" in raw ->
                "AI service authorization error (App Check/403). Verify Firebase App Check debug token or connectivity."
            e is TimeoutCancellationException || e is RequestTimeoutException ->
                "Gemini AI timed out while generating response. Please retry."
            e is QuotaExceededException || "429" in raw ->
                "Gemini AI rate/quota limit reached. Wait a moment and retry."
            else -> raw.ifBlank { "Gemini AI service unreachable. Check internet connectivity and retry." }
        }
        return IllegalStateException(msg, e)
    }

    override suspend fun verifyAiConnection(): Result<String> {
        val probePrompt = "Respond with READY only."
        suspend fun runProbe(model: com.google.firebase.ai.GenerativeModel, timeoutMs: Long): String {
            return withTimeout(timeoutMs) {
                val buf = StringBuilder()
                model.generateContentStream(probePrompt).collect { chunk ->
                    buf.append(chunk.text.orEmpty())
                }
                buf.toString().trim()
            }
        }

        return try {
            var activeModel = "gemini-4-hydrogen"
            val text = try {
                runProbe(primaryChatModel, PROBE_TIMEOUT_MS)
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "AI probe primary timed out; trying fallback gemini-3.5-flash-lite", e)
                activeModel = "gemini-3.5-flash-lite"
                runProbe(fallbackChatModel, PROBE_TIMEOUT_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isTransientFailure(e)) throw e
                Log.w(TAG, "AI probe primary transient failure; trying fallback gemini-3.5-flash-lite", e)
                activeModel = "gemini-3.5-flash-lite"
                runProbe(fallbackChatModel, PROBE_TIMEOUT_MS)
            }

            if (text.isBlank()) {
                Result.failure(IllegalStateException("Gemini AI probe returned an empty response."))
            } else {
                Result.success(activeModel)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AI startup verification failed", e)
            Result.failure(formatFriendlyAiError(e))
        }
    }

    override suspend fun analyzeMarket(
        snapshot: MarketSnapshot,
        technicals: TechnicalSnapshot,
        strategySignal: StrategySignal,
        strategyName: String,
        higherTimeframeSummary: String
    ): Result<AiResearchResult> {
        val prompt = buildResearchPrompt(snapshot, technicals, strategySignal, strategyName, higherTimeframeSummary)
        var providerName = "Gemini 4 Hydrogen (Firebase AI Logic)"

        return try {
            val jsonStr = try {
                withTimeout(PRIMARY_TIMEOUT_MS) {
                    val buf = StringBuilder()
                    primaryStructuredModel.generateContentStream(prompt).collect { chunk ->
                        buf.append(chunk.text.orEmpty())
                    }
                    buf.toString()
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Primary AI model timed out; failing over to gemini-3.5-flash-lite", e)
                providerName = "Gemini 3.5 Flash-Lite (Fallback)"
                withTimeout(FALLBACK_TIMEOUT_MS) {
                    val buf = StringBuilder()
                    fallbackStructuredModel.generateContentStream(prompt).collect { chunk ->
                        buf.append(chunk.text.orEmpty())
                    }
                    buf.toString()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isTransientFailure(e)) throw e
                Log.w(TAG, "Primary AI model transient failure; failing over to gemini-3.5-flash-lite", e)
                providerName = "Gemini 3.5 Flash-Lite (Fallback)"
                withTimeout(FALLBACK_TIMEOUT_MS) {
                    val buf = StringBuilder()
                    fallbackStructuredModel.generateContentStream(prompt).collect { chunk ->
                        buf.append(chunk.text.orEmpty())
                    }
                    buf.toString()
                }
            }

            if (jsonStr.isBlank()) {
                return Result.failure(IllegalStateException("AI provider returned an empty response."))
            }

            val obj = JSONObject(jsonStr)
            val supports = obj.optJSONArray("supportLevels")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            } ?: emptyList()
            val resistances = obj.optJSONArray("resistanceLevels")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            } ?: emptyList()
            val scenarios = obj.optJSONArray("scenarios")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            } ?: emptyList()
            val warnings = obj.optJSONArray("riskWarnings")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            } ?: emptyList()

            val rawBias = obj.optString("bias", "NEUTRAL").uppercase()
            val validBias = if (rawBias in setOf("BULLISH", "BEARISH", "NEUTRAL")) rawBias else "NEUTRAL"
            val rawSignal = obj.optString("signalAction", strategySignal.action.displayLabel).uppercase()
            val validSignal = if (rawSignal in setOf("BUY", "SELL", "WAIT")) rawSignal else strategySignal.action.displayLabel
            val confidence = obj.optInt("confidenceScore", 50).coerceIn(10, 89)
            val uncertainty = obj.optInt("uncertaintyPct", 100 - confidence).coerceIn(11, 90)
            val reasoningText = obj.optString("reasoning", "").ifBlank { strategySignal.rationale }
            val uncertaintyNoteText = obj.optString("uncertaintyNote", "").ifBlank {
                "Confidence reflects multi-indicator confluence only ($uncertainty% uncertainty); market structure or news shocks can invalidate the setup."
            }

            Result.success(
                AiResearchResult(
                    symbol = snapshot.asset.symbol,
                    timeframe = snapshot.timeframe.code,
                    trend = obj.optString("trend", technicals.trendDirection),
                    bias = validBias,
                    confidenceScore = confidence,
                    uncertaintyPct = uncertainty,
                    uncertaintyNote = uncertaintyNoteText,
                    signalAction = validSignal,
                    reasoning = reasoningText,
                    volatility = obj.optString("volatility", technicals.volatilityRegime),
                    indicatorSummary = obj.optString("indicatorSummary", "Technical summary unavailable."),
                    supportLevels = supports,
                    resistanceLevels = resistances,
                    scenarios = scenarios,
                    riskWarnings = warnings,
                    calibrationNote = obj.optString(
                        "calibrationNote",
                        "Confidence reflects technical alignment only and does not guarantee trading outcomes."
                    ),
                    dataSource = snapshot.sourceName,
                    providerUsed = providerName,
                    dataTimestampMs = snapshot.updatedAtMs,
                    rsi14 = technicals.rsi14,
                    macdHistogram = technicals.macd.histogram,
                    ema20 = technicals.ema20,
                    ema50 = technicals.ema50,
                    ema200 = technicals.ema200,
                    atr14 = technicals.atr14
                )
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI analysis timed out after failover", e)
            Result.failure(formatFriendlyAiError(e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AI analysis failed", e)
            Result.failure(formatFriendlyAiError(e))
        }
    }

    override fun streamChat(
        history: List<AiChatMessage>,
        userPrompt: String,
        context: AiChatContext
    ): Flow<String> = flow {
        val chatHistory: List<Content> = history.takeLast(10).map { msg ->
            content(role = if (msg.role == AiChatRole.USER) "user" else "model") {
                text(msg.text)
            }
        }
        val contextualMessage = buildChatPrompt(userPrompt, context)

        suspend fun streamWithModel(model: com.google.firebase.ai.GenerativeModel, timeoutMs: Long): Boolean {
            var emitted = false
            val chat = model.startChat(chatHistory)
            withTimeout(timeoutMs) {
                chat.sendMessageStream(contextualMessage).collect { chunk ->
                    val piece = chunk.text.orEmpty()
                    if (piece.isNotEmpty()) {
                        emitted = true
                        emit(piece)
                    }
                }
            }
            return emitted
        }

        val emittedAny = try {
            streamWithModel(primaryChatModel, PRIMARY_TIMEOUT_MS)
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Chat primary model timed out; falling back to gemini-3.5-flash-lite", e)
            streamWithModel(fallbackChatModel, FALLBACK_TIMEOUT_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) throw e
            Log.w(TAG, "Chat primary transient error; falling back to gemini-3.5-flash-lite", e)
            streamWithModel(fallbackChatModel, FALLBACK_TIMEOUT_MS)
        }

        if (!emittedAny) {
            throw IllegalStateException("Gemini AI returned an empty chat response.")
        }
    }.catch { err ->
        if (err is CancellationException) throw err
        throw formatFriendlyAiError(err)
    }

    private fun buildChatPrompt(userPrompt: String, ctx: AiChatContext): String = buildString {
        appendLine("=== LIVE TERMINAL CONTEXT ===")
        val snap = ctx.snapshot
        val t = ctx.technicals
        val sig = ctx.strategySignal
        if (snap != null && t != null) {
            appendLine("Selected Asset: ${snap.asset.symbol} (${snap.asset.category.name}) | Timeframe: ${snap.timeframe.code}")
            appendLine("Feed Status: ${snap.status.label} | Source: ${snap.sourceName} | Delayed: ${snap.isDelayed}")
            appendLine("Price: ${"%.5f".format(snap.lastPrice)} (Bid ${"%.5f".format(snap.bid)} / Ask ${"%.5f".format(snap.ask)}, Change ${"%.2f".format(snap.changePct)}%)")
            appendLine("RSI(14)=${"%.2f".format(t.rsi14)}, MACD Hist=${"%.5f".format(t.macd.histogram)}, EMA20=${"%.5f".format(t.ema20)}, EMA50=${"%.5f".format(t.ema50)}, EMA200=${"%.5f".format(t.ema200)}")
            appendLine("BB=[${"%.5f".format(t.bollinger.lower)}..${"%.5f".format(t.bollinger.upper)}] (Width ${"%.2f".format(t.bollinger.bandwidthPct)}%), ATR=${"%.5f".format(t.atr14)}, Trend=${t.trendDirection}, Vol=${t.volatilityRegime}")
            if (sig != null) {
                appendLine("Strategy (${ctx.strategyName}): Action=${sig.action.displayLabel}, EntryZone=${"%.5f".format(sig.entryZoneLow)}-${"%.5f".format(sig.entryZoneHigh)}, SL=${"%.5f".format(sig.suggestedStopLoss)}, TP=${"%.5f".format(sig.suggestedTakeProfit)}, Rationale=${sig.rationale}")
            }
            if (ctx.higherTimeframeSummary.isNotBlank()) {
                appendLine("Higher Timeframe Confluence: ${ctx.higherTimeframeSummary}")
            }
        } else {
            appendLine("No live market snapshot loaded currently.")
        }
        appendLine("Virtual Balance: $${"%.2f".format(ctx.virtualBalanceUsd)} USD | Open Positions: ${ctx.openPositionsSummary.ifBlank { "None" }}")
        if (ctx.watchlistSummary.isNotBlank()) {
            appendLine("Watchlist Quotes: ${ctx.watchlistSummary}")
        }
        appendLine("=== USER QUESTION / COMMAND ===")
        appendLine(userPrompt)
        appendLine("Respond concisely with objective, grounded quantitative analysis based strictly on the above context.")
    }

    private fun buildResearchPrompt(
        snapshot: MarketSnapshot,
        t: TechnicalSnapshot,
        signal: StrategySignal,
        strategyName: String,
        higherTimeframeSummary: String
    ): String = buildString {
        appendLine("Asset: ${snapshot.asset.symbol} (${snapshot.asset.category.name})")
        appendLine("Timeframe: ${snapshot.timeframe.code}")
        appendLine("Data Source: ${snapshot.sourceName} (Status: ${snapshot.status.label}, TimestampMs: ${snapshot.updatedAtMs})")
        appendLine("Last Price: ${"%.5f".format(snapshot.lastPrice)}, Bid: ${"%.5f".format(snapshot.bid)}, Ask: ${"%.5f".format(snapshot.ask)}, Spread: ${snapshot.spreadBps} bps")
        appendLine("Period Change: ${"%.2f".format(snapshot.changePct)}%, Volume: ${"%.2f".format(snapshot.volume24hOrLast)}")
        appendLine("Technicals:")
        appendLine("- RSI(14): ${"%.2f".format(t.rsi14)}")
        appendLine("- MACD(12,26,9): Line=${"%.5f".format(t.macd.macdLine)}, Signal=${"%.5f".format(t.macd.signalLine)}, Hist=${"%.5f".format(t.macd.histogram)}")
        appendLine("- EMA20=${"%.5f".format(t.ema20)}, EMA50=${"%.5f".format(t.ema50)}, EMA200=${"%.5f".format(t.ema200)}, SMA20=${"%.5f".format(t.sma20)}")
        appendLine("- Bollinger(20,2): Upper=${"%.5f".format(t.bollinger.upper)}, Mid=${"%.5f".format(t.bollinger.middle)}, Lower=${"%.5f".format(t.bollinger.lower)}, Width=${"%.2f".format(t.bollinger.bandwidthPct)}%")
        appendLine("- ATR(14): ${"%.5f".format(t.atr14)}, Stochastic(14,3): %K=${"%.1f".format(t.stochastic.percentK)}, %D=${"%.1f".format(t.stochastic.percentD)}")
        appendLine("- Detected Supports: ${t.supportResistance.supports.joinToString { "%.5f".format(it) }}")
        appendLine("- Detected Resistances: ${t.supportResistance.resistances.joinToString { "%.5f".format(it) }}")
        appendLine("- Trend Regime: ${t.trendDirection} (Strength ${"%.1f".format(t.trendStrengthAdxProxy)}), Volatility: ${t.volatilityRegime}")
        if (higherTimeframeSummary.isNotBlank()) {
            appendLine("- Multi-Timeframe Confluence: $higherTimeframeSummary")
        }
        appendLine("- Active Strategy ($strategyName): Signal=${signal.action.displayLabel}, EntryZone=${"%.5f".format(signal.entryZoneLow)}..${"%.5f".format(signal.entryZoneHigh)}, SL=${"%.5f".format(signal.suggestedStopLoss)}, TP=${"%.5f".format(signal.suggestedTakeProfit)}, Rationale=${signal.rationale}")
        appendLine("Provide structured JSON market research strictly calibrated without promising returns, including explicit signalAction (BUY/SELL/WAIT), reasoning, confidenceScore (10-89), uncertaintyPct, and uncertaintyNote.")
    }

    companion object {
        private const val TAG = "AiResearchProvider"
        private const val PROBE_TIMEOUT_MS = 15_000L
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L
    }
}
