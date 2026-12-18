package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AiAnalysisDoc
import com.example.data.AuditLogDoc
import com.example.data.PriceAlertDoc
import com.example.data.SimulatedOrderDoc
import com.example.data.UserWorkspaceDoc
import com.example.data.WebSocketState
import com.example.domain.MarketAsset
import com.example.domain.MarketDataStatus
import com.example.domain.PortfolioAnalytics
import com.example.domain.SupportedMarkets
import com.example.domain.sports.SportsPerformanceSummary
import com.example.ui.AiServiceStatus
import com.example.ui.EngineActivityState
import com.example.ui.NexusUiState
import com.example.ui.components.EquityCurveChart
import com.example.ui.components.MetricTile
import com.example.ui.components.SimulationSafetyStrip
import com.example.ui.components.StatusPill
import com.example.ui.i18n.AppLocalizedStrings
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    strings: AppLocalizedStrings,
    uiState: NexusUiState,
    wsState: WebSocketState,
    workspace: UserWorkspaceDoc?,
    analytics: PortfolioAnalytics,
    orders: List<SimulatedOrderDoc>,
    latestAnalysis: AiAnalysisDoc?,
    auditLogs: List<AuditLogDoc>,
    onStartPaperAuto: () -> Unit,
    onStopEngine: () -> Unit,
    onEmergencyStop: () -> Unit,
    onDepositVirtual: (Double) -> Unit,
    onNavigateToAiEngine: () -> Unit,
    sportsPerformance: SportsPerformanceSummary? = null,
    onNavigateToSportsAi: (() -> Unit)? = null,
    priceAlerts: List<PriceAlertDoc> = emptyList(),
    onSelectWatchlistAsset: (MarketAsset) -> Unit = {},
    onToggleLiveMonitoring: () -> Unit = {},
    onRefreshWatchlist: () -> Unit = {},
    onStartAiService: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isEmergency = workspace?.emergencyStopActive == true
    val isAutoRunning = uiState.engineState == EngineActivityState.PAPER_AUTO
    val openOrders = orders.filter { it.status == "OPEN" }

    val tzId = workspace?.timezone?.ifBlank { "Asia/Dhaka" } ?: "Asia/Dhaka"
    val timeFmt = remember(tzId) {
        SimpleDateFormat("HH:mm:ss z", Locale.US).apply {
            timeZone = TimeZone.getTimeZone(tzId)
        }
    }
    val lastUpdateText = if (uiState.lastSuccessfulUpdateMs > 0L) {
        "Last Update: ${timeFmt.format(Date(uiState.lastSuccessfulUpdateMs))}"
    } else {
        "Last Update: Waiting for feed"
    }

    val watchedSymbols = workspace?.watchlistSymbols?.takeIf { it.isNotEmpty() }
        ?: listOf("BTC/USDT", "ETH/USDT", "SOL/USDT", "EUR/USD", "GBP/USD", "USD/JPY")

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBlack)
            .testTag("home_lazy_column"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SimulationSafetyStrip(
                text = strings.simulationBanner,
                isEmergencyStop = isEmergency
            )
        }

        // Virtual Portfolio Hero Card
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, HairlineBorder, RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF0E1B2E), GraphiteSurface)
                            )
                        )
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = strings.virtualBalanceLabel,
                            style = MaterialTheme.typography.titleSmall,
                            color = TextSecondary
                        )
                        StatusPill(label = "VIRTUAL USD", accentColor = ElectricCyan)
                    }

                    Text(
                        text = "$${"%,.2f".format(analytics.currentVirtualBalanceUsd)}",
                        style = MonoTextStyles.HeroBalance,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.testTag("virtual_balance_text")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val todayColor = if (analytics.todayRealizedPnlUsd >= 0.0) ProfitEmerald else LossCrimson
                        val totalColor = if (analytics.realizedPnlUsd >= 0.0) ProfitEmerald else LossCrimson
                        Column(modifier = Modifier.weight(1f)) {
                            Text(strings.todayPnlLabel, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            Text(
                                text = "${if (analytics.todayRealizedPnlUsd >= 0) "+" else ""}$${"%.2f".format(analytics.todayRealizedPnlUsd)}",
                                style = MonoTextStyles.DataValue,
                                color = todayColor
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(strings.totalPnlLabel, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            Text(
                                text = "${if (analytics.realizedPnlUsd >= 0) "+" else ""}$${"%.2f".format(analytics.realizedPnlUsd)}",
                                style = MonoTextStyles.DataValue,
                                color = totalColor
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Unrealized", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            val unColor = if (analytics.unrealizedPnlUsd >= 0.0) ProfitEmerald else LossCrimson
                            Text(
                                text = "${if (analytics.unrealizedPnlUsd >= 0) "+" else ""}$${"%.2f".format(analytics.unrealizedPnlUsd)}",
                                style = MonoTextStyles.DataValue,
                                color = unColor
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { if (isAutoRunning) onStopEngine() else onStartPaperAuto() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isAutoRunning) LossCrimson else ElectricCyan,
                                contentColor = if (isAutoRunning) Color.White else ObsidianBlack
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("quick_paper_toggle_button")
                        ) {
                            Icon(
                                imageVector = if (isAutoRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = if (isAutoRunning) " Stop Paper Bot" else " Start Paper Bot",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = { onDepositVirtual(1000.0) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("virtual_topup_button")
                        ) {
                            Icon(Icons.Filled.AddCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(" +$1K Sim", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        // Real AI Service Initialization & Connectivity Card
        item {
            val aiStatusColor = when (uiState.aiServiceStatus) {
                AiServiceStatus.STARTED -> ProfitEmerald
                AiServiceStatus.INITIALIZING -> ElectricCyan
                AiServiceStatus.ERROR -> LossCrimson
                AiServiceStatus.NOT_INITIALIZED -> WarningAmber
            }
            Surface(
                color = GraphiteSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, aiStatusColor.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                    .testTag("home_ai_service_card")
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Gemini AI Engine", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = uiState.aiServiceStatusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (uiState.aiServiceStatus == AiServiceStatus.ERROR) LossCrimson else TextSecondary
                            )
                        }
                        StatusPill(
                            label = uiState.aiServiceStatus.label,
                            accentColor = aiStatusColor
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onStartAiService,
                            enabled = !uiState.isAiStarting,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (uiState.aiServiceStatus == AiServiceStatus.STARTED) SlateCard else ElectricCyan,
                                contentColor = if (uiState.aiServiceStatus == AiServiceStatus.STARTED) ElectricCyan else ObsidianBlack
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("home_start_ai_button")
                        ) {
                            Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when (uiState.aiServiceStatus) {
                                    AiServiceStatus.INITIALIZING -> "Starting AI..."
                                    AiServiceStatus.STARTED -> "Re-Verify AI"
                                    AiServiceStatus.ERROR -> "Retry Start AI"
                                    AiServiceStatus.NOT_INITIALIZED -> "Start AI"
                                },
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        OutlinedButton(
                            onClick = onNavigateToAiEngine,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("AI Terminal", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        // Core KPI Grid
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    title = strings.openPositionsLabel,
                    value = "${openOrders.size}",
                    subtitle = "Max ${workspace?.maxOpenPositions ?: 5}",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    title = strings.completedTradesLabel,
                    value = "${analytics.totalClosedTrades}",
                    subtitle = "Fees $${"%.2f".format(analytics.totalFeesUsd)}",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    title = strings.winRateLabel,
                    value = "${"%.1f".format(analytics.winRatePct)}%",
                    valueColor = if (analytics.winRatePct >= 50.0) ProfitEmerald else MaterialTheme.colorScheme.onSurface,
                    subtitle = "PF ${"%.2f".format(analytics.profitFactor)}",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Live Watchlist Strip
        item {
            Surface(
                color = GraphiteSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                    .testTag("home_watchlist_card")
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Live Market Watchlist (${watchedSymbols.size})", style = MaterialTheme.typography.titleMedium)
                        IconButton(onClick = onRefreshWatchlist, modifier = Modifier.testTag("refresh_watchlist_button")) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh watchlist", tint = ElectricCyan)
                        }
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(watchedSymbols, key = { it }) { sym ->
                            val asset = SupportedMarkets.bySymbol(sym)
                            val quote = uiState.watchlistQuotes[asset.symbol]
                            val fallbackPrice = uiState.livePrices[asset.symbol]
                            val price = quote?.lastPrice ?: fallbackPrice ?: 0.0
                            val chg = quote?.changePct ?: 0.0
                            val selected = uiState.selectedAsset.symbol == asset.symbol

                            Surface(
                                color = SlateCard,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .widthIn(min = 136.dp)
                                    .border(
                                        1.dp,
                                        if (selected) ElectricCyan else HairlineBorder,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .clickable {
                                        onSelectWatchlistAsset(asset)
                                        onNavigateToAiEngine()
                                    }
                                    .testTag("watchlist_item_${asset.symbol}")
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(asset.symbol, style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
                                    Text(
                                        text = if (price > 0.0) "%.${asset.pipPrecision}f".format(price) else "Unavailable",
                                        style = MonoTextStyles.DataValue,
                                        color = if (price > 0.0) MaterialTheme.colorScheme.onSurface else WarningAmber
                                    )
                                    if (quote != null) {
                                        Text(
                                            text = "${if (chg >= 0) "+" else ""}${"%.2f".format(chg)}%",
                                            style = MonoTextStyles.Caption,
                                            color = if (chg >= 0) ProfitEmerald else LossCrimson
                                        )
                                    } else {
                                        Text(asset.category.name, style = MonoTextStyles.Caption, color = TextSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Market & AI Engine Live Monitoring Strip
        item {
            Surface(
                color = GraphiteSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Market Monitor (${uiState.selectedAsset.symbol})", style = MaterialTheme.typography.labelLarge)
                            val snap = uiState.marketSnapshot
                            val feedText = when {
                                snap == null -> "Connecting..."
                                snap.status == MarketDataStatus.ERROR -> snap.errorMessage ?: "Feed unavailable"
                                else -> "${snap.sourceName} • ${snap.status.label}"
                            }
                            Text(
                                text = feedText,
                                style = MaterialTheme.typography.bodySmall,
                                color = when {
                                    snap?.status?.isLive == true -> ProfitEmerald
                                    snap?.status == MarketDataStatus.ERROR -> LossCrimson
                                    else -> WarningAmber
                                }
                            )
                            Text(lastUpdateText, style = MonoTextStyles.Caption, color = TextSecondary)
                        }
                        StatusPill(
                            label = if (uiState.isLiveMonitoringActive) wsState.label else "Monitor Paused",
                            accentColor = if (uiState.isLiveMonitoringActive && wsState == WebSocketState.CONNECTED) ProfitEmerald else CobaltBlue
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onToggleLiveMonitoring,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("home_toggle_monitor_button")
                        ) {
                            Icon(
                                imageVector = if (uiState.isLiveMonitoringActive) Icons.Filled.PauseCircle else Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = ElectricCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = if (uiState.isLiveMonitoringActive) " Pause Monitor" else " Start Monitor",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        OutlinedButton(
                            onClick = onEmergencyStop,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("home_emergency_stop_button")
                        ) {
                            Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = LossCrimson, modifier = Modifier.size(18.dp))
                            Text(" Kill Switch", color = LossCrimson, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        // Price & Market Condition Alerts Card
        if (priceAlerts.isNotEmpty() || uiState.recentConditionAlerts.isNotEmpty()) {
            item {
                Surface(
                    color = GraphiteSurface,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                        .testTag("home_alerts_card")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.NotificationsActive, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                                Text("Price & Condition Alerts", style = MaterialTheme.typography.titleMedium)
                            }
                            StatusPill("${priceAlerts.count { it.enabled }} Armed", ElectricCyan)
                        }

                        priceAlerts.take(3).forEach { alert ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${alert.symbol} ${alert.direction} ${alert.targetPrice}",
                                    style = MonoTextStyles.Caption,
                                    color = if (alert.triggered) WarningAmber else MaterialTheme.colorScheme.onSurface
                                )
                                StatusPill(
                                    label = if (alert.triggered) "TRIGGERED" else if (alert.enabled) "ACTIVE" else "PAUSED",
                                    accentColor = if (alert.triggered) WarningAmber else ProfitEmerald
                                )
                            }
                        }

                        uiState.recentConditionAlerts.take(2).forEach { cond ->
                            Text(
                                text = "• ${cond.title}: ${cond.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = WarningAmber
                            )
                        }
                    }
                }
            }
        }

        // Latest AI Research Card
        item {
            Surface(
                color = GraphiteSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Latest AI Research", style = MaterialTheme.typography.titleMedium)
                        OutlinedButton(
                            onClick = onNavigateToAiEngine,
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(" Control Center", style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    if (latestAnalysis == null) {
                        Text(
                            text = "No AI market research generated yet. Open AI Engine and tap Analyze Now to run live Gemini multi-timeframe analysis.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    } else {
                        val biasColor = when (latestAnalysis.bias) {
                            "BULLISH" -> ProfitEmerald
                            "BEARISH" -> LossCrimson
                            else -> WarningAmber
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${latestAnalysis.symbol} (${latestAnalysis.timeframe}) • ${latestAnalysis.trend}",
                                style = MaterialTheme.typography.titleSmall,
                                color = ElectricCyan,
                                modifier = Modifier.weight(1f)
                            )
                            StatusPill(
                                label = "${latestAnalysis.bias} • ${latestAnalysis.confidenceScore}%",
                                accentColor = biasColor
                            )
                        }
                        Text(
                            text = latestAnalysis.indicatorSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${latestAnalysis.calibrationNote} (${latestAnalysis.dataSource})",
                            style = MonoTextStyles.Caption,
                            color = TextSecondary
                        )
                    }
                }
            }
        }

        if (onNavigateToSportsAi != null) {
            item {
                Surface(
                    color = GraphiteSurface,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Sports AI & Virtual Betting", style = MaterialTheme.typography.titleMedium)
                            OutlinedButton(
                                onClick = onNavigateToSportsAi,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("home_open_sports_ai_button")
                            ) {
                                Icon(Icons.Filled.SportsScore, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(" Open Sports AI", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        val perfText = if (sportsPerformance != null) {
                            "Open virtual bets: ${sportsPerformance.openBetsCount} ($${"%.2f".format(sportsPerformance.openExposureUsd)} exposure) • Win rate: ${"%.1f".format(sportsPerformance.allTimeWinRatePct)}% • Sim Net P/L: ${if (sportsPerformance.allTimeNetPnlUsd >= 0) "+" else ""}$${"%.2f".format(sportsPerformance.allTimeNetPnlUsd)}"
                        } else {
                            "Live match analysis, calibrated probabilities (< 90%), authorized odds comparison & paper simulator."
                        }
                        Text(
                            text = perfText,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }
        }

        // Analytics & Equity Curve Summary
        item {
            Surface(
                color = GraphiteSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Portfolio Equity Curve & P/L Analytics", style = MaterialTheme.typography.titleMedium)
                    EquityCurveChart(points = analytics.equityCurve)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MetricTile(
                            title = "Gross Profit",
                            value = "$${"%.2f".format(analytics.grossProfitUsd)}",
                            valueColor = ProfitEmerald,
                            modifier = Modifier.weight(1f)
                        )
                        MetricTile(
                            title = "Gross Loss",
                            value = "$${"%.2f".format(analytics.grossLossUsd)}",
                            valueColor = LossCrimson,
                            modifier = Modifier.weight(1f)
                        )
                        MetricTile(
                            title = "Max Drawdown",
                            value = "${"%.2f".format(analytics.maxDrawdownPct)}%",
                            valueColor = WarningAmber,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Recent Activity
        item {
            Text(
                text = "Recent Engine & Portfolio Activity",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        if (auditLogs.isEmpty()) {
            item {
                Surface(
                    color = SlateCard,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No activity recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            items(auditLogs.take(6), key = { it.id }) { log ->
                Surface(
                    color = GraphiteSurface,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val sevColor = when (log.severity) {
                            "CRITICAL" -> LossCrimson
                            "WARNING" -> WarningAmber
                            else -> ElectricCyan
                        }
                        StatusPill(label = log.eventType, accentColor = sevColor)
                        Text(
                            text = log.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
