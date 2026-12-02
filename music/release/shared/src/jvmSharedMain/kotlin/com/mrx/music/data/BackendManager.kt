package com.mrx.music.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Central API configuration and health/retry coordinator shared across Android mobile (:app),
 * Android TV (:tv), and JVM targets (:shared).
 *
 * Current phase: Render-only backend (failoverEnabled = false).
 * Architecture is pre-wired for future multi-backend (primary VPS + secondary Render) expansion
 * without rewriting callers: exponential backoff retry, non-4xx error boundaries, idempotency
 * keys on mutating POSTs, /healthz identity parsing, and controlled failback hysteresis.
 */
object BackendManager {

    const val DEFAULT_RENDER_URL = "https://mrx-music-rust-backend.onrender.com"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val NON_FAILOVER_4XX = setOf(400, 401, 403, 404, 409, 422)

    enum class BackendHealth {
        UNKNOWN,
        CHECKING,
        ONLINE,
        OFFLINE,
    }

    data class BackendIdentity(
        val backend: String = "unknown",
        val backendId: String = "",
        val role: String = "",
        val version: String = "",
        val apiVersion: String = "v1",
        val databaseConfigured: Boolean = false,
        val databaseHealthy: Boolean = true,
    )

    data class BackendStatus(
        val activeBaseUrl: String = DEFAULT_RENDER_URL,
        val primaryBaseUrl: String = DEFAULT_RENDER_URL,
        val secondaryBaseUrl: String = "",
        val health: BackendHealth = BackendHealth.UNKNOWN,
        val usingSecondary: Boolean = false,
        val failoverEnabled: Boolean = false,
        val latencyMs: Long = 0L,
        val lastSuccessMs: Long = 0L,
        val lastError: String? = null,
        val identity: BackendIdentity? = null,
    )

    data class BackendHttpResponse(
        val code: Int,
        val body: String,
        val baseUrl: String,
    ) {
        val isSuccessful: Boolean get() = code in 200..299
    }

    class BackendHttpException(
        val statusCode: Int,
        val errorCode: String,
        val responseBody: String,
        message: String,
    ) : IOException(message)

    @Volatile
    private var primaryBaseUrl: String = DEFAULT_RENDER_URL

    @Volatile
    private var secondaryBaseUrl: String = ""

    @Volatile
    private var failoverEnabled: Boolean = false

    @Volatile
    private var activeBaseUrl: String = DEFAULT_RENDER_URL

    @Volatile
    private var httpClient: OkHttpClient = Http.transportClient

    @Volatile
    private var clockMs: () -> Long = { System.currentTimeMillis() }

    @Volatile
    private var primaryRecoveryStreak: Int = 0

    @Volatile
    private var onEndpointCached: ((String) -> Unit)? = null

    private val json = Json { ignoreUnknownKeys = true }

    private val _status = MutableStateFlow(BackendStatus())
    val status: StateFlow<BackendStatus> = _status.asStateFlow()

    /**
     * Validates an endpoint URL. Production endpoints must use HTTPS; loopback HTTP
     * (127.0.0.1 / localhost) is accepted strictly when [allowLocalhostHttp] is true for tests.
     */
    fun sanitizeEndpointUrl(raw: String?, allowLocalhostHttp: Boolean = false): String? {
        val trimmed = raw?.trim()?.trimEnd('/') ?: return null
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host.isEmpty()) return null
        val isLoopback = host == "localhost" || host == "127.0.0.1" || host == "::1"
        val schemeValid = when (scheme) {
            "https" -> true
            "http" -> allowLocalhostHttp && isLoopback
            else -> false
        }
        if (!schemeValid) return null
        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        return "$scheme://$host$portPart"
    }

    fun configure(
        primaryUrl: String,
        secondaryUrl: String = "",
        failoverEnabled: Boolean = false,
        allowLocalhostHttp: Boolean = false,
        cachedActiveUrl: String? = null,
        onCacheEndpoint: ((String) -> Unit)? = null,
        client: OkHttpClient = Http.transportClient,
        nowMs: () -> Long = { System.currentTimeMillis() },
    ) {
        val normPrimary = sanitizeEndpointUrl(primaryUrl, allowLocalhostHttp) ?: DEFAULT_RENDER_URL
        val normSecondary = sanitizeEndpointUrl(secondaryUrl, allowLocalhostHttp).orEmpty()
        val effectiveFailover = failoverEnabled && normSecondary.isNotEmpty() && normSecondary != normPrimary
        val cachedValid = sanitizeEndpointUrl(cachedActiveUrl, allowLocalhostHttp)
            ?.takeIf { it == normPrimary || (effectiveFailover && it == normSecondary) }

        this.primaryBaseUrl = normPrimary
        this.secondaryBaseUrl = normSecondary
        this.failoverEnabled = effectiveFailover
        this.activeBaseUrl = cachedValid ?: normPrimary
        this.httpClient = client
        this.clockMs = nowMs
        this.onEndpointCached = onCacheEndpoint
        this.primaryRecoveryStreak = 0

        _status.value = BackendStatus(
            activeBaseUrl = this.activeBaseUrl,
            primaryBaseUrl = normPrimary,
            secondaryBaseUrl = normSecondary,
            health = BackendHealth.UNKNOWN,
            usingSecondary = this.activeBaseUrl != normPrimary,
            failoverEnabled = effectiveFailover,
        )
    }

    fun currentBaseUrl(): String = activeBaseUrl

    fun endpointUrl(path: String): String {
        val base = currentBaseUrl().trimEnd('/')
        val rel = path.trimStart('/')
        return "$base/$rel"
    }

    fun isNonFailoverClientStatus(statusCode: Int?): Boolean =
        statusCode != null && statusCode in NON_FAILOVER_4XX

    fun parseHealthIdentity(rawBody: String): BackendIdentity? {
        if (rawBody.isBlank()) return null
        return runCatching {
            val obj = json.parseToJsonElement(rawBody).jsonObject
            if (obj["ok"]?.jsonPrimitive?.booleanOrNull != true &&
                obj["status"]?.jsonPrimitive?.contentOrNull != "ok"
            ) {
                return null
            }
            BackendIdentity(
                backend = obj["backend"]?.jsonPrimitive?.contentOrNull ?: "unknown",
                backendId = obj["backendId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                role = obj["role"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                version = obj["version"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                apiVersion = obj["apiVersion"]?.jsonPrimitive?.contentOrNull ?: "v1",
                databaseConfigured = obj["databaseConfigured"]?.jsonPrimitive?.booleanOrNull ?: false,
                databaseHealthy = obj["databaseHealthy"]?.jsonPrimitive?.booleanOrNull ?: true,
            )
        }.getOrNull()
    }

    suspend fun probeHealth(
        baseUrl: String = currentBaseUrl(),
        timeoutMs: Long = 6_000L,
    ): Boolean = withContext(Dispatchers.IO) {
        val clean = baseUrl.trim().trimEnd('/')
        if (clean.isEmpty()) return@withContext false

        val prev = _status.value
        _status.value = prev.copy(health = BackendHealth.CHECKING)
        val probeClient = httpClient.newBuilder()
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()

        val start = clockMs()
        val req = Request.Builder()
            .url("$clean/healthz")
            .header("Accept", "application/json")
            .get()
            .build()

        val result = runCatching {
            probeClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw BackendHttpException(resp.code, "healthz_http_${resp.code}", body, "HTTP ${resp.code}")
                }
                val identity = parseHealthIdentity(body)
                    ?: throw IOException("Invalid /healthz payload")
                identity
            }
        }

        val elapsed = (clockMs() - start).coerceAtLeast(0L)
        result.fold(
            onSuccess = { id ->
                markHealthy(clean, elapsed, id)
                if (failoverEnabled && clean == secondaryBaseUrl) {
                    tryControlledFailback(timeoutMs)
                }
                true
            },
            onFailure = { err ->
                if (err is CancellationException) throw err
                _status.value = _status.value.copy(
                    health = BackendHealth.OFFLINE,
                    latencyMs = 0L,
                    lastError = err.message ?: "Health check failed",
                )
                false
            },
        )
    }

    private fun tryControlledFailback(timeoutMs: Long) {
        val probeClient = httpClient.newBuilder()
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
        val req = Request.Builder().url("$primaryBaseUrl/healthz").get().build()
        val primaryHealthy = runCatching {
            probeClient.newCall(req).execute().use { resp ->
                resp.isSuccessful && parseHealthIdentity(resp.body?.string().orEmpty()) != null
            }
        }.getOrDefault(false)

        if (primaryHealthy) {
            primaryRecoveryStreak++
            if (primaryRecoveryStreak >= 2) {
                switchActiveEndpoint(primaryBaseUrl)
                primaryRecoveryStreak = 0
            }
        } else {
            primaryRecoveryStreak = 0
        }
    }

    suspend fun get(
        path: String,
        headers: Map<String, String> = emptyMap(),
        maxAttempts: Int = 3,
        initialBackoffMs: Long = 300L,
        timeoutMs: Long = 10_000L,
    ): BackendHttpResponse = executeWithRetry(
        method = "GET",
        path = path,
        jsonBody = null,
        headers = headers,
        idempotencyKey = null,
        maxAttempts = maxAttempts,
        initialBackoffMs = initialBackoffMs,
        timeoutMs = timeoutMs,
    )

    suspend fun postJson(
        path: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap(),
        idempotencyKey: String? = UUID.randomUUID().toString(),
        maxAttempts: Int = 3,
        initialBackoffMs: Long = 300L,
        timeoutMs: Long = 10_000L,
    ): BackendHttpResponse = executeWithRetry(
        method = "POST",
        path = path,
        jsonBody = jsonBody,
        headers = headers,
        idempotencyKey = idempotencyKey ?: UUID.randomUUID().toString(),
        maxAttempts = maxAttempts,
        initialBackoffMs = initialBackoffMs,
        timeoutMs = timeoutMs,
    )

    private suspend fun executeWithRetry(
        method: String,
        path: String,
        jsonBody: String?,
        headers: Map<String, String>,
        idempotencyKey: String?,
        maxAttempts: Int,
        initialBackoffMs: Long,
        timeoutMs: Long,
    ): BackendHttpResponse = withContext(Dispatchers.IO) {
        val normalizedPath = path.trimStart('/')
        val targets = buildTargetOrder()
        val callClient = httpClient.newBuilder()
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()

        var lastException: Throwable? = null

        for (target in targets) {
            var attempt = 0
            val attemptsForTarget = maxAttempts.coerceAtLeast(1)
            while (attempt < attemptsForTarget) {
                attempt++
                val start = clockMs()
                val reqBuilder = Request.Builder()
                    .url("$target/$normalizedPath")
                    .header("Accept", "application/json")
                headers.forEach { (k, v) -> reqBuilder.header(k, v) }
                if (method == "POST") {
                    if (!idempotencyKey.isNullOrBlank()) {
                        reqBuilder.header("Idempotency-Key", idempotencyKey)
                    }
                    reqBuilder.post((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
                } else {
                    reqBuilder.get()
                }

                val outcome = runCatching {
                    callClient.newCall(reqBuilder.build()).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (resp.isSuccessful) {
                            BackendHttpResponse(resp.code, body, target)
                        } else {
                            throw BackendHttpException(
                                statusCode = resp.code,
                                errorCode = extractErrorCode(body, resp.code),
                                responseBody = body,
                                message = "HTTP ${resp.code} from backend",
                            )
                        }
                    }
                }

                val elapsed = (clockMs() - start).coerceAtLeast(0L)
                if (outcome.isSuccess) {
                    val okResp = outcome.getOrThrow()
                    markHealthy(target, elapsed, _status.value.identity)
                    return@withContext okResp
                }

                val err = outcome.exceptionOrNull()!!
                if (err is CancellationException) throw err
                lastException = err

                if (err is BackendHttpException && isNonFailoverClientStatus(err.statusCode)) {
                    throw err
                }

                if (attempt < attemptsForTarget && initialBackoffMs > 0L) {
                    val delayMs = initialBackoffMs shl (attempt - 1).coerceAtMost(6)
                    delay(delayMs)
                }
            }
            if (target == primaryBaseUrl && failoverEnabled && secondaryBaseUrl.isNotBlank()) {
                switchActiveEndpoint(secondaryBaseUrl)
            }
        }

        _status.value = _status.value.copy(
            health = BackendHealth.OFFLINE,
            lastError = lastException?.message ?: "Backend unreachable",
        )
        throw (lastException ?: IOException("Backend unreachable"))
    }

    private fun buildTargetOrder(): List<String> {
        val current = activeBaseUrl
        if (!failoverEnabled || secondaryBaseUrl.isBlank()) {
            return listOf(current)
        }
        return if (current == secondaryBaseUrl) {
            listOf(secondaryBaseUrl, primaryBaseUrl).distinct()
        } else {
            listOf(primaryBaseUrl, secondaryBaseUrl).distinct()
        }
    }

    private fun switchActiveEndpoint(nextBaseUrl: String) {
        activeBaseUrl = nextBaseUrl
        onEndpointCached?.invoke(nextBaseUrl)
        _status.value = _status.value.copy(
            activeBaseUrl = nextBaseUrl,
            usingSecondary = nextBaseUrl != primaryBaseUrl,
        )
    }

    private fun markHealthy(baseUrl: String, latencyMs: Long, identity: BackendIdentity?) {
        if (baseUrl != activeBaseUrl && (!failoverEnabled || baseUrl == primaryBaseUrl)) {
            activeBaseUrl = baseUrl
            onEndpointCached?.invoke(baseUrl)
        }
        _status.value = _status.value.copy(
            activeBaseUrl = activeBaseUrl,
            health = BackendHealth.ONLINE,
            usingSecondary = activeBaseUrl != primaryBaseUrl,
            latencyMs = latencyMs,
            lastSuccessMs = clockMs(),
            lastError = null,
            identity = identity ?: _status.value.identity,
        )
    }

    private fun extractErrorCode(rawBody: String, status: Int): String =
        runCatching {
            json.parseToJsonElement(rawBody).jsonObject["error"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: "http_$status"
}
