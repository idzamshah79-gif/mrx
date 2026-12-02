# MRX Music — API & Protocol Documentation (`API_DOCUMENTATION.md`)

**Copyright © 2026 MD ELFIE. All rights reserved.**

---

## 1. Go Backend REST & WebSocket API (`music/release/backend/`)

Default listen address: `:8080` (`PORT` / `ADDR` env). CORS origins configured via `CORS_ORIGINS`.

### 1.1 Health, Presence & Live Stats
| Method & Path | Query / Headers | Response | Notes |
| :--- | :--- | :--- | :--- |
| `GET /healthz` | — | `200 OK` JSON / `"ok"` | Readiness check |
| `GET /api/presence` | — | `{ "active": <int> }` | Live anonymous listener count |
| `GET /api/stats/live` | — | `{ ... }` | Server runtime stats |

### 1.2 Listen Together Parties & Invite Links
| Method & Path | Behavior |
| :--- | :--- |
| `POST /api/party` / room endpoints | Rate-limited room creation issuing 6-character codes |
| `GET /ws` | Origin-verified WebSocket upgrade (`gorilla/websocket`) for clock sync, queue state & playback events |
| `GET /invite/{code}` | Landing HTML page with deep-link redirect `intent://party/{code}#Intent;scheme=mrx-music;package=com.mrx.music;end` |

### 1.3 Listening Streak API (`backend/streak`, `backend/v1.go`)
A calendar day (`YYYY-MM-DD`) qualifies toward a user's streak once cumulative real listening reaches **60 seconds (`60_000` ms)**. Check-ins are deduplicated per `(clientId, sessionId)` and adjusted using `tzOffsetMin`.

| Method & Path | Headers / Body | Response |
| :--- | :--- | :--- |
| `POST /api/v1/streak/check-in` | `X-Client-ID: <uuid>`, Body `{ "sessionId": "...", "listenedMs": 60000, "tzOffsetMin": 480 }` | Updated streak summary JSON (`currentStreak`, `longestStreak`, `totalDays`, `todayMs`, `qualifiedToday`) |
| `GET /api/v1/streak` | `X-Client-ID: <uuid>`, `?tzOffsetMin=480` | Current/longest streak & today progress |
| `GET /api/v1/streak/history` | `X-Client-ID: <uuid>`, `?days=30&tzOffsetMin=480` | Per-day history entries (`date`, `listenedMs`, `qualified`) |
| `GET /api/v1/streak/leaderboard` | Optional `X-Client-ID` | Anonymized top streak rankings |

### 1.4 App Update & Release Catalog API (`backend/v1.go`)
| Method & Path | Query / Behavior | Security |
| :--- | :--- | :--- |
| `GET /api/v1/app/version` | Returns latest `version`, `releaseUrl`, `apkUrl`, `sha256`, `size`, `notes` | Configurable via `MRX_APP_LATEST_*` env or upstream GitHub releases cache |
| `GET /api/v1/app/releases` | Returns formatted MRX release feed | Cached upstream lookup |
| `GET /api/v1/app/download` | `?url=<github-release-asset-url>` redirect/proxy | Strict prefix allowlist locked to `https://github.com/idzamshah79-gif/mrx/releases/` |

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
