# MRX Music — Feature Inventory & Compatibility Matrix (`FEATURE_INVENTORY.md`)

**Sources Verified:**
- **Old APK:** `C:\Users\USER\Music\BitChord-v1.10.1.apk` (`com.music.bitchord` v1.10.1, `classes.dex` + `classes2.dex` + `AndroidManifest.xml` + `resources.arsc`)
- **Existing Source:** `C:\Users\USER\Music\BitChord-1.10.1\` & partial rename `C:\Users\USER\mrx.c\music\`

---

## 1. Requested Core Compatibility Matrix

| Feature | Old APK (`BitChord-v1.10.1.apk`) | Existing Source (`BitChord-1.10.1` / `mrx.c/music`) | MRX Music Status | Notes & Gaps |
| :--- | :--- | :--- | :--- | :--- |
| **Music playback** | Present (`PlaybackService`, Media3 ExoPlayer 1.11.0, `FfmpegAudioRenderer`, crossfade, gapless, Automix, DSD, bit-perfect USB/Oboe) | Present (`app/.../playback/`, `shared/.../playback/smart/`, `native/`) | **Preserve & Verify Build** | Requires Android SDK 37 + NDK/CMake to rebuild native libs (`mrx_music_*`) + verify `libffmpegJNI.so`. |
| **Lyrics** | Present (multiple providers: LRCLIB, BiniLyrics, BetterLyrics, LyricsPlus, SimpMusic, KuGou, Megalobiz, Genius, LrcRed, EmbeddedLyrics, translation, share video) | Present (`shared/.../data/lyrics/`, `sharedUi/.../SyncedLyricsPanel.kt`, `LyricsShareVideo.kt`) | **Preserve & Polish** | Verify word/syllable-level sync, error/loading states, and current-line highlighting. |
| **Album library** | Present (`LibraryScreen`, `LocalMediaRepository`, `DetailScreen`, playlists, artists, history, Spotify import, SMB/WebDAV) | Present (`sharedUi/.../LibraryScreen.kt`, `app/.../LibraryPhoneParts.kt`, `LocalMediaRepository.kt`) | **Preserve & Polish** | Verify Albums, Artists, Tracks, Genres, Playlists, Recently Played, Favorites, Search & Sorting. |
| **MP3 downloads** | Partial (`DownloadService`, `Downloader.kt` detects MP3/M4A/FLAC/WebM/ADTS; `MediaTagger` only tags `m4a`/`webm`/`flac`) | Partial (`Downloader.kt` supports `Container.MP3`; `MediaTagger.TAGGABLE = setOf("m4a", "webm", "flac")` skips MP3!) | **Upgrade Needed** | Add ID3v2 tagger (`Mp3Id3Tagger`: title, artist, album, artwork, unsynced/synced lyrics) and preserve error recovery + `DownloadManagerSheet`. |
| **Dynamic Island** | **Not present** (`0` matches in APK DEX/resources; APK has `MediaWidgetPill` 4×1 home widget & `MiniPlayer` bottom bar + Samsung `ongoing_activity`) | **Not present** in source | **New Implementation Planned** | Build Android-compatible in-app Floating Dynamic Island playback capsule (expandable live controls, artwork, mini waveform/progress, queue/lyrics quick jump) + Android live/ongoing notification sync. |
| **Liquid Glass** | Present (`Kyant0/backdrop` `RenderEffect` blur + lens shader on API 31+, `Haze` 1.3.1, translucent scrim fallback on API 26–30) | Present (`app/.../ui/components/LiquidGlass.kt`, `backdrop/`, `FloatingBottomBar.kt`, `FrostedTopBar.kt`, `GlassNavBar.kt`) | **Preserve & Refine** | Keep 60 FPS budget on mid-range devices; refine corner radii, light/dark theme legibility, and apply consistently across Dynamic Island & player chrome. |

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
