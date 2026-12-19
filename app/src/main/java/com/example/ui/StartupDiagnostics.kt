package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GraphiteSurface
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.MonoTextStyles
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.SlateCard
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class StartupIssue(
    val title: String,
    val message: String,
    val technicalDetails: String,
    val canRetry: Boolean = true,
    val isPreviousCrash: Boolean = false
)

object StartupDiagnostics {
    const val TAG = "NexusStartup"
    private const val PREFS_NAME = "nexus_startup_diagnostics"
    private const val KEY_LAST_CRASH_TIME = "last_crash_time_ms"
    private const val KEY_LAST_CRASH_SUMMARY = "last_crash_summary"
    private const val KEY_LAST_CRASH_TRACE = "last_crash_trace"

    @Volatile
    private var crashHandlerInstalled = false

    fun installCrashLogger(context: Context) {
        if (crashHandlerInstalled) return
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                Log.e(TAG, "FATAL EXCEPTION on thread=${thread.name}: ${throwable.message}", throwable)
                persistCrash(appContext, thread.name, throwable)
            } catch (loggingError: Throwable) {
                Log.e(TAG, "Failed to persist startup crash report", loggingError)
            } finally {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
        crashHandlerInstalled = true
        Log.i(TAG, "Startup crash logger installed.")
    }

    internal fun persistCrash(context: Context, threadName: String, throwable: Throwable) {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val trace = sw.toString().lineSequence().take(24).joinToString("\n")
        val summary = "${throwable::class.java.simpleName} on $threadName: ${throwable.message ?: "No message"}"
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_CRASH_TIME, System.currentTimeMillis())
            .putString(KEY_LAST_CRASH_SUMMARY, summary)
            .putString(KEY_LAST_CRASH_TRACE, trace)
            .commit()
    }

    fun readLastCrash(context: Context): StartupIssue? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val summary = prefs.getString(KEY_LAST_CRASH_SUMMARY, null)?.takeIf { it.isNotBlank() }
            ?: return null
        val trace = prefs.getString(KEY_LAST_CRASH_TRACE, "").orEmpty()
        val timeMs = prefs.getLong(KEY_LAST_CRASH_TIME, 0L)
        val formattedTime = if (timeMs > 0L) {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date(timeMs))
        } else {
            "Unknown time"
        }
        return StartupIssue(
            title = "Previous Launch Crashed",
            message = "Nexus AI captured a crash from the previous session ($formattedTime). Share the diagnostic details below if this keeps happening.",
            technicalDetails = "$summary\n\n$trace".trim(),
            canRetry = true,
            isPreviousCrash = true
        )
    }

    fun clearLastCrash(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    /**
     * Safely resolves FirebaseAuth without throwing IllegalStateException when
     * app/google-services.json is missing from a build (e.g. unconfigured CI builds).
     */
    fun resolveFirebaseAuthOrIssue(
        context: Context,
        existingAppsProvider: (Context) -> List<FirebaseApp> = { FirebaseApp.getApps(it) },
        appInitializer: (Context) -> FirebaseApp? = { FirebaseApp.initializeApp(it) }
    ): Pair<FirebaseAuth?, StartupIssue?> {
        return try {
            val appContext = context.applicationContext
            val apps = existingAppsProvider(appContext)
            val defaultApp = if (apps.isNotEmpty()) {
                FirebaseApp.getInstance()
            } else {
                appInitializer(appContext)
            }
            if (defaultApp == null) {
                val msg = "Default FirebaseApp could not be initialized because Firebase app configuration (app/google-services.json) is missing from this APK build."
                Log.e(TAG, msg)
                null to StartupIssue(
                    title = "Firebase Configuration Missing",
                    message = "This APK was built without app/google-services.json, so Firebase Auth, Firestore, and AI services cannot initialize yet.\n\nTo fix permanently: add your app/google-services.json contents as a GitHub Actions secret named GOOGLE_SERVICES_JSON and rebuild the APK.",
                    technicalDetails = msg,
                    canRetry = true
                )
            } else {
                Log.i(TAG, "FirebaseApp initialized: project=${defaultApp.options.projectId}, appId=${defaultApp.options.applicationId}")
                FirebaseAuth.getInstance(defaultApp) to null
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize FirebaseAuth during startup", t)
            null to StartupIssue(
                title = "Startup Initialization Error",
                message = "Nexus AI prevented an immediate crash during startup. Review or copy the error details below to diagnose the issue.",
                technicalDetails = "${t::class.java.name}: ${t.message ?: "No error message"}\n\n" +
                    t.stackTraceToString().lineSequence().take(18).joinToString("\n"),
                canRetry = true
            )
        }
    }
}

@Composable
fun StartupErrorScreen(
    issue: StartupIssue,
    onRetry: () -> Unit,
    onDismissPreviousCrash: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var copiedFeedback by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBlack)
            .safeDrawingPadding()
            .padding(20.dp)
            .testTag("startup_error_screen"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.ErrorOutline,
                    contentDescription = "Startup error",
                    tint = if (issue.isPreviousCrash) WarningAmber else LossCrimson,
                    modifier = Modifier.size(32.dp)
                )
                Column {
                    Text(
                        text = "NEXUS AI",
                        style = MaterialTheme.typography.labelMedium,
                        color = ElectricCyan
                    )
                    Text(
                        text = issue.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Surface(
                color = GraphiteSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
            ) {
                Text(
                    text = issue.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(16.dp)
                )
            }

            Surface(
                color = SlateCard,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "DIAGNOSTIC DETAILS",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = issue.technicalDetails,
                        style = MonoTextStyles.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("startup_error_details")
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        runCatching {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(
                                ClipData.newPlainText(
                                    "Nexus AI Startup Diagnostics",
                                    "${issue.title}\n\n${issue.technicalDetails}"
                                )
                            )
                            copiedFeedback = true
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("startup_copy_error_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = "Copy error details",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(if (copiedFeedback) "Copied" else "Copy Details")
                }

                if (issue.canRetry) {
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = ObsidianBlack
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("startup_retry_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Retry startup",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Retry", fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (onDismissPreviousCrash != null) {
                OutlinedButton(
                    onClick = onDismissPreviousCrash,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("startup_dismiss_crash_button")
                ) {
                    Text("Continue to App")
                }
            }
        }
    }
}
