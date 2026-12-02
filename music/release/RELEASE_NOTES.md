# MRX Music v1.10.1 (`versionCode 43`) — Release Notes

**Application Name:** MRX Music (`com.mrx.music`)  
**Developer & Copyright:** **MD ELFIE** (`@idzamshah79-gif`) · Copyright © 2026 MD ELFIE. All rights reserved.  
**Repository:** `https://github.com/idzamshah79-gif/mrx` (`music/release/`)  
**Web Player Domain:** `https://elfie-3harvard.com`

---

## Highlights

### 1. Complete MRX Music Rebranding & Identity Takeover
- Replaced all prior branding, developer metadata, package identifiers (`com.mrx.music`, `com.dev.mrx.music`, `com.mrx.music.tv`), CMake C++ namespaces (`mrx_music::` across 18 native source/header files), JNI entry points, and `mrx-music://party` deep-link scheme with backward compatibility for `mrxmusic://`.
- Cleared old third-party Discord Application IDs and Discord community invite links in Android, Shared KMP, and Web Browser Extension until your own server/application is created.
- Generated unified MRX branding artwork (`Logo.png`, `Banner.png`, `ic_launcher-playstore.png`, adaptive mipmaps, `ic_monochrome.xml`, TV banner, Wear OS icons, web/extension favicons) from `new.jpeg`.

### 2. Web Application Studio & Liquid Glass (`web/app`)
- Implemented **Light / Dark / System** Theme Switcher (`web/app/src/state/theme.ts`) with WCAG AA-verified Apple Liquid Glass tokens (`tokens.css`, `global.css`) across `AppShell`, `Sidebar`, `MobileTopBar`, `PlayerBar`, and `FullScreenPlayer`.
- Built **Local Playlists** (`/playlists`), **Poster Studio** (`/poster-studio`), **Guitar Chords** (`/chords`), **Listening Streak** (`/streak`), and **Cache & Storage + Official APK Download** (`/storage`).

### 3. Android Native Studio & Playback Polish (`:app`)
- Refined `DynamicIslandPlayer.kt` (`LaunchedEffect(visible)` auto-collapse, single-layer Liquid Glass shadow handling, and `MainActivity` top-bar accessory collision avoidance on narrow detail headers).
- Implemented native **Poster Studio** (`PosterEngine.kt`, `PosterStudioScreen.kt`), **Guitar Chords** (`ChordEngine.kt`, `ChordsScreen.kt`), **Listening Streak** (`ListeningStreakStore.kt`, `StreakScreen.kt`), **Playlist Portability** (`PlaylistPortability.kt` + M3U/JSON extensions), and **Storage & Cache Manager** (`StorageManager.kt`, `StorageManagementScreen.kt`).
- Hardened **AppUpdateChecker** with backend `/api/v1/app/version` primary lookup, HTTP `Range` `.part` resume, SHA-256 checksum check, and signing-certificate mismatch protection.

### 4. Go Backend v1 & Memory MCP
- Extended `backend/` with `streak` aggregation & `/api/v1/streak*` + `/api/v1/app/{version,releases,download}` endpoints (`v1.go`).
- Added zero-dependency Node stdio **Memory MCP** server (`tools/memory-mcp/server.mjs`) registered in `~/.gemini/config/mcp_config.json`.
