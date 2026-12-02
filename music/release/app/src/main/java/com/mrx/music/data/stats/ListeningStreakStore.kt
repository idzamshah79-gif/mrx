package com.mrx.music.data.stats

import android.content.Context
import android.content.SharedPreferences
import com.mrx.music.BuildConfig
import com.mrx.music.data.Http
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

/**
 * Pure JVM streak calculation rules matching MRX Web & Go Backend `/api/v1/streak`:
 * - A day qualifies toward a streak only after >= 60 seconds (`QUALIFY_MS`) of real playback.
 * - Streak stays alive if today OR yesterday met `QUALIFY_MS` (preserving unbroken chain until midnight passes).
 * - Never fabricates streaks or qualifying days.
 */
object StreakPolicy {
    const val QUALIFY_MS: Long = 60_000L
    const val DEFAULT_GOAL_MINUTES: Int = 15

    data class DayStatus(
        val date: LocalDate,
        val listenedMs: Long,
        val qualified: Boolean,
        val goalReached: Boolean,
    )

    data class StreakSnapshot(
        val currentStreakDays: Int,
        val longestStreakDays: Int,
        val totalQualifyingDays: Int,
        val todayListenedMs: Long,
        val todayQualified: Boolean,
        val todayGoalReached: Boolean,
        val dailyGoalMinutes: Int,
        val last7Days: List<DayStatus>,
        val monthDays: Map<LocalDate, DayStatus>,
    )

    fun compute(
        dayMsByIso: Map<String, Long>,
        today: LocalDate = LocalDate.now(),
        dailyGoalMinutes: Int = DEFAULT_GOAL_MINUTES,
        displayMonth: YearMonth = YearMonth.from(today),
    ): StreakSnapshot {
        val goalMinutes = dailyGoalMinutes.coerceIn(5, 180)
        val goalMs = goalMinutes.toLong() * 60_000L

        val parsed = HashMap<LocalDate, Long>(dayMsByIso.size)
        for ((iso, ms) in dayMsByIso) {
            val d = runCatching { LocalDate.parse(iso) }.getOrNull() ?: continue
            if (ms > 0L) parsed[d] = (parsed[d] ?: 0L) + ms
        }

        val qualifyingDates = parsed.filterValues { it >= QUALIFY_MS }.keys.sorted()
        var longest = 0
        var run = 0
        var prev: LocalDate? = null
        for (date in qualifyingDates) {
            run = if (prev?.plusDays(1) == date) run + 1 else 1
            if (run > longest) longest = run
            prev = date
        }

        val anchor = when {
            (parsed[today] ?: 0L) >= QUALIFY_MS -> today
            (parsed[today.minusDays(1)] ?: 0L) >= QUALIFY_MS -> today.minusDays(1)
            else -> null
        }
        var current = 0
        if (anchor != null) {
            var cursor: LocalDate = anchor
            while ((parsed[cursor] ?: 0L) >= QUALIFY_MS) {
                current++
                cursor = cursor.minusDays(1)
            }
        }

        val todayMs = parsed[today] ?: 0L
        val last7 = (6 downTo 0).map { offset ->
            val d = today.minusDays(offset.toLong())
            val ms = parsed[d] ?: 0L
            DayStatus(
                date = d,
                listenedMs = ms,
                qualified = ms >= QUALIFY_MS,
                goalReached = ms >= goalMs,
            )
        }

        val monthMap = LinkedHashMap<LocalDate, DayStatus>()
        for (day in 1..displayMonth.lengthOfMonth()) {
            val d = displayMonth.atDay(day)
            val ms = parsed[d] ?: 0L
            monthMap[d] = DayStatus(
                date = d,
                listenedMs = ms,
                qualified = ms >= QUALIFY_MS,
                goalReached = ms >= goalMs,
            )
        }

        return StreakSnapshot(
            currentStreakDays = current,
            longestStreakDays = maxOf(longest, current),
            totalQualifyingDays = qualifyingDates.size,
            todayListenedMs = todayMs,
            todayQualified = todayMs >= QUALIFY_MS,
            todayGoalReached = todayMs >= goalMs,
            dailyGoalMinutes = goalMinutes,
            last7Days = last7,
            monthDays = monthMap,
        )
    }
}

/**
 * Tracks real daily listening streaks backed by [ListeningStats] + permanent local snapshot
 * (`filesDir/stats/streak_state.json`), and queues offline check-ins to MRX Backend `/api/v1/streak`.
 */
object ListeningStreakStore {
    private const val PREFS_NAME = "mrx_music_streak_prefs"
    private const val KEY_CLIENT_ID = "client_id"
    private const val KEY_GOAL_MIN = "daily_goal_minutes"
    private const val STATE_FILE = "streak_state.json"
    private const val SYNC_THRESHOLD_MS = 15_000L

    @Serializable
    data class PendingCheckIn(
        val sessionId: String,
        val listenedMs: Long,
        val dateIso: String,
        val tzOffsetMin: Int,
    )

    @Serializable
    internal data class BackendCheckInPayload(
        val clientId: String,
        val sessionId: String,
        val trackId: String = "",
        val listenedSeconds: Int,
        val localDate: String,
        val timezoneOffsetMinutes: Int,
    )

    @Serializable
    private data class PersistedStreakState(
        val dayMs: Map<String, Long> = emptyMap(),
        val pendingCheckIns: List<PendingCheckIn> = emptyList(),
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    private var stateFile: File? = null
    private lateinit var prefs: SharedPreferences
    private var dayMs: MutableMap<String, Long> = HashMap()
    private var pendingOutbox: MutableList<PendingCheckIn> = mutableListOf()
    private var sessionAccumulatedMs: Long = 0L
    private var currentSessionId: String = UUID.randomUUID().toString()
    private var activeGoalMinutes: Int = StreakPolicy.DEFAULT_GOAL_MINUTES

    private val _snapshot = MutableStateFlow(StreakPolicy.compute(emptyMap()))
    val snapshot: StateFlow<StreakPolicy.StreakSnapshot> = _snapshot.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    fun init(context: Context) {
        val app = context.applicationContext
        prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_CLIENT_ID)) {
            prefs.edit().putString(KEY_CLIENT_ID, UUID.randomUUID().toString()).apply()
        }
        activeGoalMinutes = prefs.getInt(KEY_GOAL_MIN, StreakPolicy.DEFAULT_GOAL_MINUTES)
            .coerceIn(5, 180)
        val dir = File(app.filesDir, "stats").apply { mkdirs() }
        val file = File(dir, STATE_FILE)
        stateFile = file

        synchronized(lock) {
            val loaded = file.takeIf { it.isFile }?.let {
                runCatching { json.decodeFromString<PersistedStreakState>(it.readText()) }.getOrNull()
            }
            if (loaded != null) {
                dayMs = loaded.dayMs.toMutableMap()
                pendingOutbox = loaded.pendingCheckIns.toMutableList()
            }
            // Merge any historical buckets from ListeningStats without downward overwrite.
            ListeningStats.allDayMs().forEach { (date, ms) ->
                dayMs[date] = maxOf(dayMs[date] ?: 0L, ms)
            }
            publishLocked()
            persistLocked()
        }
        flushOutboxAsync()
    }

    fun setDailyGoalMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(5, 180)
        activeGoalMinutes = clamped
        if (this::prefs.isInitialized) {
            prefs.edit().putInt(KEY_GOAL_MIN, clamped).apply()
        }
        synchronized(lock) { publishLocked() }
    }

    fun snapshotForMonth(month: YearMonth): StreakPolicy.StreakSnapshot = synchronized(lock) {
        StreakPolicy.compute(dayMs, LocalDate.now(), activeGoalMinutes, month)
    }

    /** Called by [ListeningRecorder] after real playback delta [deltaMs] has elapsed. */
    fun onPlaybackDelta(deltaMs: Long) {
        if (deltaMs <= 0L) return
        val today = LocalDate.now()
        val iso = today.toString()
        var queued = false
        synchronized(lock) {
            dayMs[iso] = (dayMs[iso] ?: 0L) + deltaMs
            sessionAccumulatedMs += deltaMs
            if (sessionAccumulatedMs >= SYNC_THRESHOLD_MS) {
                val tzMin = ZoneId.systemDefault().rules.getOffset(java.time.Instant.now()).totalSeconds / 60
                pendingOutbox += PendingCheckIn(
                    sessionId = currentSessionId,
                    listenedMs = sessionAccumulatedMs,
                    dateIso = iso,
                    tzOffsetMin = tzMin,
                )
                sessionAccumulatedMs = 0L
                currentSessionId = UUID.randomUUID().toString()
                queued = true
            }
            publishLocked()
            persistLocked()
        }
        if (queued) flushOutboxAsync()
    }

    internal fun buildCheckInPayloadJson(clientId: String, item: PendingCheckIn): String {
        val seconds = (item.listenedMs / 1000L).coerceIn(1L, 86_400L).toInt()
        val body = BackendCheckInPayload(
            clientId = clientId,
            sessionId = item.sessionId,
            listenedSeconds = seconds,
            localDate = item.dateIso,
            timezoneOffsetMinutes = item.tzOffsetMin,
        )
        return json.encodeToString(body)
    }

    private val _syncError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val syncError: StateFlow<String?> = _syncError.asStateFlow()

    fun flushOutboxAsync() {
        val baseUrl = com.mrx.music.data.BackendManager.sanitizeEndpointUrl(
            com.mrx.music.data.BackendManager.currentBaseUrl().ifBlank { BuildConfig.LISTEN_TOGETHER_SERVER },
            allowLocalhostHttp = true,
        ) ?: return
        if (!this::prefs.isInitialized) return
        val clientId = prefs.getString(KEY_CLIENT_ID, null) ?: return
        scope.launch {
            val batch = synchronized(lock) { pendingOutbox.toList() }
            if (batch.isEmpty()) return@launch
            _syncing.value = true
            try {
                if (com.mrx.music.data.BackendManager.currentBaseUrl() != baseUrl) {
                    com.mrx.music.data.BackendManager.configure(
                        primaryUrl = baseUrl,
                        failoverEnabled = false,
                        allowLocalhostHttp = true,
                    )
                }
                val delivered = HashSet<String>()
                var failureMessage: String? = null
                for (item in batch) {
                    val payload = buildCheckInPayloadJson(clientId, item)
                    val outcome = try {
                        com.mrx.music.data.BackendManager.postJson(
                            path = "/api/v1/streak/check-in",
                            jsonBody = payload,
                            headers = mapOf("X-Client-ID" to clientId),
                            idempotencyKey = item.sessionId,
                            maxAttempts = 3,
                            initialBackoffMs = 300L,
                            timeoutMs = 10_000L,
                        )
                        1 // delivered
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (httpErr: com.mrx.music.data.BackendManager.BackendHttpException) {
                        if (httpErr.statusCode in 400..499) {
                            2 // malformed/rejected permanently: drop so queue doesn't wedge
                        } else {
                            failureMessage = "Server unavailable (HTTP ${httpErr.statusCode}). Queued offline."
                            0
                        }
                    } catch (_: Exception) {
                        failureMessage = "Offline — streak progress queued locally and will sync automatically."
                        0
                    }
                    if (outcome == 1 || outcome == 2) delivered += item.sessionId else break
                }
                _syncError.value = failureMessage
                if (delivered.isNotEmpty()) {
                    synchronized(lock) {
                        pendingOutbox.removeAll { it.sessionId in delivered }
                        persistLocked()
                    }
                }
            } finally {
                _syncing.value = false
            }
        }
    }

    private fun publishLocked() {
        _snapshot.value = StreakPolicy.compute(dayMs, LocalDate.now(), activeGoalMinutes)
    }

    private fun persistLocked() {
        val file = stateFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "$STATE_FILE.tmp")
            tmp.writeText(json.encodeToString(PersistedStreakState(dayMs.toMap(), pendingOutbox.toList())))
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }
}
