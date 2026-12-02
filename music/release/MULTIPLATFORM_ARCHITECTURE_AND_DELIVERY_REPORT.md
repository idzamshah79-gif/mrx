# MRX Multiplatform — Infrastructure, API Contract & Final Delivery Report

- **Repository:** `https://github.com/idzamshah79-gif/mrx`
- **PR #2 (`fix/priority-2-backend-remediation` -> `feat/render-rust-backend`):** HEAD `3bec42e6e2eac02f0a517b888533e568e007c943` (OPEN, unmerged per approval gate, **all checks passing**: `Rust Backend CI` [46981173619](https://github.com/idzamshah79-gif/mrx/actions/runs/46981173619), `Web` [46981173937](https://github.com/idzamshah79-gif/mrx/actions/runs/46981173937), `Check` [46981173669](https://github.com/idzamshah79-gif/mrx/actions/runs/46981173669), `TV` [46981173696](https://github.com/idzamshah79-gif/mrx/actions/runs/46981173696))
- **PR #3 (`feat/local-first-android` Draft -> `fix/priority-2-backend-remediation`):** Code SHA `9be810a4f345514d5082315a53cc93fc841c5137` (`Check` [46984037225](https://github.com/idzamshah79-gif/mrx/actions/runs/46984037225), `Web` [46984037184](https://github.com/idzamshah79-gif/mrx/actions/runs/46984037184), `TV` [46984037278](https://github.com/idzamshah79-gif/mrx/actions/runs/46984037278) all `PASS`)

---

## 1. Multiplatform Product & Infrastructure Architecture

```text
[ MRX Web (React 19 + Vite 8 + Vercel) ]       [ MRX Android / TV (Kotlin + Room + DataStore) ]
          |   HTTPS REST + WSS + X-Client-ID                  |
          v                                                   v
   [ Shared API Client Contract: backendClient.ts  &  BackendManager.kt ]
   - Current Testing Phase: single active URL (failoverEnabled = false)
   - Canonical Intended Render URL: https://mrx-music-rust-backend.onrender.com
          |
          +--> [ Rust Backend 1 (Future Primary: Jakarta VPS) ]  <-- NOT PROVISIONED (BLOCKED)
          |
          +--> [ Rust Backend 2 (Future Fallback: Render Docker) ] <-- NOT DEPLOYED (BLOCKED)
                    |
                    v
           [ PostgreSQL 15/16+ (Neon Pooled / Direct) ] <-- NOT PROVISIONED (BLOCKED)
```

### Infrastructure Readiness & Hard Restrictions
1. **Rust Backend 1 (Jakarta VPS — Future Primary):** Not yet provisioned.
2. **Rust Backend 2 (Render — Future Testing & Fallback):** Blueprint ready (`music/release/backend-rust/render.yaml` + `Dockerfile` `rust:1.100-slim-bookworm` + `Cargo.lock` + `--locked` verified in CI Docker build), **not deployed** awaiting user approval.
3. **Neon PostgreSQL:** Migrations `0001_initial_schema.sql` & `0002_security_and_concurrency.sql` idempotency-tested on CI `postgres:16-alpine`; conservative `PgPoolOptions` (`max_connections=5`, `min_connections=0`, `test_before_acquire=true`, automatic `-pooler` `statement_cache_capacity=0`) configured; live Neon database **not provisioned**.
4. **Automatic Failover Safety Gate:** `failoverEnabled` remains **`false`** across both `BackendManager.kt` (`shared`) and `backendClient.ts` (`web/app`). Failover MUST stay disabled until shared PostgreSQL replication/consistency, cross-region health probes, idempotency sharing, and split-brain fencing for WebSocket parties are provisioned and tested.
5. **Legacy Go Backend (`music/release/backend/`):** Preserved read-only (`Backend · Go` CI tests pass).

---

## 2. API Contract Compatibility Report (`backend-rust` v1 vs Android & Web Clients)

| Area | Endpoint / Mechanism | Contract Status | Security & Client Compatibility Notes |
| :--- | :--- | :--- | :--- |
| **Health & Identity** | `GET /healthz`, `GET /` | `COMPATIBLE` | Reports `ok`, `status`, `backend`, `backendId`, `role`, `version`, `apiVersion: "v1"`, `databaseConfigured`, `databaseHealthy` (`db_ready`). Parsed by `BackendManager.kt` & `backendClient.ts`. |
| **Listen Together Party Lifecycle** | `POST /api/parties`, `POST /api/parties/:code/join`, `GET /api/parties/:code/preview`, `GET /api/parties/:code`, `POST /api/parties/:code/leave` | `COMPATIBLE` | Idempotency via `Idempotency-Key`; 192-bit bearer token via `Authorization: Bearer <token>`; expired party returns `401 party_expired`; `parties.state_json` never leaks tokens; `snapshot_seq` rejects stale overwrites. |
| **WebSocket Real-Time Sync** | `GET /ws/parties/:code` | `COMPATIBLE` | Authenticates via `Authorization: Bearer` or `Sec-WebSocket-Protocol` subprotocol prefix (`SOCKET_TOKEN_PREFIX`); slow-client bounded channel prevents hub stalls. |
| **Listening Streaks & Leaderboard** | `GET /api/v1/streak`, `GET /api/v1/streak/history`, `POST /api/v1/streak/check-in`, `GET /api/v1/streak/leaderboard` | `COMPATIBLE` | Identified by device/client `X-Client-ID` (no user account/login); server SQL aggregation (`leaderboard_page`) preserves `{ "entries": [...] }` and adds optional bounded `?limit=` (`1..=50`) and `?offset=` (`0..=500`). |
| **Presence & App Updates** | `POST /api/presence`, `GET /api/stats/live`, `GET /api/v1/app/{version,releases,download}` | `COMPATIBLE` | Official release URL allowlist restricted to trusted GitHub Release origins (`OFFICIAL_RELEASES_PAGE`). |
| **Error & Correlation Envelope** | Middleware (`request_id_middleware`, `TraceLayer`, `TimeoutLayer`) | `COMPATIBLE` | Every response carries `X-Request-Id`; DB errors return sanitized `503` `{ "error": "db_error", "message": "Service temporarily unavailable.", "requestId": "..." }` without SQLx internals. Non-4xx retry boundaries (`400/401/403/404/409/422`) honored by both Android and Web clients. |

---

## 3. Website Build & Vercel Deployment Verification (`web/`)

- **CI Verification ([Run 46984037184](https://github.com/idzamshah79-gif/mrx/actions/runs/46984037184), SHA `9be810a`):**
  - `pnpm install --frozen-lockfile`: `296` lockfile entries passed supply-chain checks.
  - `pnpm typecheck` & `pnpm test`: **`19` Test Files passed, `180` Tests passed, `0` failed, `0` skipped** (`Duration 2.81s`).
  - `pnpm build` (built with `VITE_PARTY_SERVER_URL=https://mrx-music-rust-backend.onrender.com`): `tsc -p . && vite build` built `2974` modules cleanly (`✓ built in 2.06s`); `app/dist/index.html` SHA-256 `e06278282113ba09f151ec6d5e7fb8af1196859c634eda94e7d7c76aaa885cab`; artifact `mrx-music-web-dist` (ID `15660624325`, `28,951,633` bytes zip).
- **Live Vercel URL Verification (Observed HTTP & CLI):**
  - **Active Public Production MRX Music URL:** **`https://web-delta-ochre-82.vercel.app`** — verified live **`HTTP 200 | <title>MRX Music</title>`** without Vercel login gate (Production alias of `web-k82psyrqj-idzamshah79-7915s-projects.vercel.app`, `● Ready`).
  - **Custom Domain `https://elfie-3harvard.com`:** Verified live `HTTP 200`, currently serves the separate legacy Next.js project **`elfie-3harvard`** (`<title>Music App 3 Harvard | Platform Muzik Percuma Elfie</title>`) — cutover to `web` project awaits explicit user approval.
  - **Team Alias & Latest Branch Previews (`web-idzamshah79-7915s-projects.vercel.app` & `web-bvqlfxyl9-idzamshah79-7915s-projects.vercel.app` / `web-git-feat-local-first-android-...`):** Deployed cleanly (`● Ready`, commit `9be810a`), but HTTP `*.vercel.app` team/preview routes sit behind Vercel Authentication (`Login – Vercel`) for unauthenticated browsers.

---

## 4. Final Delivery Report

| Item | Result |
|---|---|
| Website URL | `https://web-delta-ochre-82.vercel.app` (verified live `HTTP 200` `MRX Music`; note `https://elfie-3harvard.com` still points to legacy `elfie-3harvard` project until approved cutover; latest `feat/local-first-android` Preview is `https://web-bvqlfxyl9-idzamshah79-7915s-projects.vercel.app`, gated by Vercel Login) |
| Deployment type | Production (`https://web-delta-ochre-82.vercel.app`) / Preview (`https://web-bvqlfxyl9-idzamshah79-7915s-projects.vercel.app` for `9be810a`) |
| GitHub Release | `BLOCKED` (not published — forbidden without explicit user approval; `gh release list` empty) |
| Direct APK Download | `BLOCKED` (no public Release asset URL exists yet; CI debug-signed `prodDebug` `com.mrx.music` artifact `mrx-music-prod-debug` ID `15663836652` built at [Check Run 46984037225](https://github.com/idzamshah79-gif/mrx/actions/runs/46984037225); release signing blocked by missing GitHub secrets `KEYSTORE_BASE64`/`KEYSTORE_PASSWORD`/`KEY_ALIAS`/`KEY_PASSWORD`) |
| APK Version | `1.10.1` (build `versionCode = 43`, `prodDebug` verified) |
| Package ID | `com.mrx.music` (`prod` flavor; `com.dev.mrx.music` on `dev` flavor) |
| Build Status | `PASS` (Android `prodDebug` & `devDebug`, TV `devDebug`, Web `dist`, Rust `--locked` + Docker CI) / Signed Release Publish `BLOCKED` |
| SHA-256 | `90865ff43bc45ade8c3691d569699e1f7a7096dea669444d3dd203a9cb13d9a7` (`MrxMusic-prod-universal-debug.apk`; `arm64-v8a`: `d808c77a0b52d6b8d53a5c093337da25ef41d9d88ce0b96b67dac1ab8c7e0557`; CI zip `7e3d3a6b18d980708517f52baa2b47b0e56c7066b04d53b8b3bc6056428381a8`) |
| Backend Status | `PASS` on CI/Docker (`rustc 1.100.1` + PG `16.16`, [Run 46981173619](https://github.com/idzamshah79-gif/mrx/actions/runs/46981173619)); live Render (`https://mrx-music-rust-backend.onrender.com`), Jakarta VPS, and Neon DB **`BLOCKED` (not deployed/provisioned without approval)** |
