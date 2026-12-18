package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.SportsConfigDoc
import com.example.data.SportsFeedState
import com.example.data.SportsPredictionDoc
import com.example.data.UserWorkspaceDoc
import com.example.data.VirtualBetDoc
import com.example.domain.sports.MatchLifecycleStatus
import com.example.domain.sports.PredictionSufficiency
import com.example.domain.sports.SportCategory
import com.example.domain.sports.SportMatch
import com.example.domain.sports.SportPredictionReport
import com.example.domain.sports.SportsPerformanceSummary
import com.example.ui.SportsUiState
import com.example.ui.components.SimulationSafetyStrip
import com.example.ui.components.StatusPill
import com.example.ui.theme.CobaltBlue
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GraphiteSurface
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.MonoTextStyles
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SlateCard
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SportsAiScreen(
    uiState: SportsUiState,
    workspace: UserWorkspaceDoc?,
    sportsConfig: SportsConfigDoc?,
    predictions: List<SportsPredictionDoc>,
    virtualBets: List<VirtualBetDoc>,
    performance: SportsPerformanceSummary,
    onSelectSport: (SportCategory) -> Unit,
    onSelectMatch: (SportMatch) -> Unit,
    onRefreshFeed: () -> Unit,
    onToggleLivePolling: () -> Unit,
    onRunPrediction: () -> Unit,
    onPlaceVirtualBet: (match: SportMatch, market: String, outcome: String, provider: String, odds: Double, stakeUsd: Double) -> Unit,
    onSettleVirtualBet: (bet: VirtualBetDoc, outcomeStatus: String) -> Unit,
    onSaveProviderConfig: (providers: List<String>, maxStake: Double, maxOpen: Long, maxDailyLoss: Double) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedSection by remember { mutableIntStateOf(0) }
    val sections = listOf("Matches", "AI Analysis", "Odds & Feeds", "Virtual Bets")

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBlack)
            .testTag("sports_lazy_column"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SimulationSafetyStrip(
                text = "SPORTS RESEARCH & VIRTUAL SIMULATOR • No Real-Money Betting • Max Certainty < 90%",
                isEmergencyStop = workspace?.emergencyStopActive == true
            )
        }

        // Header + Feed Status + Refresh
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Sports AI Intelligence", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = uiState.feedStatusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = when (uiState.feedState) {
                            SportsFeedState.LIVE_CONNECTED -> ProfitEmerald
                            SportsFeedState.PARTIAL_FEED -> WarningAmber
                            SportsFeedState.UNAVAILABLE -> LossCrimson
                        }
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onToggleLivePolling, modifier = Modifier.testTag("sports_live_toggle")) {
                        Icon(
                            imageVector = Icons.Filled.Sync,
                            contentDescription = "Toggle Live Refresh",
                            tint = if (uiState.liveAutoRefresh) ElectricCyan else TextSecondary
                        )
                    }
                    IconButton(onClick = onRefreshFeed, modifier = Modifier.testTag("sports_refresh_button")) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Refresh Sports Feed",
                            tint = ElectricCyan
                        )
                    }
                }
            }
        }

        // Sport Category Selector
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SportCategory.entries) { sport ->
                    FilterChip(
                        selected = uiState.selectedSport == sport,
                        onClick = { onSelectSport(sport) },
                        label = { Text(sport.displayName) },
                        modifier = Modifier.testTag("sport_chip_${sport.code.lowercase()}")
                    )
                }
            }
        }

        // Section Switcher
        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                sections.forEachIndexed { idx, label ->
                    FilterChip(
                        selected = selectedSection == idx,
                        onClick = { selectedSection = idx },
                        label = { Text(label) },
                        modifier = Modifier.testTag("sports_section_$idx")
                    )
                }
            }
        }

        if (uiState.isFeedLoading) {
            item {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = ElectricCyan)
            }
        }

        when (selectedSection) {
            0 -> {
                // LIVE & UPCOMING MATCHES + STANDINGS
                val live = uiState.matches.filter { it.status == MatchLifecycleStatus.LIVE }
                val upcoming = uiState.matches.filter { it.status != MatchLifecycleStatus.LIVE }

                if (uiState.matches.isEmpty() && !uiState.isFeedLoading) {
                    item {
                        UnavailableFeedCard(
                            sportName = uiState.selectedSport.displayName,
                            message = uiState.feedStatusMessage
                        )
                    }
                } else {
                    if (live.isNotEmpty()) {
                        item {
                            Text("Live Matches (${live.size})", style = MaterialTheme.typography.titleMedium, color = ProfitEmerald)
                        }
                        items(live, key = { "live_${it.id}" }) { match ->
                            MatchListCard(
                                match = match,
                                isSelected = uiState.selectedMatch?.id == match.id,
                                onClick = {
                                    onSelectMatch(match)
                                    selectedSection = 1
                                }
                            )
                        }
                    }

                    if (upcoming.isNotEmpty()) {
                        item {
                            Text("Upcoming & Recent (${upcoming.size})", style = MaterialTheme.typography.titleMedium)
                        }
                        items(upcoming, key = { "up_${it.id}" }) { match ->
                            MatchListCard(
                                match = match,
                                isSelected = uiState.selectedMatch?.id == match.id,
                                onClick = {
                                    onSelectMatch(match)
                                    selectedSection = 1
                                }
                            )
                        }
                    }

                    if (uiState.standingsRows.isNotEmpty()) {
                        item {
                            StandingsSummaryCard(
                                leagueTitle = "${uiState.selectedSport.displayName} Standings",
                                rows = uiState.standingsRows
                            )
                        }
                    }
                }
            }

            1 -> {
                // MATCH ANALYSIS, HISTORICAL STATS & AI PREDICTION ENGINE
                val activeError = uiState.aiErrorMessage
                if (!activeError.isNullOrBlank()) {
                    item {
                        Surface(
                            color = LossCrimson.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, LossCrimson, RoundedCornerShape(12.dp))
                                .testTag("sports_ai_error_card")
                        ) {
                            Text(
                                text = "AI Service Error: $activeError",
                                style = MaterialTheme.typography.bodySmall,
                                color = LossCrimson,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }

                val match = uiState.selectedMatch
                if (match == null) {
                    item {
                        UnavailableFeedCard(
                            sportName = uiState.selectedSport.displayName,
                            message = "Select a live or upcoming match from the Matches tab to inspect statistics and run calibrated AI prediction."
                        )
                    }
                } else {
                    item {
                        MatchDetailAnalysisCard(
                            match = match,
                            isPredicting = uiState.isPredicting,
                            onRunPrediction = onRunPrediction,
                            onOpenSimulator = { selectedSection = 3 }
                        )
                    }

                    val activePrediction = uiState.currentPrediction?.takeIf { it.matchId == match.id }
                    if (activePrediction != null) {
                        item {
                            AiPredictionResultCard(report = activePrediction)
                        }
                    }
                }
            }

            2 -> {
                // AUTHORIZED BETTING PROVIDERS & MULTI-PROVIDER ODDS COMPARISON
                item {
                    OddsProvidersConfigCard(
                        sportsConfig = sportsConfig,
                        oddsApiKeyConfigured = uiState.oddsApiKeyConfigured,
                        apiSportsKeyConfigured = uiState.apiSportsKeyConfigured,
                        onSaveProviderConfig = onSaveProviderConfig
                    )
                }
                item {
                    OddsComparisonCard(match = uiState.selectedMatch)
                }
            }

            3 -> {
                // VIRTUAL BETTING SIMULATOR, PERFORMANCE REPORTS & PREDICTION HISTORY
                item {
                    VirtualBettingSimulatorCard(
                        match = uiState.selectedMatch,
                        prediction = uiState.currentPrediction,
                        workspace = workspace,
                        sportsConfig = sportsConfig,
                        onPlaceVirtualBet = onPlaceVirtualBet
                    )
                }
                item {
                    SportsPerformanceReportsCard(
                        performance = performance,
                        virtualBets = virtualBets,
                        onSettleVirtualBet = onSettleVirtualBet
                    )
                }
                item {
                    PredictionHistoryCard(predictions = predictions)
                }
            }
        }
    }
}

@Composable
private fun UnavailableFeedCard(sportName: String, message: String) {
    Surface(
        color = GraphiteSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, WarningAmber.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.SportsScore, contentDescription = null, tint = WarningAmber)
                Text("$sportName Live Data Status", style = MaterialTheme.typography.titleMedium, color = WarningAmber)
            }
            Text(message, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Text(
                text = "Insufficient Data — Nexus AI never fabricates match fixtures, scores, or betting odds when authorized APIs return empty.",
                style = MonoTextStyles.Caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MatchListCard(
    match: SportMatch,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val borderColor = if (isSelected) ElectricCyan else HairlineBorder
    Surface(
        color = GraphiteSurface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("match_card_${match.id}")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(match.league, style = MonoTextStyles.Caption, color = ElectricCyan)
                val pillColor = when (match.status) {
                    MatchLifecycleStatus.LIVE -> ProfitEmerald
                    MatchLifecycleStatus.UPCOMING -> CobaltBlue
                    MatchLifecycleStatus.FINISHED -> TextSecondary
                }
                StatusPill(label = "${match.status.label} • ${match.clockOrPeriod}", accentColor = pillColor)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(match.homeTeam, style = MaterialTheme.typography.titleSmall)
                    if (match.homeMetrics.recentForm.isNotBlank()) {
                        Text("Form: ${match.homeMetrics.recentForm} (${match.homeMetrics.wins}W-${match.homeMetrics.draws}D-${match.homeMetrics.losses}L)", style = MonoTextStyles.Caption, color = TextSecondary)
                    }
                }
                if (match.homeScore.isNotBlank() || match.awayScore.isNotBlank()) {
                    Text(
                        text = "${match.homeScore.ifBlank { "0" }} : ${match.awayScore.ifBlank { "0" }}",
                        style = MonoTextStyles.HeroBalance.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize),
                        color = ElectricCyan
                    )
                } else {
                    Text("vs", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text(match.awayTeam, style = MaterialTheme.typography.titleSmall)
                    if (match.awayMetrics.recentForm.isNotBlank()) {
                        Text("Form: ${match.awayMetrics.recentForm} (${match.awayMetrics.wins}W-${match.awayMetrics.draws}D-${match.awayMetrics.losses}L)", style = MonoTextStyles.Caption, color = TextSecondary)
                    }
                }
            }

            val bestOddsText = if (match.oddsQuotes.isNotEmpty()) {
                "Odds: " + match.oddsQuotes.take(3).joinToString(" | ") { "${it.outcomeLabel.take(10)} ${"%.2f".format(it.decimalOdds)}" }
            } else {
                "Odds: Unavailable (authorized feed has no lines)"
            }
            Text(bestOddsText, style = MonoTextStyles.Caption, color = TextSecondary)
        }
    }
}

@Composable
private fun StandingsSummaryCard(leagueTitle: String, rows: List<String>) {
    Surface(
        color = GraphiteSurface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(leagueTitle, style = MaterialTheme.typography.titleSmall, color = ElectricCyan)
            rows.forEach { row ->
                Text(row, style = MonoTextStyles.Caption, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun MatchDetailAnalysisCard(
    match: SportMatch,
    isPredicting: Boolean,
    onRunPrediction: () -> Unit,
    onOpenSimulator: () -> Unit
) {
    Surface(
        color = GraphiteSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${match.sport.displayName} • ${match.league}", style = MonoTextStyles.Caption, color = ElectricCyan)
                Text(match.dataSource, style = MonoTextStyles.Caption, color = TextSecondary)
            }
            Text(match.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                text = "Status: ${match.status.label} (${match.clockOrPeriod}) • Conditions: ${match.liveStats.matchConditions.ifBlank { "Unavailable" }}",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )

            // Live Stats & Momentum
            Surface(color = SlateCard, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Live Stats & Momentum", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
                    if (match.liveStats.homePossessionPct != null || match.liveStats.homeShots != null) {
                        Text(
                            "Possession: ${match.liveStats.homePossessionPct ?: "-"}% vs ${match.liveStats.awayPossessionPct ?: "-"}% • " +
                                "Shots: ${match.liveStats.homeShots ?: "-"} vs ${match.liveStats.awayShots ?: "-"} (On Target: ${match.liveStats.homeShotsOnTarget ?: "-"} vs ${match.liveStats.awayShotsOnTarget ?: "-"})",
                            style = MonoTextStyles.Caption
                        )
                    } else {
                        Text("Detailed live boxscore stats not yet published by feed.", style = MonoTextStyles.Caption, color = TextSecondary)
                    }
                    Text(
                        "Momentum Index (Home - Away): ${match.liveStats.momentumHomeMinusAway} (-100..+100)",
                        style = MonoTextStyles.Caption,
                        color = if (match.liveStats.momentumHomeMinusAway >= 0) ProfitEmerald else WarningAmber
                    )
                }
            }

            // Historical & Form Analysis
            Surface(color = SlateCard, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Historical Form, Home/Away & H2H", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
                    Text(
                        "${match.homeTeam}: ${match.homeMetrics.wins}W-${match.homeMetrics.draws}D-${match.homeMetrics.losses}L (Home: ${match.homeMetrics.homeRecord.ifBlank { "N/A" }}, Form: ${match.homeMetrics.recentForm.ifBlank { "N/A" }})",
                        style = MonoTextStyles.Caption
                    )
                    Text(
                        "${match.awayTeam}: ${match.awayMetrics.wins}W-${match.awayMetrics.draws}D-${match.awayMetrics.losses}L (Away: ${match.awayMetrics.awayRecord.ifBlank { "N/A" }}, Form: ${match.awayMetrics.recentForm.ifBlank { "N/A" }})",
                        style = MonoTextStyles.Caption
                    )
                    if (match.historical.recentMeetings.isNotEmpty()) {
                        Text("H2H Recent: ${match.historical.recentMeetings.joinToString(" | ")}", style = MonoTextStyles.Caption, color = TextSecondary)
                    }
                    if (match.historical.injuriesAndLineups.isNotEmpty()) {
                        Text("Injuries/Lineup Notes: ${match.historical.injuriesAndLineups.joinToString(" • ")}", style = MonoTextStyles.Caption, color = WarningAmber)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onRunPrediction,
                    enabled = !isPredicting,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBlack),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("run_sports_prediction_button")
                ) {
                    if (isPredicting) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = ObsidianBlack, strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Filled.Psychology, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(" Run AI Prediction", fontWeight = FontWeight.Bold)
                    }
                }
                Button(
                    onClick = onOpenSimulator,
                    colors = ButtonDefaults.buttonColors(containerColor = SlateCard, contentColor = ElectricCyan),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("open_virtual_bet_tab_button")
                ) {
                    Icon(Icons.Filled.Analytics, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(" Sim Bet")
                }
            }
        }
    }
}

@Composable
private fun AiPredictionResultCard(report: SportPredictionReport) {
    val isInsufficient = report.sufficiency == PredictionSufficiency.INSUFFICIENT_DATA
    Surface(
        color = GraphiteSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, if (isInsufficient) WarningAmber else ProfitEmerald, RoundedCornerShape(16.dp))
            .testTag("sports_prediction_result_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isInsufficient) "Insufficient Data" else "AI Prediction: ${report.predictedOutcome}",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isInsufficient) WarningAmber else ProfitEmerald
                )
                StatusPill(
                    label = "Model Conf ${report.modelConfidencePct}% • Unc ${"%.0f".format(report.uncertaintyPct)}%",
                    accentColor = ElectricCyan
                )
            }

            if (!isInsufficient) {
                report.outcomes.forEach { outcome ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(outcome.outcomeLabel, style = MaterialTheme.typography.bodySmall)
                            val edgeText = outcome.edgePct?.let { e ->
                                " | Market ${"%.1f".format(outcome.marketImpliedProbPct)}% | Edge ${if (e >= 0) "+" else ""}${"%.1f".format(e)}%"
                            } ?: ""
                            Text(
                                text = "Prob ${"%.1f".format(outcome.modelProbPct)}%$edgeText",
                                style = MonoTextStyles.Caption,
                                color = if (outcome.isValueEdge) ProfitEmerald else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(SlateCard)
                        ) {
                            LinearProgressIndicator(
                                progress = { (outcome.modelProbPct / 100.0).toFloat().coerceIn(0f, 0.89f) },
                                color = if (outcome.isValueEdge) ProfitEmerald else ElectricCyan,
                                trackColor = SlateCard,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }

            Text(report.valueSummary, style = MaterialTheme.typography.bodySmall, color = ElectricCyan)
            report.reasoning.forEach { reason ->
                Text("• $reason", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            }
            Text(
                text = "${report.uncertaintyNote} (${report.providerUsed})",
                style = MonoTextStyles.Caption,
                color = TextSecondary
            )
        }
    }
}
