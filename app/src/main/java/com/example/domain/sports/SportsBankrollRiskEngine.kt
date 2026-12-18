package com.example.domain.sports

import com.example.data.SportsConfigDoc
import com.example.data.UserWorkspaceDoc
import com.example.data.VirtualBetDoc
import kotlin.math.abs

sealed interface VirtualBetRiskDecision {
    data object Approved : VirtualBetRiskDecision
    data class Rejected(val reasons: List<String>) : VirtualBetRiskDecision
}

object SportsBankrollRiskEngine {

    fun validateVirtualBet(
        workspace: UserWorkspaceDoc,
        sportsConfig: SportsConfigDoc?,
        stakeUsd: Double,
        oddsDecimal: Double,
        idempotencyKey: String,
        existingBets: List<VirtualBetDoc>,
        predictionSufficiency: PredictionSufficiency?,
        todayStartMs: Long
    ): VirtualBetRiskDecision {
        val reasons = mutableListOf<String>()

        if (workspace.emergencyStopActive) {
            reasons.add("Emergency Kill-Switch is active. Virtual betting simulation is halted.")
        }
        if (stakeUsd <= 0.0 || stakeUsd.isNaN()) {
            reasons.add("Virtual stake must be greater than $0.00.")
        }
        if (oddsDecimal <= 1.01 || oddsDecimal > 1000.0) {
            reasons.add("Decimal odds must be between 1.02 and 1000.00.")
        }
        if (stakeUsd > workspace.virtualBalanceUsd) {
            reasons.add("Insufficient Virtual USD balance ($${"%.2f".format(workspace.virtualBalanceUsd)} available).")
        }
        val maxStake = sportsConfig?.maxBetStakeUsd ?: 250.0
        if (stakeUsd > maxStake) {
            reasons.add("Stake ($${"%.2f".format(stakeUsd)}) exceeds bankroll cap ($${"%.2f".format(maxStake)}).")
        }

        val openBets = existingBets.filter { it.status == "OPEN" }
        val maxOpen = (sportsConfig?.maxOpenVirtualBets ?: 6L).toInt()
        if (openBets.size >= maxOpen) {
            reasons.add("Maximum open virtual bets ($maxOpen) reached.")
        }

        val todayLoss = existingBets
            .filter { it.status == "LOST" && it.settledAtMs >= todayStartMs }
            .sumOf { abs(it.settledPnlUsd) }
        val maxDailyLoss = sportsConfig?.maxSportsDailyLossUsd ?: 500.0
        if (todayLoss >= maxDailyLoss) {
            reasons.add("Daily virtual sports loss limit ($${"%.2f".format(maxDailyLoss)}) reached.")
        }

        if (existingBets.any { it.idempotencyKey == idempotencyKey }) {
            reasons.add("Duplicate simulated bet idempotency key.")
        }

        if (predictionSufficiency == PredictionSufficiency.INSUFFICIENT_DATA) {
            reasons.add("Blocked: Match has Insufficient Data for disciplined risk simulation.")
        }

        return if (reasons.isEmpty()) VirtualBetRiskDecision.Approved else VirtualBetRiskDecision.Rejected(reasons)
    }
}

object SportsPerformanceCalculator {

    fun summarize(bets: List<VirtualBetDoc>, nowMs: Long = System.currentTimeMillis()): SportsPerformanceSummary {
        val open = bets.filter { it.status == "OPEN" }
        val settled = bets.filter { it.status in setOf("WON", "LOST", "VOID") }
        val wonAll = settled.count { it.status == "WON" }
        val nonVoidAll = settled.count { it.status == "WON" || it.status == "LOST" }

        return SportsPerformanceSummary(
            openBetsCount = open.size,
            openExposureUsd = open.sumOf { it.stakeUsd },
            daily = computePeriod("Daily (24h)", settled, nowMs - 86_400_000L),
            weekly = computePeriod("Weekly (7d)", settled, nowMs - 7L * 86_400_000L),
            monthly = computePeriod("Monthly (30d)", settled, nowMs - 30L * 86_400_000L),
            allTimeNetPnlUsd = settled.sumOf { it.settledPnlUsd },
            allTimeWinRatePct = if (nonVoidAll > 0) (wonAll.toDouble() / nonVoidAll) * 100.0 else 0.0
        )
    }

    private fun computePeriod(label: String, settled: List<VirtualBetDoc>, sinceMs: Long): PeriodPerformanceSummary {
        val rows = settled.filter { it.settledAtMs >= sinceMs }
        val won = rows.count { it.status == "WON" }
        val lost = rows.count { it.status == "LOST" }
        val voided = rows.count { it.status == "VOID" }
        val staked = rows.sumOf { it.stakeUsd }
        val net = rows.sumOf { it.settledPnlUsd }
        val decided = won + lost
        return PeriodPerformanceSummary(
            periodLabel = label,
            totalBets = rows.size,
            wonCount = won,
            lostCount = lost,
            voidCount = voided,
            totalStakedUsd = staked,
            netPnlUsd = net,
            roiPct = if (staked > 0.0) (net / staked) * 100.0 else 0.0,
            winRatePct = if (decided > 0) (won.toDouble() / decided) * 100.0 else 0.0
        )
    }
}
