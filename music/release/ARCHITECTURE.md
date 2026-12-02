# MRX Music — System Architecture (`ARCHITECTURE.md`)

## 1. Repository & Target Module Topology

Target GitHub Repository: **`https://github.com/idzamshah79-gif/mrx`**  
Target Root Directory: **`music/release/`**

```text
music/release/
├── app/          # Android mobile app (com.mrx.music) — Media3, C++/JNI, Liquid Glass, Dynamic Island, Poster Studio, Chords, Streaks, Storage, Updater
├── shared/       # Kotlin Multiplatform (commonMain + jvmSharedMain) — Domain models, Innertube, Lyrics, Automix planner, Listen Together, Discord RPC
├── sharedUi/     # Compose Multiplatform UI (commonMain + jvmSharedMain + androidMain + jvmMain) — Screens, NowPlayingScreen, MeshGradient, Haze
├── native/       # Shared C++ DSP & ML pre-processing (analyzer/, loopmix/, ffmpeg/, onnxruntime/, third_party/signalsmith-*)
├── tv/           # Android TV client (com.mrx.music.tv)
├── wearos/       # Wear OS remote companion (com.mrx.music) + shared wearos/protocol/
├── backend/      # Go web/WebSocket service (Listen Together, streak/, /api/v1/streak*, /api/v1/app/*, /api/presence, /api/stats/live, invite landing)
├── web/          # pnpm workspace: web/app (React 19 + Vite 8 + Tailwind 4 + Studio pages for Vercel), web/extension (WXT), web/shared
├── tools/        # Developer tooling including tools/memory-mcp/ (Node stdio MCP graph server)
└── docs/         # Technical design & translation notes
```

---

## 2. Android Architecture (`:app` + `:shared` + `:sharedUi`)

### Presentation Layer (`Compose Multiplatform + Material 3 + Liquid Glass`)
- **Theme & Dynamic Surfaces:** Extracts color swatches from album artwork via `Palette` (`ArtworkPalette.kt`) into a real-time shader/mesh gradient (`ArtworkMeshBackdrop.kt`).
- **Liquid Glass System (`LiquidGlass.kt` + `backdrop/` + `Haze 1.3.1`):**
  - Captures app content layer into `LocalAppBackdrop` (`LayerBackdrop`).
  - API 31+: `RenderEffect` blur + custom RuntimeShader refraction lens (`FROST_BLUR_RADIUS_DP = 16f` / `BLUR_RADIUS_DP = 8f` at `0.25f`–`0.33f` scale).
  - API 26–30: Translucent surface scrim + `0.5.dp` hairline highlight border.
- **Navigation & Shell (`MainActivity.kt`, `AppUi.kt`, `FloatingBottomBar.kt`, `MiniPlayer.kt`):**
  - Edge-to-edge layout with floating pill navigation bar, floating mini-player dock, expandable `NowPlayingScreen`, and **new MRX Music Dynamic Island overlay/capsule** anchored safely with system insets.
- **App Icon Variants (`AppIcon.kt`):** `23` `<activity-alias>` launcher icons switchable at runtime via `PackageManager.setComponentEnabledSetting`.

### Playback & Audio Pipeline (`PlaybackService` + `native/`)
- **Service Architecture:** `PlaybackService` extends `MediaLibraryService` (`FOREGROUND_SERVICE_MEDIA_PLAYBACK`), managing `ExoPlayer`, `MediaLibrarySession`, Android Auto browsing, home widgets (`MediaWidget`, `MediaWidgetPill`), QS tile (`PlaybackTile`), and Wear OS Data Layer (`WearBridge`).
- **Audio Sink Chain:**
  1. Source resolution (`StreamResolver` -> `InnerTubeXResolver` / `NewPipeExtractor` / `AddonSource` / `ModuleSource` / `SmbRepository` / `WebDavRepository` / `LocalMediaRepository`).
  2. Decoding (Platform MediaCodec -> `FfmpegAudioRenderer` via `libffmpegJNI.so` -> `DsdExtractorsFactory` via `mrx_music_dsd` / `mrx_music_dst`).
  3. DSP & Transitions (`EqualizerProcessor`, `LoudnessProcessor`, `SpatialAudioProcessor`, `CrossfadeController`, `LoopMixRenderer` via `mrx_music_loopmix`, `TrackAnalyzer` via `mrx_music_analysis` + ONNX Runtime).
  4. Output Routing (`PrecisionAudioSink` -> `BitPerfectRoutingSink` -> Oboe Exclusive `mrx_music_exclusive` or Userspace USB DAC `mrx_music_usb` or `CastSink`).

### Download & Tagging Pipeline (`download/`)
- **`Downloads` + `DownloadService` + `DrainSupervisor`:** 4-worker foreground `dataSync` service with `WorkManager` recovery (`DownloadRecoveryWorker`).
- **Media Storage & Tagging (`DownloadStore`, `MediaTagger`):**
  - Exports to public `MediaStore.Audio` or app-private storage.
  - Embeds title, artist, album, cover art (max 1000 px), and lyrics (`Mp4Tagger`, `FlacTagger`, `WebmTagger`, plus **new ID3v2 MP3 tagger** in MRX rebuild).

---

## 3. Web & Extension Architecture (`web/`)

- **Frontend (`web/app`):** React 19, TypeScript, React Router 8, TanStack Query 5, Zustand 5, Tailwind CSS 4, Vite 8. Deployed via `vercel.json` (`outputDirectory: app/dist`, `pnpm build:site`).
- **Client Audio & Sync:** `youtubei.js` + `shaka-player` + `hls.js` + Web Audio API Automix (`essentia.js`, `onnxruntime-web`, `signalsmith-stretch`).
- **Browser Extension (`web/extension`):** WXT extension connecting `https://elfie-3harvard.com` to browser sessions (YouTube auth, Spotify token, Discord WebSocket RPC) strictly checked against `SITE_ORIGINS`.

---

## 4. Backend & Tooling Architecture (`backend/`, `tools/`)

- **Go Backend (`backend/`):** Single Go HTTP + WebSocket binary (`backend/main.go`, `backend/v1.go`).
  - Subsystems: `party/` (room state, queue sync, rejoin), `hub/` (WebSocket fan-out with slow-client protection), `clock/` (server time sync), `presence/` (live listener count + SVG badge), `codes/` (6-char invite codes), `streak/` (server-computed streaks, check-in deduplication, leaderboard), `config/` (CORS/port/rate-limit/update config).
  - Security Boundaries: Origin checks on WebSocket upgrades, IP rate limiting on party creation and presence pings, token-protected WebSocket subprotocol, URL-allowlisted GitHub download redirect (`/api/v1/app/download`).
- **Memory MCP Server (`tools/memory-mcp/`):** Zero-dependency Node.js stdio JSON-RPC 2.0 server (`server.mjs`) persisting graph entities, relations, and architectural decisions to `memory-graph.jsonl`.
