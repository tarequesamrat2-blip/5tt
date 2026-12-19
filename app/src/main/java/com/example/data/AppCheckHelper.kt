package com.example.data

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private const val TAG = "AppCheckInit"
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

data class AppCheckDiagnosticsState(
    val initialized: Boolean = false,
    val providerType: String = "Not Initialized",
    val tokenSource: String = "none",
    val isDebugBuild: Boolean = BuildConfig.DEBUG,
    val note: String = "App Check has not been initialized yet.",
    val hasLocalDebugSecret: Boolean = false,
    val tokenProbeState: String = "Unprobed",
    val tokenProbeStatusCode: String = "",
    val tokenProbeSummary: String = "",
    val tokenExpiresAtMs: Long = 0L,
    val tokenLength: Int = 0,
    val lastProbeAtMs: Long = 0L
)

data class AppCheckTokenProbeResult(
    val success: Boolean,
    val statusCode: String,
    val summary: String,
    val tokenLength: Int = 0,
    val expiresAtMs: Long = 0L,
    val hasLocalDebugSecret: Boolean = false,
    val checkedAtMs: Long = System.currentTimeMillis()
)

object AppCheckHelper {
    private val _diagnostics = MutableStateFlow(AppCheckDiagnosticsState())
    val diagnostics: StateFlow<AppCheckDiagnosticsState> = _diagnostics.asStateFlow()

    internal fun updateDiagnostics(state: AppCheckDiagnosticsState) {
        _diagnostics.value = state
    }

    /**
     * Resolves safe non-secret diagnostic hint for App Check 403 troubleshooting.
     * Never exposes debug secrets, access tokens, site keys, or credentials.
     */
    fun troubleshootingHint(): String {
        val diag = _diagnostics.value
        return when {
            diag.isDebugBuild && diag.tokenSource == "sdk_generated_ephemeral" ->
                "Debug APK is using a local unregistered debug secret. Open Settings → Admin Live Diagnostics to copy this device's debug secret and register it in Firebase Console → App Check → Manage debug tokens."
            diag.isDebugBuild ->
                "Ensure this device's debug secret is registered in Firebase Console → App Check for com.aistudio.nexusai.krmzpq, and verify network connectivity."
            diag.tokenSource == "missing_recaptcha_key" ->
                "Release build is missing recaptcha_site_key resource required by RecaptchaAppCheckProviderFactory."
            else ->
                "Verify Firebase App Check registration (reCAPTCHA / Play Integrity) and AI Logic API status in Firebase Console."
        }
    }

    /**
     * Checks only whether the local SDK debug store currently contains a debug secret UUID.
     * Always returns false in release builds. Never returns or logs the secret value.
     */
    fun hasLocalDebugSecret(context: Context): Boolean {
        if (!BuildConfig.DEBUG) return false
        return runCatching {
            val prefs = debugPrefs(context) ?: return@runCatching false
            !prefs.getString(DEBUG_SECRET_KEY, null).isNullOrBlank()
        }.getOrDefault(false)
    }

    /**
     * DEBUG-BUILD-ONLY helper that reads the Firebase SDK's local debug registration secret
     * UUID so a developer testing on a physical phone without Android Studio/ADB can copy it
     * into Firebase Console → App Check → Manage debug tokens.
     *
     * Security guarantees:
     * - Returns null unconditionally in release builds (!BuildConfig.DEBUG).
     * - Never logs the secret, never stores it in diagnostics state, and never transmits it.
     * - Does NOT return the App Check JWT access token.
     */
    fun readLocalDebugSecretForDeviceSetup(context: Context): String? {
        if (!BuildConfig.DEBUG) return null
        return runCatching {
            val prefs = debugPrefs(context) ?: return@runCatching null
            prefs.getString(DEBUG_SECRET_KEY, null)?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    /**
     * Performs a live App Check token acquisition check without ever logging, storing,
     * or exposing the actual App Check JWT access token string.
     *
     * In DEBUG builds, triggering this call also ensures DebugAppCheckProviderFactory
     * generates and persists the device's local debug secret before exchanging it.
     */
    fun probeTokenAcquisition(
        context: Context,
        forceRefresh: Boolean = true,
        onComplete: ((AppCheckTokenProbeResult) -> Unit)? = null
    ) {
        val now = System.currentTimeMillis()
        _diagnostics.value = _diagnostics.value.copy(
            tokenProbeState = "Probing...",
            tokenProbeStatusCode = "",
            tokenProbeSummary = "Requesting App Check attestation token (token value never logged or displayed)..."
        )

        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
            val appCheck = FirebaseAppCheck.getInstance()
            appCheck.getAppCheckToken(forceRefresh)
                .addOnSuccessListener { tokenResult ->
                    val tokenLen = tokenResult.token.length
                    val expMs = tokenResult.expireTimeMillis
                    val hasSecret = hasLocalDebugSecret(context)
                    val res = AppCheckTokenProbeResult(
                        success = tokenLen > 0,
                        statusCode = if (tokenLen > 0) "OK (Token Acquired)" else "EMPTY_TOKEN",
                        summary = if (tokenLen > 0) {
                            "Attestation succeeded. Token length=$tokenLen chars (JWT redacted)."
                        } else {
                            "Firebase returned an empty App Check token."
                        },
                        tokenLength = tokenLen,
                        expiresAtMs = expMs,
                        hasLocalDebugSecret = hasSecret,
                        checkedAtMs = System.currentTimeMillis()
                    )
                    _diagnostics.value = _diagnostics.value.copy(
                        hasLocalDebugSecret = hasSecret,
                        tokenProbeState = if (res.success) "Acquired" else "Failed",
                        tokenProbeStatusCode = res.statusCode,
                        tokenProbeSummary = res.summary,
                        tokenLength = tokenLen,
                        tokenExpiresAtMs = expMs,
                        lastProbeAtMs = res.checkedAtMs
                    )
                    Log.i(TAG, "App Check token probe finished: state=${_diagnostics.value.tokenProbeState}, len=$tokenLen, expMs=$expMs")
                    onComplete?.invoke(res)
                }
                .addOnFailureListener { err ->
                    val classified = AiErrorClassifier.classify(err, prefix = "App Check")
                    val hasSecret = hasLocalDebugSecret(context)
                    val codeLabel = buildString {
                        if (classified.httpCode != null) append("HTTP ${classified.httpCode} ")
                        append(classified.statusLabel.ifBlank { classified.category })
                    }.trim()
                    val summary = "${classified.endpointHint}: ${classified.diagnosticDetail}".take(320)
                    val res = AppCheckTokenProbeResult(
                        success = false,
                        statusCode = codeLabel,
                        summary = summary,
                        tokenLength = 0,
                        expiresAtMs = 0L,
                        hasLocalDebugSecret = hasSecret,
                        checkedAtMs = System.currentTimeMillis()
                    )
                    _diagnostics.value = _diagnostics.value.copy(
                        hasLocalDebugSecret = hasSecret,
                        tokenProbeState = "Failed",
                        tokenProbeStatusCode = codeLabel,
                        tokenProbeSummary = summary,
                        tokenLength = 0,
                        tokenExpiresAtMs = 0L,
                        lastProbeAtMs = res.checkedAtMs
                    )
                    Log.w(TAG, "App Check token probe failed: $codeLabel | $summary")
                    onComplete?.invoke(res)
                }
        } catch (e: Exception) {
            val classified = AiErrorClassifier.classify(e, prefix = "App Check")
            val hasSecret = hasLocalDebugSecret(context)
            val codeLabel = classified.statusLabel.ifBlank { e.javaClass.simpleName }
            val res = AppCheckTokenProbeResult(
                success = false,
                statusCode = codeLabel,
                summary = classified.diagnosticDetail.ifBlank { "Unable to invoke FirebaseAppCheck.getAppCheckToken." },
                hasLocalDebugSecret = hasSecret,
                checkedAtMs = now
            )
            _diagnostics.value = _diagnostics.value.copy(
                hasLocalDebugSecret = hasSecret,
                tokenProbeState = "Failed",
                tokenProbeStatusCode = codeLabel,
                tokenProbeSummary = res.summary,
                tokenLength = 0,
                tokenExpiresAtMs = 0L,
                lastProbeAtMs = res.checkedAtMs
            )
            Log.e(TAG, "App Check token probe threw exception: $codeLabel")
            onComplete?.invoke(res)
        }
    }

    suspend fun probeTokenAcquisitionSuspend(
        context: Context,
        forceRefresh: Boolean = false
    ): AppCheckTokenProbeResult = suspendCancellableCoroutine { cont ->
        probeTokenAcquisition(context, forceRefresh) { result ->
            if (cont.isActive) cont.resume(result)
        }
    }

    private fun debugPrefs(context: Context) = runCatching {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
    }.getOrNull()
}

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        if (BuildConfig.DEBUG) {
            val persistenceKey = FirebaseApp.getInstance().persistenceKey
            val prefs = context.getSharedPreferences(
                "$DEBUG_STORE_PREFIX$persistenceKey",
                Context.MODE_PRIVATE
            )
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
            val tokenSource = when {
                !debugToken.isNullOrEmpty() -> {
                    // Synchronous commit() ensures debug token is written before DebugAppCheckProviderFactory reads it.
                    prefs.edit()
                        .putString(DEBUG_SECRET_KEY, debugToken)
                        .commit()
                    Log.d(TAG, "App Check debug secret configured from launch Intent.")
                    "intent_extra"
                }
                !prefs.getString(DEBUG_SECRET_KEY, null).isNullOrBlank() -> {
                    Log.d(TAG, "App Check debug secret found in local debug store.")
                    "persisted_debug_store"
                }
                else -> {
                    Log.w(TAG, "No debug token supplied in Intent extra; SDK will generate a local debug secret that must be registered in Firebase Console for physical devices.")
                    "sdk_generated_ephemeral"
                }
            }
            val hasSecret = !prefs.getString(DEBUG_SECRET_KEY, null).isNullOrBlank()

            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            AppCheckHelper.updateDiagnostics(
                AppCheckDiagnosticsState(
                    initialized = true,
                    providerType = "DebugAppCheckProviderFactory",
                    tokenSource = tokenSource,
                    isDebugBuild = true,
                    hasLocalDebugSecret = hasSecret,
                    note = if (tokenSource == "sdk_generated_ephemeral") {
                        "Local debug provider active (no Intent token supplied; copy secret in Diagnostics and register in Firebase Console)."
                    } else {
                        "DebugAppCheckProviderFactory active ($tokenSource)."
                    }
                )
            )
            Log.d(TAG, "DebugAppCheckProviderFactory installed ($tokenSource, secretPresent=$hasSecret).")
        } else {
            val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
            if (resId != 0) {
                val siteKey = context.getString(resId)
                if (siteKey.isNotBlank()) {
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                    )
                    AppCheckHelper.updateDiagnostics(
                        AppCheckDiagnosticsState(
                            initialized = true,
                            providerType = "RecaptchaAppCheckProviderFactory",
                            tokenSource = "recaptcha_release",
                            isDebugBuild = false,
                            hasLocalDebugSecret = false,
                            note = "Release App Check provider installed."
                        )
                    )
                    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
                } else {
                    AppCheckHelper.updateDiagnostics(
                        AppCheckDiagnosticsState(
                            initialized = false,
                            providerType = "Unconfigured",
                            tokenSource = "missing_recaptcha_key",
                            isDebugBuild = false,
                            hasLocalDebugSecret = false,
                            note = "recaptcha_site_key resource string is blank."
                        )
                    )
                    Log.e(TAG, "recaptcha_site_key resource string is blank.")
                }
            } else {
                AppCheckHelper.updateDiagnostics(
                    AppCheckDiagnosticsState(
                        initialized = false,
                        providerType = "Unconfigured",
                        tokenSource = "missing_recaptcha_key",
                        isDebugBuild = false,
                        hasLocalDebugSecret = false,
                        note = "recaptcha_site_key string resource not found in package."
                    )
                )
                Log.e(TAG, "recaptcha_site_key string resource not found in package.")
            }
        }
    } catch (e: Exception) {
        AppCheckHelper.updateDiagnostics(
            AppCheckDiagnosticsState(
                initialized = false,
                providerType = "Error",
                tokenSource = "init_error",
                isDebugBuild = BuildConfig.DEBUG,
                hasLocalDebugSecret = false,
                note = "App Check init error: ${e.javaClass.simpleName}"
            )
        )
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}
