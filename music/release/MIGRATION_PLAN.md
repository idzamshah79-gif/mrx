# MRX Music — Migration & Rebuild Plan (`MIGRATION_PLAN.md`)

**Objective:** Transform the audited BitChord v1.10.1 source/APK and incomplete `C:\Users\USER\mrx.c\music` draft into a clean, compiled, tested, rebranded **MRX Music** (`com.mrx.music`) release under `idzamshah79-gif/mrx` (`music/release/`).

---

## Execution Phases

### Phase A — Pre-Build Unblockers (Requires User Approval / Input)
1. **Free Disk Space (`STORAGE_AUDIT.md`):** Recover ~2–3 GB on `C:\` (currently 0.50 GB free) via Recycle Bin approval before installing Android SDK components or running Gradle builds.
2. **Confirm Target Workspace:** Relocate/promote `C:\Users\USER\mrx.c\music` into clean `music/release/` structure (fixing `mrx.c` -> `mrx`) without holding duplicate 200+ MB trees.
3. **Confirm Asset & External Links:**
   - Confirm `C:\Users\USER\Music\new.jpeg` (`412×402`) as the branding source for Android icons, adaptive icons, favicons, Logo, and Banner.
   - Supply replacement **Discord invitation URL** for `SettingsSheet.kt:1967` (replacing `https://discord.gg/pDdKfrdHY6`) — or confirm removal.
   - Confirm Discord Application ID (`1543679166967193620` vs user's own Discord app) and backend/auth URLs (`elfie-3harvard.com`, `api.elfie-3harvard.com`, `auth.elfie-3harvard.com`, Render URL).
4. **Install Missing SDK / CLI Dependencies:**
   - Android SDK: `platforms;android-37` (or check 36/37 compatibility), `ndk`, `cmake;3.22.1`.
   - CLI Tools (as needed in later phases): `pnpm`, `gh` (GitHub CLI), `vercel` CLI, `go`.
   - Tune `gradle.properties`: lower `org.gradle.jvmargs` from `-Xmx4096m` to fit 3.83 GB physical RAM (e.g. `-Xmx1536m -XX:MaxMetaspaceSize=512m`) so Gradle does not OOM/thrash.

### Phase B — Complete Rebranding & Asset Pipeline (Phases 3, 7, 8)
1. **Repo & Identifier Cleanup:**
   - Replace every remaining `idzamshah79-gif/mrx.c` reference with `idzamshah79-gif/mrx` (Go module, `AppUpdateChecker.kt`, `AutomixModels.kt`, `SettingsSheet.kt`, `LastFM.kt`, `DiscordRPC.kt`, `MrxMusicApplication.kt`, `README.md`, `web/app/src/config.ts`, `web/app/.env.example`, `web/app/.env.local`, `web/extension/lib/discord.ts`, deploy scripts).
   - Rename `BCHORD_BUILD_NATIVE_TESTS` -> `MRX_BUILD_NATIVE_TESTS` in `app/src/main/cpp/CMakeLists.txt`.
   - Update `SettingsSheet.kt` Discord link once user supplies URL; ensure zero `bitchord` / `kushagrasinghx` strings remain anywhere (verify with `replica-brand/sweep.py` / full repo scan).
2. **Generate MRX Branding Assets from `new.jpeg`:**
   - Upscale/pad cleanly with Pillow (high-quality Lanczos) and generate:
     - `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher*.webp` & adaptive foregrounds/monochrome.
     - `Logo.png`, `Banner.png`, `app/src/main/assets/Logo*.svg` (or vector wrapper), `ic_logo.xml`, `ic_notification_logo.xml`.
     - `tv/` and `wearos/` launcher icons & banners.
     - `web/app/public/` favicons (`favicon.ico`, `favicon-32x32.png`, `apple-touch-icon.png`, icon-192/512) and `LogoMark`.
   - Remove unused `upi_support.jpg` if still present anywhere.

### Phase C — Core Rebuild & Feature Upgrades (Phases 5, 6, 12)
1. **Liquid Glass Refinement (Phase 5):**
   - Preserve `Kyant0/backdrop` + `Haze` architecture, enforce consistent corner radii, light/dark contrast, zero emoji icons, and 60 FPS performance budget (keep `RenderEffect` resolution scaling and fallback cleanly on API < 31).
2. **Dynamic Island Playback Interface (Phase 6F):**
   - Build a dedicated, Android-compatible **MRX Dynamic Island** (`DynamicIslandPlayer.kt`) in `sharedUi`/`app`:
     - Collapsed pill state: live artwork thumbnail, track/artist ticker, animated audio equalizer bars, play/pause quick tap.
     - Expanded card state (spring-animated, interruptible tap/drag gesture): artwork, progress scrubber, previous/play-pause/next, output badge (USB DAC / Cast / Bluetooth / Speaker), quick jump to Lyrics or Full Player.
     - Respects system status bar / cutout insets (`WindowInsets.displayCutout` / `statusBars`), Liquid Glass backdrop styling, and optional toggle in Settings.
3. **MP3 ID3 Tagging & Download Manager (Phase 6D & 6E):**
   - Implement a pure-Kotlin `Mp3Id3Tagger.kt` (ID3v2.3/v2.4 frames: `TIT2`, `TPE1`, `TALB`, `USLT` lyrics, `APIC` cover art, preserving existing audio frames cleanly) and add `"mp3"` to `MediaTagger.TAGGABLE`.
   - Add unit tests for MP3 ID3 tagging alongside existing download/metadata tests.
4. **Verify Core Playback, Lyrics, Library, Equalizer:**
   - Verify metadata extraction (title, artist, album, duration, artwork, file size, format, bitrate) in `SongInfoDialog` & `LocalMediaRepository`.
   - Verify `DownloadManagerSheet`, `PlaybackService`, notification/lockscreen controls, and `EqualizerScreen`.

### Phase D — QA, Build & Release (Phases 13, 14, 15)
1. Run `:shared` and `:sharedUi` unit tests, `:app:testProdDebugUnitTest`, Android lint, and `web` (`tsc`, `vitest`, `vite build`).
2. Build signed/release APK (`./gradlew :app:assembleProdRelease`) and verify with `aapt2`:
   - `applicationId` == `com.mrx.music`
   - `application-label` == `MRX Music`
   - `0` leftover `bitchord` / `kushagrasinghx` / `mrx.c` branding strings
   - All native `.so` libraries packaged cleanly.
3. Update `README.md` + release notes + compatibility & testing reports.

### Phase E — GitHub & Vercel Deployment (Phases 9 & 10, User-Authenticated)
1. Prompt user to install/authenticate `gh` CLI (official browser/CLI login flow); verify `idzamshah79-gif/mrx` ownership; initialize Git cleanly and push `music/release/`.
2. Prompt user to authenticate Vercel CLI / connect `idzamshah79-gif/mrx` (root `music/release/web`); verify preview deployment before any production promotion or `elfie-3harvard.com` DNS modification.
