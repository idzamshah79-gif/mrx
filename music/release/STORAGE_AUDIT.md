# MRX Music — Storage & Laptop Optimization Audit (`STORAGE_AUDIT.md`)

**System Specs Measured:**
- **Drive `C:\`:** `56.09 GB` used / **`0.50 GB` free** (CRITICAL)
- **Physical RAM:** **`3.83 GB` total** / **`0.20 GB` free** (CRITICAL — `gradle.properties` currently sets `-Xmx4096m`, which exceeds total RAM)

---

## 1. Observed Disk Breakdown

| Category / Path | Measured Size | Notes |
| :--- | ---: | :--- |
| `C:\Users\USER\AppData\Local\pnpm` | **1,716.3 MB** | Global pnpm content-addressable store (1.72 GB) |
| `C:\Users\USER\.gradle` | **1,461.7 MB** | Includes TWO Gradle versions (`8.11.1` = 511.2 MB + `8.13` = 358.8 MB), two wrapper dists (`8.11.1` = 144.5 MB + `8.13` = 144.6 MB), `modules-2` (294.0 MB) |
| `C:\Users\USER\web` | **1,068.4 MB** | Unrelated "TikTok Authorized Media Platform" project |
| `C:\Users\USER\AppData\Local\ms-playwright` | **742.7 MB** | Downloaded headless browser binaries |
| `C:\Users\USER\AppData\Local\npm-cache` | **541.3 MB** | Cached npm tarballs |
| `C:\Users\USER\AppData\Local\Android\Sdk` | **409.8 MB** | `platforms;android-35`, `build-tools;35.0.0`, `platform-tools`, `cmdline-tools` (missing `android-37`, `ndk`, `cmake`) |
| `C:\Users\USER\AppData\Local\Temp` | **314.4 MB** | Windows temporary files |
| `C:\Users\USER\mrx.c\music` | **212.9 MB** | Partial MRX Music directory (includes `84.66 MB` `web/node_modules`) |
| `C:\Users\USER\Music\BitChord-1.10.1` | **128.4 MB** | Extracted original source tree |
| `C:\Users\USER\AppData\Local\pnpm-cache` | **156.7 MB** | pnpm metadata/HTTP cache |
| `C:\Users\USER\Music\BitChord-v1.10.1.apk` | **84.5 MB** | Original release APK reference |
| `C:\Users\USER\Music\BitChord-1.10.1.zip` | **81.3 MB** | Original archive (identical 1,572 files as `BitChord-1.10.1/`) |
| `C:\Users\USER\Downloads` (large installers) | **2,206.5 MB** | Installers e.g. `deepseek-harness` (279.8 MB), two `VSCodeUserSetup` EXEs (275.8 + 239.9 MB), `ntws` (207.3 MB), `3uTools` (196.0 MB), `TradingView.msix` + `.msix~` (320.6 MB), `DiscordSetup.exe` (153.1 MB), etc. |

---

## 2. Cleanup Candidates (Requires User Approval — Move to Windows Recycle Bin)

> **Safety Guarantees:** Zero deletions of user archives or unrelated projects have been executed. `Auralys`, personal media (`.MOV`, docs), `BitChord-1.10.1`, `BitChord-1.10.1.zip`, `BitChord-v1.10.1.apk`, keystores, and active source code will **never** be deleted without explicit user approval.
> Note: Local temporary Node cache/pnpm runner helpers (`.pnpm-tool`, `.tmp-npm-cache`) created inside `C:\Users\USER\mrx\` outside `music/release/` were removed cleanly before Git commit.

| # | Candidate Path | Est. Recoverable | Reason It May Be Unnecessary | Safety Level |
| :- | :--- | ---: | :--- | :--- |
| 1 | `C:\Users\USER\.gradle\caches\8.13` & `wrapper\dists\gradle-8.13-bin` | **~503.4 MB** | This project uses `gradle-8.11.1-bin` (`gradle-wrapper.properties`). Gradle 8.13 cache/dist is unused by BitChord/MRX. | High (re-downloadable if another project uses 8.13) |
| 2 | `C:\Users\USER\AppData\Local\npm-cache` & `pnpm-cache` | **~698.0 MB** | Pure download caches; safe to purge without affecting installed `node_modules`. | Very High |
| 3 | `C:\Users\USER\AppData\Local\ms-playwright` | **~742.7 MB** | Cached Playwright browsers (re-downloadable anytime with `npx playwright install`). | High (unless actively testing Playwright offline) |
| 4 | `C:\Users\USER\AppData\Local\Temp` (safe stale files) | **~314.4 MB** | Windows temporary installer/unpack leftovers (skip in-use files). | Very High |
| 5 | `C:\Users\USER\Music\BitChord-1.10.1` **OR** `BitChord-1.10.1.zip` (keep ONE backup) | **~81.3 – 128.4 MB** | `BitChord-1.10.1/` and `BitChord-1.10.1.zip` hold identical source files. Keeping only the `.zip` (81.3 MB) saves 128.4 MB once audit docs are copied to the MRX workspace. | High (keep `.zip` + `.apk` intact as read-only backup) |
| 6 | Duplicate/old installers in `Downloads\` (e.g. `TradingView.msix~` duplicate, old `VSCodeUserSetup-x64-1.144.0.exe` superseded by `1.147.0.exe`, `RobloxPlayerInstaller`, etc.) | **~400 – 1,500 MB** | Already-installed/duplicate setup EXEs (specifically `TradingView.msix~` 160.3 MB & older VSCode `1.144.0` 239.9 MB). | User choice only |

**Estimated Safe Recoverable Space (Items 1–5 alone):** **~2.38 GB** (bringing `C:\` free space from `0.50 GB` to `~2.9+ GB`, plus optional `Downloads` installers for `3.5–4.0+ GB` free — enough to install Android SDK 37 + NDK + CMake and run builds!).

---

## 3. Build Memory Optimization Required

In `gradle.properties`:
- Current: `org.gradle.jvmargs=-Xmx4096m -Dfile.encoding=UTF-8 -Djava.net.preferIPv4Stack=true`
- **Problem:** System only has `3.83 GB` RAM. Allocating a 4 GB JVM heap causes immediate paging failure or crash.
- **Recommended Rebuild Setting:** `-Xmx1536m -XX:MaxMetaspaceSize=512m -XX:+UseG1GC` + `--no-daemon` when building on low-RAM sessions (or leverage GitHub Actions Linux runner `.github/workflows/android.yml` for heavy native/universal release builds if local NDK/CMake space remains tight!).
