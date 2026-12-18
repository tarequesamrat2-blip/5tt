package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.LedgerTransactionDoc
import com.example.data.SimulatedOrderDoc
import com.example.domain.AnalyticsCalculator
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
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class HistoryDateFilter(val label: String) {
    TODAY("Today"),
    YESTERDAY("Yesterday"),
    LAST_7D("Last 7 Days"),
    LAST_30D("Last 30 Days"),
    CUSTOM("Custom Days")
}

enum class HistoryViewTab(val label: String) {
    ALL_ORDERS("All Orders"),
    OPEN_POSITIONS("Open"),
    WINNING("Winning"),
    LOSING("Losing"),
    LEDGER("Ledger"),
    REPORTS("Reports")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryScreen(
    orders: List<SimulatedOrderDoc>,
    transactions: List<LedgerTransactionDoc>,
    livePrices: Map<String, Double>,
    startingBalanceUsd: Double,
    virtualBalanceUsd: Double,
    timezoneId: String,
    onCloseOrder: (SimulatedOrderDoc) -> Unit,
    modifier: Modifier = Modifier
) {
    var dateFilter by remember { mutableStateOf(HistoryDateFilter.LAST_30D) }
    var viewTab by remember { mutableStateOf(HistoryViewTab.ALL_ORDERS) }
    var customDaysBack by remember { mutableStateOf("14") }

    val tz = remember(timezoneId) { TimeZone.getTimeZone(timezoneId.ifBlank { "Asia/Dhaka" }) }
    val dateFmt = remember(tz) {
        SimpleDateFormat("MMM dd HH:mm", Locale.US).apply { timeZone = tz }
    }

    val (rangeStartMs, rangeEndMs, todayStartMs) = remember(dateFilter, customDaysBack, tz) {
        val cal = Calendar.getInstance(tz).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val todayStart = cal.timeInMillis
        val now = System.currentTimeMillis()
        when (dateFilter) {
            HistoryDateFilter.TODAY -> Triple(todayStart, now, todayStart)
            HistoryDateFilter.YESTERDAY -> Triple(todayStart - 86_400_000L, todayStart - 1L, todayStart)
            HistoryDateFilter.LAST_7D -> Triple(todayStart - 7L * 86_400_000L, now, todayStart)
            HistoryDateFilter.LAST_30D -> Triple(todayStart - 30L * 86_400_000L, now, todayStart)
            HistoryDateFilter.CUSTOM -> {
                val days = (customDaysBack.toLongOrNull() ?: 14L).coerceIn(1L, 3650L)
                Triple(todayStart - days * 86_400_000L, now, todayStart)
            }
        }
    }

    val filteredOrders = remember(orders, viewTab, rangeStartMs, rangeEndMs) {
        orders.filter { o ->
            val ts = if (o.closedAtMs > 0L) o.closedAtMs else o.executedAtMs
            val inRange = ts in rangeStartMs..rangeEndMs
            val tabMatch = when (viewTab) {
                HistoryViewTab.ALL_ORDERS -> true
                HistoryViewTab.OPEN_POSITIONS -> o.status == "OPEN"
                HistoryViewTab.WINNING -> o.status == "CLOSED" && o.realizedPnlUsd > 0.0
                HistoryViewTab.LOSING -> o.status == "CLOSED" && o.realizedPnlUsd <= 0.0
                else -> true
            }
            inRange && tabMatch
        }
    }

    val periodAnalytics = remember(orders, livePrices, startingBalanceUsd, virtualBalanceUsd, rangeStartMs, rangeEndMs, todayStartMs) {
        AnalyticsCalculator.calculate(
            startingBalanceUsd = startingBalanceUsd,
            currentVirtualBalanceUsd = virtualBalanceUsd,
            orders = orders.map { it.toDomainOrder() },
            currentPrices = livePrices,
            todayStartMs = todayStartMs,
            periodStartMs = rangeStartMs,
            periodEndMs = rangeEndMs
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBlack),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Paper Trade History & Reports", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "Timezone: $timezoneId • Immutable Virtual Ledger",
                style = MonoTextStyles.Caption,
                color = TextSecondary
            )
        }

        // Date Filter Chips
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HistoryDateFilter.entries.forEach { f ->
                    FilterChip(
                        selected = dateFilter == f,
                        onClick = { dateFilter = f },
                        label = { Text(f.label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
            if (dateFilter == HistoryDateFilter.CUSTOM) {
                OutlinedTextField(
                    value = customDaysBack,
                    onValueChange = { customDaysBack = it },
                    label = { Text("Custom Lookback Days") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                )
            }
        }

        // View Tabs
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HistoryViewTab.entries.forEach { t ->
                    FilterChip(
                        selected = viewTab == t,
                        onClick = { viewTab = t },
                        label = { Text(t.label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
        }

        if (viewTab == HistoryViewTab.REPORTS) {
            item {
                Surface(
                    color = GraphiteSurface,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Period Financial Analytics (${dateFilter.label})", style = MaterialTheme.typography.titleMedium)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile("Start Balance", "$${"%,.2f".format(periodAnalytics.startingBalanceUsd)}", modifier = Modifier.weight(1f))
                            MetricTile("Current Virtual", "$${"%,.2f".format(periodAnalytics.currentVirtualBalanceUsd)}", colorOrDefault(ElectricCyan), modifier = Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile(
                                "Realized P/L",
                                "$${"%.2f".format(periodAnalytics.realizedPnlUsd)}",
                                if (periodAnalytics.realizedPnlUsd >= 0) ProfitEmerald else LossCrimson,
                                modifier = Modifier.weight(1f)
                            )
                            MetricTile(
                                "Unrealized P/L",
                                "$${"%.2f".format(periodAnalytics.unrealizedPnlUsd)}",
                                if (periodAnalytics.unrealizedPnlUsd >= 0) ProfitEmerald else LossCrimson,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile("Win / Loss Rate", "${"%.1f".format(periodAnalytics.winRatePct)}% / ${"%.1f".format(periodAnalytics.lossRatePct)}%", modifier = Modifier.weight(1f))
                            MetricTile("Profit Factor", "${"%.2f".format(periodAnalytics.profitFactor)}", modifier = Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile("Avg Win", "$${"%.2f".format(periodAnalytics.averageWinUsd)}", ProfitEmerald, modifier = Modifier.weight(1f))
                            MetricTile("Avg Loss", "$${"%.2f".format(periodAnalytics.averageLossUsd)}", LossCrimson, modifier = Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile("Total Fees", "$${"%.2f".format(periodAnalytics.totalFeesUsd)}", WarningAmber, modifier = Modifier.weight(1f))
                            MetricTile("Max Drawdown", "${"%.2f".format(periodAnalytics.maxDrawdownPct)}%", LossCrimson, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        } else if (viewTab == HistoryViewTab.LEDGER) {
            if (transactions.isEmpty()) {
                item { EmptyHistoryCard("No immutable ledger entries recorded yet.") }
            } else {
                items(transactions, key = { it.id }) { tx ->
                    Surface(
                        color = GraphiteSurface,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                StatusPill(tx.txType, ElectricCyan)
                                val c = if (tx.amountUsd >= 0) ProfitEmerald else LossCrimson
                                Text(
                                    text = "${if (tx.amountUsd >= 0) "+" else ""}$${"%.2f".format(tx.amountUsd)}",
                                    style = MonoTextStyles.DataValue,
                                    color = c
                                )
                            }
                            Text(tx.description, style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = "Balance After: $${"%,.2f".format(tx.balanceAfterUsd)} Virtual USD",
                                style = MonoTextStyles.Caption,
                                color = TextSecondary
                            )
                        }
                    }
                }
            }
        } else {
            if (filteredOrders.isEmpty()) {
                item { EmptyHistoryCard("No simulated orders match the selected filter.") }
            } else {
                items(filteredOrders, key = { it.id }) { order ->
                    val isOpen = order.status == "OPEN"
                    val mark = livePrices[order.symbol] ?: order.entryPrice
                    val pnl = if (isOpen) {
                        if (order.side == "BUY") (mark - order.entryPrice) * order.quantity else (order.entryPrice - mark) * order.quantity
                    } else {
                        order.realizedPnlUsd
                    }
                    val pnlColor = if (pnl >= 0.0) ProfitEmerald else LossCrimson

                    Surface(
                        color = GraphiteSurface,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    StatusPill(order.side, if (order.side == "BUY") ProfitEmerald else LossCrimson)
                                    Text(order.symbol, style = MaterialTheme.typography.titleMedium)
                                    StatusPill(order.status, if (isOpen) ElectricCyan else TextSecondary)
                                }
                                Text(
                                    text = "${if (pnl >= 0) "+" else ""}$${"%.2f".format(pnl)}",
                                    style = MonoTextStyles.DataValue,
                                    color = pnlColor
                                )
                            }

                            Text(
                                text = "Entry ${"%.4f".format(order.entryPrice)} • ${if (isOpen) "Mark ${"%.4f".format(mark)}" else "Exit ${"%.4f".format(order.exitPrice)}"} • Size $${"%.0f".format(order.notionalUsd)} • Fee $${"%.2f".format(order.feeUsd)}",
                                style = MonoTextStyles.Caption,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "SL ${"%.4f".format(order.stopLossPrice)} / TP ${"%.4f".format(order.takeProfitPrice)} • Strategy: ${order.strategyName}",
                                style = MonoTextStyles.Caption,
                                color = TextSecondary
                            )
                            Text(
                                text = "Executed: ${dateFmt.format(Date(order.executedAtMs))}${if (order.analysisId.isNotBlank()) " • AI Ref: ${order.analysisId.take(10)}" else ""}",
                                style = MonoTextStyles.Caption,
                                color = TextSecondary
                            )
                            if (isOpen) {
                                OutlinedButton(
                                    onClick = { onCloseOrder(order) },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("close_order_button_${order.id}")
                                ) {
                                    Text("Close Simulated Position at Market")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun colorOrDefault(c: androidx.compose.ui.graphics.Color) = c

@Composable
private fun EmptyHistoryCard(message: String) {
    Surface(
        color = SlateCard,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            modifier = Modifier.padding(16.dp)
        )
    }
}
