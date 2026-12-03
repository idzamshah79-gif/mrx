# MRX Music — Test & Verification Report (`TEST_REPORT.md`)

**Project:** MRX Music (`com.mrx.music`, v1.10.1 / `versionCode=43`)  
**Maintainer:** MD ELFIE (`@idzamshah79-gif`)  
**Target Repository:** `https://github.com/idzamshah79-gif/mrx` (`music/release/`)  
**Last Verified:** 2026-12-02

> See also [TESTING_REPORT.md](TESTING_REPORT.md) for the detailed local environment snapshot and asset generation log.

---

## 1. Automated CI Verification (GitHub Actions on `idzamshah79-gif/mrx`)

Observed on commit `826ddc0` (prior to local uncommitted fixes in `music/release/`):

| Workflow | Run ID | Status | Verified Scope |
| :--- | :--- | :--- | :--- |
| **Check (Android + Go)** | `46884672466` | **PASS** | `./gradlew testDevDebugUnitTest` (`:app`, `:tv`), `./gradlew assembleDevDebug`, `go build ./...`, `go vet ./...`, `go test ./...` (`backend`, `codes`, `config`, `hub`, `party`, `presence`, `protocol`, `streak`) |
| **Android Release APK** | `46884672440` | **PASS (Unsigned)** | `./gradlew assembleProdRelease` (`:app`, `:tv`, `:wearos`). *Note: `KEYSTORE_BASE64` secret was unset, so output APKs were unsigned.* |
| **TV** | `46884672432` | **PASS** | `./gradlew :tv:assembleDevDebug` |
| **Web** | `46878165538` | **PASS** | `pnpm typecheck` (`shared`, `app`, `extension`), `vitest` (**18 test files, 175 tests passed**), `vite build`, WXT Chrome + Firefox extension build |

---

## 2. Local Verification Executed on Windows Workstation

| Check | Command | Result | Notes |
| :--- | :--- | :--- | :--- |
| **Memory MCP Unit Tests** | `node tools/memory-mcp/memory.test.mjs` | **PASS** | Verified JSON-RPC 2.0 `upsert_entity`, `create_relation`, `search_nodes`, `log_decision`, and JSONL persistence |
| **WCAG 2.2 Contrast Check** | `replica-design/contrast.py` | **PASS** | Light & Dark Liquid Glass primary/secondary/accent text pairs pass AA/AAA (`5.23:1` to `18.39:1`) |
| **Brand Hygiene Sweep** | `replica-brand/sweep.py` | **PASS (Prod Code)** | `0` legacy brand/author/domain hits in shippable code; remaining hits only in historical audit notes and `replica/` planning directory |
| **Store Listing Lint** | `replica-launch/listing.py` | **PASS** | App Store & Google Play character limits and trademark/avoid rules checked against `replica/launch/listing.json` |
| **Feature Parity Score** | `replica-diff/parity.py` | **PASS** | Scored via `replica/features.csv` |
| **Local Gradle / Go / pnpm** | `./gradlew :shared:jvmTest --offline` | **BLOCKED Locally** | Drive `C:\` (`1.32 GB` free) lacks Android `platforms;android-37`, NDK, CMake `3.22.1`, Go `1.27`, and Windows `pnpm` `.bin` symlinks; full builds/tests run on GitHub Actions Linux runners |

---

## 3. Unit Test Coverage Across Rebuilt Modules

- **Android (`app/src/test/java/com/mrx/music/`):**
  - `Mp3Id3TaggerTest.kt`: UTF-8 ID3v2.4 `TIT2`/`TPE1`/`TALB`/`USLT`/`APIC`, MPEG frame preservation, existing ID3 header replacement.
  - `DynamicIslandMathTest.kt`: Progress clamping, timestamp formatting, near-end seek guard, Bluetooth/USB DAC route formatting.
  - `PosterStudioPolicyTest.kt`: 1–5 track cap & minimum export guard, zoom/pan/scale/card-offset bounds, `moveTrack` reorder, Undo/Redo stack.
  - `ChordEngineTest.kt`: Core 14+ chords (`C`..`Bm`), transpose + slash bass, capo compensation, honest timestamped vs manual sync mode.
  - `ListeningStreakTest.kt`: 60s qualifying threshold, consecutive-day/gap streak computation, Android-to-Go v1 JSON payload contract.
  - `PlaylistManagementTest.kt`: Immutable reorder, sort (`TITLE_ASC`, `ARTIST_ASC`, `DURATION_ASC`), M3U & JSON import/export round-trip.
  - `AppUpdateSecurityTest.kt`: Signing certificate matching, Go backend v1 `/api/v1/app/version` parsing, `packageId` rejection.
  - `UpdateAssetSelectionTest.kt`: ABI split selection (`MrxMusic-`), TV prefix isolation (`MrxMusicTV-`), package check.
- **Go Backend (`backend/`):** `main_test.go`, `clientip_test.go`, `config/config_test.go`, `party/party_test.go`, `streak/streak_test.go`, `v1_test.go` (including `X-Client-ID` fallback and official GitHub URL allowlist).
- **Web (`web/app/src/features.test.ts` + 17 existing test files):** Guitar chords, Poster Studio constraints & card slots, Listening Streak deduplication, M3U playlists, cache vs permanent storage separation.
