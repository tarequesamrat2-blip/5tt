package com.example.ui.screens

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.data.AppCheckDiagnosticsState
import com.example.data.AppCheckHelper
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
    val context = LocalContext.current
    val appCheckDiag by AppCheckHelper.diagnostics.collectAsStateWithLifecycle()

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
                            "Security Guard Active: API keys, App Check JWT access tokens, database credentials, and browser cookies are strictly masked and never logged.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }

            item {
                AppCheckDiagnosticsCard(
                    appCheckDiag = appCheckDiag,
                    onProbeToken = {
                        AppCheckHelper.probeTokenAcquisition(context, forceRefresh = true)
                    }
                )
            }

            if (BuildConfig.DEBUG) {
                item {
                    DebugTokenSetupCard(
                        appCheckDiag = appCheckDiag,
                        onGenerateAndProbe = {
                            AppCheckHelper.probeTokenAcquisition(context, forceRefresh = true)
                        }
                    )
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
private fun AppCheckDiagnosticsCard(
    appCheckDiag: AppCheckDiagnosticsState,
    onProbeToken: () -> Unit
) {
    val probeColor = when (appCheckDiag.tokenProbeState) {
        "Acquired" -> ProfitEmerald
        "Failed" -> LossCrimson
        "Probing..." -> WarningAmber
        else -> ElectricCyan
    }
    val isProbing = appCheckDiag.tokenProbeState == "Probing..."

    Surface(
        color = GraphiteSurface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
            .testTag("diag_appcheck_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "Firebase App Check Token Diagnostics",
                style = MaterialTheme.typography.titleSmall,
                color = ElectricCyan
            )
            DiagnosticKeyValue("Build Variant", if (appCheckDiag.isDebugBuild) "DEBUG" else "RELEASE", TextSecondary)
            DiagnosticKeyValue("Provider", appCheckDiag.providerType, if (appCheckDiag.initialized) ProfitEmerald else LossCrimson)
            DiagnosticKeyValue("Token Source", appCheckDiag.tokenSource, TextSecondary)
            if (appCheckDiag.isDebugBuild) {
                DiagnosticKeyValue(
                    "Local Debug Secret",
                    if (appCheckDiag.hasLocalDebugSecret) "Present (masked)" else "Not generated yet",
                    if (appCheckDiag.hasLocalDebugSecret) ProfitEmerald else WarningAmber
                )
            }
            DiagnosticKeyValue("Token Probe", appCheckDiag.tokenProbeState, probeColor)
            if (appCheckDiag.tokenProbeStatusCode.isNotBlank()) {
                DiagnosticKeyValue("HTTP / Status", appCheckDiag.tokenProbeStatusCode, probeColor)
            }
            if (appCheckDiag.tokenLength > 0) {
                val expText = if (appCheckDiag.tokenExpiresAtMs > 0L) {
                    formatUtcTimestamp(appCheckDiag.tokenExpiresAtMs)
                } else {
                    "Unknown"
                }
                DiagnosticKeyValue("Token Metadata", "len=${appCheckDiag.tokenLength} chars • exp=$expText (JWT redacted)", ProfitEmerald)
            }
            if (appCheckDiag.tokenProbeSummary.isNotBlank()) {
                Text(
                    appCheckDiag.tokenProbeSummary,
                    style = MonoTextStyles.Caption,
                    color = if (appCheckDiag.tokenProbeState == "Failed") LossCrimson else TextSecondary
                )
            } else {
                Text(appCheckDiag.note, style = MonoTextStyles.Caption, color = TextSecondary)
            }
            Button(
                onClick = onProbeToken,
                enabled = !isProbing,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElectricCyan,
                    contentColor = ObsidianBlack
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("diag_probe_appcheck_button")
            ) {
                if (isProbing) {
                    CircularProgressIndicator(
                        color = ObsidianBlack,
                        strokeWidth = 2.dp,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                    Text("Checking App Check Token...")
                } else {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Test App Check Token",
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    Text("Test App Check Token")
                }
            }
        }
    }
}

@Composable
private fun DebugTokenSetupCard(
    appCheckDiag: AppCheckDiagnosticsState,
    onGenerateAndProbe: () -> Unit
) {
    val context = LocalContext.current
    var revealSecret by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf("") }
    // Re-read only on user action or after a probe finishes so the UI updates automatically.
    val localSecret = remember(appCheckDiag.hasLocalDebugSecret, appCheckDiag.lastProbeAtMs, revealSecret) {
        AppCheckHelper.readLocalDebugSecretForDeviceSetup(context)
    }

    Surface(
        color = SlateCard,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, WarningAmber, RoundedCornerShape(14.dp))
            .testTag("diag_debug_token_setup_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "DEBUG Build: Phone-Only App Check Setup",
                style = MaterialTheme.typography.titleSmall,
                color = WarningAmber
            )
            Text(
                "No Android Studio or USB cable needed. Register this device's local debug secret (NOT an access token JWT) in Firebase Console → Project gen-lang-client-0037385509 → App Check → Apps → com.aistudio.nexusai.krmzpq → Manage debug tokens.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            Surface(
                color = ObsidianBlack,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
            ) {
                Text(
                    text = when {
                        localSecret.isNullOrBlank() -> "Not generated yet — tap 'Test App Check Token' above."
                        revealSecret -> localSecret
                        else -> "••••-••••-••••-•••• (masked • ${localSecret.length} chars)"
                    },
                    style = MonoTextStyles.DataValue,
                    color = if (localSecret.isNullOrBlank()) WarningAmber else ProfitEmerald,
                    modifier = Modifier
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("diag_debug_secret_text")
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (localSecret.isNullOrBlank()) {
                            feedbackMessage = "Tap 'Test App Check Token' first so the Firebase SDK generates a debug secret."
                            onGenerateAndProbe()
                        } else {
                            revealSecret = !revealSecret
                            feedbackMessage = if (revealSecret) {
                                "Secret revealed temporarily. Do not share screenshots publicly."
                            } else {
                                "Secret masked."
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("diag_reveal_debug_secret_button")
                ) {
                    Icon(
                        imageVector = if (revealSecret) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (revealSecret) "Hide Debug Secret" else "Reveal Debug Secret",
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    Text(if (revealSecret) "Hide" else "Reveal")
                }
                Button(
                    onClick = {
                        val current = AppCheckHelper.readLocalDebugSecretForDeviceSetup(context)
                        if (current.isNullOrBlank()) {
                            feedbackMessage = "No secret yet. Triggering token probe to let Firebase SDK generate one..."
                            onGenerateAndProbe()
                        } else {
                            copySensitiveText(context, "Firebase App Check Debug Secret", current)
                            feedbackMessage = "Debug secret copied (marked sensitive). Paste it into Firebase Console → App Check → Manage debug tokens."
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ProfitEmerald,
                        contentColor = ObsidianBlack
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("diag_copy_debug_secret_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy Debug Secret",
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    Text("Copy Secret")
                }
            }
            if (feedbackMessage.isNotBlank()) {
                Text(
                    feedbackMessage,
                    style = MonoTextStyles.Caption,
                    color = ElectricCyan,
                    modifier = Modifier.testTag("diag_debug_secret_feedback")
                )
            }
            Text(
                "Security: Shown only in DEBUG builds (compiled out of release builds). Never commit or post this secret publicly.",
                style = MonoTextStyles.Caption,
                color = WarningAmber
            )
        }
    }
}

private fun copySensitiveText(context: Context, label: String, value: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(label, value).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        } else {
            description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
    }
    clipboard.setPrimaryClip(clip)
}

@Composable
private fun DiagnosticKeyValue(label: String, value: String, valueColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            value,
            style = MonoTextStyles.Caption,
            color = valueColor
        )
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
        listOf("LIVE", "CONNECTED", "STARTED", "ONLINE", "OK", "ACQUIRED").any { it in upper } -> ProfitEmerald
        listOf("STALE", "PENDING", "NOT CONFIGURED", "UNPROBED", "RUNNING", "CHECKING", "EMPTY", "PROBING").any { it in upper } -> WarningAmber
        else -> ElectricCyan
    }
}

private fun formatUtcTimestamp(ms: Long): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    return fmt.format(Date(ms))
}
