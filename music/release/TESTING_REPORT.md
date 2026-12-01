# MRX Music — Testing & Verification Report

**Project:** MRX Music (`com.mrx.music`, v1.10.1 / `versionCode=43`)
**Maintainer:** Mohd Elfie (`@idzamshah79-gif`)
**Target Repository:** `https://github.com/idzamshah79-gif/mrx` (`music/release/`)
**Report Date:** 2026-12-01

---

## 1. Environment Snapshot (Local Windows Machine)

| Tool / Component | Local Status | Details |
| :--- | :--- | :--- |
| OS & Drive `C:\` | Windows (`C:\` free **0.48 GB / 56.60 GB**) | Moved caches (~2.38 GB) sit in Windows Recycle Bin (`$Recycle.Bin`) pending user empty |
| JDK | `java.exe` 17.0.20.101 (Eclipse Adoptium) | Installed and active |
| Gradle Wrapper | Gradle `8.11.1` (`gradle-8.11.1-bin` cached) | Runs locally with `-Xmx1536m -XX:MaxMetaspaceSize=512m` |
| Android SDK | `platforms;android-35`, `build-tools;35.0.0` | Missing `platforms;android-37`, `ndk`, `cmake` (`3.22.1`) |
| Node.js | `v26.13.1` | Installed on PATH; `pnpm` / `corepack` not on PATH (`web/node_modules/.pnpm` has 177 store dirs without workspace `.bin` links) |
| Go Toolchain | Not installed locally | Required `go 1.27.0` (`backend/go.mod`) |
| Git / GitHub / Vercel | `git.exe` installed (MinGit); `gh` & `vercel` not installed | GitHub & Vercel flows await user install/auth |

---

## 2. Checks Executed & Observed Results

### 2.1 Asset Generation & Visual Verification
- **Command / Tool:** Compiled & ran `MrxAssetGen.java` (JDK 17 `ImageIO` / `Graphics2D`) from `C:\Users\USER\Music\new.jpeg` (412×402 JPEG).
- **Result:** **PASS**
- **Verified Outputs:**
  - `Logo.png` (512×512), `Banner.png` (1920×1080), `tv/src/main/res/drawable-xhdpi/tv_banner.png` (1024×576) inspected visually (clean UTF-8 typography, zero mojibake, clean geometric MRX mark).
  - Regenerated launcher PNGs (`ic_launcher.png`, `ic_launcher_round.png`, `ic_launcher_foreground.png`, plus glass/pixel/samsung/neon/monochrome mipmap variants across `mdpi`–`xxxhdpi`) in `app/src/main/res/` and `wearos/src/main/res/`.
  - Regenerated web favicons (`favicon.ico`, `favicon-16x16.png`, `favicon-32x32.png`, `apple-touch-icon.png`, `icon-192.png`, `icon-512.png`, `favicon.svg`) and extension icons (`16/32/48/96/128.png`).
  - Manifest drawable/mipmap reference scan across `app`, `wearos`, `tv`: **0 missing icon resources** in `app` (`25/25`) and `wearos` (`1/1`); `tv` (`missing=['ic_launcher', 'ic_launcher_round']`) overlays `app/src/main/res` via `tv/build.gradle.kts`.

### 2.2 Brand Hygiene Sweep (`replica-brand/sweep.py`)
- **Command:** `replica-brand/sweep.py` run across `C:\Users\USER\mrx\music\release` checking legacy brand, author, repo, invite, and domain strings.
- **Result:** **PASS (0 matches in source, config, resources, web, backend, release docs, and CI workflows)**.
- **Note:** Remaining hits occur exclusively inside the historical comparison tables/notes of the 4 audit documents (`PROJECT_AUDIT.md`, `FEATURE_INVENTORY.md`, `MIGRATION_PLAN.md`, `STORAGE_AUDIT.md`).

### 2.3 XML, Kotlin Package Header, and Web Configuration Validation
- **Command:** Python structural validator across `music/release`.
- **Result:** **PASS**
  - **XML Parse Check (`*.xml`):** `0` errors across all Android resources and manifests.
  - **Kotlin Package vs Directory Check (`app`, `tv`, `wearos` main/test sources):** `0` mismatches.
  - **Manifest Legacy Scan (`AndroidManifest.xml` × 6):** `0` legacy references.
  - **Web Config Verification:** `web/app/index.html`, `web/app/src/config.ts`, `web/extension/site.config.ts`, `web/extension/entrypoints/popup/index.html`, `web/vercel.json` verified for `https://elfie-3harvard.com` and `https://github.com/idzamshah79-gif/mrx/releases`.

### 2.4 Gradle Offline JVM Attempt (`:shared:jvmTest`)
- **Command:** `.\gradlew.bat :shared:jvmTest --no-daemon --offline --console=plain`
- **Result:** **FAILED / BLOCKED (Missing Cached Artifacts & Disk Headroom)**
  - Gradle `8.11.1` daemon launched and ran `:shared:kmpPartiallyResolvedDependenciesChecker`.
  - Failed at `:shared:compileKotlinJvm` because `org.jetbrains.kotlin:kotlin-stdlib:2.3.20`, `kotlinx-serialization-json:1.11.0`, `ktor-client-*:3.5.2`, `innertubex:v0.7.0`, `NewPipeExtractor:v0.26.3`, and `onnxruntime:1.20.0` are not yet cached in `.gradle/caches/modules-2` for offline mode.
  - Online artifact downloads and Android SDK `37` + NDK + CMake `3.22.1` installation were intentionally **not** started while `C:\` has only **0.48 GB** free.

---

## 3. Unit Tests Authored (Pending Execution Once Disk/CI Available)

The following unit test suites were authored against existing `app` JUnit 4 conventions and real production classes:

1. `app/src/test/java/com/mrx/music/Mp3Id3TaggerTest.kt`
   - Verifies `MediaTagger.carriesTags("mp3") == true`.
   - Verifies `Mp3Id3Tagger.tag(...)` round-trips UTF-8 `USLT` lyrics with `EmbeddedLyrics.fromBytes(...)` and `APIC` front-cover art with `EmbeddedArt.extract(...)`.
   - Verifies raw MPEG frame bytes after the ID3 header remain bit-identical.
   - Verifies replacement of pre-existing ID3v2 headers and identity return (`assertSame`) on empty tags, non-MP3 data, or truncated ID3 headers.
2. `app/src/test/java/com/mrx/music/DynamicIslandMathTest.kt`
   - Verifies `computeProgress` zero/negative/overflow bounds.
   - Verifies `formatTimestamp` (`0:00`, `m:ss`, `h:mm:ss`).
   - Verifies `seekTargetMs` clamping short of track end (`endGuardMs`) so near-end taps do not skip tracks.
   - Verifies `formatRouteSummary` formatting for USB DAC, Bluetooth codec profiles, Direct Audio, and fallback defaults.

---

## 4. Not Yet Run Locally (To Run After Emptying Recycle Bin or on GitHub Actions)

| Target | Command | Blocker Resolved By |
| :--- | :--- | :--- |
| Android Dev Unit Tests | `./gradlew testDevDebugUnitTest` | Free ~2.5+ GB on `C:\` + install Android SDK 37, NDK, CMake 3.22.1 (or run `.github/workflows/check.yml`) |
| Android Dev & Prod APKs | `./gradlew assembleDevDebug assembleProdRelease` | Same + signing keystore in CI secrets for signed prod APK |
| Android TV Dev APK | `./gradlew :tv:assembleDevDebug` | Same (`.github/workflows/tv.yml`) |
| Go Backend Tests | `cd backend && go vet ./... && go test ./...` | Go 1.27+ locally or `.github/workflows/check.yml` |
| Web Workspace Checks | `cd web && pnpm install && pnpm typecheck && pnpm test && pnpm build` | `corepack enable` / `pnpm` locally or `.github/workflows/web.yml` |
