# MRX Music Rust Backend (`music/release/backend-rust/`)

**Status:** Active Render-only Rust backend (replacement for the legacy Go service in `music/release/backend/`, which remains preserved until verification and explicit removal approval).

## Architecture Overview

- **Framework:** Axum `0.7` (`tokio` async runtime + `axum::extract::ws` WebSockets + `sqlx` `0.8` PostgreSQL + `tracing` structured JSON logs).
- **Database Strategy:** Versioned PostgreSQL migrations in `migrations/0001_initial_schema.sql`.
  - When `DATABASE_URL` is configured, uses `sqlx::PgPool` (`tls-rustls`), executes migrations automatically at startup, persists streaks/check-in dedup atomically, persists Listen Together party snapshots, and caches HTTP `Idempotency-Key` responses.
  - When `DATABASE_URL` is unset (initial testing without external DB provisioning), uses an explicit ephemeral in-memory backend (data clears on restart; never presented as PostgreSQL).

## Endpoints Implemented (100% API Parity)

| Method & Path | Purpose | Notes |
| :--- | :--- | :--- |
| `GET /` | Service metadata & room/member count | Includes `"backend": "rust"` |
| `GET /healthz` | Readiness + DB health check | Unauthenticated, returns `"ok"`, `"backend": "rust"`, `"backendId"`, `"role"`, `"version"`, `"databaseConfigured"`, `"databaseHealthy"`, `"serverMs"` |
| `GET /api/time` | Monotonic epoch milliseconds | `{"serverMs": ...}` |
| `POST /api/parties` | Create Listen Together room | Rate-limited (`2/min/IP`), supports `Idempotency-Key` |
| `POST /api/parties/:code/join` | Join or token-verified rejoin | Non-rotating token on valid rejoin (`401 rejoin_denied` without matching token) |
| `GET /api/parties/:code/preview` | Unauthenticated room preview | Display names, avatars, capacity |
| `GET /api/parties/:code` | Full room snapshot | Requires `Authorization: Bearer <token>` |
| `POST /api/parties/:code/leave` | Leave room & promote next host | Sends `bye` frame and broadcasts updated members |
| `GET /ws/parties/:code` | Live Listen Together WebSocket | Supports `Authorization: Bearer` & browser `Sec-WebSocket-Protocol: mrxmusic.v1, mrxmusic.token.<hex>`; replies with `mrxmusic.v1` only |
| `GET /invite/:code` | HTML party landing & deep link | `mrx-music://party/<CODE>?server=<ORIGIN>` & Android `intent://` |
| `POST /api/presence` | Open-app anonymous heartbeat | Origin-enforced for `browser`, rate-limited |
| `GET /api/stats/live` | Public online counts | `Access-Control-Allow-Origin: *`, `max-age=15` |
| `GET /api/stats/live/badge.svg` | Live README badge SVG | Exact shields.io geometry, `no-cache` |
| `POST /api/v1/streak/check-in` | Deduplicated streak recording | Accepts `clientId` body or `X-Client-ID` header, `sessionId` or `Idempotency-Key` |
| `GET /api/v1/streak` | Current/longest streak & 7-day summary | Accepts `clientId` query or `X-Client-ID` header |
| `GET /api/v1/streak/history` | Monthly listening history | `?month=YYYY-MM&tzOffsetMinutes=...` |
| `GET /api/v1/streak/leaderboard` | Anonymized top streak rankings | `Mrx-XXXXXX` SHA-256 handles |
| `GET /api/v1/app/version` | Latest APK update contract | `packageId: com.mrx.music`, GitHub Releases allowlisted |
| `GET /api/v1/app/releases` | Release feed list | Matches Android & Web updater schemas |
| `GET /api/v1/app/download` | Official release redirect | Strict `https://github.com/idzamshah79-gif/mrx/releases/` prefix check |

## Local / CI Build & Test Commands

```bash
cd music/release/backend-rust
cargo fmt --check
cargo clippy --all-targets --all-features -- -D warnings
cargo test --all-targets

# Optional PostgreSQL migration + integration verification:
TEST_DATABASE_URL="postgresql://postgres:postgres@127.0.0.1:5432/mrx_test" cargo test --all-targets
```

## Connecting Neon PostgreSQL Later (No Code Rewrite Required)

1. Create a free Neon project in Singapore (`ap-southeast-1`) or closest region.
2. Copy the pooled or direct PostgreSQL connection string (`postgresql://...?sslmode=require`).
3. In Render Dashboard -> `mrx-music-rust-backend` -> **Environment**, add secret `DATABASE_URL=<neon-uri>`.
4. Restart/redeploy on Render. On startup, the Rust server connects using `tls-rustls`, automatically applies `migrations/0001_initial_schema.sql`, and switches `/healthz` `"databaseConfigured": true, "databaseHealthy": true`.

## Future VPS Migration Notes

To deploy this exact binary onto a future Jakarta VPS later without rewriting code:
- Build `--release` binary or run the multi-stage `Dockerfile`.
- Point `DATABASE_URL` to the shared Neon/VPS PostgreSQL database.
- Enable TLS termination (Caddy/Nginx) forwarding `X-Forwarded-For` / `X-Forwarded-Proto` with `JAM_TRUST_PROXY=true`.
- Re-enable multi-backend selection in `BackendManager` (Android/Web) once two live endpoints exist.
