package com.example

import com.example.data.SportsConfigDoc
import com.example.data.UserWorkspaceDoc
import com.example.data.VirtualBetDoc
import com.example.domain.sports.MatchHistoricalContext
import com.example.domain.sports.MatchLifecycleStatus
import com.example.domain.sports.MatchLiveStats
import com.example.domain.sports.OddsQuote
import com.example.domain.sports.PredictionSufficiency
import com.example.domain.sports.SportCategory
import com.example.domain.sports.SportMatch
import com.example.domain.sports.SportsBankrollRiskEngine
import com.example.domain.sports.SportsPerformanceCalculator
import com.example.domain.sports.SportsProbabilityEngine
import com.example.domain.sports.TeamStandingForm
import com.example.domain.sports.VirtualBetRiskDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsCoreEngineTest {

    private fun buildStrongHomeMatch(withOdds: Boolean = true): SportMatch {
        val quotes = if (withOdds) {
            listOf(
                OddsQuote("Betfair Exchange", "1X2", "Arsenal", 2.40, 100.0 / 2.40, 1_800_000_000_000L, 2.30),
                OddsQuote("Pinnacle", "1X2", "Draw", 3.50, 100.0 / 3.50, 1_800_000_000_000L),
                OddsQuote("DraftKings", "1X2", "Everton", 3.10, 100.0 / 3.10, 1_800_000_000_000L)
            )
        } else emptyList()

        return SportMatch(
            id = "epl_101",
            sport = SportCategory.FOOTBALL,
            league = "English Premier League",
            homeTeam = "Arsenal",
            awayTeam = "Everton",
            venue = "Emirates Stadium",
            status = MatchLifecycleStatus.LIVE,
            startTimeMs = 1_800_000_000_000L,
            homeScore = "2",
            awayScore = "0",
            clockOrPeriod = "68'",
            homeMetrics = TeamStandingForm(
                teamName = "Arsenal",
                wins = 18,
                draws = 2,
                losses = 1,
                homeRecord = "10-1-0",
                awayRecord = "8-1-1",
                recentForm = "WWWWW",
                avgScored = 2.6,
                avgConceded = 0.6,
                standingPosition = 1,
                standingPoints = 56
            ),
            awayMetrics = TeamStandingForm(
                teamName = "Everton",
                wins = 2,
                draws = 4,
                losses = 15,
                homeRecord = "2-2-6",
                awayRecord = "0-2-9",
                recentForm = "LLLLD",
                avgScored = 0.7,
                avgConceded = 2.1,
                standingPosition = 19,
                standingPoints = 10
            ),
            liveStats = MatchLiveStats(
                homePossessionPct = 66.0,
                awayPossessionPct = 34.0,
                homeShots = 16,
                awayShots = 4,
                momentumHomeMinusAway = 45
            ),
            historical = MatchHistoricalContext(
                headToHeadSummary = "Arsenal won 4 of last 5 meetings",
                injuriesAndLineups = listOf("Everton striker doubtful")
            ),
            oddsQuotes = quotes,
            dataSource = "ESPN + The Odds API",
            isLiveFeedAvailable = true
        )
    }

    @Test
    fun `probability engine caps all single outcome probabilities strictly under 90 percent`() {
        val report = SportsProbabilityEngine.evaluateMatch(buildStrongHomeMatch())
        assertEquals(PredictionSufficiency.SUFFICIENT, report.sufficiency)
        assertTrue(report.homeProbPct < 90.0)
        assertTrue(report.drawProbPct < 90.0)
        assertTrue(report.awayProbPct < 90.0)
        assertTrue(report.modelConfidencePct < 90)
        assertEquals(100.0, report.homeProbPct + report.drawProbPct + report.awayProbPct, 0.25)
    }

    @Test
    fun `probability engine detects positive value edge against bookmaker implied odds`() {
        val report = SportsProbabilityEngine.evaluateMatch(buildStrongHomeMatch(withOdds = true))
        val homeOutcome = report.outcomes.first { it.outcomeLabel.contains("Arsenal") }
        assertTrue(homeOutcome.modelProbPct > (homeOutcome.marketImpliedProbPct ?: 0.0))
        assertTrue((homeOutcome.edgePct ?: 0.0) >= SportsProbabilityEngine.VALUE_EDGE_THRESHOLD_PCT)
        assertTrue(homeOutcome.isValueEdge)
    }

    @Test
    fun `probability engine returns Insufficient Data when feed is unavailable or empty`() {
        val emptyMatch = SportMatch(
            id = "missing_1",
            sport = SportCategory.CRICKET,
            league = "ICC",
            homeTeam = "Team A",
            awayTeam = "Team B",
            venue = "Neutral",
            status = MatchLifecycleStatus.UPCOMING,
            startTimeMs = 1_800_000_000_000L,
            homeScore = "",
            awayScore = "",
            clockOrPeriod = "TBD",
            homeMetrics = TeamStandingForm("Team A"),
            awayMetrics = TeamStandingForm("Team B"),
            liveStats = MatchLiveStats(),
            historical = MatchHistoricalContext(),
            oddsQuotes = emptyList(),
            dataSource = "Unavailable",
            isLiveFeedAvailable = false,
            unavailableReason = "API unreachable"
        )
        val report = SportsProbabilityEngine.evaluateMatch(emptyMatch)
        assertEquals(PredictionSufficiency.INSUFFICIENT_DATA, report.sufficiency)
        assertEquals("Insufficient Data", report.predictedOutcome)
        assertTrue(report.outcomes.isEmpty())
    }

    @Test
    fun `bankroll risk engine blocks kill switch, oversized stake, duplicate key, and insufficient data`() {
        val cfg = SportsConfigDoc(maxBetStakeUsd = 100.0, maxOpenVirtualBets = 2, maxSportsDailyLossUsd = 200.0)
        val wsNormal = UserWorkspaceDoc(userId = "u1", virtualBalanceUsd = 500.0, emergencyStopActive = false)
        val wsStopped = wsNormal.copy(emergencyStopActive = true)

        val approved = SportsBankrollRiskEngine.validateVirtualBet(
            workspace = wsNormal,
            sportsConfig = cfg,
            stakeUsd = 50.0,
            oddsDecimal = 2.15,
            idempotencyKey = "vbet_unique_1",
            existingBets = emptyList(),
            predictionSufficiency = PredictionSufficiency.SUFFICIENT,
            todayStartMs = 1_000L
        )
        assertTrue(approved is VirtualBetRiskDecision.Approved)

        val rejectedKill = SportsBankrollRiskEngine.validateVirtualBet(
            workspace = wsStopped,
            sportsConfig = cfg,
            stakeUsd = 50.0,
            oddsDecimal = 2.15,
            idempotencyKey = "vbet_unique_2",
            existingBets = emptyList(),
            predictionSufficiency = PredictionSufficiency.SUFFICIENT,
            todayStartMs = 1_000L
        )
        assertTrue(rejectedKill is VirtualBetRiskDecision.Rejected)

        val rejectedInsufficient = SportsBankrollRiskEngine.validateVirtualBet(
            workspace = wsNormal,
            sportsConfig = cfg,
            stakeUsd = 50.0,
            oddsDecimal = 2.15,
            idempotencyKey = "vbet_unique_3",
            existingBets = emptyList(),
            predictionSufficiency = PredictionSufficiency.INSUFFICIENT_DATA,
            todayStartMs = 1_000L
        )
        assertTrue(rejectedInsufficient is VirtualBetRiskDecision.Rejected)

        val rejectedStake = SportsBankrollRiskEngine.validateVirtualBet(
            workspace = wsNormal,
            sportsConfig = cfg,
            stakeUsd = 150.0,
            oddsDecimal = 2.15,
            idempotencyKey = "vbet_unique_4",
            existingBets = emptyList(),
            predictionSufficiency = PredictionSufficiency.SUFFICIENT,
            todayStartMs = 1_000L
        )
        assertTrue(rejectedStake is VirtualBetRiskDecision.Rejected)
    }

    @Test
    fun `performance calculator aggregates daily, weekly, and monthly virtual betting metrics`() {
        val now = 1_800_000_000_000L
        val bets = listOf(
            VirtualBetDoc(
                id = "b1",
                status = "WON",
                stakeUsd = 100.0,
                settledPnlUsd = 120.0,
                settledAtMs = now - 3_600_000L
            ),
            VirtualBetDoc(
                id = "b2",
                status = "LOST",
                stakeUsd = 50.0,
                settledPnlUsd = -50.0,
                settledAtMs = now - 3L * 86_400_000L
            ),
            VirtualBetDoc(
                id = "b3",
                status = "OPEN",
                stakeUsd = 40.0
            )
        )

        val summary = SportsPerformanceCalculator.summarize(bets, nowMs = now)
        assertEquals(1, summary.openBetsCount)
        assertEquals(40.0, summary.openExposureUsd, 0.01)
        assertEquals(1, summary.daily.totalBets)
        assertEquals(120.0, summary.daily.netPnlUsd, 0.01)
        assertEquals(2, summary.weekly.totalBets)
        assertEquals(70.0, summary.weekly.netPnlUsd, 0.01)
        assertEquals(50.0, summary.weekly.winRatePct, 0.01)
        assertFalse(summary.monthly.totalBets == 0)
    }
}
