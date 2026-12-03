# Recon map: MRX Music (Android, Android TV, Wear OS, Web, Go Backend)

Scope: Complete takeover, rebranding, core preservation, and studio extensions (Dynamic Island, Poster Studio, Guitar Chords, Listening Streak, Storage Manager, Hardened Updater).
For: MD ELFIE (`@idzamshah79-gif`) · `com.mrx.music` · `https://elfie-3harvard.com`
Date: 2026-12-02

## Sources

| # | source | location | notes |
| --- | --- | --- | --- |
| 1 | Reference Release APK | `C:\Users\USER\Music\BitChord-v1.10.1.apk` | 84.49 MB (`versionCode=43`, `versionName=1.10.1`, `minSdk=26`, `targetSdk=36`) |
| 2 | Reference Source Tree | `C:\Users\USER\Music\BitChord-1.10.1\` | 1,577 non-build files across `:app`, `:shared`, `:sharedUi`, `:tv`, `:wearos`, `native/`, `backend/`, `web/` |
| 3 | Replacement Brand Asset | `C:\Users\USER\Music\new.jpeg` | 412x402 JPEG transformed into MRX icons, banners, and web favicons |

## Core loop

Discover, stream, download, and listen together to lossless/hi-res music across Android, Android TV, Wear OS, and Web with Liquid Glass controls, synced lyrics, guitar chords, poster exports, and daily listening streaks.

## Screens

| ID | screen | route / how to reach | purpose | key components | states seen |
| --- | --- | --- | --- | --- | --- |
| S01 | Home / Explore / New | `AppRoute.Home`, `/home`, `/new` | Personalized picks, quick shelves, recents | `HomeScreen`, `TopPicksShelf`, `MiniPlayer` | loading, filled, offline, empty |
| S02 | Search | `AppRoute.Search`, `/search` | Track, album, artist, lyrics search | `SearchField`, `TrackList`, filter chips | empty, searching, results, no_results |
| S03 | Library & Playlists | `AppRoute.Library`, `/playlists`, `/library/*` | Albums, artists, local audio, M3U/JSON playlists | `LibraryScreen`, `PlaylistPortability` | empty, filled, reorder, error |
| S04 | Now Playing & Lyrics | `NowPlayingScreen`, `FullScreenPlayer` | Full player, synced lyrics, EQ, queue, Cast | `ArtworkMeshBackdrop`, `PlayerLyrics`, `PlayerControls` | playing, paused, buffering, lyrics_missing |
| S05 | Dynamic Island Overlay | `DynamicIslandOverlay` | Android-native compact pill + expanded hub | `CollapsedIslandPill`, `ExpandedIslandCard`, route badge | collapsed, expanded, reduced_blur, disabled |
| S06 | Poster Studio | `AppRoute.PosterStudio`, `/poster-studio` | Hero photo + 1-5 tracks + Liquid Glass export | `PosterStudioScreen`, `PosterBitmapRenderer`, `PosterStudioPage` | empty_photo, 1_to_5_cards, corrupt_image, exporting |
| S07 | Guitar Chords | `AppRoute.Chords`, `/chords` | Fretboard diagrams, ChordPro, transpose, capo, tunings | `ChordsScreen`, `ChordEngine`, `ChordDiagram` | reference_library, synced_timestamps, manual_scroll |
| S08 | Listening Streak | `AppRoute.Streak`, `/streak` | 60s qualifying streak, goals, monthly grid, sync | `StreakScreen`, `ListeningStreakStore`, `StreakPage` | unqualified_today, qualified, offline_queued, synced |
| S09 | Cache & Storage Manager | `AppRoute.StorageManager`, `/storage` | Protected user data vs safe cache clear + APK check | `StorageManagementScreen`, `StorageManager`, `StoragePage` | inspecting, cleared_temp, update_ready |
| S10 | Settings & About | `SettingsSheet`, `/settings` | Theme, Liquid Glass, Dynamic Island, Sources, Attribution | `SettingsSheet`, `SettingsPage`, `UpdateAvailableDialog` | default, search_empty, discord_unconfigured |

## Flows

```
F01 Play & Sync Lyrics/Chords
    S01 Home / S02 Search -> S04 Now Playing -> S05 Dynamic Island / S07 Guitar Chords
    edge: offline track, missing timestamps (falls back honestly to manual scroll)

F02 Poster Creation & Export
    S03 Library -> S06 Poster Studio (pick photo -> select 1-5 songs -> drag/arrange -> PNG/JPG/Share)
    edge: corrupt image (error toast), 0 songs (export disabled), >5 songs (blocked cleanly)

F03 Listening Streak & Offline Check-In
    Playback delta (>= 60s/day) -> S08 Streak Screen -> POST /api/v1/streak/check-in
    edge: duplicate sessionId (server deduplicated), offline queue catch-up

F04 Verified In-App APK Update
    Cold launch / S09 Storage Check -> GET /api/v1/app/version or GitHub Releases -> Range .part download -> SHA-256 + package + signer check -> system installer prompt
    edge: mismatched signing cert (rejected & deleted), missing permission (opens Unknown Apps setting)
```

## Feature matrix

See `replica/features.csv`. Must: 6, should: 6, could: 5, skip: 0.
