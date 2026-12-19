package com.example.ui.auth

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.ui.theme.CobaltBlue
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GraphiteSurface
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SlateCard
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.security.MessageDigest

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@SuppressLint("DiscouragedApi")
internal fun resolveDefaultWebClientId(context: Context): String? {
    val resId = context.resources.getIdentifier(
        "default_web_client_id",
        "string",
        context.packageName
    )
    if (resId == 0) return null
    return runCatching { context.getString(resId) }
        .getOrNull()
        ?.trim()
        ?.takeIf { it.isNotBlank() }
}

/**
 * Returns the public SHA-1 fingerprint of the running APK signing certificate (colon-separated uppercase).
 * Never exposes any private key or API secret.
 */
@Suppress("DEPRECATION")
internal fun getAppSigningSha1(context: Context): String? {
    return runCatching {
        val pm = context.packageManager
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val pkgInfo = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signingInfo = pkgInfo.signingInfo ?: return@runCatching null
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
            else signingInfo.signingCertificateHistory
        } else {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
        }
        val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return@runCatching null
        val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
        digest.joinToString(":") { "%02X".format(it) }
    }.getOrNull()
}

/**
 * Google Play Services Credential Manager frequently wraps OAuth/SHA-1/reauth failures
 * (such as [16] Account reauth failed or [28444] Developer console is not set up correctly)
 * inside GetCredentialCancellationException. Treat those as real errors rather than silent cancels.
 */
internal fun isLikelyPlayServicesRejection(message: String?): Boolean {
    val msg = message?.lowercase().orEmpty()
    if (msg.isBlank()) return false
    val rejectionMarkers = listOf(
        "28444",
        "developer console",
        "developer_error",
        "reauth failed",
        "[16]",
        "[10]",
        "configuration",
        "not registered",
        "sha-1",
        "sha1",
        "client id",
        "oauth",
        "network",
        "api error",
        "status code"
    )
    return rejectionMarkers.any { msg.contains(it) }
}

internal fun formatGoogleSignInError(context: Context, error: Throwable): String {
    val sha1 = getAppSigningSha1(context) ?: "unavailable"
    val pkg = context.packageName
    val rawMsg = error.message?.takeIf { it.isNotBlank() } ?: error.localizedMessage.orEmpty()
    val lower = rawMsg.lowercase()

    return when {
        error is FirebaseAuthException -> when (error.errorCode) {
            "ERROR_OPERATION_NOT_ALLOWED" ->
                "Google Sign-In is disabled in Firebase Console. Enable Authentication → Sign-in method → Google (${error.errorCode})."
            "ERROR_INVALID_CREDENTIAL" ->
                "Firebase rejected the Google ID token (${error.errorCode}). Verify Web OAuth client ID in google-services.json matches your Firebase project. $rawMsg"
            "ERROR_NETWORK_REQUEST_FAILED" ->
                "Network error while contacting Firebase Authentication. Check your internet connection and retry."
            else ->
                "Firebase Auth failed (${error.errorCode}): ${rawMsg.ifBlank { "Unknown error" }}"
        }
        error is GoogleIdTokenParsingException ->
            "Invalid Google ID token returned: ${rawMsg.ifBlank { error::class.java.simpleName }}"
        error is GetCredentialProviderConfigurationException ->
            "Google Sign-In provider configuration error: ${rawMsg.ifBlank { "Check Google Play Services on this device." }}"
        error is GetCredentialUnsupportedException ->
            "Credential Manager is unsupported on this device: ${rawMsg.ifBlank { "Update Google Play Services." }}"
        error is NoCredentialException ->
            "No eligible Google account credential was returned. Ensure a Google account is added on this device and SHA-1 is registered in Firebase ($sha1)."
        error is GetCredentialInterruptedException ->
            "Google Sign-In was interrupted by the system. Please try again. ${rawMsg}"
        lower.contains("28444") || lower.contains("developer console") || lower.contains("developer_error") ||
            lower.contains("[10]") || lower.contains("reauth failed") || lower.contains("[16]") ->
            "Google OAuth/SHA-1 configuration rejected sign-in: ${rawMsg.ifBlank { "DEVELOPER_ERROR" }}\n" +
                "Verify in Firebase Console → Project Settings → Your Android App ($pkg) that SHA-1 '$sha1' is added, then download a fresh google-services.json and rebuild."
        error is GetCredentialException ->
            "Google Sign-In failed (${error.type}): ${rawMsg.ifBlank { error::class.java.simpleName }}"
        else ->
            "Google Sign-In failed (${error::class.java.simpleName}): ${rawMsg.ifBlank { "Unknown error" }}"
    }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope,
    onAuthUser: (FirebaseUser) -> Unit = {}
) {
    if (FirebaseApp.getApps(context).isEmpty()) {
        Log.w("Auth", "attemptAutoSignIn skipped: FirebaseApp not initialized.")
        onUnauthenticated()
        return
    }
    val existingUser = Firebase.auth.currentUser
    if (existingUser != null) {
        Log.i("Auth", "Restored persisted Firebase session: uid=${existingUser.uid.take(6)}...")
        onAuthUser(existingUser)
        onAuthSuccess()
        return
    }
    val activity = context.findActivity() ?: run {
        onUnauthenticated()
        return
    }
    val clientId = resolveDefaultWebClientId(context) ?: run {
        Log.w("Auth", "attemptAutoSignIn skipped: default_web_client_id missing.")
        onUnauthenticated()
        return
    }
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()
    scope.launch {
        try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                val authResult = Firebase.auth.signInWithCredential(
                    GoogleAuthProvider.getCredential(token, null)
                ).await()
                val signedInUser = authResult.user
                if (signedInUser != null) {
                    Log.i("Auth", "Auto sign-in succeeded: uid=${signedInUser.uid.take(6)}...")
                    onAuthUser(signedInUser)
                    onAuthSuccess()
                } else {
                    Log.e("Auth", "Auto sign-in returned null FirebaseUser.")
                    onUnauthenticated()
                }
            } else {
                Log.w("Auth", "Auto sign-in returned unexpected credential type: ${cred.type}")
                onUnauthenticated()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Auth", "Auto sign-in unavailable: ${e::class.java.simpleName}: ${e.message}")
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {},
    onAuthUser: (FirebaseUser) -> Unit = {}
) {
    val activity = context.findActivity() ?: run {
        onAuthError("Unable to launch Google Sign-In without an Activity context")
        return
    }
    if (FirebaseApp.getApps(context).isEmpty()) {
        onAuthError("Firebase is not configured in this build (missing app/google-services.json).")
        return
    }
    val clientId = resolveDefaultWebClientId(context) ?: run {
        onAuthError("Google Sign-In configuration missing: default_web_client_id not found. Check app/google-services.json includes a Web OAuth client (client_type: 3).")
        return
    }
    if (!clientId.endsWith(".apps.googleusercontent.com")) {
        onAuthError("Invalid Web OAuth client ID format in default_web_client_id.")
        return
    }
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()
    scope.launch {
        try {
            Log.i("Auth", "Launching Credential Manager Google Sign-In for pkg=${context.packageName}")
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
                val token = googleCred.idToken
                if (token.isBlank()) {
                    Log.e("Auth", "Google account selected, but ID token was blank.")
                    onAuthError("Google account selection returned an empty ID token. Verify OAuth client configuration in Firebase Console.")
                    return@launch
                }
                Log.i("Auth", "Google ID token received; exchanging with FirebaseAuth.signInWithCredential...")
                val authResult = Firebase.auth.signInWithCredential(
                    GoogleAuthProvider.getCredential(token, null)
                ).await()
                val signedInUser = authResult.user
                if (signedInUser != null) {
                    Log.i(
                        "Auth",
                        "Firebase Google Sign-In succeeded: uid=${signedInUser.uid.take(6)}..., verified=${Firebase.auth.currentUser != null}"
                    )
                    onAuthUser(signedInUser)
                    onAuthSuccess()
                } else {
                    Log.e("Auth", "signInWithCredential completed but returned null user.")
                    onAuthError("Firebase Authentication completed without returning a user session.")
                }
            } else {
                Log.e("Auth", "Unexpected credential type returned: ${cred.type}")
                onAuthError("Unexpected credential type returned (${cred.type}).")
            }
        } catch (e: GetCredentialCancellationException) {
            if (isLikelyPlayServicesRejection(e.message)) {
                Log.e("Auth", "Google Sign-In rejected inside GetCredentialCancellationException: ${e.message}", e)
                onAuthError(formatGoogleSignInError(context, e))
            } else {
                val detail = e.message?.takeIf { it.isNotBlank() }
                Log.w("Auth", "Google Sign-In cancelled/dismissed: ${detail ?: "no message"}", e)
                if (detail != null && !detail.contains("cancel", ignoreCase = true)) {
                    onAuthError(formatGoogleSignInError(context, e))
                } else {
                    onAuthCancelled()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Google Sign-In failed: ${e::class.java.name}: ${e.message}", e)
            onAuthError(formatGoogleSignInError(context, e))
        }
    }
}

fun signOutUser(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w("Auth", "Failed to clear credential state: ${e.message}")
            } finally {
                runCatching { Firebase.auth.signOut() }
                    .onFailure { Log.w("Auth", "Firebase signOut skipped: ${it.message}") }
                onSignOutComplete()
            }
        }
    }
}

@Composable
fun AuthScreen(
    onAuthSuccess: () -> Unit,
    onAuthUser: (FirebaseUser) -> Unit = {}
) {
    val context = LocalContext.current
    val composeScope = rememberCoroutineScope()
    val authScope = remember(context) {
        (context.findActivity() as? ComponentActivity)?.lifecycleScope ?: composeScope
    }
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var errorCopied by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = onAuthSuccess,
            onUnauthenticated = {},
            scope = authScope,
            onAuthUser = onAuthUser
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(ObsidianBlack, Color(0xFF0A1424), ObsidianBlack)
                )
            )
            .safeDrawingPadding()
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.dp, HairlineBorder, RoundedCornerShape(20.dp))
            ) {
                Image(
                    painter = painterResource(id = R.drawable.nexus_hero_banner_1797419057477),
                    contentDescription = "TAS AI Financial Research Horizon",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, ObsidianBlack.copy(alpha = 0.88f))
                            )
                        )
                        .padding(16.dp),
                    contentAlignment = Alignment.BottomStart
                ) {
                    Column {
                        Text(
                            text = "TAS AI",
                            style = MaterialTheme.typography.displaySmall,
                            color = ElectricCyan
                        )
                        Text(
                            text = "One Browser. One AI. One Control Center.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                }
            }

            Surface(
                color = GraphiteSurface,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, HairlineBorder, RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FeatureRow(
                        icon = Icons.Filled.Language,
                        tint = ElectricCyan,
                        title = "Secure Research Browser",
                        subtitle = "HTTPS-first multi-tab WebView with isolated sessions and domain controls."
                    )
                    FeatureRow(
                        icon = Icons.Filled.Psychology,
                        tint = CobaltBlue,
                        title = "Gemini AI & Technical Engine",
                        subtitle = "Live Forex/Crypto feeds, RSI/MACD/EMA/ATR/BB indicators, and calibrated AI research."
                    )
                    FeatureRow(
                        icon = Icons.Filled.Analytics,
                        tint = ProfitEmerald,
                        title = "Paper Trading & Backtesting",
                        subtitle = "10,000 Virtual USD portfolio, walk-forward backtests, and strict risk limits."
                    )
                    FeatureRow(
                        icon = Icons.Filled.Shield,
                        tint = Color(0xFFF59E0B),
                        title = "Simulation & Safety First",
                        subtitle = "Research & simulation platform only. Zero real-money order execution."
                    )
                }
            }

            if (errorMessage != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("auth_error_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = errorMessage.orEmpty(),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("auth_error_message")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(
                                onClick = {
                                    runCatching {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        clipboard?.setPrimaryClip(
                                            ClipData.newPlainText("TAS AI Sign-In Error", errorMessage.orEmpty())
                                        )
                                        errorCopied = true
                                    }
                                },
                                modifier = Modifier.testTag("auth_copy_error_button")
                            ) {
                                Text(
                                    text = if (errorCopied) "Copied" else "Copy Error",
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }
            }

            Button(
                onClick = {
                    errorMessage = null
                    errorCopied = false
                    isLoading = true
                    onGoogleSignInClicked(
                        context = context,
                        credentialManager = credentialManager,
                        onAuthSuccess = {
                            isLoading = false
                            onAuthSuccess()
                        },
                        onAuthError = { msg ->
                            isLoading = false
                            errorMessage = msg
                        },
                        scope = authScope,
                        onAuthCancelled = { isLoading = false },
                        onAuthUser = onAuthUser
                    )
                },
                enabled = !isLoading,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElectricCyan,
                    contentColor = ObsidianBlack
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("google_sign_in_button")
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = ObsidianBlack,
                        strokeWidth = 2.5.dp
                    )
                } else {
                    Text(
                        text = "Sign in with Google",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Text(
                text = "Simulated paper trading terminal • Virtual balances only • Secured by Firebase Auth & App Check",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun FeatureRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(SlateCard)
                .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
