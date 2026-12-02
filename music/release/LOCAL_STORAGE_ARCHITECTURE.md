# MRX Music — Android Local-First Storage Architecture (`LOCAL_STORAGE_ARCHITECTURE.md`)

- **Repository / Branch:** `https://github.com/idzamshah79-gif/mrx` · `feat/local-first-android` ([PR #3](https://github.com/idzamshah79-gif/mrx/pull/3), branched from [PR #2](https://github.com/idzamshah79-gif/mrx/pull/2) `3bec42e`)
- **Application Identity:** `com.mrx.music` (`prod` flavor), `com.dev.mrx.music` (`dev` side-by-side development flavor), `com.mrx.music.tv` (`:tv`), version `1.10.1` (`versionCode = 43`)
- **Authentication Model:** **No mandatory MRX user registration, login, password storage, or cloud user profile database.**

---

## 1. Initial Architecture Discovered vs Upgrades Implemented

### Discovered Baseline (Read-Only Inventory)
1. **Zero Mandatory Account / Login Infrastructure:** `MrxMusicApplication` opens directly into local/media browsing and offline playback. `AuthStore.kt` holds only optional third-party service credentials (YouTube Music WebView cookies, Discord RPC bearer token, Last.fm/ListenBrainz/Spotify integrations), while Listen Together retains ephemeral 192-bit room tokens via `EncryptedPrefs` / `PartySecretStore`.
2. **Legacy Local Persistence:** Personal playlists (`OfflinePlaylists.kt`, `LocalPlaylistStore.kt`), listening stats (`ListeningStats.kt`), download records (`Downloads.kt`), queue snapshots (`LastPlayed.kt`), settings (`AppSettings.kt`), and search history (`SearchHistory.kt`) relied on `SharedPreferences` JSON serialization + monthly JSON files + `MediaStore` (`DownloadStore.kt`) + `CanvasCache.kt` (`StandaloneDatabaseProvider`).
3. **Missing Relational DB & DataStore Layers:** `androidx.room` and `androidx.datastore` were absent across `:app` and `:tv`.

### Implemented Local-First Storage Layers (`feat/local-first-android`)
- Added KSP (`2.3.6`), **AndroidX Room** (`2.7.2`), and **AndroidX DataStore Preferences** (`1.2.1`) across `music/release/build.gradle.kts`, `app/build.gradle.kts`, and `tv/build.gradle.kts` (since `:tv` compiles `app/src/main/java`).

---

## 2. Room Database Schema (`com.mrx.music.db.MrxLocalDatabase`)

Database file: `mrx_local.db` (`SCHEMA_VERSION = 1`, `exportSchema = true`, foreign keys enforced via `PRAGMA foreign_keys=ON`).

| Table (`@Entity`) | Primary Key | Foreign Keys & Referential Actions | Indexes | Purpose |
| :--- | :--- | :--- | :--- | :--- |
| `local_tracks` | `track_key` (`videoId` or `"uri:<localUri>"`) | — | `local_uri`, `video_id`, `title` | Normalized canonical track catalog & local playback metadata (title, artist, album, `local_uri`, `local_path`, track number, timestamps) |
| `favorite_tracks` | `track_key` | `track_key -> local_tracks(track_key)` `ON DELETE CASCADE` | `added_at_ms`, `sort_order` | Offline/local favorites list synced with `OfflinePlaylists` (`LIKED_ID`) |
| `playlists` | `id` (`"offline:..."` / `"local:..."`) | — | `(source_type, sort_order)` | User-created playlists + built-in Liked system playlist |
| `playlist_tracks` | `(playlist_id, track_key)` | `playlist_id -> playlists(id)` `CASCADE`; `track_key -> local_tracks(track_key)` `CASCADE` | `(playlist_id, position)`, `track_key` | Normalized M:N join preventing duplicate rows per playlist and preserving exact sort order (`position`) |
| `listening_history` | `id` (auto-gen `Long`) | `track_key -> local_tracks(track_key)` `ON DELETE CASCADE` | `played_at_ms`, `(track_key, played_at_ms)` | Chronological play history (`ORDER BY played_at_ms DESC`), trimmed safely (default max 5,000 events) |
| `listening_progress` | `track_key` | `track_key -> local_tracks(track_key)` `ON DELETE CASCADE` | `updated_at_ms` | Resumable listening position, track duration, and completion state |
| `download_records` | `video_id` | `track_key -> local_tracks(track_key)` `ON DELETE SET NULL` | `status`, `updated_at_ms`, `track_key` | Durable download metadata (`PENDING`, `DOWNLOADING`, `COMPLETED`, `FAILED`, file URI, format badge, creation timestamp) |
| `search_history_records` | `entry_key` | — | `(kind, recorded_at_ms)` | Recent entity searches (`ENTITY`) and addon search queries (`ADDON`) |

### Transaction & Concurrency Guarantees (`LocalLibraryDao`, `LocalLibraryRepository`)
- Compound updates execute inside `@Transaction` methods (`replacePlaylistsForSourceTx`, `replaceFavoritesTx`, `recordPlaybackSampleTx`, `replaceCompletedDownloadsTx`, `replaceSearchHistoryKindTx`) rather than piecemeal deletes/inserts.
- `LocalLibraryRepository` serializes async IO writes using `Mutex` (`writeMutex`) on `Dispatchers.IO` so bursts of likes, skips, or batch downloads cannot interleave out of order.
- Degrades safely to no-ops in pure JVM unit tests when Room native SQLite framework is not attached.

---

## 3. Android DataStore Configuration (`SettingsDataStore.kt`)

- Backed by `androidx.datastore:datastore-preferences:1.2.1` (`PreferenceDataStoreFactory`) stored at `filesDir/datastore/mrx_music_settings.preferences_pb`.
- Covers scalar & string-set user preferences: **theme** (`theme`, `app_font`, `reduce_animation`), **audio preferences** (`audio_quality_wifi`, `audio_quality_cellular`, `crossfade`, `smart_fade`, `skip_silence`, `dolby_atmos`, `spatial_audio`, `eq_*`, `playback_speed`, bit-perfect prefs), **playback & repeat/shuffle** (`autoplay`, `repeat_mode`, `shuffle_enabled`, `best_part_only`, `dont_repeat_suggestions`), and **UI/app configuration** (`wifi_only_downloads`, `download_quality`, `export_downloads`, sort/view prefs, onboarding completion).
- **Strict Exclusion Guard (`SettingsDataStore.isSettingsDataStoreKey`):** Explicitly excludes large blobs (`search_history`, `addon_search_history`, `downloaded_*`, `pending_download_*`) and ALL sensitive credentials (`lastfm_*`, `listenbrainz_token`, `spotify_spdc_token`, WebDAV/SMB passwords, plus defensive substring checks for `password`/`secret`/`token`/`cookie`).

---

## 4. Internal & Scoped File Storage (`StorageManager.kt`, `DownloadStore.kt`)

| Storage Location | Purpose | Lifecycle & Corruption Prevention |
| :--- | :--- | :--- |
| `MediaStore.Audio` (`Music/MRX Music/`) | User-exported audio downloads (API 29+) or `Environment` path (API 26–28) | API 29+ sets `IS_PENDING = 1` until stream + tagging commit finishes; API 26–28 writes `.part` suffix and renames atomically on completion (`DownloadStore.reserveAndBegin`). Pre-checks disk headroom (`TRANSFER_HEADROOM_BYTES = 8 MB`). |
| `app.filesDir/downloads` & `app.filesDir/offline-hls` | App-private audio packages (HLS/DASH segments, offline tracks) | Unreferenced packages interrupted by process death are cleaned off the startup critical path by `Downloads.reclaimOrphanedPackages`. |
| `app.filesDir/chords` | Saved user chord sheets (`ChordSheetStore`) | Protected user data excluded from cache clear operations (`StorageManager.clearSafeTemporaryCaches`). |
| `app.noBackupFilesDir/audio_cache` | ExoPlayer streamed song cache | Excluded from cloud backup; **not** wiped on APK `versionCode` upgrade (`MrxMusicApplication.onCreate`). |
| `app.cacheDir/{image_cache,canvas,shared,updates}` | Coil artwork disk cache, Canvas MP4 cache (`StandaloneDatabaseProvider`), Replay share exports, updater APKs | `image_cache` cleared cleanly on `versionCode` upgrade; `FileProvider` (`file_paths.xml`) strictly exposes only `cache/shared/` and `cache/updates/`. |

---

## 5. Secure Storage & Auto-Backup / Update Safety

- **Keystore Encryption (`EncryptedPrefs.kt`, `AuthStore.kt`, `PartySecretStore.kt`):** Sensitive third-party cookies/tokens and Listen Together room tokens/pseudonym secrets live in `EncryptedSharedPreferences` (`AES256-SIV` keys, `AES256-GCM` values wrapped by Android Keystore `MasterKey` `AES256_GCM`).
- **Update & Backup Preservation (`AndroidManifest.xml`, `backup_rules.xml`, `data_extraction_rules.xml`):**
  - `android:applicationId="com.mrx.music"` (`prod`), `android:usesCleartextTraffic="false"`, `android:allowBackup="true"`.
  - Sensitive files (`mrx_music_auth*`, `mrx_music_sources*`, `mrx_music_tester*`, `mrx_music_addon_auth*`, `mrx_music_party_secret*`, `mrx_music_listen_together.xml`, `mrx_music_drive_backup.xml`, `listening-peers/`, `listening-synced/`) are explicitly excluded from cloud backup and device transfer (`CredentialBackupPolicyTest`).
  - `mrx_local.db` (Room), `datastore/mrx_music_settings.preferences_pb` (DataStore), and legacy JSON/SharedPreferences stores survive APK upgrades intact.
  - **Migration Strategy:** Non-destructive first-launch backfill in `MrxMusicApplication.onCreate` + `SettingsDataStore.init` imports existing `OfflinePlaylists`, `LocalPlaylistStore`, `Downloads`, `LastPlayed`, `SearchHistory`, and `AppSettings` without deleting source files (`MrxLocalDatabase` never enables `fallbackToDestructiveMigration()`). Future schema changes append explicit `Migration(N, N + 1)` entries to `MrxLocalDatabase.ALL_MIGRATIONS`.

---

## 6. Offline-First vs Optional Backend Capabilities

| Capability | Offline Behavior | Backend / Network Role |
| :--- | :--- | :--- |
| Local device files (`LocalMediaRepository`), Downloads, Offline Playlists, Favorites, Local Playlists, Chords, Listening History, Replay Stats, App Settings | **100% available offline** (Room, DataStore, `MediaStore`, `filesDir`, `AudioCache`) | Zero server dependency; never blocks app launch or playback |
| Listen Together (`ListenTogether`, `BackendManager`) | App opens & plays offline normally if backend is offline (`BackendHealth.OFFLINE`) | Optional Rust Backend (`/api/parties`, `/ws/parties/:code`) using ephemeral 192-bit party tokens |
| Listening Streak Cloud Sync & Leaderboard | Tracks local streaks offline in `ListeningStreakStore` / `ListeningStats` | Optional sync via `/api/v1/streak/*` with `X-Client-ID` + `Idempotency-Key` |
| Presence / App Update Check | Non-blocking background checks; silent retry/skip offline | `/api/presence`, `/api/v1/app/version`, GitHub Releases |
