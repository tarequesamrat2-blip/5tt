package com.example.domain.sports

enum class SportCategory(
    val displayName: String,
    val code: String,
    val supportsDraw: Boolean
) {
    FOOTBALL("Football", "FOOTBALL", true),
    CRICKET("Cricket", "CRICKET", false),
    TENNIS("Tennis", "TENNIS", false),
    BASKETBALL("Basketball", "BASKETBALL", false),
    OTHER("Other Sports", "OTHER", false)
}

enum class MatchLifecycleStatus(val label: String) {
    LIVE("LIVE"),
    UPCOMING("UPCOMING"),
    FINISHED("FINAL")
}

enum class OddsProviderSource(
    val id: String,
    val displayName: String,
    val requiresApiKey: Boolean,
    val description: String
) {
    ESPN_PUBLIC(
        id = "ESPN_PUBLIC",
        displayName = "ESPN Public Feed & Pickcenter Odds",
        requiresApiKey = false,
        description = "Authorized public scoreboard, standings, match stats & Pickcenter lines."
    ),
    THE_ODDS_API(
        id = "THE_ODDS_API",
        displayName = "The Odds API (Multi-Bookmaker)",
        requiresApiKey = true,
        description = "Authorized cross-bookmaker decimal odds comparison & line movement (requires THE_ODDS_API_KEY)."
    ),
    API_SPORTS(
        id = "API_SPORTS",
        displayName = "API-Sports (Football / Basketball / Cricket)",
        requiresApiKey = true,
        description = "Authorized H2H, lineups, injuries & historical fixtures (requires API_SPORTS_KEY)."
    )
}

data class TeamStandingForm(
    val teamName: String,
    val wins: Int = 0,
    val draws: Int = 0,
    val losses: Int = 0,
    val homeRecord: String = "",
    val awayRecord: String = "",
    val recentForm: String = "",
    val avgScored: Double = 0.0,
    val avgConceded: Double = 0.0,
    val standingPosition: Int? = null,
    val standingPoints: Int? = null
) {
    val totalPlayed: Int get() = wins + draws + losses
    val hasHistoricalData: Boolean get() = totalPlayed >= 3 || recentForm.length >= 3
}

data class MatchLiveStats(
    val matchConditions: String = "",
    val homePossessionPct: Double? = null,
    val awayPossessionPct: Double? = null,
    val homeShots: Int? = null,
    val awayShots: Int? = null,
    val homeShotsOnTarget: Int? = null,
    val awayShotsOnTarget: Int? = null,
    val extraMetrics: Map<String, String> = emptyMap(),
    val momentumHomeMinusAway: Int = 0 // -100 (away dominant) .. +100 (home dominant)
)

data class MatchHistoricalContext(
    val headToHeadSummary: String = "",
    val recentMeetings: List<String> = emptyList(),
    val standingsNote: String = "",
    val injuriesAndLineups: List<String> = emptyList(),
    val scoringPatternNote: String = ""
)

data class OddsQuote(
    val providerName: String,
    val market: String,
    val outcomeLabel: String,
    val decimalOdds: Double,
    val impliedProbPct: Double,
    val timestampMs: Long,
    val previousOdds: Double? = null
) {
    val movementDelta: Double
        get() = if (previousOdds != null && previousOdds > 1.0) decimalOdds - previousOdds else 0.0
}

data class SportMatch(
    val id: String,
    val sport: SportCategory,
    val league: String,
    val homeTeam: String,
    val awayTeam: String,
    val venue: String,
    val status: MatchLifecycleStatus,
    val startTimeMs: Long,
    val homeScore: String,
    val awayScore: String,
    val clockOrPeriod: String,
    val homeMetrics: TeamStandingForm,
    val awayMetrics: TeamStandingForm,
    val liveStats: MatchLiveStats,
    val historical: MatchHistoricalContext,
    val oddsQuotes: List<OddsQuote>,
    val dataSource: String,
    val isLiveFeedAvailable: Boolean,
    val unavailableReason: String? = null
) {
    val title: String get() = "$homeTeam vs $awayTeam"
}

enum class PredictionSufficiency(val label: String) {
    SUFFICIENT("Sufficient Data"),
    INSUFFICIENT_DATA("Insufficient Data")
}

data class OutcomeProbability(
    val outcomeLabel: String,
    val modelProbPct: Double,
    val marketImpliedProbPct: Double?,
    val edgePct: Double?,
    val bestOddsDecimal: Double?,
    val bestProvider: String?,
    val isValueEdge: Boolean
)

data class SportPredictionReport(
    val matchId: String,
    val matchTitle: String,
    val sport: SportCategory,
    val league: String,
    val sufficiency: PredictionSufficiency,
    val predictedOutcome: String,
    val outcomes: List<OutcomeProbability>,
    val homeProbPct: Double,
    val drawProbPct: Double,
    val awayProbPct: Double,
    val modelConfidencePct: Int, // Distinct from outcome probability! Strictly < 90
    val uncertaintyPct: Double,
    val valueSummary: String,
    val reasoning: List<String>,
    val uncertaintyNote: String,
    val oddsProvider: String,
    val dataSource: String,
    val providerUsed: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class PeriodPerformanceSummary(
    val periodLabel: String,
    val totalBets: Int,
    val wonCount: Int,
    val lostCount: Int,
    val voidCount: Int,
    val totalStakedUsd: Double,
    val netPnlUsd: Double,
    val roiPct: Double,
    val winRatePct: Double
)

data class SportsPerformanceSummary(
    val openBetsCount: Int,
    val openExposureUsd: Double,
    val daily: PeriodPerformanceSummary,
    val weekly: PeriodPerformanceSummary,
    val monthly: PeriodPerformanceSummary,
    val allTimeNetPnlUsd: Double,
    val allTimeWinRatePct: Double
)
