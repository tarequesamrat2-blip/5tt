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
    val atr14: Double = 0.0,
    val marketPrice: Double = 0.0,
    val entryPrice: Double = 0.0,
    val entryZoneLow: Double = 0.0,
    val entryZoneHigh: Double = 0.0,
    val stopLossPrice: Double = 0.0,
    val takeProfitPrice: Double = 0.0,
    val confidenceBasis: String = ""
)

data class ClassifiedAiError(
    val category: String,
    val httpCode: Int?,
    val statusLabel: String,
    val endpointHint: String,
    val isNonTransientAuth: Boolean,
    val userMessage: String,
    val diagnosticDetail: String
)

/**
 * Shared classifier for Firebase AI Logic / Gemini / App Check failures.
 * Redacts potential secrets (API keys, UUID debug secrets, Bearer/JWT tokens)
 * and distinguishes App Check exchange 403 vs AI Logic 401 vs API disabled 403
 * vs generic permission failures so automatic paper trading halts safely.
 */
object AiErrorClassifier {
    private val SECRET_REGEX = Regex(
        "(AIza[0-9A-Za-z\\-_]{10,}|eyJ[A-Za-z0-9\\-_]{8,}\\.[A-Za-z0-9\\-_]{8,}\\.[A-Za-z0-9\\-_]{8,}|apiKey=[^&\\s]+|key=[^&\\s]+|Bearer\\s+[A-Za-z0-9\\-_\\.]+)",
        RegexOption.IGNORE_CASE
    )
    private val UUID_TOKEN_REGEX = Regex(
        "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}",
        RegexOption.IGNORE_CASE
    )
    private val HTTP_CODE_REGEX = Regex("\\b(400|401|403|404|429|500|502|503|504)\\b")
    private val KNOWN_STATUSES = listOf(
        "PERMISSION_DENIED",
        "UNAUTHENTICATED",
        "SERVICE_DISABLED",
        "API_KEY_INVALID",
        "API_KEY_ANDROID_APP_BLOCKED",
        "RESOURCE_EXHAUSTED",
        "DEADLINE_EXCEEDED",
        "INVALID_ARGUMENT",
        "NOT_FOUND",
        "UNAVAILABLE"
    )

    fun sanitize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return UUID_TOKEN_REGEX.replace(
            SECRET_REGEX.replace(raw, "[REDACTED]"),
            "[REDACTED-TOKEN]"
        ).trim().take(320)
    }

    private fun extractHttpCode(raw: String): Int? =
        HTTP_CODE_REGEX.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()

    private fun extractStatusLabel(raw: String): String {
        val upper = raw.uppercase()
        return KNOWN_STATUSES.firstOrNull { it in upper }.orEmpty()
    }

    fun isNonTransientAuthError(message: String?): Boolean {
        val lower = message.orEmpty().lowercase()
        return listOf(
            "app check",
            "attestation",
            "unverified app",
            "permission_denied",
            "permission denied",
            "service_disabled",
            "has not been used",
            "api has not been enabled",
            "api_key_android_app_blocked",
            "api_key_invalid",
            "unauthorized",
            "unauthenticated",
            "forbidden",
            "invalid api key"
        ).any { it in lower } || Regex("\\b(?:401|403)\\b").containsMatchIn(lower)
    }

    fun classify(e: Throwable, prefix: String = "AI"): ClassifiedAiError {
        val causeChain = generateSequence(e) { it.cause }.take(4).toList()
        val combinedRaw = causeChain.mapNotNull { it.message }.joinToString(" | ")
        val lower = combinedRaw.lowercase()
        val sanitizedDetail = sanitize(combinedRaw).ifBlank { e.javaClass.simpleName }
        val httpCode = extractHttpCode(combinedRaw)
        val extractedStatus = extractStatusLabel(combinedRaw)

        val isAppCheckExchange = listOf(
            "app attestation failed",
            "attestation failed",
            "exchangedebugtoken",
            "firebaseappcheck",
            "unverified app"
        ).any { it in lower }
        val isAppCheckInvalidToken = "app check token is invalid" in lower ||
            ("app check" in lower && (httpCode == 401 || "unauthenticated" in lower))
        val isGenericAppCheck = "app check" in lower || "attestation" in lower
        val isServiceDisabled = "service_disabled" in lower ||
            "has not been used" in lower ||
            "api has not been enabled" in lower
        val isApiKeyBlocked = "api_key_android_app_blocked" in lower ||
            "api_key_invalid" in lower ||
            "invalid api key" in lower

        return when {
            isAppCheckExchange || (isGenericAppCheck && !isAppCheckInvalidToken && (httpCode == 403 || httpCode == null)) -> {
                val status = extractedStatus.ifBlank { "PERMISSION_DENIED" }
                val code = httpCode ?: 403
                val endpoint = "firebaseappcheck.googleapis.com (:exchangeDebugToken)"
                ClassifiedAiError(
                    category = "APP_CHECK_EXCHANGE_403",
                    httpCode = code,
                    statusLabel = status,
                    endpointHint = endpoint,
                    isNonTransientAuth = true,
                    userMessage = "$prefix service authorization error (App Check/$code $status at $endpoint). ${AppCheckHelper.troubleshootingHint()}",
                    diagnosticDetail = sanitizedDetail
                )
            }
            isAppCheckInvalidToken -> {
                val status = extractedStatus.ifBlank { "UNAUTHENTICATED" }
                val code = httpCode ?: 401
                val endpoint = "firebasevertexai.googleapis.com"
                ClassifiedAiError(
                    category = "APP_CHECK_TOKEN_401",
                    httpCode = code,
                    statusLabel = status,
                    endpointHint = endpoint,
                    isNonTransientAuth = true,
                    userMessage = "$prefix rejected missing/invalid App Check token (HTTP $code $status at $endpoint). ${AppCheckHelper.troubleshootingHint()}",
                    diagnosticDetail = sanitizedDetail
                )
            }
            isServiceDisabled -> {
                val endpoint = "firebasevertexai.googleapis.com"
                ClassifiedAiError(
                    category = "SERVICE_DISABLED_403",
                    httpCode = httpCode ?: 403,
                    statusLabel = extractedStatus.ifBlank { "SERVICE_DISABLED" },
                    endpointHint = endpoint,
                    isNonTransientAuth = true,
                    userMessage = "$prefix service disabled (HTTP 403 SERVICE_DISABLED at $endpoint). Enable Firebase AI Logic API for project gen-lang-client-0037385509.",
                    diagnosticDetail = sanitizedDetail
                )
            }
            isApiKeyBlocked -> {
                val status = extractedStatus.ifBlank { "API_KEY_ERROR" }
                ClassifiedAiError(
                    category = "API_KEY_BLOCKED",
                    httpCode = httpCode ?: 403,
                    statusLabel = status,
                    endpointHint = "Google Cloud API Key",
                    isNonTransientAuth = true,
                    userMessage = "$prefix API key restriction error ($status). Verify package name and SHA-1 certificate restrictions in Google Cloud Console.",
                    diagnosticDetail = sanitizedDetail
                )
            }
            httpCode == 403 || "permission_denied" in lower || "permission denied" in lower || "forbidden" in lower -> {
                val status = extractedStatus.ifBlank { "PERMISSION_DENIED" }
                val endpoint = if ("vertex" in lower || "generativelanguage" in lower || "model" in lower) {
                    "firebasevertexai.googleapis.com"
                } else {
                    "Firebase / App Check"
                }
                ClassifiedAiError(
                    category = "PERMISSION_DENIED_403",
                    httpCode = 403,
                    statusLabel = status,
                    endpointHint = endpoint,
                    isNonTransientAuth = true,
                    userMessage = "$prefix permission denied (HTTP 403 $status at $endpoint). Detail: ${sanitizedDetail.take(160)}. ${AppCheckHelper.troubleshootingHint()}",
                    diagnosticDetail = sanitizedDetail
                )
            }
            httpCode == 401 || "unauthorized" in lower || "unauthenticated" in lower -> {
                ClassifiedAiError(
                    category = "AUTH_401",
                    httpCode = 401,
                    statusLabel = extractedStatus.ifBlank { "UNAUTHENTICATED" },
                    endpointHint = "Firebase Auth / AI Logic",
                    isNonTransientAuth = true,
                    userMessage = "$prefix authentication failed (HTTP 401 ${extractedStatus.ifBlank { "UNAUTHENTICATED" }}). Please sign out and sign back in with Google.",
                    diagnosticDetail = sanitizedDetail
                )
            }
            e is TimeoutCancellationException || e is RequestTimeoutException || "timed out" in lower || "deadline" in lower -> {
                ClassifiedAiError(
                    category = "TIMEOUT",
                    httpCode = httpCode ?: 504,
                    statusLabel = extractedStatus.ifBlank { "DEADLINE_EXCEEDED" },
                    endpointHint = "firebasevertexai.googleapis.com",
                    isNonTransientAuth = false,
                    userMessage = "Gemini $prefix timed out while generating response. Please retry.",
                    diagnosticDetail = sanitizedDetail
                )
            }
            e is QuotaExceededException || httpCode == 429 || "quota" in lower || "resource_exhausted" in lower -> {
                ClassifiedAiError(
                    category = "QUOTA_429",
                    httpCode = 429,
                    statusLabel = extractedStatus.ifBlank { "RESOURCE_EXHAUSTED" },
                    endpointHint = "firebasevertexai.googleapis.com",
                    isNonTransientAuth = false,
                    userMessage = "Gemini $prefix rate/quota limit reached (HTTP 429). Wait a moment and retry.",
                    diagnosticDetail = sanitizedDetail
                )
            }
            "unknownhost" in lower || "unable to resolve host" in lower || "connect" in lower || "network" in lower -> {
                ClassifiedAiError(
                    category = "NETWORK",
                    httpCode = httpCode,
                    statusLabel = "NETWORK_ERROR",
                    endpointHint = "Internet / DNS",
                    isNonTransientAuth = false,
                    userMessage = "Gemini $prefix unreachable due to network error. Check internet connectivity and retry.",
                    diagnosticDetail = sanitizedDetail
                )
            }
            else -> {
                ClassifiedAiError(
                    category = "UNKNOWN",
                    httpCode = httpCode,
                    statusLabel = extractedStatus.ifBlank { e.javaClass.simpleName },
                    endpointHint = "firebasevertexai.googleapis.com",
                    isNonTransientAuth = false,
                    userMessage = sanitizedDetail.ifBlank { "Gemini $prefix service unreachable. Check internet connectivity and retry." },
                    diagnosticDetail = sanitizedDetail
                )
            }
        }
    }

    fun formatFriendlyAiError(e: Throwable, prefix: String = "AI"): IllegalStateException {
        if (e is IllegalStateException &&
            (e.message?.startsWith("$prefix service authorization error") == true ||
                e.message?.startsWith("$prefix rejected missing/invalid App Check token") == true ||
                e.message?.startsWith("$prefix service disabled") == true ||
                e.message?.startsWith("$prefix permission denied") == true) &&
            !e.message.orEmpty().contains("AIza") &&
            !e.message.orEmpty().contains("eyJ")
        ) {
            return e
        }
        return IllegalStateException(classify(e, prefix).userMessage, e)
    }
}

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

    private fun formatFriendlyAiError(e: Throwable): IllegalStateException =
        AiErrorClassifier.formatFriendlyAiError(e, prefix = "AI")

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
            val classified = AiErrorClassifier.classify(e, prefix = "AI")
            Log.e(TAG, "AI startup verification failed: cat=${classified.category}, http=${classified.httpCode}, status=${classified.statusLabel}, endpoint=${classified.endpointHint}, detail=${classified.diagnosticDetail}")
            Result.failure(IllegalStateException(classified.userMessage, e))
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
                    atr14 = technicals.atr14,
                    marketPrice = snapshot.lastPrice,
                    entryPrice = if (validSignal in setOf("BUY", "SELL")) snapshot.lastPrice else 0.0,
                    entryZoneLow = if (validSignal in setOf("BUY", "SELL")) strategySignal.entryZoneLow else 0.0,
                    entryZoneHigh = if (validSignal in setOf("BUY", "SELL")) strategySignal.entryZoneHigh else 0.0,
                    stopLossPrice = if (validSignal in setOf("BUY", "SELL")) strategySignal.suggestedStopLoss else 0.0,
                    takeProfitPrice = if (validSignal in setOf("BUY", "SELL")) strategySignal.suggestedTakeProfit else 0.0,
                    confidenceBasis = "Indicator alignment across RSI(14)=${"%.1f".format(technicals.rsi14)}, MACD hist=${"%.5f".format(technicals.macd.histogram)}, EMA20/50/200 trend (${technicals.trendDirection}), and volatility (${technicals.volatilityRegime})."
                )
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI analysis timed out after failover", e)
            Result.failure(formatFriendlyAiError(e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val classified = AiErrorClassifier.classify(e, prefix = "AI")
            Log.e(TAG, "AI analysis failed: cat=${classified.category}, http=${classified.httpCode}, status=${classified.statusLabel}, endpoint=${classified.endpointHint}, detail=${classified.diagnosticDetail}")
            Result.failure(IllegalStateException(classified.userMessage, e))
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
