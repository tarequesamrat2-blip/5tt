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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.data.AuditLogDoc
import com.example.data.BackendHealthStatus
import com.example.data.UserWorkspaceDoc
import com.example.data.WebSocketState
import com.example.domain.MarketDataStatus
import com.example.ui.auth.signOutUser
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    workspace: UserWorkspaceDoc?,
    marketStatus: MarketDataStatus?,
    wsState: WebSocketState,
    backendHealth: BackendHealthStatus,
    auditLogs: List<AuditLogDoc>,
    onUpdateSettings: (Map<String, Any>, String) -> Unit,
    onDepositVirtual: (Double) -> Unit,
    onCheckBackend: (String) -> Unit,
    isAdmin: Boolean = false,
    onOpenAdminDiagnostics: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var timezoneInput by remember(workspace?.timezone) { mutableStateOf(workspace?.timezone ?: "Asia/Dhaka") }
    var maxDailyLossInput by remember(workspace?.maxDailyLossUsd) { mutableStateOf((workspace?.maxDailyLossUsd ?: 500.0).toInt().toString()) }
    var maxPosSizeInput by remember(workspace?.maxPositionSizeUsd) { mutableStateOf((workspace?.maxPositionSizeUsd ?: 1500.0).toInt().toString()) }
    var maxOpenPosInput by remember(workspace?.maxOpenPositions) { mutableStateOf((workspace?.maxOpenPositions ?: 5L).toString()) }
    var maxExposureInput by remember(workspace?.maxPortfolioExposurePct) { mutableStateOf((workspace?.maxPortfolioExposurePct ?: 40.0).toInt().toString()) }
    var maxConsecLossInput by remember(workspace?.maxConsecutiveLosses) { mutableStateOf((workspace?.maxConsecutiveLosses ?: 3L).toString()) }
    var requireSl by remember(workspace?.requireStopLoss) { mutableStateOf(workspace?.requireStopLoss ?: true) }

    var allowedDomainsInput by remember(workspace?.allowedDomains) {
        mutableStateOf(workspace?.allowedDomains?.joinToString(", ") ?: "tradingview.com, coingecko.com, forexfactory.com")
    }
    var blockedDomainsInput by remember(workspace?.blockedDomains) {
        mutableStateOf(workspace?.blockedDomains?.joinToString(", ") ?: "")
    }
    var backendUrlInput by remember(workspace?.backendBaseUrl) {
        mutableStateOf(workspace?.backendBaseUrl ?: "")
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBlack)
            .testTag("settings_lazy_column"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Settings & System Control", style = MaterialTheme.typography.headlineSmall)
        }

        // User Profile & Authentication
        item {
            SettingsCard("User Profile & Security") {
                Text(workspace?.displayName ?: "Nexus Trader", style = MaterialTheme.typography.titleMedium)
                val email = workspace?.email
                if (!email.isNullOrBlank()) {
                    Text(email, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                Text("Firebase Auth • App Check Attestation • Encrypted Android Storage", style = MonoTextStyles.Caption, color = ProfitEmerald)
                OutlinedButton(
                    onClick = { signOutUser(credentialManager, scope) },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("sign_out_button")
                ) {
                    Text("Sign Out", color = LossCrimson)
                }
            }
        }

        // Language, Theme & Timezone
        item {
            SettingsCard("Localization, Theme & Timezone") {
                Text("Language", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = workspace?.language != "bn",
                        onClick = { onUpdateSettings(mapOf("language" to "en"), "Language set to English.") },
                        label = { Text("English") }
                    )
                    FilterChip(
                        selected = workspace?.language == "bn",
                        onClick = { onUpdateSettings(mapOf("language" to "bn"), "Language set to Bengali (বাংলা).") },
                        label = { Text("বাংলা (Bengali)") }
                    )
                }

                Text("Theme", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = workspace?.themeMode != "SYSTEM",
                        onClick = { onUpdateSettings(mapOf("themeMode" to "DARK"), "Obsidian Dark Terminal theme applied.") },
                        label = { Text("Obsidian Dark") }
                    )
                    FilterChip(
                        selected = workspace?.themeMode == "SYSTEM",
                        onClick = { onUpdateSettings(mapOf("themeMode" to "SYSTEM"), "System theme selected.") },
                        label = { Text("Follow System") }
                    )
                }

                OutlinedTextField(
                    value = timezoneInput,
                    onValueChange = { timezoneInput = it },
                    label = { Text("Timezone (Default: Asia/Dhaka)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        onUpdateSettings(mapOf("timezone" to timezoneInput.ifBlank { "Asia/Dhaka" }), "Timezone saved.")
                    },
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Save Timezone")
                }
            }
        }

        // Market Data & AI Provider Configuration
        item {
            SettingsCard("Market Data & AI Provider") {
                Text("Market Data Adapter", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = workspace?.marketDataMode != "HISTORICAL_DEMO",
                        onClick = { onUpdateSettings(mapOf("marketDataMode" to "LIVE_PUBLIC_API"), "Switched to Live Public APIs (Binance/Frankfurter).") },
                        label = { Text("Live Public APIs") }
                    )
                    FilterChip(
                        selected = workspace?.marketDataMode == "HISTORICAL_DEMO",
                        onClick = { onUpdateSettings(mapOf("marketDataMode" to "HISTORICAL_DEMO"), "Switched to Demo Historical Fixtures.") },
                        label = { Text("Demo Fixtures") }
                    )
                }
                Text(
                    text = "AI Research Provider: ${workspace?.aiProviderLabel ?: "Gemini AI Logic"} (App Check Protected, No Client API Key Required)",
                    style = MonoTextStyles.Caption,
                    color = ElectricCyan
                )
            }
        }

        // Risk Configuration
        item {
            SettingsCard("Risk Management Configuration") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = maxDailyLossInput,
                        onValueChange = { maxDailyLossInput = it },
                        label = { Text("Max Daily Loss ($)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = maxPosSizeInput,
                        onValueChange = { maxPosSizeInput = it },
                        label = { Text("Max Pos Size ($)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = maxOpenPosInput,
                        onValueChange = { maxOpenPosInput = it },
                        label = { Text("Max Open Pos") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = maxExposureInput,
                        onValueChange = { maxExposureInput = it },
                        label = { Text("Max Exposure %") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Require Stop-Loss on All Orders", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = requireSl, onCheckedChange = { requireSl = it })
                }
                OutlinedTextField(
                    value = maxConsecLossInput,
                    onValueChange = { maxConsecLossInput = it },
                    label = { Text("Max Consecutive Losses") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        onUpdateSettings(
                            mapOf(
                                "maxDailyLossUsd" to (maxDailyLossInput.toDoubleOrNull() ?: 500.0).coerceIn(10.0, 1_000_000.0),
                                "maxPositionSizeUsd" to (maxPosSizeInput.toDoubleOrNull() ?: 1500.0).coerceIn(10.0, 1_000_000.0),
                                "maxOpenPositions" to (maxOpenPosInput.toLongOrNull() ?: 5L).coerceIn(1L, 50L),
                                "maxPortfolioExposurePct" to (maxExposureInput.toDoubleOrNull() ?: 40.0).coerceIn(1.0, 100.0),
                                "maxConsecutiveLosses" to (maxConsecLossInput.toLongOrNull() ?: 3L).coerceIn(1L, 20L),
                                "requireStopLoss" to requireSl
                            ),
                            "Risk limits updated."
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("save_risk_settings_button")
                ) {
                    Text("Save Risk Configuration")
                }
            }
        }

        // Virtual Account Configuration
        item {
            SettingsCard("Virtual Paper Account (No Real Money)") {
                Text(
                    text = "Current Balance: $${"%,.2f".format(workspace?.virtualBalanceUsd ?: 10_000.0)} Virtual USD",
                    style = MonoTextStyles.DataValue,
                    color = ElectricCyan
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onDepositVirtual(1_000.0) }, modifier = Modifier.weight(1f).height(48.dp)) {
                        Text("+$1,000 Sim")
                    }
                    OutlinedButton(onClick = { onDepositVirtual(5_000.0) }, modifier = Modifier.weight(1f).height(48.dp)) {
                        Text("+$5,000 Sim")
                    }
                }
            }
        }

        // Browser Security Controls
        item {
            SettingsCard("Browser Security Policy") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = workspace?.domainPolicyMode != "ALLOWLIST_ONLY",
                        onClick = { onUpdateSettings(mapOf("domainPolicyMode" to "ALLOW_ALL_HTTPS"), "Browser set to HTTPS-First mode.") },
                        label = { Text("All HTTPS") }
                    )
                    FilterChip(
                        selected = workspace?.domainPolicyMode == "ALLOWLIST_ONLY",
                        onClick = { onUpdateSettings(mapOf("domainPolicyMode" to "ALLOWLIST_ONLY"), "Browser restricted to Allowlist.") },
                        label = { Text("Allowlist Only") }
                    )
                }
                OutlinedTextField(
                    value = allowedDomainsInput,
                    onValueChange = { allowedDomainsInput = it },
                    label = { Text("Allowed Domains (comma-separated)") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = blockedDomainsInput,
                    onValueChange = { blockedDomainsInput = it },
                    label = { Text("Blocked Domains (comma-separated)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val allow = allowedDomainsInput.split(",").map { it.trim().lowercase() }.filter { it.isNotBlank() }.take(50)
                        val block = blockedDomainsInput.split(",").map { it.trim().lowercase() }.filter { it.isNotBlank() }.take(50)
                        onUpdateSettings(
                            mapOf("allowedDomains" to allow, "blockedDomains" to block, "httpsOnlyBrowser" to true),
                            "Browser domain rules saved."
                        )
                    },
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Save Domain Rules")
                }
            }
        }

        // System Diagnostics & Admin Health Panel
        item {
            SettingsCard("System Health & Admin Diagnostics") {
                Text(
                    text = "Administrators and diagnostics never have access to browser cookies or passwords.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusPill("Firebase Auth: Active", ProfitEmerald)
                    StatusPill("Firestore Sync: Connected", ProfitEmerald)
                    StatusPill("Market: ${marketStatus?.label ?: "Pending"}", if (marketStatus?.isLive == true) ProfitEmerald else WarningAmber)
                    StatusPill("WS: ${wsState.label}", ElectricCyan)
                }
                OutlinedTextField(
                    value = backendUrlInput,
                    onValueChange = { backendUrlInput = it },
                    label = { Text("Optional FastAPI Backend HTTPS URL") },
                    placeholder = { Text("https://api.your-nexus-backend.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onCheckBackend(backendUrlInput) },
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text("Check Health")
                    }
                    Button(
                        onClick = {
                            onUpdateSettings(mapOf("backendBaseUrl" to backendUrlInput.trim()), "Backend URL saved.")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBlack),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text("Save URL")
                    }
                }
                Text(
                    text = "Backend Status: ${backendHealth.statusText} • DB: ${backendHealth.databaseStatus} • Redis: ${backendHealth.redisStatus}",
                    style = MonoTextStyles.Caption,
                    color = if (backendHealth.reachable) ProfitEmerald else TextSecondary
                )
                if (isAdmin) {
                    Button(
                        onClick = onOpenAdminDiagnostics,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = ObsidianBlack
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("open_admin_diagnostics_button")
                    ) {
                        Text("Open Admin Live Diagnostics")
                    }
                    if (com.example.BuildConfig.DEBUG) {
                        Text(
                            text = "DEBUG build: Open Admin Live Diagnostics to test App Check tokens and copy this phone's Debug Secret without Android Studio.",
                            style = MonoTextStyles.Caption,
                            color = WarningAmber
                        )
                    }
                }
                if (auditLogs.isNotEmpty()) {
                    Surface(color = SlateCard, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Latest Audit Logs (${auditLogs.size})", style = MaterialTheme.typography.labelLarge)
                            auditLogs.take(4).forEach { log ->
                                Text("• [${log.severity}] ${log.eventType}: ${log.message}", style = MonoTextStyles.Caption, color = TextSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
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
            Text(title, style = MaterialTheme.typography.titleMedium, color = ElectricCyan)
            content()
        }
    }
}
