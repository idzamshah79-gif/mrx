# MRX Music — Feature Inventory & Compatibility Matrix (`FEATURE_INVENTORY.md`)

**Sources Verified:**
- **Old APK:** `C:\Users\USER\Music\BitChord-v1.10.1.apk` (`com.music.bitchord` v1.10.1, `classes.dex` + `classes2.dex` + `AndroidManifest.xml` + `resources.arsc`)
- **Existing Source:** `C:\Users\USER\Music\BitChord-1.10.1\` & partial rename `C:\Users\USER\mrx.c\music\`

---

## 1. Requested Core Compatibility Matrix

| Feature | Old APK (`BitChord-v1.10.1.apk`) | MRX Music Android (`:app`) | MRX Music Web (`web/app`) | Notes |
| :--- | :--- | :--- | :--- | :--- |
| **Music playback** | Present (`PlaybackService`, Media3 ExoPlayer 1.11.0, `FfmpegAudioRenderer`, crossfade, Automix, DSD, bit-perfect USB/Oboe) | **Preserved & Rebuilt** (`com.mrx.music`, fixed C++ `mrx_music::` namespaces across 18 files) | **Implemented** (`youtubei.js`, `shaka-player`, `hls.js`, Web Audio Automix) | Android native `.so` build verified via GitHub Actions NDK/CMake |
| **Lyrics** | Present (10+ providers + `EmbeddedLyrics` + word/syllable sync) | **Preserved & Enhanced** | **Implemented** (`@uimaxbai/am-lyrics`, honest state indicators) | Word/line timing preserved cleanly |
| **Album library & Playlists** | Present (`LibraryScreen`, `OfflinePlaylists`, `LocalPlaylistStore`) | **Upgraded** (`PlaylistPortability`: reorder, sort, duplicate, M3U/JSON import & export) | **Implemented** (`/playlists`: create, rename, duplicate, reorder, sort, artwork, M3U/JSON) | Favorites & Recently Played live-updated |
| **MP3 downloads & tagging** | Partial (`DownloadService` missed `.mp3` metadata) | **Upgraded** (`Mp3Id3Tagger` UTF-8 ID3v2.4 `TIT2`, `TPE1`, `TALB`, `USLT`, `TXXX`, `APIC`) | **Official APK card** in `/storage` (no fake media server) | `Mp3Id3TaggerTest` verifies MPEG frames & tag round-trip |
| **Dynamic Island** | **Not present** | **Implemented** (`DynamicIslandPlayer.kt` `LaunchedEffect(visible)`, single-layer glass shadow, cutout-safe insets, detail-header yield) | Interactive compact & fullscreen glass player bar | No overlap on detail or search headers |
| **Liquid Glass & Themes** | Dark/Light + `Kyant0/backdrop` | **Refined** (`LiquidGlass.kt`, `glassEdgeColor`, Haze fallback) | **Implemented** (Light / Dark / System switcher, WCAG AA verified contrast) | Theme persists across reloads |
| **Poster Studio** | **Not present** | **Implemented** (`PosterEngine`, `PosterStudioScreen`: 1–5 songs, gallery photo zoom/pan, 4 glass styles, Undo/Redo, PNG/JPEG export & share) | **Implemented** (`/poster-studio`: Canvas PNG/JPG export & Web Share) | Enforces `<= 5` track limit cleanly |
| **Guitar Chords** | **Not present** | **Implemented** (`ChordEngine`, `ChordsScreen`: 14+ chords + extensions, Canvas fretboard, transpose, capo, tunings, ChordPro, honest timestamp check) | **Implemented** (`/chords`: SVG fretboard, ChordPro, transpose, capo, tunings) | Never fabricates unverified chords or fake timestamps |
| **Listening Streak** | Annual/month stats only (`Replay`) | **Implemented** (`ListeningStreakStore`, `StreakScreen`: 60s qualifying rule, calendar grid, daily goal presets, offline backend sync) | **Implemented** (`/streak`: 7-day strip, monthly grid, `/api/v1/streak` sync) | Backed by real active playback delta only |
| **Cache & Storage Manager** | Basic cache toggles | **Implemented** (`StorageManager`, `StorageManagementScreen`: protected data vs disposable caches + `StatFs`) | **Implemented** (`/storage`: safe clearable cache vs permanent user data) | Downloads & Playlists strictly protected |
| **In-App APK Updater** | Basic GitHub check | **Hardened** (`AppUpdateChecker`: backend `/api/v1/app/version` primary + GitHub fallback, Range `.part` resume, SHA-256 & signing cert check) | Official release & SHA-256 display in `/storage` | Rejects mismatched signing certificates |
| **Discord RPC & Invites** | Hardcoded third-party App ID & invite link | **Cleared** (`DiscordApplication.ID = ""`, conditional metadata/assets omitted, invite link removed until user creates server) | **Cleared** (`APPLICATION_ID = ""` in `web/extension/lib/discord.ts`) | Ready for new owner Discord credentials |
| **Memory MCP** | **Not present** | — | — | **Implemented** (`tools/memory-mcp/server.mjs` registered as `mrx-memory`) |

---

## 2. Full Application Feature Inventory (Verified in APK & Source)

### A. Playback Engine & Audio DSP
- **Media3 ExoPlayer (`1.11.0`)**: Progressive, HLS (`media3-exoplayer-hls`), DASH (`media3-exoplayer-dash`), OkHttp datasource (`ChunkedDataSource`, `AudioCache`, `DynamicLruCacheEvictor`).
- **FFmpeg Software Decoder (`libffmpegJNI.so`)**: ALAC, AC-4, E-AC-3/AC-3, TrueHD, DTS fallback.
- **Bit-Perfect & USB DAC (`lib*_exclusive.so`, `lib*_usb.so`)**: Oboe 1.11.0 AAudio exclusive mode + userspace libusb 1.0.27 (`UsbDirectDevices`, `DacVolume`).
- **DSD / SACD (`lib*_dsd.so`, `lib*_dst.so`)**: DSF/DFF container extraction, 1-bit DSD decimation to float PCM, DST lossless decoding.
- **Automix & LoopMix (`lib*_analysis.so`, `lib*_loopmix.so`, ONNX Runtime `1.28.0`)**: On-device tempo/beat/downbeat/key/vocal analysis, Signalsmith Stretch two-deck bar looping, `TransitionPlanner`.
- **DSP & Equalizer**: `EqualizerProcessor` + `EqualizerScreen` (Dynamic 2D tone pad + 7-band manual graphic EQ + presets + balance), `LoudnessProcessor`, `SpatialAudioProcessor`, `CrossfadeController` (0–12s), playback speed (`0.5×–2.0×`), skip silence, `SleepTimer`.

### B. Background Playback, System Surfaces & Casting
- **MediaLibraryService (`PlaybackService`)**: Foreground service (`FOREGROUND_SERVICE_MEDIA_PLAYBACK`), lock-screen/notification media controls, Android Auto (`com.google.android.gms.car.application`), Bluetooth telemetry (`BluetoothAudioTracker`), MediaButtonReceiver.
- **Home Widgets & Quick Settings Tile**: `MediaWidgetSquare`, `MediaWidgetWide`, `MediaWidgetPill` (4×1 capsule widget), `PlaybackTile` (`QS_TILE`).
- **Google Cast**: `CastController`, `CastPlayback`, `CastOptionsProvider` (`play-services-cast-framework`).
- **Wear OS Companion (`:wearos`)**: Remote control & now-playing sync via Wearable Data Layer (`WearCommandService`, `WearBridge`, `WatchInstaller` via `libadb-android`).
- **Android TV App (`:tv`)**: Dedicated TV UI sharing `:shared` and `:sharedUi`.

### C. Music Discovery, Metadata, Lyrics & Library
- **YouTube Music / Innertube**: `Innertube`, `InnerTubeXResolver` (`innertubex-android:v0.7.0`), `NewPipeExtractor:v0.26.3` (signature & `n`-throttling), `PoTokenWebView` botguard handling, `YtMusicLoginScreen`.
- **Additional Authorized / Pluggable Sources**: `JioSaavnService`, `ModuleManager` (`QuickJsExecutor`), `AddonClient`, `SmbRepository` (SMBJ), `WebDavRepository`, `LocalMediaRepository` (MediaStore audio + ID3/embedded art/duration/bitrate).
- **Lyrics Stack**: 10+ online providers + `EmbeddedLyrics`, `EnhancedLrc`, syllable/word-level timing (`LyricClock`), `LyricsTranslation`, `LyricsShareVideo` (`media3-transformer`).
- **Visual Canvas & Artwork**: `AppleMusicCanvas`, `SpotifyCanvas`, `TidalCanvas`, `CommunityCanvas`, `ArtistSignatures`, `Palette` dynamic mesh gradients (`ArtworkMeshBackdrop`).

### D. Downloads & Offline Persistence
- **`DownloadService` + `DrainSupervisor` + `DownloadRecoveryWorker`**: Foreground `dataSync` service with 4-worker concurrent queue, process-death recovery (`WorkManager`), `DownloadManagerSheet` UI, `PlaylistSync`.
- **Container & Tagging**: `Downloader.kt` detects `FLAC`, `MP4 (m4a)`, `MP3`, `ADTS`, `WEBM`; `OfflineDash`, `OfflineHls`; `MediaTagger` embeds artwork, title, artist, album, lyrics into `m4a`, `flac`, `webm` (**MP3 ID3 tagging missing — planned for MRX Music**).

### E. Accounts, Social, Backup & Stats
- **Accounts**: Google/YTM WebView auth (`EncryptedPrefs`), Spotify library import, Discord Rich Presence (`DiscordRPC` + `KizzyRPC`), Last.fm + ListenBrainz scrobbling (`ScrobbleOutbox`).
- **Listen Together**: Go WebSocket party server (`backend/`) + invite links (`https://<domain>/invite/<code>`, custom URI scheme).
- **Backup & Replay**: Google Drive REST backup (`DriveBackup`) + annual/heatmap `Replay` stats (`ListeningRecorder`).

### F. Web Player & Browser Extension (`web/`)
- **Web App (`web/app`)**: React 19 + Vite 8 + Tailwind CSS 4 SPA with YouTube/Innertube playback (`youtubei.js`, `shaka-player`, `hls.js`), Web Audio Automix (`essentia.js`, `onnxruntime-web`, `signalsmith-stretch`), `@uimaxbai/am-lyrics`, Listen Together party client, `vercel.json` SPA config.
- **Browser Extension (`web/extension`)**: WXT Chrome/Firefox extension bridging YouTube/Spotify/Discord sessions to the allowed web origins.
