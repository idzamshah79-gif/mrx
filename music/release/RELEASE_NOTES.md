# MRX Music v1.10.1 (`versionCode 43`) — Release Notes

**Release Identity:** `com.mrx.music`
**Developer / Maintainer:** Mohd Elfie (`@idzamshah79-gif`)
**Target Repository:** `https://github.com/idzamshah79-gif/mrx` (`music/release/`)
**Web Domain:** `https://elfie-3harvard.com`

---

## Highlights

### 1. Full MRX Music Rebranding & Brand Hygiene
- Standardized application identity across Android (`com.mrx.music`, `com.dev.mrx.music`, `com.mrx.music.tv`), Wear OS, Go backend (`github.com/idzamshah79-gif/mrx/backend`), Web app, Browser Extension, CMake native build targets (`MRX_BUILD_NATIVE_TESTS`), and GitHub Actions workflows.
- Fixed broken Kotlin identifiers (`MrxMusicApp`, `MrxMusicTypography`, `requiresMrxMusicAuth`, `MrxMusicSpotifyTokenBridge`) and localized notification strings (`MRX Music %1$s`).
- Replaced previous developer attribution and removed the previous developer's Discord invite link cleanly.
- Generated unified MRX launcher icons (22 adaptive/themed icon aliases), Wear OS icons, TV banner (`1024×576`), `Logo.png`, `Banner.png`, web favicons (`16x16` through `512x512` + SVG), and browser extension icons from `new.jpeg`.

### 2. Android-Native Dynamic Island & Liquid Glass Refinement
- **Added `DynamicIslandOverlay` (`DynamicIslandPlayer.kt` & `DynamicIslandMath.kt`):**
  - Renders cleanly inside the top-center safe band below `stableStatusBarInsets()` without overlapping Android system status icons, camera cutouts, back buttons, or search input bars.
  - **Collapsed capsule (`40.dp`):** Album artwork, track title, and lifecycle-aware animated audio bars.
  - **Expanded interactive card:** Spring transition, `56.dp` cover art, active audio route telemetry (`USB DAC`, Bluetooth LDAC/LHDC/AAC, Direct output via `AudioOutputStatus.current`), isolated `PlaybackPosition` scrubber (zero parent recomposition on playhead ticks), Previous / Play-Pause / Next controls (`controlsLocked` aware), swipe-up & Back-button dismissal, and full-player launch button.
  - Automatically yields while `NowPlayingScreen`, the active Search accessory field, or Listen Together bar actions occupy the top chrome.
  - Added an Appearance toggle (`Dynamic Island` in `SettingsSheet` backed by `AppSettings.dynamicIsland`).
- **Refined `LiquidGlass.kt` & Defaults:**
  - Added theme-adaptive `glassEdgeColor()` so light and dark translucent surfaces preserve legible hairline rims.
  - Enabled `AppSettings.liquidGlass` by default on Android 12+ (`API 31+`) devices that support `RenderEffect`.

### 3. MP3 ID3v2.4 Download Tagging
- **Added `Mp3Id3Tagger.kt` and wired `.mp3` into `MediaTagger.kt` (`TAGGABLE`):**
  - Embeds UTF-8 ID3v2.4 frames (`TIT2`, `TPE1`, `TALB`, `USLT` lyrics, `TXXX` word-timed lyrics marker, and `APIC` front cover art) directly into downloaded MP3 streams while keeping MPEG audio frames intact.
  - Replaces any existing ID3v2 header safely and returns the input buffer by reference if invalid or empty.
  - Verified round-trip compatibility against MRX Music's `EmbeddedLyrics` and `EmbeddedArt` readers via `Mp3Id3TaggerTest`.

### 4. Repository & Build Tooling Hardening
- Placed project source cleanly under `music/release/` with repository-root GitHub Actions workflows in `.github/workflows/` (`check.yml`, `android.yml`, `tv.yml`, `web.yml`, `deploy-backend.yml`) scoped cleanly via `paths` and `working-directory: music/release`.
- Tuned `gradle.properties` JVM args (`-Xmx1536m -XX:MaxMetaspaceSize=512m`) for low-RAM systems without changing release build fidelity.
- Added comprehensive audit, migration, storage, testing, and developer documentation.

---

## Upgrade & CI Checklist
- Review `TESTING_REPORT.md` for local vs. CI verification coverage.
- Configure repository secrets in GitHub (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`, `LASTFM_API_KEY`, `LASTFM_SECRET`, `LISTEN_TOGETHER_SERVER`) before running signed `android.yml` release builds.
- Connect Vercel root directory to `music/release/web` and configure `VITE_PARTY_SERVER_URL` before deploying `https://elfie-3harvard.com`.
