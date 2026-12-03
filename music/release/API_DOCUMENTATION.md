# MRX Music — API & Protocol Documentation (`API_DOCUMENTATION.md`)

**Copyright © 2026 MD ELFIE. All rights reserved.**

---

## 1. Rust Backend REST & WebSocket API (`music/release/backend-rust/`, Legacy Reference: `backend/`)

Default listen address: `:8000` (`PORT` env). Allowed browser origins configured via `JAM_ALLOWED_ORIGINS`. Allowed headers: `Content-Type, Authorization, X-Client-ID, Idempotency-Key`.

### 1.1 Health, Presence & Live Stats
| Method & Path | Query / Headers | Response | Notes |
| :--- | :--- | :--- | :--- |
| `GET /` | — | `{ "service", "backend": "rust", "members", "parties", "serverMs" }` | Runtime summary |
| `GET /healthz` | — | `{ "ok", "status", "backend": "rust", "backendId", "role", "version", "apiVersion": "v1", "databaseConfigured", "databaseHealthy", "serverMs" }` | Unauthenticated readiness check (`Cache-Control: no-store`) |
| `GET /api/time` | — | `{ "serverMs": <int64> }` | Monotonic epoch milliseconds |
| `POST /api/presence` | `{ "id": "<uuid>", "platform": "android"\|"pc"\|"browser", "open": bool }` | `{ "intervalSec": <int> }` | Origin-enforced for `browser`, rate-limited |
| `GET /api/stats/live` | — | `{ "online", "android", "pc", "browser", "updatedAt" }` | Public (`Access-Control-Allow-Origin: *`) |
| `GET /api/stats/live/badge.svg` | — | `image/svg+xml` | `no-cache` shields-compatible SVG |

### 1.2 Listen Together Parties & Invite Links
| Method & Path | Headers / Body | Behavior |
| :--- | :--- | :--- |
| `POST /api/parties` | Optional `Idempotency-Key`, JSON `JoinRequest` | Rate-limited (`2/min/IP`), returns `201 { code, token, you, party }` |
| `POST /api/parties/:code/join` | Optional `Authorization: Bearer <token>`, `Idempotency-Key`, JSON `JoinRequest` | Rejoin requires constant-time token match (`401 rejoin_denied` otherwise) |
| `GET /api/parties/:code/preview` | — | Unauthenticated preview (`hostName`, `memberCount`, `maxMembers`, `isFull`, `members`) |
| `GET /api/parties/:code` | `Authorization: Bearer <token>` | Full room snapshot |
| `POST /api/parties/:code/leave` | `Authorization: Bearer <token>` | Removes member, promotes host if needed, notifies WebSocket room |
| `GET /ws/parties/:code` | `Authorization: Bearer <token>` or subprotocol `mrxmusic.v1, mrxmusic.token.<hex>` | Replies with `mrxmusic.v1` only; supports `ping`, `sync`, `syncQueue`, `report`, `control` |
| `GET /invite/:code` | — | Escaped landing HTML with `mrx-music://party/{code}?server=...` & Android `intent://` link |

### 1.3 Listening Streak API (`backend-rust/src/streak.rs`)
A calendar day (`YYYY-MM-DD`) qualifies toward a user's streak once cumulative real listening reaches **60 seconds (`60_000` ms)**. Check-ins are deduplicated per `(clientId, sessionId)` (or `Idempotency-Key` fallback) inside PostgreSQL `streak_sessions` (`ON CONFLICT DO NOTHING`) and adjusted using `timezoneOffsetMinutes` (`-720..840`).

| Method & Path | Headers / Body | Response |
| :--- | :--- | :--- |
| `POST /api/v1/streak/check-in` | `X-Client-ID` (or `clientId`), Body `{ "clientId", "sessionId", "trackId?", "listenedSeconds", "localDate?", "timezoneOffsetMinutes" }` | `{ "accepted", "deduplicated", "summary": { "currentStreak", "longestStreak", "totalListeningDays", "todayListeningSeconds", "qualifiedToday", "weekDays" } }` |
| `GET /api/v1/streak` | `clientId` query or `X-Client-ID` header, `?tzOffsetMinutes=` | Streak summary & 7-day breakdown |
| `GET /api/v1/streak/history` | `clientId` query or `X-Client-ID` header, `?month=YYYY-MM&tzOffsetMinutes=` | Monthly per-day history entries (`date`, `listenedSeconds`, `qualified`, `checkIns`) |
| `GET /api/v1/streak/leaderboard` | `?limit=10&tzOffsetMinutes=` | Anonymized `Mrx-XXXXXX` top streak rankings |

### 1.4 App Update & Release Catalog API (`backend-rust/src/app_release.rs`)
| Method & Path | Query / Behavior | Security |
| :--- | :--- | :--- |
| `GET /api/v1/app/version` | Returns `{ "packageId": "com.mrx.music", "latestVersionName", "latestVersionCode", "minSupportedVersionCode", "releaseNotes", "apkDownloadUrl", "apkFileSize", "apkSha256", "releaseChannel", "requiredUpdate", "releasesUrl" }` | Configurable via `MRX_APP_*` env vars |
| `GET /api/v1/app/releases` | Returns `{ "packageId": "com.mrx.music", "releases": [...] }` | Uses same verified release metadata |
| `GET /api/v1/app/download` | `302` redirect to `apkDownloadUrl` or `releasesUrl` | Strict HTTPS prefix allowlist locked to `https://github.com/idzamshah79-gif/mrx/releases/` |

---

## 2. MRX Memory MCP Server (`music/release/tools/memory-mcp/server.mjs`)

Zero-dependency Node stdio **JSON-RPC 2.0** Model Context Protocol server (`2024-11-05`) persisted to `music/release/tools/memory-mcp/memory-graph.jsonl`.

### Registered Tools
- `upsert_entity` — Create or merge entities (`name`, `entityType`, optional `observations[]`)
- `add_observations` — Append deduplicated observations to an existing entity
- `create_relation` — Create directed edges (`from`, `to`, `relationType`)
- `search_nodes` — Case-insensitive substring query across entities, types, and observations
- `read_graph` — Export full `{ entities, relations, decisionCount }` snapshot
- `delete_entities` / `delete_relations` — Prune nodes or edges safely
- `log_decision` — Append immutable architectural decision records (`title`, `rationale`, `status`, `files[]`)

Registered for workspace agent tooling under key `"mrx-memory"` in `~/.gemini/config/mcp_config.json`.
