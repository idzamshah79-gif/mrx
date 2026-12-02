# MRX Music — Priority 2 Targeted Remediation Report

- **Repository:** `https://github.com/idzamshah79-gif/mrx`
- **Base Branch / Commit:** `feat/render-rust-backend` (`abc89c8`, branched after verified baseline `0866b58cf627c27503c174472cd2e5a3f1396d23`)
- **Remediation Branch / PR:** `fix/priority-2-backend-remediation` — [PR #2](https://github.com/idzamshah79-gif/mrx/pull/2)
- **Verified Code SHA:** `4d373fcbfc9670c6c03f3d048db298337af12815` (`4d373fc`)
- **Scope Status:** Code remediation, regression tests, Docker build verification, and cross-platform CI checks completed. **Deployment to Render and database provisioning on Neon/PostgreSQL remain intentionally NOT EXECUTED (`BLOCKED` pending user approval).**

---

## 1. Change Control & Preserved Workspace State

- Created and worked strictly on isolated branch `fix/priority-2-backend-remediation` without rewriting history or force-pushing.
- Preserved pre-existing untracked Priority 1 reports in `music/release/` (`POST_FIX_REVIEW.md`, `INTEGRATION_READINESS.md`, `DATABASE_READINESS.md`) without overwriting or modifying them.
- Kept Priority 0 baseline reports (`BACKEND_AUDIT.md`, `BACKEND_TEST_REPORT.md`), legacy Go backend (`music/release/backend/`), and unrelated repositories (`Auralys`, etc.) untouched.

### Commits on `fix/priority-2-backend-remediation`
| Commit | Summary |
| :--- | :--- |
| `5c166b4` | Security, concurrency, DB pool, SQL leaderboard pagination, middleware, and multi-platform URL alignment |
| `5a6412e` | Applied `cargo fmt` formatting across modified Rust files |
| `95c03da` | Generated and committed `Cargo.lock`, enforced `--locked` in `Dockerfile` and CI, fixed `TimeoutLayer` deprecation |
| `cc245fc` | Resolved borrow-overlap compile issue in `snapshot_seq` PostgreSQL regression test |
| `b137044` | Validated `postgres://`/`postgresql://` scheme in `DATABASE_URL` and ran lazy-pool test inside Tokio runtime |
| `4d373fc` | Updated `Dockerfile` builder image from `rust:1.85-slim-bookworm` to `rust:1.100-slim-bookworm` to match `Cargo.lock` MSRV and CI |

---

## 2. Executive Summary of Remediations

| Area | Priority | Finding Summary | Resolution Summary | Verification |
| :--- | :--- | :--- | :--- | :--- |
| **2A. Plaintext Member Tokens in `state_json`** | HIGH | `Member.token` was serialized into `parties.state_json` despite `party_members.token_hash`. | Annotated `Member.token` with `#[serde(skip_serializing, default)]`, `Member.token_hash` with `#[serde(skip)]`, added custom redacted `Debug`, enforced SHA-256 + constant-time verification via `party_members.token_hash`, rejected hash-as-credential, preserved non-destructive legacy compatibility. | `PASS` (unit + PG integration) |
| **2B. SQLx Error Leakage in HTTP 503** | HIGH | Internal `sqlx::Error` strings were exposed in HTTP `503` bodies. | Returned generic `{ "error": "...", "code": "...", "requestId": "..." }`, logged detailed DB diagnostics server-side only without credentials/tokens/SQL params, wired `X-Request-Id` correlation header. | `PASS` (unit + HTTP contract test) |
| **2C. Suppressed Database Errors** | HIGH | Ignored `let _ = ...` / `.ok()` DB results in `party.rs` and `rate_limit.rs`. | Replaced silent drops with explicit error propagation on critical mutations and structured `warn!` logging on recoverable background/best-effort persistence (`rate_limit.rs::try_save`, `drop_party`, `sweep`, HTTP route handlers). | `PASS` (`clippy` + unit + PG integration) |
| **3. Build Reproducibility (`Cargo.lock`)** | HIGH | `Cargo.lock` missing from VCS; Docker/CI builds unlocked; `rust:1.85` incompatible with lockfile MSRV. | Committed `Cargo.lock` (v4, 2879 lines), enforced `--locked` across CI (`clippy`, `test`, `build --release`) and `Dockerfile`, aligned builder base image to `rust:1.100-slim-bookworm`. | `PASS` (`docker build` + CI `--locked` suite) |
| **4. Backend URL Alignment** | HIGH | Render Blueprint URL vs Kotlin Shared / Android / TV / Web defaults did not match. | Centralized intended canonical URL `https://mrx-music-rust-backend.onrender.com` (matching `render.yaml` `name: mrx-music-rust-backend`) in `build.gradle.kts`, `app/build.gradle.kts`, `tv/build.gradle.kts`, `BackendManager.kt`, `backendClient.ts`, and tests. Live endpoint checks marked `BLOCKED`. | `PASS` (static + unit/Gradle/Vite); `BLOCKED` (live Render) |
| **5. PostgreSQL Pool & Neon Compatibility** | MEDIUM | Pool settings & startup failure handling needed tuning for Render Free + Neon (`-pooler`). | Configured conservative defaults (`max_connections=5`, `min_connections=0`, `connect_timeout=15s`, `idle_timeout=180s`, `max_lifetime=1800s`, `test_before_acquire=true`), auto `statement_cache_capacity=0` on `-pooler` URLs, URL scheme validation, and non-panicking lazy startup + 15s background recovery. | `PASS` (unit + CI PG 16); `BLOCKED` (live Neon) |
| **6. Leaderboard Query Optimization** | MEDIUM | `GET /api/v1/streak/leaderboard` performed an unbounded full-table scan. | Added composite index `idx_streak_days_secs_client_date` (`0002` migration) and `streak::leaderboard_page` SQL gaps-and-islands CTE with server-side `SHA256` handle + bounded `limit`/`offset` pagination preserving `{ "entries": [...] }`. | `PASS` (unit + PG integration) |
| **7. Party Concurrency & Snapshot Ordering** | MEDIUM | `max_parties` enforcement, cache fills, and snapshot writes raced across async tasks/restarts. | Added `create_lock` + Postgres `pg_advisory_xact_lock(1297242192)` + DB active count check in `create_with_limits`, double-checked write lock in `get`/`find`, monotonic `Party.snapshot_seq` guard in `0002` migration and `persist_snapshot`, plus `401 party_expired` enforcement. | `PASS` (concurrency unit test + PG `snapshot_seq` test) |
| **8. Request Tracing & Timeout Middleware** | MEDIUM | Router lacked structured request correlation tracing and request timeouts. | Wired `request_id_middleware` (`X-Request-Id`), `TraceLayer` logging only `method`/`path`/`request_id` (no query params or auth headers), and `TimeoutLayer::with_status_code(StatusCode::REQUEST_TIMEOUT, timeout_dur)`. | `PASS` (HTTP integration test) |
| **12. Hashing & Cryptography Review** | AUDIT | Requested full review of password hashing, token RNG/hashing, encryption vs hashing, deps, DB state, and regression coverage. | Audited all modules, added SHA-256 + `subtle::ConstantTimeEq` token verification, documented N/A password auth + Argon2id policy, audited unused `hmac` dep and `idempotency_keys` 300s cache trade-off. | `PASS` (see `HASHING_AND_CRYPTOGRAPHY_REVIEW.md`) |

---

## 3. Modified & Added Files Inventory

### Backend (`music/release/backend-rust/`)
- `Cargo.toml`, `Cargo.lock` (new lockfile), `Dockerfile`, `.env.example`, `render.yaml`
- `migrations/0002_security_and_concurrency.sql` (additive migration: `parties.snapshot_seq` + `idx_streak_days_secs_client_date`)
- `src/config.rs`, `src/db.rs`, `src/lib.rs`, `src/main.rs`
- `src/party.rs`, `src/rate_limit.rs`, `src/streak.rs`, `src/routes.rs`
- `tests/api_integration.rs`

### CI & Multi-Platform Clients
- `.github/workflows/rust-backend.yml`
- `music/release/build.gradle.kts`
- `music/release/app/build.gradle.kts`
- `music/release/tv/build.gradle.kts`
- `music/release/shared/src/jvmSharedMain/kotlin/com/mrx/music/data/BackendManager.kt`
- `music/release/shared/src/jvmTest/kotlin/com/mrx/music/data/BackendManagerTest.kt`
- `music/release/web/app/src/api/backendClient.ts`
- `music/release/web/app/src/api/backendClient.test.ts`

### Deliverable Reports (`music/release/`)
- `PRIORITY_2_REMEDIATION_REPORT.md` (this report)
- `SECURITY_REMEDIATION_REPORT.md`
- `INTEGRATION_CONFIGURATION_REPORT.md`
- `HASHING_AND_CRYPTOGRAPHY_REVIEW.md`

---

## 4. Database & API Compatibility Summary

### Migration `0002_security_and_concurrency.sql` Compatibility
- Uses `ADD COLUMN IF NOT EXISTS snapshot_seq BIGINT NOT NULL DEFAULT 0` on `parties` and `CREATE INDEX IF NOT EXISTS idx_streak_days_secs_client_date ON streak_days (listened_seconds, client_id, activity_date)`.
- Non-destructive and idempotent: verified in CI by executing `postgres_migrations_and_streak_party_persistence` twice consecutively against `postgres:16-alpine` (PostgreSQL `16.16`).
- Existing `parties.state_json` rows that still contain legacy `"token"` strings are **not** rewritten or wiped in-place; deserializing into `Member.token` remains supported in memory for legacy compatibility while new snapshot writes exclude `"token"` and `"token_hash"`. Separate optional SQL cleanup guidance is documented in `SECURITY_REMEDIATION_REPORT.md`.

### Neon Pooled (`-pooler`) vs Direct Connection URLs
- Runtime queries use `PgPoolOptions` configured from `AppConfig` and set `statement_cache_capacity(0)` automatically when `is_neon_pooled_url()` detects PgBouncer/Neon `-pooler` hosts.
- Documented operational distinction: `-pooler` (transaction pooling) is suited for serverless/Render runtime traffic, whereas direct (non-pooled) connection strings are preferred for advisory-locked migrations if any future DDL/session feature conflicts with PgBouncer transaction pooling. Neither Render nor Neon has been provisioned yet.

### API Contract Compatibility
- `GET /api/v1/streak/leaderboard` retains its `{ "entries": [...] }` response schema while adding optional `?limit=` (clamped `1..=50`) and `?offset=` (clamped `0..=500`, default `0`).
- HTTP `503` responses preserve JSON structure with generic message `"Service temporarily unavailable."` and `requestId` (echoed in `X-Request-Id`), replacing leaked `sqlx::Error` text.
- Expired party requests on `GET /api/parties/:code`, `POST /api/parties/:code/leave`, and WebSocket upgrade now return `401` (`code: "party_expired"`) consistently alongside host/member control checks.

---

## 5. Verification Matrix (Observed Evidence)

| Suite / Check | Target SHA | Result | Exact Evidence & Details | Link |
| :--- | :--- | :--- | :--- | :--- |
| **Rust Backend CI (`workflow_dispatch`)** | `4d373fc` | `PASS` | `rustc 1.100.1`; `cargo fmt --check`; `cargo clippy --locked --all-targets --all-features -- -D warnings` (0 warnings); `20/20` unit tests (`src/lib.rs`) + `7/7` integration/PG 16 tests (`tests/api_integration.rs`); migration idempotency re-run `1/1`; `cargo build --locked --release`; `docker build -t mrx-music-backend:ci .` (`rust:1.100-slim-bookworm` -> `debian:bookworm-slim`, `cargo build --release --locked` finished in `11.45s`). | [Run 46971013637](https://github.com/idzamshah79-gif/mrx/actions/runs/46971013637) |
| **Rust Backend CI (`pull_request`)** | `4d373fc` | `PASS` | PR check suite passed on `4d373fc`. | [Run 46971025016](https://github.com/idzamshah79-gif/mrx/actions/runs/46971025016) |
| **Web (`typecheck, test, build`)** | `4d373fc` | `PASS` | `pnpm` lockfile verified (`296` entries), TypeScript typecheck passed, Vitest `19` test files / `180` tests passed (including `backendClient.test.ts` 5/5 & `party.test.ts` 14/14), Vite production bundle built (`2974` modules in `2.00s`). | [Run 46971025194](https://github.com/idzamshah79-gif/mrx/actions/runs/46971025194) |
| **Check (`Android` + `Backend · Go`)** | `4d373fc` | `PASS` | `:shared:jvmTest` `BUILD SUCCESSFUL`; Android `Tests` `BUILD SUCCESSFUL`; Android `Build the dev APK` `BUILD SUCCESSFUL`; Go `go build ./...`, `go vet ./...`, `go test ./...` (all 8 packages `ok`). | [Run 46971024988](https://github.com/idzamshah79-gif/mrx/actions/runs/46971024988) |
| **TV (`Android TV`)** | `4d373fc` | `PASS` | `:tv:assembleDevDebug` `BUILD SUCCESSFUL in 6m 27s`. | [Run 46971025199](https://github.com/idzamshah79-gif/mrx/actions/runs/46971025199) |
| **Local Workstation Rust / Docker / pnpm** | — | `NOT RUN` | `rustc`, `cargo`, `docker`, and `pnpm` are not installed on this Windows host; full builds/tests ran in GitHub Actions Linux containers (`ubuntu-26.04`). | — |
| **Live Render Service (`mrx-music-rust-backend`)** | — | `BLOCKED` | Render deployment is explicitly out of scope and pending user approval; live HTTP/TLS/WS/CORS verification against Render cannot run yet. | — |
| **Live Neon PostgreSQL Pooler Connection** | — | `BLOCKED` | Neon provisioning is explicitly out of scope and pending user approval; PgBouncer transaction-pooling behavior under real Neon TLS latency is verified conceptually and against CI PostgreSQL `16.16`, not against live Neon. | — |

---

## 6. Next Recommended Operational Steps (Awaiting User Approval)

1. Review [PR #2](https://github.com/idzamshah79-gif/mrx/pull/2) (`fix/priority-2-backend-remediation` -> `feat/render-rust-backend`) and merge when satisfied.
2. When ready to deploy to Render & Neon:
   - Provision Neon database and confirm pooled (`-pooler`) vs direct URI settings in Render dashboard (`DATABASE_URL`).
   - Deploy `music/release/backend-rust` on Render from `render.yaml`; verify assigned hostname matches `https://mrx-music-rust-backend.onrender.com` (or update centralized `build.gradle.kts` / `BackendManager.kt` / `backendClient.ts` if Render assigns a different suffix).
   - Run live `/healthz`, party create/join/WS, and CORS verification against the live Render URL.
3. Optional non-urgent follow-up: clean up or audit unused `hmac` dependency in `Cargo.toml` and schedule offline token cleanup on any legacy pre-Priority-2 `parties.state_json` rows if a test DB already contains historical rows.
