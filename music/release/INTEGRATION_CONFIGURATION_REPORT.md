# MRX Music — Integration & Configuration Report (Priority 2: 3, 4, 5, 6, 8)

- **Repository / Branch:** `idzamshah79-gif/mrx` · `fix/priority-2-backend-remediation` ([PR #2](https://github.com/idzamshah79-gif/mrx/pull/2))
- **Verified Code SHA:** `4d373fcbfc9670c6c03f3d048db298337af12815`

---

## 1. Build Reproducibility & Docker Toolchain Alignment (`3`)

### Findings & Root Cause
1. `music/release/backend-rust/Cargo.lock` did not exist in version control; Docker and CI builds ran unlocked resolution (`cargo build --release`), creating drift risk across builds.
2. Initial Docker validation on commit `95c03da` / `b137044` (`FROM rust:1.85-slim-bookworm`) failed in CI ([Run 46967251397](https://github.com/idzamshah79-gif/mrx/actions/runs/46967251397)) under `--locked` because locked transitive/direct crates exceeded Rust `1.85.1` MSRV (`home@0.5.12` and `icu_*@2.4.0` require `1.88`, `idna_adapter@1.2.2` requires `1.86`, and `uuid@1.29.3` requires `1.89.0`).

### Remediation
- Generated and committed `music/release/backend-rust/Cargo.lock` (lockfile version 4, `2879` lines) without unnecessary dependency upgrades.
- Updated `music/release/backend-rust/Dockerfile`:
  - Builder image updated to `FROM rust:1.100-slim-bookworm AS builder` (aligned with CI `stable` `rustc 1.100.1`), runtime image kept `debian:bookworm-slim`.
  - Copies `Cargo.toml` and `Cargo.lock` unconditionally (`COPY Cargo.toml Cargo.lock ./`) and executes `cargo build --release --locked`.
- Updated `.github/workflows/rust-backend.yml`:
  - Enforced `--locked` on `cargo clippy --locked --all-targets --all-features -- -D warnings`, `cargo test --locked --all-targets`, migration idempotency re-test, and `cargo build --locked --release`.
  - Added `Test Docker build with Cargo.lock` running `docker build -t mrx-music-backend:ci .`.

### CI Evidence (`PASS`)
- [Run 46971013637](https://github.com/idzamshah79-gif/mrx/actions/runs/46971013637): `cargo fmt --check`, `cargo clippy --locked -- -D warnings`, `20` unit tests + `7` PG integration tests, `cargo build --locked --release`, and `docker build -t mrx-music-backend:ci .` (`Finished release profile [optimized] target(s) in 11.45s`, exported `docker.io/library/mrx-music-backend:ci`) all succeeded on SHA `4d373fc`.

---

## 2. Canonical Backend URL Alignment Across Platforms (`4`)

### Canonical Intended URL
- `music/release/backend-rust/render.yaml` declares service `name: mrx-music-rust-backend` (`runtime: docker`, `plan: free`, `region: singapore`, `healthCheckPath: /healthz`, `rootDir: music/release/backend-rust`).
- Intended canonical Render Blueprint URL documented explicitly:
  **`https://mrx-music-rust-backend.onrender.com`**
- **Deployment Status:** **NOT DEPLOYED.** Live DNS/HTTP/WS verification against this URL remains **`BLOCKED`** pending Render deployment approval.

### Centralized Configuration Changes
| Component | File | Configuration Design | Verification |
| :--- | :--- | :--- | :--- |
| **Render Blueprint & Env Example** | `music/release/backend-rust/render.yaml`, `.env.example` | Documents intended canonical URL `https://mrx-music-rust-backend.onrender.com` alongside pool & timeout env vars; notes override steps if Render assigns a different suffix. | Verified in repo |
| **Root Gradle Build** | `music/release/build.gradle.kts` | Defines central `extra["mrxDefaultPartyServer"] = "https://mrx-music-rust-backend.onrender.com"` single source of truth; env/Gradle property `LISTEN_TOGETHER_SERVER` continues to override for dev/staging/prod. | Verified in `Check` & `TV` |
| **Mobile & TV Gradle Modules** | `music/release/app/build.gradle.kts`, `music/release/tv/build.gradle.kts` | Consume central `rootProject.extra["mrxDefaultPartyServer"]` instead of duplicating literal URLs per module. | [Check 46971024988](https://github.com/idzamshah79-gif/mrx/actions/runs/46971024988), [TV 46971025199](https://github.com/idzamshah79-gif/mrx/actions/runs/46971025199) |
| **Shared Kotlin Multiplatform Client** | `shared/.../data/BackendManager.kt`, `shared/.../BackendManagerTest.kt` | Aligned `DEFAULT_RENDER_URL` to `https://mrx-music-rust-backend.onrender.com`; preserves runtime `LISTEN_TOGETHER_SERVER` / failover overrides; unit tests updated and passing (`:shared:jvmTest`). | [Check 46971024988](https://github.com/idzamshah79-gif/mrx/actions/runs/46971024988) |
| **Web Client** | `music/release/web/app/src/api/backendClient.ts`, `backendClient.test.ts` | Aligned `DEFAULT_RENDER_BACKEND_URL` to `https://mrx-music-rust-backend.onrender.com`; preserves `VITE_PARTY_SERVER_URL` build/runtime env separation; all 5 `backendClient.test.ts` tests passing (`19` files / `180` Vitest tests total). | [Web 46971025194](https://github.com/idzamshah79-gif/mrx/actions/runs/46971025194) |

---

## 3. PostgreSQL Connection Pool & Neon Hardening (`5`)

### Pool Settings (`src/config.rs`, `src/db.rs`, `render.yaml`)
Selected conservative defaults tailored for Render Free single-instance (`numInstances: 1`) + serverless PostgreSQL (Neon):

| Env Var | Default | Rationale |
| :--- | :--- | :--- |
| `MRX_DB_MAX_CONNECTIONS` | `5` | Prevents PostgreSQL connection exhaustion under small compute quotas while supporting concurrent REST + periodic party snapshots. |
| `MRX_DB_MIN_CONNECTIONS` | `0` | Avoids idle connection spikes during Render cold starts and allows Neon compute auto-suspend when idle. |
| `MRX_DB_CONNECT_TIMEOUT_SEC` | `15` | Covers Neon cold-start wake-up latency cleanly without stalling requests indefinitely. |
| `MRX_DB_IDLE_TIMEOUT_SEC` | `180` | Releases idle pooled sockets promptly before upstream idle cuts. |
| `MRX_DB_MAX_LIFETIME_SEC` | `1800` | Recycles long-lived TCP connections periodically to avoid stale firewall/PgBouncer descriptors. |
| `test_before_acquire` | `true` (hardcoded in `build_pg_pool_options`) | Validates stale pooled connections before dispatch so transient network resets don't cause avoidable `503`s. |

### Neon Pooled (`-pooler`) vs Direct URLs & Startup Resilience
- `build_connect_options` (`src/db.rs` lines 11–22) strictly validates `postgres://` / `postgresql://` scheme without echoing URL credentials in error returns, and sets `.statement_cache_capacity(0)` automatically whenever `is_neon_pooled_url` detects `-pooler` (PgBouncer transaction mode compatibility).
- Replaced startup `.expect(...)` crashes with `init_database_graceful` (`src/db.rs` lines 41–122) + `main.rs` (`lines 20–39`): builds a lazy pool even when DB is unreachable at boot, attempts migrations up to 3 bounded times on startup, exposes DB readiness on `/healthz`, and spawns a 15-second background recovery loop.
- **Status:** Verified cleanly against CI `postgres:16-alpine` (`db::tests::builds_lazy_pool_without_panicking_when_database_is_unreachable`, `db::tests::rejects_malformed_database_url_without_leaking_credentials`, `config::tests::detects_neon_pooled_urls_and_sets_conservative_pool_defaults`). Live Neon TLS/pooler verification remains **`BLOCKED`** until Neon is provisioned.

---

## 4. Streak Leaderboard Indexing & SQL Aggregation (`6`)

- Migration `0002_security_and_concurrency.sql` adds `CREATE INDEX IF NOT EXISTS idx_streak_days_secs_client_date ON streak_days (listened_seconds, client_id, activity_date)`.
- Replaced in-memory full-table row loading with `streak::leaderboard_page` (`src/streak.rs` lines 407–511): PostgreSQL CTE calculates consecutive-day streak lengths (gaps-and-islands via `ROW_NUMBER()`), sums qualified active seconds (`listened_seconds >= threshold`), computes `SHA256` anonymized handles in SQL, orders deterministically (`current_streak DESC, longest_streak DESC, total_listening_days DESC, handle ASC`), and applies clamped `LIMIT $4` (`1..=50`) and `OFFSET $5` (`0..=500`).
- Route `LeaderboardQuery` (`src/routes.rs` lines 970–978) exposes optional `limit` and `offset` while preserving `{ "entries": [...] }` backward compatibility.
- **Verification:** `streak::tests::leaderboard_enforces_deterministic_ordering_limits_and_pagination` (`ok`) and `postgres_migrations_and_streak_party_persistence` (`ok`) on SHA `4d373fc`.

---

## 5. HTTP Tracing, Correlation ID & Timeout Middleware (`8`)

- `build_router` (`src/routes.rs` lines 161–212) applies:
  1. `request_id_middleware`: generates/propagates `X-Request-Id` header and stores request ID extension.
  2. `TraceLayer::new_for_http()`: emits structured spans recording only `method`, `path`, and `request_id` (no query strings, cookies, or `Authorization` bearer headers).
  3. `TimeoutLayer::with_status_code(StatusCode::REQUEST_TIMEOUT, Duration::from_secs(cfg.request_timeout_sec))` (default `MRX_REQUEST_TIMEOUT_SEC=30` in `config.rs` & `render.yaml`) — avoiding `tower_http` deprecated `TimeoutLayer::new`.
  4. `cors_middleware` and `DefaultBodyLimit`.
- Note on WebSocket routes: WebSocket upgrades (`GET /ws`) complete their HTTP handshake quickly inside Axum before upgrading to a long-lived socket; live multi-minute WebSocket idle behavior under `TimeoutLayer` + Render proxy is verified for handshake/ping-pong in integration tests (`websocket_subprotocol_ping_pong_and_controls`) and remains **`BLOCKED`** for live Render proxy soak testing.
