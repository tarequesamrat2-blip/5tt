package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddAlert
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AiAnalysisDoc
import com.example.data.AiChatRole
import com.example.data.PriceAlertDoc
import com.example.data.StrategyConfigDoc
import com.example.data.UserWorkspaceDoc
import com.example.data.WebSocketState
import com.example.domain.AssetCategory
import com.example.domain.MarketAsset
import com.example.domain.MarketDataStatus
import com.example.domain.SignalAction
import com.example.domain.StrategyType
import com.example.domain.SupportedMarkets
import com.example.domain.Timeframe
import com.example.ui.AiServiceStatus
import com.example.ui.EngineActivityState
import com.example.ui.NexusUiState
import com.example.ui.components.CandlestickTerminalChart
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
fun AiEngineScreen(
    strings: AppLocalizedStrings,
    uiState: NexusUiState,
    wsState: WebSocketState,
    workspace: UserWorkspaceDoc?,
    strategies: List<StrategyConfigDoc>,
    latestAnalysis: AiAnalysisDoc?,
    onSelectAsset: (MarketAsset) -> Unit,
    onSelectTimeframe: (Timeframe) -> Unit,
    onSelectStrategy: (StrategyType) -> Unit,
    onToggleStrategyEnabled: (StrategyConfigDoc) -> Unit,
    onRefreshMarket: () -> Unit,
    onStartAnalysis: () -> Unit,
    onStartPaperAuto: () -> Unit,
    onStopEngine: () -> Unit,
    onEmergencyStop: () -> Unit,
    onResetEmergencyStop: () -> Unit,
    onRunBacktest: () -> Unit,
    onPlaceManualSimOrder: (side: String, orderType: String, notionalUsd: Double) -> Unit,
    priceAlerts: List<PriceAlertDoc> = emptyList(),
    onSendAiChat: (String) -> Unit = {},
    onClearAiChat: () -> Unit = {},
    onToggleWatchlist: (String) -> Unit = {},
    onCreatePriceAlert: (symbol: String, direction: String, targetPrice: Double) -> Unit = { _, _, _ -> },
    onDeletePriceAlert: (String) -> Unit = {},
    onToggleLiveMonitoring: () -> Unit = {},
    onStartAiService: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var selectedCategory by remember(uiState.selectedAsset.symbol) { mutableStateOf(uiState.selectedAsset.category) }
    var showOrderDialog by remember { mutableStateOf(false) }
    var showAlertDialog by remember { mutableStateOf(false) }
    var orderSide by remember { mutableStateOf("BUY") }
    var orderType by remember { mutableStateOf("MARKET") }
    var orderNotionalInput by remember { mutableStateOf("500") }
    var orderInputError by remember { mutableStateOf<String?>(null) }
    var chatInput by remember { mutableStateOf("") }
    var alertDirection by remember { mutableStateOf("ABOVE") }
    var alertInputError by remember { mutableStateOf<String?>(null) }
    var alertPriceInput by remember(uiState.selectedAsset.symbol) {
        mutableStateOf(
            uiState.marketSnapshot?.lastPrice?.takeIf { it > 0.0 }
                ?.let { "%.${uiState.selectedAsset.pipPrecision}f".format(it) } ?: ""
        )
    }

    val isEmergency = workspace?.emergencyStopActive == true
    val assetsForCategory = if (selectedCategory == AssetCategory.CRYPTO) {
        SupportedMarkets.cryptoAssets
    } else {
        SupportedMarkets.forexAssets
    }
    val snap = uiState.marketSnapshot
    val tech = uiState.technicalSnapshot
    val isInWatchlist = workspace?.watchlistSymbols?.contains(uiState.selectedAsset.symbol) == true

    val tzId = workspace?.timezone?.ifBlank { "Asia/Dhaka" } ?: "Asia/Dhaka"
    val timeFmt = remember(tzId) {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).apply {
            timeZone = TimeZone.getTimeZone(tzId)
        }
    }
    val lastUpdateText = if (uiState.lastSuccessfulUpdateMs > 0L) {
        "Updated: ${timeFmt.format(Date(uiState.lastSuccessfulUpdateMs))}"
    } else {
        "Updated: Pending"
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBlack)
            .testTag("ai_engine_lazy_column"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SimulationSafetyStrip(
                text = strings.simulationBanner,
                isEmergencyStop = isEmergency
            )
        }

        // Engine Telemetry Header
        item {
            Surface(
                color = GraphiteSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("AI Control Center", style = MaterialTheme.typography.titleLarge)
                            Text(
                                text = uiState.currentActivityNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                            Text(lastUpdateText, style = MonoTextStyles.Caption, color = ElectricCyan)
                        }
                        Row {
                            IconButton(
                                onClick = { onToggleWatchlist(uiState.selectedAsset.symbol) },
                                modifier = Modifier.testTag("toggle_watchlist_button")
                            ) {
                                Icon(
                                    imageVector = if (isInWatchlist) Icons.Filled.Star else Icons.Filled.StarOutline,
                                    contentDescription = "Toggle Watchlist",
                                    tint = if (isInWatchlist) WarningAmber else TextSecondary
                                )
                            }
                            IconButton(
                                onClick = onToggleLiveMonitoring,
                                modifier = Modifier.testTag("toggle_live_monitor_button")
                            ) {
                                Icon(
                                    imageVector = if (uiState.isLiveMonitoringActive) Icons.Filled.PauseCircle else Icons.Filled.PlayArrow,
                                    contentDescription = if (uiState.isLiveMonitoringActive) "Pause Live Monitor" else "Start Live Monitor",
                                    tint = ElectricCyan
                                )
                            }
                            IconButton(onClick = onRefreshMarket, modifier = Modifier.testTag("refresh_market_button")) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Refresh market data", tint = ElectricCyan)
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val aiStatusColor = when (uiState.aiServiceStatus) {
                            AiServiceStatus.STARTED -> ProfitEmerald
                            AiServiceStatus.INITIALIZING -> ElectricCyan
                            AiServiceStatus.ERROR -> LossCrimson
                            AiServiceStatus.NOT_INITIALIZED -> WarningAmber
                        }
                        StatusPill(
                            label = uiState.aiServiceStatus.label,
                            accentColor = aiStatusColor
                        )
                        StatusPill(
                            label = uiState.engineState.label,
                            accentColor = when (uiState.engineState) {
                                EngineActivityState.PAPER_AUTO -> ProfitEmerald
                                EngineActivityState.EMERGENCY_STOP, EngineActivityState.ERROR -> LossCrimson
                                else -> ElectricCyan
                            }
                        )
                        StatusPill(
                            label = snap?.status?.label ?: "Connecting...",
                            accentColor = when {
                                snap?.status?.isLive == true -> ProfitEmerald
                                snap?.status == MarketDataStatus.ERROR -> LossCrimson
                                else -> WarningAmber
                            }
                        )
                        StatusPill(
                            label = if (uiState.isLiveMonitoringActive) wsState.label else "Monitor Paused",
                            accentColor = if (uiState.isLiveMonitoringActive && wsState == WebSocketState.CONNECTED) ProfitEmerald else CobaltBlue
                        )
                        StatusPill(
                            label = if (isEmergency) "RISK: HALTED" else "RISK: ARMED",
                            accentColor = if (isEmergency) LossCrimson else ProfitEmerald
                        )
                    }
                    Text(
                        text = uiState.aiServiceStatusMessage,
                        style = MonoTextStyles.Caption,
                        color = if (uiState.aiServiceStatus == AiServiceStatus.ERROR) LossCrimson else TextSecondary
                    )
                }
            }
        }

        // Main Control Buttons
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onStartAiService,
                    enabled = !uiState.isAiStarting,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("start_ai_service_button")
                ) {
                    if (uiState.isAiStarting) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = ElectricCyan, strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Initializing AI & Verifying Connectivity...", style = MaterialTheme.typography.labelLarge)
                    } else {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when (uiState.aiServiceStatus) {
                                AiServiceStatus.NOT_INITIALIZED -> "Start AI Service"
                                AiServiceStatus.STARTED -> "AI Started (${uiState.aiVerifiedModel ?: "Gemini"}) • Re-Verify"
                                AiServiceStatus.ERROR -> "Retry Start AI Service"
                                AiServiceStatus.INITIALIZING -> "Starting AI..."
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = if (uiState.aiServiceStatus == AiServiceStatus.ERROR) LossCrimson else ElectricCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onStartAnalysis,
                        enabled = !uiState.isAiRunning && !isEmergency,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBlack),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("start_analysis_button")
                    ) {
                        if (uiState.isAiRunning) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = ObsidianBlack, strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = strings.startAnalysis,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Button(
                        onClick = onStartPaperAuto,
                        enabled = !isEmergency && uiState.engineState != EngineActivityState.PAPER_AUTO,
                        colors = ButtonDefaults.buttonColors(containerColor = ProfitEmerald, contentColor = ObsidianBlack),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("start_paper_auto_button")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            text = " PAPER AUTO",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onStopEngine,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("stop_engine_button")
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(" ${strings.stopEngine}", style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    Button(
                        onClick = { if (isEmergency) onResetEmergencyStop() else onEmergencyStop() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isEmergency) WarningAmber else LossCrimson,
                            contentColor = if (isEmergency) ObsidianBlack else Color.White
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("emergency_stop_button")
                    ) {
                        Icon(Icons.Filled.WarningAmber, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            text = if (isEmergency) " RESET STOP" else " ${strings.emergencyStop}",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Market & Timeframe Selectors
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedCategory == AssetCategory.CRYPTO,
                        onClick = {
                            selectedCategory = AssetCategory.CRYPTO
                            onSelectAsset(SupportedMarkets.cryptoAssets.first())
                        },
                        label = { Text("Crypto (5)") }
                    )
                    FilterChip(
                        selected = selectedCategory == AssetCategory.FOREX,
                        onClick = {
                            selectedCategory = AssetCategory.FOREX
                            onSelectAsset(SupportedMarkets.forexAssets.first())
                        },
                        label = { Text("Forex (7)") }
                    )
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(assetsForCategory) { asset ->
                        FilterChip(
                            selected = uiState.selectedAsset.symbol == asset.symbol,
                            onClick = { onSelectAsset(asset) },
                            label = { Text(asset.symbol, style = MonoTextStyles.Caption) }
                        )
                    }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(Timeframe.entries) { tf ->
                        FilterChip(
                            selected = uiState.selectedTimeframe == tf,
                            onClick = { onSelectTimeframe(tf) },
                            label = { Text(tf.code, style = MonoTextStyles.Caption) }
                        )
                    }
                }
            }
        }

        // Explicit Market Error Banner if Feed Failed in Live Mode
        if (uiState.marketError != null || snap?.status == MarketDataStatus.ERROR) {
            item {
                Surface(
                    color = LossCrimson.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, LossCrimson, RoundedCornerShape(14.dp))
                        .testTag("market_error_card")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Live Market Feed Unavailable", style = MaterialTheme.typography.titleSmall, color = LossCrimson)
                            Text(
                                text = uiState.marketError ?: snap?.errorMessage ?: "Unable to fetch market candles. Demo fixtures are NOT substituted in Live Mode.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        OutlinedButton(onClick = onRefreshMarket, modifier = Modifier.height(48.dp)) {
                            Text("Retry")
                        }
                    }
                }
            }
        }

        // Price Header + Chart
        item {
            if (snap != null && snap.status != MarketDataStatus.ERROR && snap.lastPrice > 0.0) {
                Surface(
                    color = GraphiteSurface,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${snap.asset.symbol} • ${snap.timeframe.code}", style = MaterialTheme.typography.titleMedium)
                            val fmt = "%.${snap.asset.pipPrecision}f"
                            Text(
                                text = fmt.format(snap.lastPrice),
                                style = MonoTextStyles.PriceLarge,
                                color = ElectricCyan
                            )
                            Text(
                                text = "Bid ${fmt.format(snap.bid)} / Ask ${fmt.format(snap.ask)} (${snap.spreadBps} bps)",
                                style = MonoTextStyles.Caption,
                                color = TextSecondary
                            )
                            if (snap.volume24hOrLast > 0.0) {
                                Text(
                                    text = "Last Candle Vol: ${"%.2f".format(snap.volume24hOrLast)}",
                                    style = MonoTextStyles.Caption,
                                    color = TextSecondary
                                )
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            val chgColor = if (snap.changePct >= 0) ProfitEmerald else LossCrimson
                            Text(
                                text = "${if (snap.changePct >= 0) "+" else ""}${"%.2f".format(snap.changePct)}%",
                                style = MonoTextStyles.DataValue,
                                color = chgColor
                            )
                            Text(
                                text = snap.sourceName + if (snap.isDelayed) " (Delayed)" else "",
                                style = MonoTextStyles.Caption,
                                color = if (snap.status.isLive) ProfitEmerald else WarningAmber
                            )
                        }
                    }
                }
            }
        }

        item {
            if (uiState.isMarketLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = ElectricCyan)
                }
            } else if (snap != null && snap.candles.isNotEmpty()) {
                CandlestickTerminalChart(
                    candles = snap.candles,
                    technicals = tech,
                    pipPrecision = snap.asset.pipPrecision
                )
            }
        }

        // Manual Simulated Order Execution Strip + Price Alert Trigger
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val canTrade = !isEmergency && snap != null && snap.status != MarketDataStatus.ERROR && snap.lastPrice > 0.0
                Button(
                    onClick = { orderSide = "BUY"; showOrderDialog = true },
                    enabled = canTrade,
                    colors = ButtonDefaults.buttonColors(containerColor = ProfitEmerald, contentColor = ObsidianBlack),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("sim_buy_button")
                ) {
                    Text("Sim BUY", style = MaterialTheme.typography.labelLarge)
                }
                Button(
                    onClick = { orderSide = "SELL"; showOrderDialog = true },
                    enabled = canTrade,
                    colors = ButtonDefaults.buttonColors(containerColor = LossCrimson, contentColor = Color.White),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("sim_sell_button")
                ) {
                    Text("Sim SELL", style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    onClick = {
                        alertPriceInput = snap?.lastPrice?.takeIf { it > 0.0 }
                            ?.let { "%.${uiState.selectedAsset.pipPrecision}f".format(it) } ?: ""
                        showAlertDialog = true
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("add_price_alert_button")
                ) {
                    Icon(Icons.Filled.AddAlert, contentDescription = "Set Price Alert", tint = ElectricCyan, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Active Asset Alerts Preview
        val assetAlerts = priceAlerts.filter { it.symbol.equals(uiState.selectedAsset.symbol, ignoreCase = true) }
        if (assetAlerts.isNotEmpty()) {
            item {
                Surface(
                    color = SlateCard,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Alerts on ${uiState.selectedAsset.symbol}", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
                        assetAlerts.forEach { a ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${a.direction} ${a.targetPrice} (${if (a.triggered) "Triggered" else "Armed"})",
                                    style = MonoTextStyles.Caption,
                                    color = if (a.triggered) WarningAmber else MaterialTheme.colorScheme.onSurface
                                )
                                IconButton(onClick = { onDeletePriceAlert(a.id) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete alert", tint = TextSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Technical Indicators Grid
        if (tech != null) {
            item {
                Text("Technical Indicators Engine", style = MaterialTheme.typography.titleMedium)
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        title = "RSI (14)",
                        value = "${"%.1f".format(tech.rsi14)}",
                        valueColor = when {
                            tech.rsi14 >= 70 -> LossCrimson
                            tech.rsi14 <= 30 -> ProfitEmerald
                            else -> ElectricCyan
                        },
                        subtitle = "Stoch ${"%.0f".format(tech.stochastic.percentK)}/${"%.0f".format(tech.stochastic.percentD)}",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        title = "MACD Hist",
                        value = "${"%.5f".format(tech.macd.histogram)}",
                        valueColor = if (tech.macd.histogram >= 0) ProfitEmerald else LossCrimson,
                        subtitle = "Line ${"%.4f".format(tech.macd.macdLine)}",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        title = "ATR / Vol",
                        value = tech.volatilityRegime,
                        subtitle = "ATR ${"%.4f".format(tech.atr14)}",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        title = "EMA 20 / 50 / 200",
                        value = "${"%.4f".format(tech.ema20)}",
                        subtitle = "50:${"%.4f".format(tech.ema50)} • 200:${"%.4f".format(tech.ema200)}",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        title = "Bollinger Width",
                        value = "${"%.2f".format(tech.bollinger.bandwidthPct)}%",
                        subtitle = "Trend ${tech.trendDirection}",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Interactive NEXUS AI Assistant Chat & Quick Actions
        item {
            Surface(
                color = GraphiteSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, ElectricCyan.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                    .testTag("ai_chat_panel")
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("TAS AI Interactive Assistant", style = MaterialTheme.typography.titleMedium, color = ElectricCyan)
                        if (uiState.chatMessages.isNotEmpty()) {
                            TextButton(onClick = onClearAiChat) {
                                Text("Clear", color = TextSecondary)
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val quickPrompts = listOf(
                            "Full Market Report",
                            "Explain Indicators",
                            "Entry, SL & Risk Check",
                            "Switch to EUR/USD 4h & Analyze"
                        )
                        quickPrompts.forEach { qp ->
                            FilterChip(
                                selected = false,
                                onClick = { onSendAiChat(qp) },
                                label = { Text(qp, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    if (uiState.chatMessages.isEmpty()) {
                        Text(
                            text = "Ask any question about live Forex/Crypto conditions, multi-timeframe setups, or type commands like \"Switch to SOL 15m and analyze\".",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            uiState.chatMessages.takeLast(8).forEach { msg ->
                                val isUser = msg.role == AiChatRole.USER
                                Surface(
                                    color = if (isUser) CobaltBlue.copy(alpha = 0.25f) else SlateCard,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = if (isUser) "You" else "TAS AI (Gemini)",
                                            style = MonoTextStyles.Caption,
                                            color = if (isUser) ElectricCyan else ProfitEmerald
                                        )
                                        Text(
                                            text = msg.text.ifBlank { if (uiState.isChatStreaming) "Streaming response..." else "" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }

                    uiState.chatError?.let { cErr ->
                        Surface(
                            color = LossCrimson.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, LossCrimson, RoundedCornerShape(10.dp))
                                .testTag("ai_chat_error_box")
                        ) {
                            Text(
                                text = "AI Assistant Unavailable: $cErr",
                                style = MaterialTheme.typography.bodySmall,
                                color = LossCrimson,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = chatInput,
                            onValueChange = { chatInput = it },
                            placeholder = { Text("Ask AI or command...") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_chat_input")
                        )
                        Button(
                            onClick = {
                                val text = chatInput
                                chatInput = ""
                                onSendAiChat(text)
                            },
                            enabled = !uiState.isChatStreaming && chatInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBlack),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("ai_chat_send_button")
                        ) {
                            if (uiState.isChatStreaming) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = ObsidianBlack, strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send prompt")
                            }
                        }
                    }
                }
            }
        }

        // AI Error or Latest Analysis Output
        if (uiState.aiError != null) {
            item {
                Surface(
                    color = LossCrimson.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, LossCrimson, RoundedCornerShape(12.dp))
                        .testTag("ai_provider_error_card")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "AI Provider Error: ${uiState.aiError}",
                            style = MaterialTheme.typography.bodySmall,
                            color = LossCrimson,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onStartAnalysis) {
                            Text("Retry", color = ElectricCyan)
                        }
                    }
                }
            }
        }

        val liveResearch = uiState.latestAiResearch
        if (liveResearch != null) {
            item {
                Surface(
                    color = GraphiteSurface,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                        .testTag("latest_ai_research_card")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Latest AI Research (${liveResearch.symbol} • ${liveResearch.timeframe})", style = MaterialTheme.typography.titleMedium)
                            val sigColor = when (liveResearch.signalAction) {
                                "BUY" -> ProfitEmerald
                                "SELL" -> LossCrimson
                                else -> WarningAmber
                            }
                            StatusPill("${liveResearch.signalAction} • ${liveResearch.bias}", sigColor)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Trend: ${liveResearch.trend} • Vol: ${liveResearch.volatility}",
                                style = MaterialTheme.typography.labelLarge,
                                color = ElectricCyan
                            )
                            Text(
                                text = "Conf ${liveResearch.confidenceScore}% | Unc ${liveResearch.uncertaintyPct}%",
                                style = MonoTextStyles.Caption,
                                color = WarningAmber
                            )
                        }
                        if (liveResearch.marketPrice > 0.0) {
                            Text(
                                text = "Market Price: ${"%.5f".format(liveResearch.marketPrice)}" +
                                    if (liveResearch.signalAction in setOf("BUY", "SELL") && liveResearch.stopLossPrice > 0.0 && liveResearch.takeProfitPrice > 0.0) {
                                        " • Entry: ${"%.5f".format(liveResearch.entryPrice)} • SL: ${"%.5f".format(liveResearch.stopLossPrice)} • TP: ${"%.5f".format(liveResearch.takeProfitPrice)}"
                                    } else "",
                                style = MonoTextStyles.Caption,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (liveResearch.rsi14 > 0.0 || liveResearch.ema20 > 0.0) {
                            Text(
                                text = "RSI(14)=${"%.1f".format(liveResearch.rsi14)} • MACD Hist=${"%.5f".format(liveResearch.macdHistogram)} • EMA20=${"%.4f".format(liveResearch.ema20)} / EMA50=${"%.4f".format(liveResearch.ema50)} / EMA200=${"%.4f".format(liveResearch.ema200)}",
                                style = MonoTextStyles.Caption,
                                color = ElectricCyan
                            )
                        }
                        if (liveResearch.reasoning.isNotBlank()) {
                            Text("Signal Reasoning: ${liveResearch.reasoning}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (liveResearch.confidenceBasis.isNotBlank()) {
                            Text("Confidence Basis: ${liveResearch.confidenceBasis}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        Text(liveResearch.indicatorSummary, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        if (liveResearch.supportLevels.isNotEmpty() || liveResearch.resistanceLevels.isNotEmpty()) {
                            Text(
                                text = "Support: ${liveResearch.supportLevels.joinToString()} | Resistance: ${liveResearch.resistanceLevels.joinToString()}",
                                style = MonoTextStyles.Caption,
                                color = TextSecondary
                            )
                        }
                        liveResearch.scenarios.forEach { sc ->
                            Text("• $sc", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        }
                        liveResearch.riskWarnings.forEach { warn ->
                            Text("⚠ $warn", style = MaterialTheme.typography.bodySmall, color = WarningAmber)
                        }
                        Text(
                            text = "Uncertainty (${liveResearch.uncertaintyPct}%): ${liveResearch.uncertaintyNote}",
                            style = MaterialTheme.typography.bodySmall,
                            color = WarningAmber
                        )
                        val researchTime = if (liveResearch.dataTimestampMs > 0L) timeFmt.format(Date(liveResearch.dataTimestampMs)) else "Pending"
                        Text(
                            text = "Timestamp: $researchTime • Source: ${liveResearch.dataSource} • ${liveResearch.calibrationNote}",
                            style = MonoTextStyles.Caption,
                            color = TextSecondary
                        )
                    }
                }
            }
        } else if (latestAnalysis != null) {
            item {
                Surface(
                    color = GraphiteSurface,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                        .testTag("latest_ai_research_card")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Latest AI Research (${latestAnalysis.symbol})", style = MaterialTheme.typography.titleMedium)
                            val biasColor = when (latestAnalysis.bias) {
                                "BULLISH" -> ProfitEmerald
                                "BEARISH" -> LossCrimson
                                else -> WarningAmber
                            }
                            val unc = (100L - latestAnalysis.confidenceScore).coerceIn(10L, 95L)
                            StatusPill("${latestAnalysis.bias} (${latestAnalysis.confidenceScore}% | Unc $unc%)", biasColor)
                        }
                        Text("Trend: ${latestAnalysis.trend} • Volatility: ${latestAnalysis.volatility}", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
                        Text(latestAnalysis.indicatorSummary, style = MaterialTheme.typography.bodySmall)
                        if (latestAnalysis.supportLevels.isNotEmpty() || latestAnalysis.resistanceLevels.isNotEmpty()) {
                            Text(
                                text = "S: ${latestAnalysis.supportLevels.joinToString()} | R: ${latestAnalysis.resistanceLevels.joinToString()}",
                                style = MonoTextStyles.Caption,
                                color = TextSecondary
                            )
                        }
                        latestAnalysis.scenarios.forEach { sc ->
                            Text("• $sc", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        }
                        latestAnalysis.riskWarnings.forEach { warn ->
                            Text("⚠ $warn", style = MaterialTheme.typography.bodySmall, color = WarningAmber)
                        }
                        val savedTime = latestAnalysis.createdAt?.toDate()?.let { timeFmt.format(it) } ?: "Recorded"
                        Text(
                            text = "Timestamp: $savedTime • Source: ${latestAnalysis.dataSource} • Calibration: ${latestAnalysis.calibrationNote}",
                            style = MonoTextStyles.Caption,
                            color = TextSecondary
                        )
                    }
                }
            }
        }

        // Strategy Engine & Walk-Forward Backtester
        item {
            Surface(
                color = GraphiteSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Strategy & Backtesting Engine", style = MaterialTheme.typography.titleMedium)
                        Button(
                            onClick = onRunBacktest,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("run_backtest_button")
                        ) {
                            Icon(Icons.Filled.Assessment, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(" Backtest", style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StrategyType.entries.forEach { st ->
                            FilterChip(
                                selected = uiState.selectedStrategyType == st,
                                onClick = { onSelectStrategy(st) },
                                label = { Text(st.displayName) }
                            )
                        }
                    }

                    uiState.latestSignal?.let { sig ->
                        val sigColor = when (sig.action) {
                            SignalAction.BUY -> ProfitEmerald
                            SignalAction.SELL -> LossCrimson
                            SignalAction.HOLD -> WarningAmber
                        }
                        val prec = uiState.selectedAsset.pipPrecision
                        val fmt = "%.${prec}f"
                        Surface(
                            color = SlateCard,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("strategy_signal_card")
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Signal: ${sig.action.displayLabel} (Conf ${sig.confidenceScore}%)",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = sigColor
                                    )
                                    if (sig.dataTimestampMs > 0L) {
                                        Text(
                                            text = timeFmt.format(Date(sig.dataTimestampMs)),
                                            style = MonoTextStyles.Caption,
                                            color = TextSecondary
                                        )
                                    }
                                }
                                if (!sig.isBlockedByValidation && sig.entryZoneHigh > 0.0) {
                                    Text(
                                        text = "Entry Zone: ${fmt.format(sig.entryZoneLow)} – ${fmt.format(sig.entryZoneHigh)} | SL: ${fmt.format(sig.suggestedStopLoss)} | TP: ${fmt.format(sig.suggestedTakeProfit)}",
                                        style = MonoTextStyles.Caption,
                                        color = ElectricCyan
                                    )
                                }
                                if (sig.higherTimeframeSummary.isNotBlank()) {
                                    Text(
                                        text = "Confluence: ${sig.higherTimeframeSummary}",
                                        style = MonoTextStyles.Caption,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Text(sig.rationale, style = MonoTextStyles.Caption, color = TextSecondary)
                            }
                        }
                    }

                    strategies.forEach { strat ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(strat.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = "Last BT: ${strat.lastBacktestTrades} trades • WR ${"%.1f".format(strat.lastBacktestWinRate)}% • Net $${"%.2f".format(strat.lastBacktestNetPnl)}",
                                    style = MonoTextStyles.Caption,
                                    color = TextSecondary
                                )
                            }
                            Switch(
                                checked = strat.enabled,
                                onCheckedChange = { onToggleStrategyEnabled(strat) }
                            )
                        }
                    }

                    uiState.backtestError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = LossCrimson)
                    }

                    uiState.lastBacktestReport?.let { bt ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Backtest: ${bt.strategyName} on ${bt.symbol} (${bt.timeframe}) • ${bt.totalBars} bars (60/20/20 Train/Val/OOS)",
                                style = MaterialTheme.typography.labelLarge,
                                color = ElectricCyan
                            )
                            EquityCurveChart(points = bt.equityCurve)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MetricTile("Trades / WR", "${bt.totalTrades} / ${"%.1f".format(bt.winRatePct)}%", modifier = Modifier.weight(1f))
                                MetricTile(
                                    "Net P/L",
                                    "${if (bt.netPnlUsd >= 0) "+" else ""}$${"%.2f".format(bt.netPnlUsd)}",
                                    valueColor = if (bt.netPnlUsd >= 0) ProfitEmerald else LossCrimson,
                                    modifier = Modifier.weight(1f)
                                )
                                MetricTile("Max DD", "${"%.2f".format(bt.maxDrawdownPct)}%", valueColor = WarningAmber, modifier = Modifier.weight(1f))
                            }
                            Text(
                                text = "Out-Of-Sample (${bt.outOfSampleTrades} trades): WR ${"%.1f".format(bt.outOfSampleWinRatePct)}%, Net $${"%.2f".format(bt.outOfSampleNetPnlUsd)} (incl. fees, spread & slippage)",
                                style = MonoTextStyles.Caption,
                                color = TextSecondary
                            )
                        }
                    }
                }
            }
        }
    }

    if (showOrderDialog) {
        AlertDialog(
            onDismissRequest = {
                orderInputError = null
                showOrderDialog = false
            },
            containerColor = GraphiteSurface,
            title = { Text("Simulated $orderSide Order • ${uiState.selectedAsset.symbol}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Virtual Paper Trading only. Risk Engine enforces stop-loss, position limits, and kill-switch.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = orderType == "MARKET", onClick = { orderType = "MARKET" }, label = { Text("MARKET") })
                        FilterChip(selected = orderType == "LIMIT", onClick = { orderType = "LIMIT" }, label = { Text("LIMIT") })
                    }
                    OutlinedTextField(
                        value = orderNotionalInput,
                        onValueChange = {
                            orderNotionalInput = it
                            orderInputError = null
                        },
                        label = { Text("Position Size (Virtual USD)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = orderInputError != null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    orderInputError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = LossCrimson)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val notional = orderNotionalInput.toDoubleOrNull()
                        if (notional == null || notional <= 0.0) {
                            orderInputError = "Enter a valid positive Virtual USD amount."
                        } else {
                            orderInputError = null
                            showOrderDialog = false
                            onPlaceManualSimOrder(orderSide, orderType, notional)
                        }
                    }
                ) {
                    Text("Submit Sim $orderSide")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    orderInputError = null
                    showOrderDialog = false
                }) { Text("Cancel") }
            }
        )
    }

    if (showAlertDialog) {
        AlertDialog(
            onDismissRequest = {
                alertInputError = null
                showAlertDialog = false
            },
            containerColor = GraphiteSurface,
            title = { Text("Create Price Alert • ${uiState.selectedAsset.symbol}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = alertDirection == "ABOVE", onClick = { alertDirection = "ABOVE" }, label = { Text("Crosses Above") })
                        FilterChip(selected = alertDirection == "BELOW", onClick = { alertDirection = "BELOW" }, label = { Text("Crosses Below") })
                    }
                    OutlinedTextField(
                        value = alertPriceInput,
                        onValueChange = {
                            alertPriceInput = it
                            alertInputError = null
                        },
                        label = { Text("Target Price") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = alertInputError != null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    alertInputError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = LossCrimson)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val target = alertPriceInput.toDoubleOrNull()
                        if (target == null || target <= 0.0) {
                            alertInputError = "Enter a valid positive target price."
                        } else {
                            alertInputError = null
                            onCreatePriceAlert(uiState.selectedAsset.symbol, alertDirection, target)
                            showAlertDialog = false
                        }
                    }
                ) {
                    Text("Arm Alert")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    alertInputError = null
                    showAlertDialog = false
                }) { Text("Cancel") }
            }
        )
    }
}
