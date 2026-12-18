package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.SportsConfigDoc
import com.example.data.SportsPredictionDoc
import com.example.data.UserWorkspaceDoc
import com.example.data.VirtualBetDoc
import com.example.domain.sports.OddsProviderSource
import com.example.domain.sports.SportMatch
import com.example.domain.sports.SportPredictionReport
import com.example.domain.sports.SportsPerformanceSummary
import com.example.ui.components.MetricTile
import com.example.ui.components.StatusPill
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

@Composable
fun OddsProvidersConfigCard(
    sportsConfig: SportsConfigDoc?,
    oddsApiKeyConfigured: Boolean,
    apiSportsKeyConfigured: Boolean,
    onSaveProviderConfig: (providers: List<String>, maxStake: Double, maxOpen: Long, maxDailyLoss: Double) -> Unit
) {
    val selectedList = remember(sportsConfig) {
        mutableStateListOf<String>().apply {
            addAll(sportsConfig?.selectedProviders ?: listOf(OddsProviderSource.ESPN_PUBLIC.id, OddsProviderSource.THE_ODDS_API.id))
        }
    }
    var maxStakeInput by remember(sportsConfig) {
        mutableStateOf((sportsConfig?.maxBetStakeUsd ?: 250.0).toInt().toString())
    }
    var maxOpenInput by remember(sportsConfig) {
        mutableStateOf((sportsConfig?.maxOpenVirtualBets ?: 6L).toString())
    }
    var maxLossInput by remember(sportsConfig) {
        mutableStateOf((sportsConfig?.maxSportsDailyLossUsd ?: 500.0).toInt().toString())
    }

    Surface(
        color = GraphiteSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Authorized Betting & Sports Data Providers", style = MaterialTheme.typography.titleMedium, color = ElectricCyan)
            Text(
                text = "Read-only authorized API integration. Never collects betting passwords, cookies, or bypasses 2FA/CAPTCHA.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )

            OddsProviderSource.entries.forEach { src ->
                val checked = src.id in selectedList
                val keyStatus = when (src) {
                    OddsProviderSource.ESPN_PUBLIC -> "Public (Ready)"
                    OddsProviderSource.THE_ODDS_API -> if (oddsApiKeyConfigured) "Key Configured" else "Optional Key Missing (THE_ODDS_API_KEY)"
                    OddsProviderSource.API_SPORTS -> if (apiSportsKeyConfigured) "Key Configured" else "Optional Key Missing (API_SPORTS_KEY)"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { isChecked ->
                            if (isChecked && src.id !in selectedList) selectedList.add(src.id)
                            else if (!isChecked && selectedList.size > 1) selectedList.remove(src.id)
                        }
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(src.displayName, style = MaterialTheme.typography.labelLarge)
                        Text("${src.description} • Status: $keyStatus", style = MonoTextStyles.Caption, color = TextSecondary)
                    }
                }
            }

            Text("Virtual Bankroll Risk Limits", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = maxStakeInput,
                    onValueChange = { maxStakeInput = it },
                    label = { Text("Max Stake ($)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = maxOpenInput,
                    onValueChange = { maxOpenInput = it },
                    label = { Text("Max Open") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = maxLossInput,
                    onValueChange = { maxLossInput = it },
                    label = { Text("Daily Cap ($)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Button(
                onClick = {
                    onSaveProviderConfig(
                        selectedList.toList(),
                        (maxStakeInput.toDoubleOrNull() ?: 250.0).coerceIn(1.0, 100_000.0),
                        (maxOpenInput.toLongOrNull() ?: 6L).coerceIn(1L, 50L),
                        (maxLossInput.toDoubleOrNull() ?: 500.0).coerceIn(10.0, 100_000.0)
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBlack),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("save_sports_config_button")
            ) {
                Text("Save Providers & Bankroll Rules", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun OddsComparisonCard(match: SportMatch?) {
    Surface(
        color = GraphiteSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = match?.let { "Odds Comparison & Line Movement (${it.title})" } ?: "Odds Comparison",
                style = MaterialTheme.typography.titleMedium
            )
            if (match == null) {
                Text("Select a match to inspect available betting markets and odds changes.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            } else if (match.oddsQuotes.isEmpty()) {
                Text(
                    text = "Odds Unavailable — No authorized odds lines were returned for this match. Configure THE_ODDS_API_KEY in Secrets to enable multi-bookmaker comparison.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WarningAmber
                )
            } else {
                match.oddsQuotes.forEach { quote ->
                    Surface(color = SlateCard, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${quote.outcomeLabel} (${quote.market})", style = MaterialTheme.typography.labelLarge)
                                Text(quote.providerName, style = MonoTextStyles.Caption, color = TextSecondary)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                val deltaStr = when {
                                    quote.movementDelta > 0.005 -> " ▲+${"%.2f".format(quote.movementDelta)}"
                                    quote.movementDelta < -0.005 -> " ▼${"%.2f".format(quote.movementDelta)}"
                                    else -> ""
                                }
                                Text(
                                    text = "${"%.2f".format(quote.decimalOdds)}$deltaStr",
                                    style = MonoTextStyles.DataValue,
                                    color = ElectricCyan
                                )
                                Text("Implied ${"%.1f".format(quote.impliedProbPct)}%", style = MonoTextStyles.Caption, color = TextSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VirtualBettingSimulatorCard(
    match: SportMatch?,
    prediction: SportPredictionReport?,
    workspace: UserWorkspaceDoc?,
    sportsConfig: SportsConfigDoc?,
    onPlaceVirtualBet: (match: SportMatch, market: String, outcome: String, provider: String, odds: Double, stakeUsd: Double) -> Unit
) {
    val defaultOutcome = match?.let { "${it.homeTeam} Win" } ?: "Home Win"
    var selectedOutcome by remember(match?.id) { mutableStateOf(defaultOutcome) }
    var stakeInput by remember { mutableStateOf("50") }
    var oddsInput by remember(match?.id, selectedOutcome) {
        val matchingQuote = match?.oddsQuotes?.firstOrNull {
            it.outcomeLabel.contains(selectedOutcome, ignoreCase = true)
        }
        mutableStateOf(matchingQuote?.let { "%.2f".format(it.decimalOdds) } ?: "2.00")
    }

    Surface(
        color = GraphiteSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Virtual Betting Simulator", style = MaterialTheme.typography.titleMedium, color = ElectricCyan)
                StatusPill("VIRTUAL USD: $${"%,.2f".format(workspace?.virtualBalanceUsd ?: 10_000.0)}", ElectricCyan)
            }
            Text(
                text = "Paper simulation only (Max Stake $${"%.0f".format(sportsConfig?.maxBetStakeUsd ?: 250.0)}). No real-money deposits or automated bookmaker orders.",
                style = MonoTextStyles.Caption,
                color = TextSecondary
            )

            if (match == null) {
                Text("Select a match on the Matches tab to place a simulated virtual bet.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            } else {
                Text("Fixture: ${match.title}", style = MaterialTheme.typography.titleSmall)
                val choices = buildList {
                    add("${match.homeTeam} Win")
                    if (match.sport.supportsDraw) add("Draw")
                    add("${match.awayTeam} Win")
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    choices.forEach { choice ->
                        FilterChip(
                            selected = selectedOutcome == choice,
                            onClick = { selectedOutcome = choice },
                            label = { Text(choice) }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = stakeInput,
                        onValueChange = { stakeInput = it },
                        label = { Text("Virtual Stake ($)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = oddsInput,
                        onValueChange = { oddsInput = it },
                        label = { Text("Decimal Odds") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                val stakeVal = stakeInput.toDoubleOrNull() ?: 0.0
                val oddsVal = oddsInput.toDoubleOrNull() ?: 0.0
                var betInputError by remember(match.id) { mutableStateOf<String?>(null) }
                val potReturn = if (stakeVal > 0 && oddsVal > 1.0) stakeVal * oddsVal else 0.0
                Text(
                    text = "Potential Virtual Return: $${"%.2f".format(potReturn)} (Net +$${"%.2f".format((potReturn - stakeVal).coerceAtLeast(0.0))})",
                    style = MonoTextStyles.DataValue,
                    color = ProfitEmerald
                )
                betInputError?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = LossCrimson)
                }

                val provName = match.oddsQuotes.firstOrNull {
                    it.outcomeLabel.contains(selectedOutcome, ignoreCase = true)
                }?.providerName ?: "Simulated Fair Line"

                Button(
                    onClick = {
                        when {
                            stakeVal <= 0.0 -> betInputError = "Enter a valid Virtual Stake greater than $0."
                            oddsVal <= 1.01 -> betInputError = "Enter Decimal Odds greater than 1.01."
                            else -> {
                                betInputError = null
                                onPlaceVirtualBet(
                                    match,
                                    "Moneyline / 1X2",
                                    selectedOutcome,
                                    provName,
                                    oddsVal,
                                    stakeVal
                                )
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ProfitEmerald, contentColor = ObsidianBlack),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("place_virtual_bet_button")
                ) {
                    Text("Place Simulated Virtual Bet", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun SportsPerformanceReportsCard(
    performance: SportsPerformanceSummary,
    virtualBets: List<VirtualBetDoc>,
    onSettleVirtualBet: (bet: VirtualBetDoc, outcomeStatus: String) -> Unit
) {
    Surface(
        color = GraphiteSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Daily / Weekly / Monthly Virtual Reports", style = MaterialTheme.typography.titleMedium)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                MetricTile(
                    title = "Daily Net",
                    value = "$${"%.2f".format(performance.daily.netPnlUsd)}",
                    valueColor = if (performance.daily.netPnlUsd >= 0) ProfitEmerald else LossCrimson,
                    subtitle = "${performance.daily.wonCount}W-${performance.daily.lostCount}L",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    title = "Weekly Net",
                    value = "$${"%.2f".format(performance.weekly.netPnlUsd)}",
                    valueColor = if (performance.weekly.netPnlUsd >= 0) ProfitEmerald else LossCrimson,
                    subtitle = "ROI ${"%.1f".format(performance.weekly.roiPct)}%",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    title = "Monthly Net",
                    value = "$${"%.2f".format(performance.monthly.netPnlUsd)}",
                    valueColor = if (performance.monthly.netPnlUsd >= 0) ProfitEmerald else LossCrimson,
                    subtitle = "Win ${"%.0f".format(performance.monthly.winRatePct)}%",
                    modifier = Modifier.weight(1f)
                )
            }

            if (virtualBets.isEmpty()) {
                Text("No simulated bets placed yet.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            } else {
                Text("Virtual Betting Ledger (${virtualBets.size})", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
                virtualBets.take(15).forEach { bet ->
                    Surface(color = SlateCard, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(bet.matchTitle, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                                val badgeColor = when (bet.status) {
                                    "WON" -> ProfitEmerald
                                    "LOST" -> LossCrimson
                                    "VOID" -> WarningAmber
                                    else -> ElectricCyan
                                }
                                StatusPill(bet.status, badgeColor)
                            }
                            Text(
                                "${bet.selectedOutcome} @ ${"%.2f".format(bet.oddsDecimal)} • Stake $${"%.2f".format(bet.stakeUsd)} • Ret $${"%.2f".format(bet.potentialReturnUsd)}",
                                style = MonoTextStyles.Caption,
                                color = TextSecondary
                            )
                            if (bet.status == "OPEN") {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { onSettleVirtualBet(bet, "WON") }, modifier = Modifier.weight(1f).height(48.dp)) {
                                        Text("Mark Won", color = ProfitEmerald)
                                    }
                                    OutlinedButton(onClick = { onSettleVirtualBet(bet, "LOST") }, modifier = Modifier.weight(1f).height(48.dp)) {
                                        Text("Mark Lost", color = LossCrimson)
                                    }
                                    OutlinedButton(onClick = { onSettleVirtualBet(bet, "VOID") }, modifier = Modifier.height(48.dp)) {
                                        Text("Void")
                                    }
                                }
                            } else {
                                Text(
                                    "Settled P/L: ${if (bet.settledPnlUsd >= 0) "+" else ""}$${"%.2f".format(bet.settledPnlUsd)}",
                                    style = MonoTextStyles.DataValue,
                                    color = if (bet.settledPnlUsd >= 0) ProfitEmerald else LossCrimson
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PredictionHistoryCard(predictions: List<SportsPredictionDoc>) {
    Surface(
        color = GraphiteSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Saved AI Sports Predictions (${predictions.size})", style = MaterialTheme.typography.titleMedium)
            if (predictions.isEmpty()) {
                Text("No saved sports predictions yet.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            } else {
                predictions.take(10).forEach { pred ->
                    Surface(color = SlateCard, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${pred.matchTitle} (${pred.sport})", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                                Text("Conf ${pred.modelConfidencePct}%", style = MonoTextStyles.Caption, color = ElectricCyan)
                            }
                            Text(
                                "Pick: ${pred.predictedOutcome} | H:${"%.0f".format(pred.homeProbPct)}% D:${"%.0f".format(pred.drawProbPct)}% A:${"%.0f".format(pred.awayProbPct)}%",
                                style = MonoTextStyles.Caption,
                                color = Color.White
                            )
                            Text(pred.valueSummary, style = MonoTextStyles.Caption, color = TextSecondary)
                        }
                    }
                }
            }
        }
    }
}
