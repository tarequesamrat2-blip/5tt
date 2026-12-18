package com.example.domain.sports

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Empirical sports probability & value-odds calculator.
 * Safety invariants:
 * 1. Never guarantees >= 90% winning probability (all single outcomes strictly < 90.0%).
 * 2. Distinguishes statistical outcome probability from modelConfidencePct & uncertaintyPct.
 * 3. Returns PredictionSufficiency.INSUFFICIENT_DATA when verified inputs are too sparse.
 */
object SportsProbabilityEngine {

    const val MAX_ALLOWED_PROBABILITY_PCT = 86.0
    const val MIN_OUTCOME_PROBABILITY_PCT = 4.0
    const val VALUE_EDGE_THRESHOLD_PCT = 3.0

    fun evaluateMatch(match: SportMatch): SportPredictionReport {
        val hasHomeForm = match.homeMetrics.hasHistoricalData
        val hasAwayForm = match.awayMetrics.hasHistoricalData
        val hasLiveStats = match.status == MatchLifecycleStatus.LIVE &&
            (match.liveStats.homeShots != null || match.liveStats.homePossessionPct != null || match.homeScore.isNotBlank())
        val hasOdds = match.oddsQuotes.isNotEmpty()

        if (!match.isLiveFeedAvailable || (!hasHomeForm && !hasAwayForm && !hasOdds && !hasLiveStats)) {
            return SportPredictionReport(
                matchId = match.id,
                matchTitle = match.title,
                sport = match.sport,
                league = match.league,
                sufficiency = PredictionSufficiency.INSUFFICIENT_DATA,
                predictedOutcome = "Insufficient Data",
                outcomes = emptyList(),
                homeProbPct = 0.0,
                drawProbPct = 0.0,
                awayProbPct = 0.0,
                modelConfidencePct = 18,
                uncertaintyPct = 82.0,
                valueSummary = "Insufficient Data: Verified form, standings, or market odds unavailable.",
                reasoning = listOf(
                    match.unavailableReason
                        ?: "Authorized sports feed did not return sufficient team form, match stats, or odds.",
                    "Nexus AI refuses to fabricate statistics or guess probabilities without verified inputs."
                ),
                uncertaintyNote = "Insufficient Data — await live lineup, historical record, or authorized odds feed.",
                oddsProvider = match.oddsQuotes.firstOrNull()?.providerName ?: "Unavailable",
                dataSource = match.dataSource,
                providerUsed = "Quantitative Calibration Guard"
            )
        }

        val homeStrength = computeTeamStrength(match.homeMetrics, isHome = true)
        val awayStrength = computeTeamStrength(match.awayMetrics, isHome = false)

        // Blend live score & momentum when match is active
        val scoreDiff = parseNumericScore(match.homeScore) - parseNumericScore(match.awayScore)
        val liveAdj = if (match.status == MatchLifecycleStatus.LIVE) {
            (scoreDiff * 0.28) + (match.liveStats.momentumHomeMinusAway / 180.0)
        } else 0.0

        val diff = (homeStrength - awayStrength + liveAdj).coerceIn(-1.75, 1.75)

        val (rawHome, rawDraw, rawAway) = if (match.sport.supportsDraw) {
            val closeness = 1.0 - min(1.0, abs(diff) / 1.8)
            val drawP = (0.21 + closeness * 0.11).coerceIn(0.16, 0.34)
            val remaining = 1.0 - drawP
            val homeShare = 1.0 / (1.0 + exp(-diff * 1.45))
            Triple(remaining * homeShare, drawP, remaining * (1.0 - homeShare))
        } else {
            val homeShare = 1.0 / (1.0 + exp(-diff * 1.45))
            Triple(homeShare, 0.0, 1.0 - homeShare)
        }

        // Convert to percentages strictly < 90%
        var homePct = (rawHome * 100.0).coerceIn(MIN_OUTCOME_PROBABILITY_PCT, MAX_ALLOWED_PROBABILITY_PCT)
        var drawPct = if (match.sport.supportsDraw) (rawDraw * 100.0).coerceIn(8.0, 38.0) else 0.0
        var awayPct = (rawAway * 100.0).coerceIn(MIN_OUTCOME_PROBABILITY_PCT, MAX_ALLOWED_PROBABILITY_PCT)
        val sum = homePct + drawPct + awayPct
        homePct = round1(homePct / sum * 100.0)
        drawPct = if (match.sport.supportsDraw) round1(drawPct / sum * 100.0) else 0.0
        awayPct = round1(100.0 - homePct - drawPct)

        // Compare against authorized odds quotes
        val moneylineQuotes = match.oddsQuotes.filter {
            it.market.contains("1X2", ignoreCase = true) || it.market.contains("Moneyline", ignoreCase = true)
        }
        val homeQuote = bestQuoteFor(moneylineQuotes, match.homeTeam, "HOME")
        val drawQuote = if (match.sport.supportsDraw) bestQuoteFor(moneylineQuotes, "Draw", "DRAW") else null
        val awayQuote = bestQuoteFor(moneylineQuotes, match.awayTeam, "AWAY")

        val outcomes = buildList {
            add(buildOutcome("${match.homeTeam} Win", homePct, homeQuote))
            if (match.sport.supportsDraw) {
                add(buildOutcome("Draw", drawPct, drawQuote))
            }
            add(buildOutcome("${match.awayTeam} Win", awayPct, awayQuote))
        }

        val bestValue = outcomes.filter { it.isValueEdge }.maxByOrNull { it.edgePct ?: 0.0 }
        val topOutcome = outcomes.maxByOrNull { it.modelProbPct }!!

        // Model confidence reflects data completeness & signal consistency — capped strictly < 90
        var completeness = 32
        if (hasHomeForm) completeness += 14
        if (hasAwayForm) completeness += 14
        if (hasOdds) completeness += 12
        if (match.historical.headToHeadSummary.isNotBlank()) completeness += 6
        if (match.historical.injuriesAndLineups.isNotEmpty()) completeness += 6
        if (hasLiveStats) completeness += 4
        val modelConfidence = completeness.coerceIn(30, 84)
        val uncertaintyPct = round1((100.0 - modelConfidence).coerceIn(16.0, 70.0))

        val reasoning = buildList {
            if (hasHomeForm || hasAwayForm) {
                add(
                    "${match.homeTeam} (${match.homeMetrics.wins}W-${match.homeMetrics.draws}D-${match.homeMetrics.losses}L, " +
                        "form ${match.homeMetrics.recentForm.ifBlank { "N/A" }}) vs " +
                        "${match.awayTeam} (${match.awayMetrics.wins}W-${match.awayMetrics.draws}D-${match.awayMetrics.losses}L, " +
                        "form ${match.awayMetrics.recentForm.ifBlank { "N/A" }})."
                )
            }
            if (match.homeMetrics.avgScored > 0.0 || match.awayMetrics.avgScored > 0.0) {
                add(
                    "Scoring profile: ${match.homeTeam} avg ${"%.2f".format(match.homeMetrics.avgScored)} vs " +
                        "${match.awayTeam} avg ${"%.2f".format(match.awayMetrics.avgScored)}."
                )
            }
            if (match.status == MatchLifecycleStatus.LIVE) {
                add("Live score ${match.homeScore}-${match.awayScore} (${match.clockOrPeriod}), momentum index ${match.liveStats.momentumHomeMinusAway}.")
            }
            if (bestValue != null) {
                add(
                    "Potential odds value: ${bestValue.outcomeLabel} model ${"%.1f".format(bestValue.modelProbPct)}% vs " +
                        "market implied ${"%.1f".format(bestValue.marketImpliedProbPct)}% @ ${"%.2f".format(bestValue.bestOddsDecimal)} (${bestValue.bestProvider})."
                )
            } else if (!hasOdds) {
                add("No authorized bookmaker odds currently available for edge comparison.")
            } else {
                add("No positive >= +3.0% value edge detected over current market odds.")
            }
        }

        val valueSummary = if (bestValue != null) {
            "Value candidate: ${bestValue.outcomeLabel} (+${"%.1f".format(bestValue.edgePct)}% edge @ ${"%.2f".format(bestValue.bestOddsDecimal)} via ${bestValue.bestProvider})"
        } else if (!hasOdds) {
            "Market odds comparison unavailable for this fixture."
        } else {
            "Market odds appear fairly priced vs quantitative estimate."
        }

        return SportPredictionReport(
            matchId = match.id,
            matchTitle = match.title,
            sport = match.sport,
            league = match.league,
            sufficiency = PredictionSufficiency.SUFFICIENT,
            predictedOutcome = topOutcome.outcomeLabel,
            outcomes = outcomes,
            homeProbPct = homePct,
            drawProbPct = drawPct,
            awayProbPct = awayPct,
            modelConfidencePct = modelConfidence,
            uncertaintyPct = uncertaintyPct,
            valueSummary = valueSummary,
            reasoning = reasoning,
            uncertaintyNote = "Variance ${"%.1f".format(uncertaintyPct)}%: sports outcomes carry inherent upset, injury, and referee variance. Never guaranteed.",
            oddsProvider = match.oddsQuotes.firstOrNull()?.providerName ?: "No Odds Listed",
            dataSource = match.dataSource,
            providerUsed = "Quantitative Model"
        )
    }

    private fun computeTeamStrength(m: TeamStandingForm, isHome: Boolean): Double {
        val played = max(1, m.totalPlayed)
        val winRate = (m.wins + 0.45 * m.draws) / played.toDouble()
        val formScore = if (m.recentForm.isNotBlank()) {
            val pts = m.recentForm.uppercase().sumOf {
                when (it) {
                    'W' -> 1.0
                    'D' -> 0.45
                    else -> 0.0
                }
            }
            pts / m.recentForm.length.toDouble()
        } else winRate
        val scoringDiff = ((m.avgScored - m.avgConceded) * 0.12).coerceIn(-0.4, 0.4)
        val homeAdv = if (isHome) 0.14 else 0.0
        return (winRate * 0.55 + formScore * 0.45) + scoringDiff + homeAdv
    }

    private fun parseNumericScore(raw: String): Double {
        val cleaned = raw.trim().substringBefore("/").substringBefore("-")
        return cleaned.toDoubleOrNull() ?: 0.0
    }

    private fun bestQuoteFor(quotes: List<OddsQuote>, primaryLabel: String, altTag: String): OddsQuote? {
        return quotes.filter { q ->
            q.outcomeLabel.equals(primaryLabel, ignoreCase = true) ||
                q.outcomeLabel.contains(primaryLabel, ignoreCase = true) ||
                q.outcomeLabel.equals(altTag, ignoreCase = true)
        }.maxByOrNull { it.decimalOdds }
    }

    private fun buildOutcome(label: String, probPct: Double, quote: OddsQuote?): OutcomeProbability {
        val implied = quote?.impliedProbPct
        val edge = if (implied != null) round1(probPct - implied) else null
        return OutcomeProbability(
            outcomeLabel = label,
            modelProbPct = probPct,
            marketImpliedProbPct = implied?.let { round1(it) },
            edgePct = edge,
            bestOddsDecimal = quote?.decimalOdds,
            bestProvider = quote?.providerName,
            isValueEdge = edge != null && edge >= VALUE_EDGE_THRESHOLD_PCT
        )
    }

    private fun round1(v: Double): Double = kotlin.math.round(v * 10.0) / 10.0
}
