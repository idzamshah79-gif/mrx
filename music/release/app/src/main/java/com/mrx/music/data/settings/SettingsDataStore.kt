package com.mrx.music.data.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException

/**
 * Android DataStore backing user preferences (theme, audio, playback, repeat/shuffle,
 * UI behavior, and app configuration).
 *
 * Non-destructively mirrors `"mrx_music_settings"` SharedPreferences via an explicit
 * one-time idempotent backfill plus change listener so existing callers and
 * [AppSettings.exportPrefs] keep working identically while DataStore maintains the
 * crash-safe protobuf preference store under `files/datastore/`.
 *
 * Large payloads (download maps, search history) and sensitive credentials
 * (Last.fm, ListenBrainz, Spotify, Discord, YouTube cookies) are explicitly excluded.
 */
object SettingsDataStore {

    const val DATASTORE_FILE_NAME = "mrx_music_settings.preferences_pb"
    private val KEY_MIGRATED = booleanPreferencesKey("mrx_ds_legacy_migrated")

    private val EXCLUDED_SECRET_KEYS = setOf(
        "lastfm_session_key",
        "lastfm_api_key",
        "lastfm_secret",
        "listenbrainz_token",
        "spotify_spdc_token",
        "webdav_password",
        "smb_password",
    )

    private val EXCLUDED_LARGE_OR_NON_PREF_KEYS = setOf(
        "search_history",
        "addon_search_history",
        "downloaded_tracks",
        "downloaded_tracks_metadata",
        "downloaded_collections",
        "pending_download_jobs_v1",
    )

    @Volatile
    private var dataStore: DataStore<Preferences>? = null

    private var listenerRef: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()

    /**
     * Returns true iff [key] is an app/theme/audio/playback/UI configuration key
     * appropriate for DataStore (excludes secrets and large collection blobs).
     */
    internal fun isSettingsDataStoreKey(key: String): Boolean {
        if (key.isBlank()) return false
        val lower = key.lowercase()
        if (key in EXCLUDED_SECRET_KEYS || key in EXCLUDED_LARGE_OR_NON_PREF_KEYS) return false
        if (lower.startsWith("downloaded_") || lower.startsWith("pending_download_")) return false
        if (lower.contains("password") || lower.contains("secret") || lower.contains("token") || lower.contains("cookie")) {
            return false
        }
        return true
    }

    fun init(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("mrx_music_settings", Context.MODE_PRIVATE)
        if (dataStore == null) {
            synchronized(this) {
                if (dataStore == null) {
                    val targetFile = File(app.filesDir, "datastore/$DATASTORE_FILE_NAME")
                    targetFile.parentFile?.mkdirs()
                    dataStore = PreferenceDataStoreFactory.create(
                        produceFile = { targetFile },
                    )
                }
            }
        }

        if (listenerRef == null) {
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, changedKey ->
                if (changedKey == null) {
                    mirrorAll(sp.all)
                } else if (isSettingsDataStoreKey(changedKey)) {
                    mirrorSingle(changedKey, sp.all[changedKey])
                }
            }
            listenerRef = listener
            prefs.registerOnSharedPreferenceChangeListener(listener)
        }

        val initialSnapshot = prefs.all
        ioScope.launch {
            backfillIfNeeded(initialSnapshot)
        }
    }

    val preferencesFlow: Flow<Preferences>
        get() = (dataStore?.data ?: kotlinx.coroutines.flow.flowOf(emptyPreferences()))
            .catch { err ->
                if (err is IOException) emit(emptyPreferences()) else throw err
            }

    fun themeNameFlow(): Flow<String> = preferencesFlow.map { it[stringPreferencesKey("theme")] ?: "SYSTEM" }

    fun repeatModeFlow(): Flow<Int> = preferencesFlow.map { it[intPreferencesKey("repeat_mode")] ?: 0 }

    fun shuffleEnabledFlow(): Flow<Boolean> = preferencesFlow.map { it[booleanPreferencesKey("shuffle_enabled")] ?: false }

    private suspend fun backfillIfNeeded(snapshot: Map<String, *>) {
        val store = dataStore ?: return
        writeMutex.withLock {
            runCatching {
                store.edit { mutable ->
                    snapshot.forEach { (key, value) ->
                        if (isSettingsDataStoreKey(key)) {
                            writeValue(mutable, key, value)
                        }
                    }
                    mutable[KEY_MIGRATED] = true
                }
            }
        }
    }

    private fun mirrorAll(snapshot: Map<String, *>) {
        val store = dataStore ?: return
        ioScope.launch {
            writeMutex.withLock {
                runCatching {
                    store.edit { mutable ->
                        val existingKeys = mutable.asMap().keys.map { it.name }.toSet()
                        existingKeys
                            .filter { it != KEY_MIGRATED.name && it !in snapshot.keys }
                            .forEach { removeKey(mutable, it) }
                        snapshot.forEach { (key, value) ->
                            if (isSettingsDataStoreKey(key)) {
                                writeValue(mutable, key, value)
                            }
                        }
                        mutable[KEY_MIGRATED] = true
                    }
                }
            }
        }
    }

    private fun mirrorSingle(key: String, value: Any?) {
        val store = dataStore ?: return
        ioScope.launch {
            writeMutex.withLock {
                runCatching {
                    store.edit { mutable ->
                        if (value == null) {
                            removeKey(mutable, key)
                        } else {
                            writeValue(mutable, key, value)
                        }
                    }
                }
            }
        }
    }

    private fun writeValue(mutable: MutablePreferences, key: String, value: Any?) {
        when (value) {
            is Boolean -> mutable[booleanPreferencesKey(key)] = value
            is Int -> mutable[intPreferencesKey(key)] = value
            is Long -> mutable[longPreferencesKey(key)] = value
            is Float -> mutable[floatPreferencesKey(key)] = value
            is String -> mutable[stringPreferencesKey(key)] = value
            is Set<*> -> {
                val strings = value.filterIsInstance<String>().toSet()
                mutable[stringSetPreferencesKey(key)] = strings
            }
        }
    }

    private fun removeKey(mutable: MutablePreferences, key: String) {
        mutable.remove(booleanPreferencesKey(key))
        mutable.remove(intPreferencesKey(key))
        mutable.remove(longPreferencesKey(key))
        mutable.remove(floatPreferencesKey(key))
        mutable.remove(stringPreferencesKey(key))
        mutable.remove(stringSetPreferencesKey(key))
    }
}
