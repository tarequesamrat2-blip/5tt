package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.LiveDiagnosticsState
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

@Composable
fun AdminDiagnosticsScreen(
    isAdmin: Boolean,
    diagnostics: LiveDiagnosticsState,
    onRunDiagnostics: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBlack)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(GraphiteSurface)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("admin_diagnostics_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to Settings",
                    tint = ElectricCyan
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Admin Live Diagnostics", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Read-only live connection telemetry • Keys & secrets redacted",
                    style = MonoTextStyles.Caption,
                    color = TextSecondary
                )
            }
        }

        if (!isAdmin) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Surface(
                    color = GraphiteSurface,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, LossCrimson, RoundedCornerShape(16.dp))
                        .testTag("admin_diagnostics_restricted_card")
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "Restricted: Admin Access Required",
                            style = MaterialTheme.typography.titleMedium,
                            color = LossCrimson
                        )
                        Text(
                            "This live connection diagnostics console is restricted to authorized administrators.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                        Button(
                            onClick = onBack,
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Text("Return to Settings")
                        }
                    }
                }
            }
            return
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("admin_diagnostics_lazy_column"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    color = SlateCard,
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
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = "Secret Redaction Policy",
                            tint = ProfitEmerald
                        )
                        Text(
                            "Security Guard Active: API keys, Firebase tokens, database credentials, and browser cookies are strictly masked.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }

            item {
                Button(
                    onClick = onRunDiagnostics,
                    enabled = !diagnostics.isRunningDiagnostics,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ElectricCyan,
                        contentColor = ObsidianBlack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("admin_run_diagnostics_button")
                ) {
                    if (diagnostics.isRunningDiagnostics) {
                        CircularProgressIndicator(
                            color = ObsidianBlack,
                            strokeWidth = 2.dp,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Text("Running Live Probes...")
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Run Live Diagnostics",
                            modifier = Modifier.padding(end = 6.dp)
                        )
                        Text("Run Live Diagnostics")
                    }
                }
            }

            item {
                DiagnosticRowCard(
                    title = "Backend Status",
                    value = diagnostics.backendStatus,
                    accent = statusColorFor(diagnostics.backendStatus),
                    tag = "diag_backend_status"
                )
            }
            item {
                DiagnosticRowCard(
                    title = "Database Status",
                    value = diagnostics.databaseStatus,
                    accent = statusColorFor(diagnostics.databaseStatus),
                    tag = "diag_database_status"
                )
            }
            item {
                DiagnosticRowCard(
                    title = "Gemini AI Status",
                    value = diagnostics.geminiAiStatus,
                    accent = statusColorFor(diagnostics.geminiAiStatus),
                    tag = "diag_gemini_status"
                )
            }
            item {
                DiagnosticRowCard(
                    title = "Forex Provider Status",
                    value = diagnostics.forexProviderStatus,
                    accent = statusColorFor(diagnostics.forexProviderStatus),
                    tag = "diag_forex_status"
                )
            }
            item {
                DiagnosticRowCard(
                    title = "Crypto Provider Status",
                    value = diagnostics.cryptoProviderStatus,
                    accent = statusColorFor(diagnostics.cryptoProviderStatus),
                    tag = "diag_crypto_status"
                )
            }
            item {
                DiagnosticRowCard(
                    title = "Sports Provider Status",
                    value = diagnostics.sportsProviderStatus,
                    accent = statusColorFor(diagnostics.sportsProviderStatus),
                    tag = "diag_sports_status"
                )
            }
            item {
                val successText = if (diagnostics.lastSuccessfulRequestMs > 0L) {
                    val formatted = formatUtcTimestamp(diagnostics.lastSuccessfulRequestMs)
                    "${diagnostics.lastSuccessfulComponent.ifBlank { "Live Request" }} at $formatted"
                } else {
                    "No completed live requests recorded yet"
                }
                DiagnosticRowCard(
                    title = "Last Successful Request",
                    value = successText,
                    accent = if (diagnostics.lastSuccessfulRequestMs > 0L) ProfitEmerald else TextSecondary,
                    tag = "diag_last_success"
                )
            }
            item {
                val errorText = if (diagnostics.latestErrorMessage.isNotBlank()) {
                    val ts = if (diagnostics.latestErrorMs > 0L) " (${formatUtcTimestamp(diagnostics.latestErrorMs)})" else ""
                    "${diagnostics.latestErrorMessage}$ts"
                } else {
                    "None"
                }
                DiagnosticRowCard(
                    title = "Latest Error Message",
                    value = errorText,
                    accent = if (diagnostics.latestErrorMessage.isNotBlank()) LossCrimson else ProfitEmerald,
                    tag = "diag_latest_error"
                )
            }
        }
    }
}

@Composable
private fun DiagnosticRowCard(
    title: String,
    value: String,
    accent: Color,
    tag: String
) {
    Surface(
        color = GraphiteSurface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
            .testTag(tag)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = TextSecondary)
            Text(value, style = MonoTextStyles.DataValue, color = accent)
        }
    }
}

private fun statusColorFor(status: String): Color {
    val upper = status.uppercase()
    return when {
        listOf("ERROR", "UNREACHABLE", "FAILED", "DENIED", "BLOCKED", "403", "503").any { it in upper } -> LossCrimson
        listOf("LIVE", "CONNECTED", "STARTED", "ONLINE", "OK").any { it in upper } -> ProfitEmerald
        listOf("STALE", "PENDING", "NOT CONFIGURED", "UNPROBED", "RUNNING", "CHECKING", "EMPTY").any { it in upper } -> WarningAmber
        else -> ElectricCyan
    }
}

private fun formatUtcTimestamp(ms: Long): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    return fmt.format(Date(ms))
}
