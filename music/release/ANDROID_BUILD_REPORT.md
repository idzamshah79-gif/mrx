# MRX Music — Android Build & Verification Report (`ANDROID_BUILD_REPORT.md`)

- **Repository / Branch:** `https://github.com/idzamshah79-gif/mrx` · `feat/local-first-android` ([PR #3](https://github.com/idzamshah79-gif/mrx/pull/3))
- **Verified Kotlin / Gradle Code SHA:** `9be810a4f345514d5082315a53cc93fc841c5137` (`9be810a`)
- **Application Identity & Version:**
  - `prod` flavor Application ID: **`com.mrx.music`** (`versionName = "1.10.1"`, `versionCode = 43`)
  - `dev` flavor Application ID: **`com.dev.mrx.music`** (`versionName = "1.10.1"`, `versionCode = 43`)
  - `tv` flavor Application ID: **`com.mrx.music.tv`** (`dev` = `com.dev.mrx.music.tv`)

---

## 1. Build Environment & Host Constraint Disclosure

- **Local Windows Workstation (`NOT RUN` for Android APK):** Local `C:\` drive currently has `0.38 GB` free disk space (`3.83 GB` RAM) and lacks Android SDK `android-37`, NDK `27.0.12077973`, and CMake `3.22.1` required by `:app` (`compileSdk = 37`, native C++/JNI audio targets).
- **Executed Build Runner (`ubuntu-latest` / `ubuntu-26.04`, JDK 17 Temurin, Gradle 8.11.1):** Executed via GitHub Actions per approved Section 7 workflow (`Check` [Run 46984037225](https://github.com/idzamshah79-gif/mrx/actions/runs/46984037225), `TV` [Run 46984037278](https://github.com/idzamshah79-gif/mrx/actions/runs/46984037278)).

---

## 2. Test Execution Results (`Check` [Run 46984037225](https://github.com/idzamshah79-gif/mrx/actions/runs/46984037225), SHA `9be810a`)

| Suite | Command | Total | Passed | Failed | Skipped | Notes |
| :--- | :--- | ---: | ---: | ---: | ---: | :--- |
| **Shared KMP JVM Tests** | `./gradlew :shared:jvmTest` | `163` | `163` | `0` | `0` | Covers `BackendManagerTest`, party queues, automix planner, lyrics, and models |
| **Android Dev Unit Tests** | `./gradlew :app:testDevDebugUnitTest` | `1584` | `1583` | `0` | `1` | Includes `LocalStorageArchitectureTest` & `CredentialBackupPolicyTest`; `1` skipped is pre-existing `GeniusTest` (`assumeTrue(LIVE_TESTS == "1")`) |
| **Android Prod Unit Tests** | `./gradlew :app:testProdDebugUnitTest` | `1584` | `1583` | `0` | `1` | Same `GeniusTest` network assumption guard |
| **Android Lint** | — | — | — | — | — | `NOT RUN` (not configured as a CI gate in `check.yml`; `app/build.gradle.kts` configures `testOptions.unitTests.isReturnDefaultValues = true`) |
| **Android TV Build** | `./gradlew assembleDevDebug` (`:tv`) | — | `PASS` | `0` | — | Verified in `TV` [Run 46984037278](https://github.com/idzamshah79-gif/mrx/actions/runs/46984037278) (`8m 26s`) |
| **Legacy Go Reference Tests** | `go test ./...` | 8 pkgs | 8 pkgs | `0` | `0` | Preserved untouched (`Backend · Go` job `16s`) |

---

## 3. APK Build Outputs & SHA-256 Checksums (SHA `9be810a`)

All variants built with `BUILD SUCCESSFUL in 8m 37s` on [Run 46984037225](https://github.com/idzamshah79-gif/mrx/actions/runs/46984037225) with canonical intended server `LISTEN_TOGETHER_SERVER = https://mrx-music-rust-backend.onrender.com`:

### A. `prodDebug` Variant (`applicationId = com.mrx.music`, debug-signed dev build)
- **CI Artifact Archive:** `mrx-music-prod-debug` (Artifact ID `15663836652`, `363,918,704` bytes zip, zip SHA-256 `7e3d3a6b18d980708517f52baa2b47b0e56c7066b04d53b8b3bc6056428381a8`)
- **Generated APK Outputs & Checksums:**
  1. `music/release/app/build/outputs/apk/prod/debug/MrxMusic-prod-universal-debug.apk`
     - **SHA-256:** `90865ff43bc45ade8c3691d569699e1f7a7096dea669444d3dd203a9cb13d9a7`
  2. `music/release/app/build/outputs/apk/prod/debug/MrxMusic-prod-arm64-v8a-debug.apk`
     - **SHA-256:** `d808c77a0b52d6b8d53a5c093337da25ef41d9d88ce0b96b67dac1ab8c7e0557`
  3. `music/release/app/build/outputs/apk/prod/debug/MrxMusic-prod-armeabi-v7a-debug.apk`
     - **SHA-256:** `28082b4ce1b181d6e64f843d9339bda91690b6cb1dc26442c615642d82cc6332`
  4. `music/release/app/build/outputs/apk/prod/debug/MrxMusic-prod-x86_64-debug.apk`
     - **SHA-256:** `f887919b75a81458454ba8485476a12a7cc39bb66c34e0661c029e233cab94b4`

### B. `devDebug` Variant (`applicationId = com.dev.mrx.music`)
- **CI Artifact Archive:** `mrx-music-dev-debug` (Artifact ID `15661776917`, `363,917,155` bytes zip)
- **Generated APK Outputs & Checksums:**
  1. `music/release/app/build/outputs/apk/dev/debug/MrxMusic-dev-universal-debug.apk` — `a68bea5b0ce96598929527a43dc6d44bcaa602a0ef7a73b97796bdfd3ad12917`
  2. `music/release/app/build/outputs/apk/dev/debug/MrxMusic-dev-arm64-v8a-debug.apk` — `07e5c058e41dff4c165f64d929d7072d0403f790c3eed8cc5bb81dafac40108e`
  3. `music/release/app/build/outputs/apk/dev/debug/MrxMusic-dev-armeabi-v7a-debug.apk` — `3a047b0515612f8c962916934059602b55ab409b11374a6cd3c59142cc943bb9`
  4. `music/release/app/build/outputs/apk/dev/debug/MrxMusic-dev-x86_64-debug.apk` — `81f86d35e1fc4b96e58f1ab45adf46ef8955a4594e1b519cada26aa65e99b4ce`

---

## 4. Release Signing & Public GitHub Release Status (`BLOCKED`)

- **Status:** **`BLOCKED`** — No public GitHub Release asset has been published yet (`gh release list` empty).
- **Exact Blockers Observed:**
  1. **Policy Gate:** Explicit task instructions forbid publishing a GitHub Release or distributing a production release without explicit user approval.
  2. **Missing Signing Keystore Secrets:** Verified via `gh secret list` that repository `idzamshah79-gif/mrx` currently has **0** Actions secrets configured (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` required by `.github/workflows/android.yml` `assembleProdRelease` are not set, so only debug-signed CI artifacts can currently be produced cleanly without exposing or inventing signing keys).
  3. **Pending PR Merge:** Priority 2 ([PR #2](https://github.com/idzamshah79-gif/mrx/pull/2)) and Local-First ([PR #3](https://github.com/idzamshah79-gif/mrx/pull/3)) await user merge approval onto the target release branch before cutting a signed release.
