<div align="center">

<br/>
<img src="Logo.png" alt="MRX Music logo" width="160" />

# MRX Music

**Aesthetic Hi-Res Music Client for Android, Android TV, Wear OS & Web**

*Developed & maintained by **MD ELFIE** (`@idzamshah79-gif`) · 2026*  
*Copyright © 2026 MD ELFIE. All rights reserved.*

[![Latest release](https://img.shields.io/github/v/release/idzamshah79-gif/mrx?style=for-the-badge&labelColor=0d1117)](https://github.com/idzamshah79-gif/mrx/releases)
[![License](https://img.shields.io/github/license/idzamshah79-gif/mrx?style=for-the-badge&labelColor=0d1117)](LICENSE)
[![Web Player](https://img.shields.io/badge/Web-elfie--3harvard.com-161b22?style=for-the-badge)](https://elfie-3harvard.com)

<br/>
<img src="Banner.png" alt="MRX Music banner" width="100%" />

</div>

> [!IMPORTANT]
> MRX Music is an independent open-source third-party client licensed under GPLv3. It is not affiliated with, endorsed by, or connected to Google LLC, YouTube Music, Spotify, Discord, Apple, or any third-party service.

---

## Table of Contents

1. [Project Overview](#project-overview)
2. [Features](#features)
3. [Architecture](#architecture)
4. [Tech Stack](#tech-stack)
5. [Project Structure](#project-structure)
6. [Development Setup](#development-setup)
7. [Build Instructions](#build-instructions)
8. [Configuration & Environment Variables](#configuration--environment-variables)
9. [Backend API Documentation](#backend-api-documentation)
10. [Testing](#testing)
11. [CI/CD & Deployment](#cicd--deployment)
12. [Known Limitations & Legal Notice](#known-limitations--legal-notice)
13. [Credits & License](#credits--license)

---

## Project Overview

**MRX Music** (`com.mrx.music`) is a multi-platform, audio-first streaming and offline playback client combining:
- Native Android (`app`), Android TV (`tv`), and Wear OS (`wearos`) apps written in Kotlin + Jetpack Compose + Media3.
- Shared Kotlin Multiplatform core (`:shared`, `:sharedUi`) powering InnerTube/catalog clients, lyric synchronization, local audio analysis, and cross-platform UI logic.
- Native C/C++ DSP & hi-res output libraries (`app/src/main/cpp/`, `native/`) for DSD/DST decoding, Oboe USB exclusive DAC output, AutoMix beat-aligned blending, and ONNX spectral processing.
- A Go 1.27 WebSocket backend (`backend/`) for real-time synchronized **Listen Together** rooms and live telemetry.
- A React 19 / Vite web player and browser extension workspace (`web/`) targeted for **https://elfie-3harvard.com**.

---

## Features

### Audio & Playback
- **Precision Media3 Engine:** Gapless playback, adjustable crossfade, playback speed (0.5x–2.0x), skip silence, replay gain, and multi-band Parametric/Graphic Equalizer + Spatial Audio.
- **Bit-Perfect USB Exclusive Output:** Native C++ `oboe` + `libusb` pipeline delivering raw PCM/DSD to supported USB DACs.
- **Audio Output Telemetry:** Real-time reporting of negotiated sink, Bluetooth codec profile (`LDAC`, `LHDC`, `AAC`, `SBC`, `LE Audio`), USB endpoint rate, and direct playback status.
- **Automix:** Beat-tracked ONNX stem/harmonic transition planning with local track analysis.
- **Android Auto & Cast:** Full MediaLibraryService integration and Chromecast support.

### UI & Visual Design
- **Liquid Glass Material System (`LiquidGlass.kt`):** Backdrop-sampled vibrancy, blur, directional specular highlights, RenderEffect refraction on Android 12+ (`API 31+`), adaptive light/dark hairline rims (`glassEdgeColor`), and automatic Haze fallback on older devices or under "Reduce dynamic blur".
- **Android-Native Dynamic Island (`DynamicIslandPlayer.kt`):** Top-center capsule docked inside `stableStatusBarInsets()` that stays clear of camera cutouts and top-bar accessories; taps open an interactive card with live output route telemetry, isolated `PlaybackPosition` seek bar, transport controls, and swipe/back dismissal.
- **Artwork-Driven Theming & Animated Canvas:** Palette extraction, animated cover loops, and word/syllable-level synced lyrics with offline reading (`EmbeddedLyrics`).

### Library, Studio & Metadata Tools
- **Download Manager (`DownloadService`, `Downloader`, `MediaTagger`):** Concurrent tracked downloads with space headroom checks, offline HLS/DASH packages with `lyrics.lrc` sidecars, and container-native metadata embedding for `.m4a` (`Mp4Tagger`), `.flac` (`FlacTagger`), `.webm` (`WebmTagger`), and `.mp3` (`Mp3Id3Tagger` ID3v2.4 `TIT2`, `TPE1`, `TALB`, `USLT`, `TXXX`, `APIC`).
- **Playlist Management & Portability (`PlaylistPortability`, `OfflinePlaylists`, `LocalPlaylistStore`, `localPlaylists.ts`):** Create, rename, duplicate, reorder, sort, artwork-customize, and import/export playlists via Extended M3U (`#EXTM3U`) and MRX JSON across Android & Web.
- **Poster Studio (`PosterEngine`, `PosterStudioScreen`, `posterRenderer.ts`, `PosterStudioPage`):** Compose photo overlays with custom aspect ratios (`9:16`, `4:5`, `1:1`), zoom/pan crop controls, 4 Liquid Glass backdrops, 4 layouts, 1–5 pinned songs, Undo/Redo, and high-res PNG/JPG export & native share.
- **Guitar Chords (`ChordEngine`, `ChordsScreen`, `chordEngine.ts`, `ChordsPage`):** Vector/Canvas fretboard diagrams across 14+ essential chords & extensions, semitone transposition, capo compensation, alternate tunings (`Standard`, `Drop D`, `Eb`, `Open G`), ChordPro editing, and honest timestamped vs manual sync detection.
- **Listening Streak & Storage Manager (`ListeningStreakStore`, `StreakScreen`, `StorageManager`, `StorageManagementScreen`):** Genuine 60s/day streak calculation with daily goal presets, calendar heat grids, offline check-in sync (`/api/v1/streak*`), clear separation of protected user data vs clearable caches, and verified resumable APK updates.
- **Memory MCP (`tools/memory-mcp/`):** Zero-dependency local stdio MCP knowledge-graph & engineering decision server registered for AI IDE agents.
- **Multi-Source & Account Sync:** Pluggable addons (`SourceRegistry`), Spotify library import/playback mapping, Last.fm & ListenBrainz scrobbling, optional Discord Rich Presence (left blank until configured), and Google Drive / WebDAV library sync.

---

## Architecture

```text
+-------------------------------------------------------------------+
|                   Clients & Companion Targets                     |
|  :app (Phone/Tablet)   :tv (Android TV)   :wearos   web (Vite/WXT)|
+----------------------------------+--------------------------------+
                                   |
          +------------------------+------------------------+
          v                                                 v
+-----------------------------+               +---------------------------+
|     Shared KMP Core         |               |   Listen Together Backend |
| :shared & :sharedUi         | <--- WS --->  |  backend/ (Go 1.27)       |
| InnerTube · Lyrics · CoreUI |   + REST      |  Parties · Presence · NTP |
+-----------------------------+               +---------------------------+
          |
          v
+-------------------------------------------------------------------+
|               Native Audio & DSP Layer (C++ / JNI)                |
|  mrx_music_exclusive (Oboe) · mrx_music_usb (libusb)              |
|  mrx_music_dsd · mrx_music_dst · mrx_music_analysis · loopmix     |
+-------------------------------------------------------------------+
```

For detailed audit and architecture breakdowns, see [ARCHITECTURE.md](ARCHITECTURE.md), [PROJECT_AUDIT.md](PROJECT_AUDIT.md), [FEATURE_INVENTORY.md](FEATURE_INVENTORY.md), [MIGRATION_PLAN.md](MIGRATION_PLAN.md), and [STORAGE_AUDIT.md](STORAGE_AUDIT.md).

---

## Tech Stack

| Layer | Technologies |
| :--- | :--- |
| **Android / KMP** | Kotlin `2.3.20`, Jetpack Compose & Compose Multiplatform `1.10.3`, AGP `8.10.1`, Gradle `8.11.1`, Material 3, Haze `1.3.1`, Media3 `1.11.0`, Ktor `3.5.2`, Coil 3 |
| **Native C++ DSP** | CMake `3.22.1`, Android NDK, Oboe `1.11.0`, `libusb 1.0.27`, ONNX Runtime `1.28.0` |
| **Backend** | Go `1.27.0`, `gorilla/websocket v1.5.3` |
| **Web & Extension** | React `19.3.1`, Vite `8.3.4`, Tailwind CSS `4.3.3`, Vitest `5.0.4`, TypeScript `7.0.2`, WXT `0.21.4`, `pnpm 12.11.2`, `onnxruntime-web`, `essentia.js` |

---

## Project Structure

Repository root (`github.com/idzamshah79-gif/mrx`):

```text
mrx/
├── .github/workflows/          # Root CI/CD pipelines targeting music/release/**
└── music/release/              # Main MRX Music workspace
    ├── app/                    # Android mobile/tablet app (com.mrx.music)
    │   ├── src/main/cpp/       # CMake & native C/C++ audio engines
    │   ├── src/main/java/      # Compose UI, Media3 playback, downloads, taggers
    │   └── src/test/java/      # JVM unit tests
    ├── shared/                 # KMP shared data, lyrics, InnerTube, smart automix
    ├── sharedUi/               # Shared Compose UI helpers, player state & glyphs
    ├── tv/                     # Android TV launcher target (com.mrx.music.tv)
    ├── wearos/                 # Wear OS companion app
    ├── native/                 # Shared native/ONNX assets
    ├── backend/                # Go WebSocket Listen Together & telemetry server
    ├── web/                    # pnpm monorepo (web/app, web/extension, web/shared)
    ├── build.gradle.kts        # Root Gradle build configuration (versionCode 43)
    └── gradle.properties       # JVM/Gradle tuning
```

---

## Development Setup

### Prerequisites
- **Android Build:** JDK 17, Android SDK (`compileSdk 37`, `minSdk 26`, `targetSdk 36`), Android NDK, and CMake `3.22.1`.
- **Backend Build:** Go `1.27+`.
- **Web Build:** Node.js `>= 22` and `pnpm 12.11.2` (`corepack enable`).

### Clone & Configure
```bash
git clone https://github.com/idzamshah79-gif/mrx.git
cd mrx/music/release
```

Create an untracked `local.properties` (never commit secrets):
```properties
sdk.dir=/path/to/Android/Sdk
LASTFM_API_KEY=your_key_if_testing_scrobble
LASTFM_SECRET=your_secret_if_testing_scrobble
LISTEN_TOGETHER_SERVER=https://api.elfie-3harvard.com
```

---

## Build Instructions

### Android Mobile, TV & Wear OS
```bash
cd music/release

# Run dev unit tests
./gradlew testDevDebugUnitTest

# Build dev debug APK
./gradlew assembleDevDebug

# Build Android TV dev debug APK
./gradlew :tv:assembleDevDebug

# Build production release APKs (requires keystore.properties / CI secrets)
./gradlew assembleProdRelease
```

### Go Listen Together Backend
```bash
cd music/release/backend
go build ./...
go vet ./...
go test ./...
```

### Web Player & Extension (`web/`)
```bash
cd music/release/web
corepack enable
pnpm install --frozen-lockfile
pnpm typecheck
pnpm test
VITE_PARTY_SERVER_URL=https://api.elfie-3harvard.com pnpm build
```

---

## Configuration & Environment Variables

### Web (`web/app/.env.example`)
| Variable | Purpose |
| :--- | :--- |
| `VITE_PARTY_SERVER_URL` | Listen Together HTTPS base URL (`web/app/src/config.ts`) |
| `VITE_ANDROID_APP_URL` | Android download CTA target (`https://github.com/idzamshah79-gif/mrx/releases/latest`) |
| `VITE_EXTENSION_ID_CHROMIUM` | Chromium extension ID override for externally connectable messaging |
| `VITE_EXTENSION_CHROME_URL` / `FIREFOX_URL` | Override extension package URLs |

### Backend (`backend/config/config.go`)
| Variable | Default | Purpose |
| :--- | :--- | :--- |
| `PORT` | `8000` | HTTP/WebSocket listen port |
| `JAM_ALLOWED_ORIGINS` | `""` | Comma-separated CORS/WebSocket allowed origins |
| `JAM_PUBLIC_ORIGIN` | `""` | Canonical `http(s)` public origin for invite links |
| `JAM_TRUST_PROXY` | `false` | Trust `X-Forwarded-For` header behind reverse proxy |
| `JAM_MAX_PARTIES` | `50` | Max active rooms |
| `JAM_MAX_MEMBERS` | `5` | Max participants per room |
| `JAM_PRESENCE_INTERVAL_SEC` | `300` | Heartbeat ping interval |

---

## Backend API Documentation

Implemented in `music/release/backend/main.go`:

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `GET` | `/` | Service landing/root handler |
| `GET` | `/healthz` | Health probe endpoint for monitoring and deploy checks |
| `GET` | `/api/time` | Server clock synchronization endpoint for party playback |
| `POST` | `/api/parties` | Create a new Listen Together session (IP rate-limited) |
| `POST` | `/api/parties/{code}/join` | Join an existing party by code |
| `GET` | `/api/parties/{code}` | Fetch authenticated room snapshot |
| `GET` | `/api/parties/{code}/preview` | Public preview metadata for invite links |
| `POST` | `/api/parties/{code}/leave` | Leave an active party |
| `POST` | `/api/presence` | Client live presence heartbeat ping |
| `GET` | `/api/stats/live` | Live listener count JSON stats |
| `GET` | `/api/stats/live/badge.svg` | Dynamic SVG badge for active listeners |
| `GET` | `/invite/{code}` | Browser invite landing page redirecting into web/app |
| `GET` | `/ws/parties/{code}` | Real-time party synchronization WebSocket |

---

## Testing

All test verification steps and environment conditions are documented transparently in [TESTING_REPORT.md](TESTING_REPORT.md):
- New Android JVM tests: `app/src/test/java/com/mrx/music/Mp3Id3TaggerTest.kt` and `DynamicIslandMathTest.kt`.
- Repository-wide checks configured in root `.github/workflows/check.yml`, `web.yml`, `tv.yml`, and `deploy-backend.yml`.

---

## CI/CD & Deployment

- **GitHub Actions (`.github/workflows/` at repo root):**
  - `check.yml`: Android `testDevDebugUnitTest` + `assembleDevDebug` and Go `build`/`vet`/`test`.
  - `android.yml`: Signed production phone, Wear OS bundle, and TV release builds.
  - `tv.yml`: Android TV `assembleDevDebug`.
  - `web.yml`: Workspace `pnpm typecheck`, `pnpm test`, and `pnpm build`.
  - `deploy-backend.yml`: Go verification and SSH deploy/healthcheck (`https://api.elfie-3harvard.com/healthz`).
- **Vercel (`music/release/web/vercel.json`):** Configured for Vite output (`app/dist`), SPA rewrites, and custom domain **https://elfie-3harvard.com**.

---

## Known Limitations & Legal Notice

- Native C++ audio engines (`mrx_music_exclusive`, `mrx_music_usb`, `mrx_music_dsd`, `mrx_music_dst`) require Android NDK + CMake `3.22.1` to build locally or on GitHub Actions.
- Liquid Glass render-effect sampling activates on Android 12+ (`API 31+`) devices; older Android versions gracefully render Dusk/Haze frosted or solid fallback surfaces.
- **No Media Hosting:** MRX Music does not host copyrighted audio files; users are responsible for compliance with local laws and platform Terms of Service.

---

## Credits & License

- Maintained by **MD ELFIE** (`@idzamshah79-gif`) — Copyright © 2026 MD ELFIE. All rights reserved.
- Licensed under the **GNU General Public License v3.0 (GPLv3)** — see [LICENSE](LICENSE) and [MAINTAINERS.md](MAINTAINERS.md).
- Full API contracts are documented in [API_DOCUMENTATION.md](API_DOCUMENTATION.md) and verified test reports in [TESTING_REPORT.md](TESTING_REPORT.md) / [TEST_REPORT.md](TEST_REPORT.md).
