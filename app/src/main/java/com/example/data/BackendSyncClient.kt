package com.example.data

import com.google.firebase.Firebase
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ProviderDiagnosticStatus(
    val status: String,
    val provider: String,
    val latencyMs: Int = 0,
    val detail: String = ""
)

data class AdminDiagnosticsReport(
    val backendStatus: String,
    val databaseStatus: String,
    val databaseDetail: String,
    val geminiAiStatus: String,
    val geminiAiDetail: String,
    val forexProvider: ProviderDiagnosticStatus,
    val cryptoProvider: ProviderDiagnosticStatus,
    val sportsProvider: ProviderDiagnosticStatus,
    val lastSuccessfulRequestUtc: String?,
    val latestErrorMessage: String?,
    val secretsRedacted: Boolean
)

data class BackendHealthStatus(
    val reachable: Boolean,
    val statusText: String,
    val databaseStatus: String = "Not Connected",
    val redisStatus: String = "Not Connected"
)

class BackendSyncClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val idTokenProvider: (suspend () -> String?)? = null,
    private val appCheckTokenProvider: (suspend () -> String?)? = null
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private suspend fun resolveBearerToken(): String? {
        if (idTokenProvider != null) return idTokenProvider.invoke()
        return runCatching { Firebase.auth.currentUser?.getIdToken(false)?.await()?.token }.getOrNull()
    }

    private suspend fun resolveAppCheckToken(): String? {
        if (appCheckTokenProvider != null) return appCheckTokenProvider.invoke()
        return runCatching { FirebaseAppCheck.getInstance().getAppCheckToken(false).await().token }.getOrNull()
    }

    suspend fun checkHealth(baseUrl: String): BackendHealthStatus = withContext(Dispatchers.IO) {
        val normalized = baseUrl.trim().trimEnd('/')
        if (normalized.isBlank() || !normalized.startsWith("https://")) {
            return@withContext BackendHealthStatus(
                reachable = false,
                statusText = if (normalized.isBlank()) "Standalone Cloud Mode (Firebase)" else "HTTPS URL required"
            )
        }
        try {
            val req = Request.Builder().url("$normalized/health").build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext BackendHealthStatus(false, "HTTP ${resp.code}")
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                BackendHealthStatus(
                    reachable = true,
                    statusText = json.optString("status", "ok"),
                    databaseStatus = json.optString("database", "connected"),
                    redisStatus = json.optString("redis", "connected")
                )
            }
        } catch (e: Exception) {
            BackendHealthStatus(false, "Offline: ${e.message ?: "Unreachable"}")
        }
    }

    suspend fun fetchAdminDiagnostics(
        baseUrl: String,
        runLiveProbes: Boolean = true
    ): Result<AdminDiagnosticsReport> = withContext(Dispatchers.IO) {
        val normalized = baseUrl.trim().trimEnd('/')
        if (!normalized.startsWith("https://")) {
            return@withContext Result.failure(IllegalArgumentException("HTTPS backend URL required."))
        }
        val token = resolveBearerToken()?.takeIf { it.isNotBlank() }
            ?: return@withContext Result.failure(
                IllegalStateException("Google Sign-In Firebase ID token unavailable.")
            )
        val appCheckToken = resolveAppCheckToken()?.takeIf { it.isNotBlank() }
        try {
            val reqBuilder = Request.Builder()
                .url("$normalized/api/v1/admin/diagnostics?run_live_probes=$runLiveProbes")
                .header("Authorization", "Bearer $token")
            if (appCheckToken != null) {
                reqBuilder.header("X-Firebase-AppCheck", appCheckToken)
            }
            val req = reqBuilder.get().build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                    return@withContext Result.failure(
                        IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "Diagnostics HTTP ${resp.code}")
                    )
                }
                val json = JSONObject(body)
                fun parseProv(key: String): ProviderDiagnosticStatus {
                    val obj = json.optJSONObject(key)
                    return ProviderDiagnosticStatus(
                        status = obj?.optString("status", "UNKNOWN").orEmpty(),
                        provider = obj?.optString("provider", key).orEmpty(),
                        latencyMs = obj?.optInt("latency_ms", 0) ?: 0,
                        detail = obj?.optString("detail", "").orEmpty()
                    )
                }
                Result.success(
                    AdminDiagnosticsReport(
                        backendStatus = json.optString("backend_status", "UNKNOWN"),
                        databaseStatus = json.optString("database_status", "UNKNOWN"),
                        databaseDetail = json.optString("database_detail", ""),
                        geminiAiStatus = json.optString("gemini_ai_status", "UNKNOWN"),
                        geminiAiDetail = json.optString("gemini_ai_detail", ""),
                        forexProvider = parseProv("forex_provider"),
                        cryptoProvider = parseProv("crypto_provider"),
                        sportsProvider = parseProv("sports_provider"),
                        lastSuccessfulRequestUtc = json.optString("last_successful_request_utc").takeIf { it.isNotBlank() && it != "null" },
                        latestErrorMessage = json.optString("latest_error_message").takeIf { it.isNotBlank() && it != "null" },
                        secretsRedacted = json.optBoolean("secrets_redacted", true)
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun sendAiChat(
        baseUrl: String,
        userId: String,
        symbol: String,
        timeframe: String,
        prompt: String,
        history: List<AiChatMessage>
    ): Result<String> = withContext(Dispatchers.IO) {
        val normalized = baseUrl.trim().trimEnd('/')
        if (!normalized.startsWith("https://")) {
            return@withContext Result.failure(IllegalArgumentException("HTTPS backend URL required."))
        }
        val token = resolveBearerToken()?.takeIf { it.isNotBlank() }
            ?: return@withContext Result.failure(
                IllegalStateException("Google Sign-In Firebase ID token unavailable. Please re-authenticate to use companion backend sync.")
            )
        val appCheckToken = resolveAppCheckToken()?.takeIf { it.isNotBlank() }
        try {
            val historyArr = JSONArray()
            history.takeLast(8).forEach { msg ->
                historyArr.put(
                    JSONObject().apply {
                        put("role", if (msg.role == AiChatRole.USER) "user" else "assistant")
                        put("text", msg.text)
                    }
                )
            }
            val payload = JSONObject().apply {
                put("symbol", symbol)
                put("timeframe", timeframe)
                put("prompt", prompt)
                put("history", historyArr)
            }
            val reqBuilder = Request.Builder()
                .url("$normalized/api/v1/ai/chat")
                .header("Authorization", "Bearer $token")
                .header("X-User-Id", userId)
            if (appCheckToken != null) {
                reqBuilder.header("X-Firebase-AppCheck", appCheckToken)
            }
            val req = reqBuilder
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                    return@withContext Result.failure(
                        IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "Backend AI error HTTP ${resp.code}")
                    )
                }
                val json = JSONObject(body)
                val reply = json.optString("reply", "")
                if (reply.isBlank()) {
                    Result.failure(IllegalStateException("Backend AI returned empty reply."))
                } else {
                    Result.success(reply)
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
