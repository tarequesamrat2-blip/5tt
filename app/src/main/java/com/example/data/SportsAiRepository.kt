package com.example.data

import android.util.Log
import com.example.domain.sports.PredictionSufficiency
import com.example.domain.sports.SportMatch
import com.example.domain.sports.SportPredictionReport
import com.example.domain.sports.SportsProbabilityEngine
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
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
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

interface SportsAiPredictionProvider {
    suspend fun generatePrediction(match: SportMatch): Result<SportPredictionReport>
}

/**
 * Combines empirical quantitative calibration with Gemini AI reasoning via Firebase AI Logic.
 * Strictly enforces:
 * - Never fabricates stats or scores.
 * - Returns "Insufficient Data" if inputs are sparse.
 * - Never claims or guarantees >= 90% win probability.
 */
class FirebaseGeminiSportsProvider : SportsAiPredictionProvider {

    private val sportsSchema = Schema.obj(
        properties = mapOf(
            "predictedOutcome" to Schema.string(description = "Most likely outcome label or 'Insufficient Data'"),
            "homeProbPct" to Schema.double(description = "Calibrated win probability for home team, strictly < 90.0"),
            "drawProbPct" to Schema.double(description = "Calibrated draw probability (0 if sport has no draw), strictly < 90.0"),
            "awayProbPct" to Schema.double(description = "Calibrated win probability for away team, strictly < 90.0"),
            "modelConfidencePct" to Schema.integer(description = "Data completeness / model confidence 0..85 (distinct from win probability)"),
            "valueSummary" to Schema.string(description = "Comparison between AI probabilities and bookmaker implied odds"),
            "reasoning" to Schema.array(items = Schema.string(), description = "3-5 grounded analytical points citing only supplied records/stats"),
            "uncertaintyNote" to Schema.string(description = "Explicit uncertainty, injury/lineup caveat, and non-guarantee notice")
        )
    )

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = sportsSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val systemPrompt = content {
        text(
            "You are a quantitative sports research analyst for Nexus AI. " +
                "Analyze ONLY the verified match statistics, form, standings, H2H, injuries, and odds provided. " +
                "NEVER fabricate stats, scores, or odds. NEVER guarantee a win or output >= 90% win probability. " +
                "Clearly separate statistical outcome probabilities from modelConfidencePct (data completeness). " +
                "If inputs are sparse, keep probabilities conservative and highlight data gaps."
        )
    }

    private val primaryModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || Regex("\\b(?:400|401|403)\\b").containsMatchIn(msg)) return false
            return Regex("\\b(?:429|503|504)\\b").containsMatchIn(msg) ||
                listOf("unavailable", "overloaded", "high demand", "resource exhausted", "quota", "rate limit")
                    .any { it in msg }
        }
        return false
    }

    override suspend fun generatePrediction(match: SportMatch): Result<SportPredictionReport> {
        val baseline = SportsProbabilityEngine.evaluateMatch(match)
        if (baseline.sufficiency == PredictionSufficiency.INSUFFICIENT_DATA) {
            return Result.success(baseline)
        }

        val prompt = buildPrompt(match, baseline)
        var providerLabel = "Gemini 4 Hydrogen + Quant Baseline"

        return try {
            val jsonStr = try {
                withTimeout(PRIMARY_TIMEOUT_MS) {
                    val buf = StringBuilder()
                    primaryModel.generateContentStream(prompt).collect { chunk ->
                        buf.append(chunk.text.orEmpty())
                    }
                    buf.toString()
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                providerLabel = "Gemini 3.5 Flash-Lite + Quant Baseline"
                withTimeout(FALLBACK_TIMEOUT_MS) {
                    val buf = StringBuilder()
                    fallbackModel.generateContentStream(prompt).collect { chunk ->
                        buf.append(chunk.text.orEmpty())
                    }
                    buf.toString()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isTransientFailure(e)) throw e
                providerLabel = "Gemini 3.5 Flash-Lite + Quant Baseline"
                withTimeout(FALLBACK_TIMEOUT_MS) {
                    val buf = StringBuilder()
                    fallbackModel.generateContentStream(prompt).collect { chunk ->
                        buf.append(chunk.text.orEmpty())
                    }
                    buf.toString()
                }
            }

            if (jsonStr.isBlank()) {
                return Result.failure(IllegalStateException("Gemini Sports AI returned an empty response."))
            }

            val obj = JSONObject(jsonStr)
            var h = obj.optDouble("homeProbPct", baseline.homeProbPct)
                .coerceIn(SportsProbabilityEngine.MIN_OUTCOME_PROBABILITY_PCT, SportsProbabilityEngine.MAX_ALLOWED_PROBABILITY_PCT)
            var d = if (match.sport.supportsDraw) {
                obj.optDouble("drawProbPct", baseline.drawProbPct).coerceIn(5.0, 45.0)
            } else 0.0
            var a = obj.optDouble("awayProbPct", baseline.awayProbPct)
                .coerceIn(SportsProbabilityEngine.MIN_OUTCOME_PROBABILITY_PCT, SportsProbabilityEngine.MAX_ALLOWED_PROBABILITY_PCT)
            val total = h + d + a
            if (total > 0.0) {
                h = kotlin.math.round((h / total * 100.0) * 10.0) / 10.0
                d = if (match.sport.supportsDraw) kotlin.math.round((d / total * 100.0) * 10.0) / 10.0 else 0.0
                a = kotlin.math.round((100.0 - h - d) * 10.0) / 10.0
            }

            // Re-enforce strict < 90% invariant even after normalization
            if (h >= 90.0 || d >= 90.0 || a >= 90.0) {
                h = baseline.homeProbPct
                d = baseline.drawProbPct
                a = baseline.awayProbPct
            }

            val conf = obj.optInt("modelConfidencePct", baseline.modelConfidencePct).coerceIn(20, 84)
            val reasoning = obj.optJSONArray("reasoning")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            }?.takeIf { it.isNotEmpty() } ?: baseline.reasoning

            // Refresh outcome probabilities & value edges using calibrated Gemini probs
            val updatedOutcomes = baseline.outcomes.map { out ->
                val p = when {
                    out.outcomeLabel.contains(match.homeTeam, ignoreCase = true) -> h
                    out.outcomeLabel.equals("Draw", ignoreCase = true) -> d
                    else -> a
                }
                val edge = out.marketImpliedProbPct?.let { kotlin.math.round((p - it) * 10.0) / 10.0 }
                out.copy(
                    modelProbPct = p,
                    edgePct = edge,
                    isValueEdge = edge != null && edge >= SportsProbabilityEngine.VALUE_EDGE_THRESHOLD_PCT
                )
            }

            Result.success(
                baseline.copy(
                    predictedOutcome = obj.optString("predictedOutcome", baseline.predictedOutcome)
                        .ifBlank { baseline.predictedOutcome },
                    outcomes = updatedOutcomes,
                    homeProbPct = h,
                    drawProbPct = d,
                    awayProbPct = a,
                    modelConfidencePct = conf,
                    uncertaintyPct = kotlin.math.round((100.0 - conf) * 10.0) / 10.0,
                    valueSummary = obj.optString("valueSummary", baseline.valueSummary),
                    reasoning = reasoning,
                    uncertaintyNote = obj.optString("uncertaintyNote", baseline.uncertaintyNote),
                    providerUsed = providerLabel
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini sports prediction failed: ${e.message}", e)
            val reason = e.message?.takeIf { it.isNotBlank() } ?: "Gemini AI service unreachable"
            Result.failure(IllegalStateException("Sports AI unavailable: $reason", e))
        }
    }

    private fun buildPrompt(match: SportMatch, baseline: SportPredictionReport): String = buildString {
        appendLine("Match: ${match.title} | Sport: ${match.sport.displayName} | League: ${match.league}")
        appendLine("Status: ${match.status.label} (${match.clockOrPeriod}) | Score: ${match.homeScore} - ${match.awayScore}")
        appendLine("Conditions/Venue: ${match.liveStats.matchConditions}")
        appendLine("${match.homeTeam} Record: ${match.homeMetrics.wins}W-${match.homeMetrics.draws}D-${match.homeMetrics.losses}L, Home: ${match.homeMetrics.homeRecord}, Form: ${match.homeMetrics.recentForm}")
        appendLine("${match.awayTeam} Record: ${match.awayMetrics.wins}W-${match.awayMetrics.draws}D-${match.awayMetrics.losses}L, Away: ${match.awayMetrics.awayRecord}, Form: ${match.awayMetrics.recentForm}")
        if (match.historical.headToHeadSummary.isNotBlank()) {
            appendLine("H2H: ${match.historical.headToHeadSummary} -> ${match.historical.recentMeetings.joinToString("; ")}")
        }
        if (match.historical.injuriesAndLineups.isNotEmpty()) {
            appendLine("Injuries/Lineups: ${match.historical.injuriesAndLineups.joinToString("; ")}")
        }
        if (match.oddsQuotes.isNotEmpty()) {
            appendLine("Authorized Odds: ${match.oddsQuotes.joinToString("; ") { "${it.providerName} ${it.outcomeLabel}=${it.decimalOdds} (${it.impliedProbPct}%)" }}")
        } else {
            appendLine("Authorized Odds: None available")
        }
        appendLine("Quant Baseline: Home=${baseline.homeProbPct}%, Draw=${baseline.drawProbPct}%, Away=${baseline.awayProbPct}%, Confidence=${baseline.modelConfidencePct}%")
        appendLine("Return calibrated JSON analysis strictly under 90% certainty.")
    }

    companion object {
        private const val TAG = "SportsAiProvider"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L
    }
}
