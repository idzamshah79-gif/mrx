# MRX Music — Deployment, Infrastructure & Monitoring Runbook

- **Repository:** `https://github.com/idzamshah79-gif/mrx`
- **Target Web Origin:** `https://elfie-3harvard.com` (redirecting `https://www.elfie-3harvard.com`)
- **Android Application ID:** `com.mrx.music` (`versionName = "1.10.1"`, `versionCode = 43`)
- **Security Baseline:** Governed by `mrx-multiplatform-security` (`SKILL.md` & `TAXONOMY.md` Sections 1–45)

---

## 1. Multiplatform Architecture & Failover Safety Gate

```text
   [ MRX Web (React + Vite on Vercel: https://elfie-3harvard.com) ]
   [ MRX Android / TV (Kotlin + Room + DataStore: com.mrx.music)  ]
                       |   HTTPS REST + WSS (no mandatory login)
                       v
        [ Rust Backend 1 — Jakarta VPS (PRIMARY when live) ]  <-- api.elfie-3harvard.com (BLOCKED: not provisioned)
                       |
        (Standby Only: failoverEnabled = false until split-brain, shared DB, & recovery verified)
                       |
        [ Rust Backend 2 — Render Docker (SECONDARY standby) ] <-- mrx-music-rust-backend.onrender.com (BLOCKED: not provisioned)
                       |
                       v
        [ Single Shared PostgreSQL Primary (Neon / Managed PG 15/16+) ] <-- BLOCKED: not provisioned
```

### Mandatory Multi-Region Rules
1. **Single Authoritative Writable Database:** Never run Jakarta VPS and Render against two separate writable PostgreSQL instances. Both backends MUST target the same PostgreSQL cluster (`DATABASE_URL`) so Listen Together parties, idempotency keys, and listening streaks never split-brain.
2. **Standby Failover Safety Gate (`failoverEnabled = false`):** Client automatic failover remains disabled until:
   - Live primary/secondary health checks (`/healthz` -> `ok: true, databaseHealthy: true`) pass under load.
   - Retry idempotency (`idempotency_keys`) and party snapshot ordering (`snapshot_seq`) are verified end-to-end against shared PostgreSQL.
   - Cross-instance WebSocket party reconnect & split-brain fencing are tested during a forced primary restart.
3. **Preserved Components:** Legacy Go reference (`music/release/backend/`), BitChord archives, historical reports, and unrelated projects (`website-dash`, `Auralys`) MUST remain untouched.

---

## 2. PostgreSQL Production Database Runbook (`Section 4`)

### Required Tables (Verified in `backend-rust/migrations/`)
- `0001_initial_schema.sql`: `streak_clients`, `streak_days`, `streak_sessions`, `parties`, `party_members`, `idempotency_keys` (supports Listen Together, idempotency, daily streaks, and leaderboard stats — **no mandatory user auth/password tables**).
- `0002_security_and_concurrency.sql`: additive `parties.snapshot_seq BIGINT NOT NULL DEFAULT 0` and covering index `idx_streak_days_secs_client_date`.

### Provisioning & Least-Privilege Requirements
1. Provision managed TLS PostgreSQL (recommended: Neon `aws-ap-southeast-1` Singapore, or managed PostgreSQL 16+ co-located near Jakarta VPS).
2. Enforce **TLS** on every connection (`?sslmode=require` or `verify-full`).
3. Maintain two non-superuser database roles cleanly:
   - **Migration / Owner Role (`mrx_migrator`):** Used solely for direct connection (`-pooler` omitted) during `sqlx::migrate!`.
   - **Runtime Application Role (`mrx_app`):** Least privilege — `SELECT, INSERT, UPDATE, DELETE` on application tables and sequences only; no `SUPERUSER`, `CREATEDB`, or DDL rights if running migrations out-of-band.
4. **Pooling Configuration (`backend-rust/src/config.rs`, `src/db.rs`):**
   - `MRX_DB_MAX_CONNECTIONS=5` (increase appropriately on dedicated VPS pool), `MRX_DB_MIN_CONNECTIONS=0`
   - `MRX_DB_CONNECT_TIMEOUT_SEC=15`, `MRX_DB_IDLE_TIMEOUT_SEC=180`, `MRX_DB_MAX_LIFETIME_SEC=1800`
   - Automatic `statement_cache_capacity=0` when connecting through `-pooler` (`PgBouncer` transaction mode)
   - `test_before_acquire=true`
5. **Backup & Recovery Strategy:**
   - Enable automated daily snapshots / PITR (Point-in-Time Recovery) on provider (Neon branching/history or pgBackRest/WAL archiving on managed PG).
   - Take an encrypted logical backup (`pg_dump --format=custom --no-owner`) before every schema change (`0003+`).
   - Verify restore integrity periodically onto an isolated staging branch before production cutover.

---

## 3. Rust Backend Deployment — Jakarta VPS (Primary) & Render (Standby)

### Current Execution Blocker Status
- **Jakarta VPS:** **BLOCKED** — SSH private key (`~/.ssh`), host IP/FQDN, and GitHub secrets (`ORACLE_DEPLOY_KEY` / `ORACLE_HOST` / `VPS_*`) are unavailable on the host and in repository secrets.
- **Render:** **BLOCKED** — `render` CLI and Render API token are absent; `https://mrx-music-rust-backend.onrender.com/healthz` currently responds `HTTP 404` (`x-render-routing: no-server`).

### Built-In Security Controls Verified in `backend-rust` (CI & Code Verified)
- **CSPRNG & Constant-Time Auth:** 192-bit `OsRng` party tokens hashed with SHA-256 into `party_members.token_hash`; `subtle::ConstantTimeEq` verification; plaintext tokens never serialized to `parties.state_json` or `Debug`.
- **Sanitized Error & Correlation Handling:** `request_id_middleware` propagates `X-Request-Id`; `TraceLayer` logs method/path/`request_id` without credentials; DB errors return generic `503` without SQLx details.
- **Abuse & Availability Protection:** Strict origin allowlist (`JAM_ALLOWED_ORIGINS`), IP rate limiters (`create_limiter`, `presence_limiter`, `streak_limiter`), `DefaultBodyLimit`, `TimeoutLayer` (`30s`), WebSocket idle & bounded frame hub, graceful shutdown on `SIGINT`/`SIGTERM`, non-root container (`mrxmusic` in `Dockerfile`).

### Jakarta VPS Production Deployment Steps (Once SSH & DB Ready)
1. Provision hardened Ubuntu LTS VM (Jakarta), firewall (`ufw` allowing `22/tcp` restricted IP, `80/tcp`, `443/tcp`; Docker/App port `127.0.0.1:8000` loopback-only).
2. Point DNS `A`/`AAAA` record for `api.elfie-3harvard.com` cleanly to VPS public IP (replacing the idle Vercel Anycast IP) with TLS via Caddy or Nginx + Certbot (`TLS 1.2+/1.3`, WebSocket `Upgrade` headers, forwarding `X-Forwarded-For` with `JAM_TRUST_PROXY=true`).
3. Run container built from `music/release/backend-rust/Dockerfile` (`cargo build --release --locked`) with `--restart unless-stopped`, memory/CPU limits (`--memory=512m --cpus=1`), and `.env` restricted `chmod 600` (outside Git):
   - `MRX_BACKEND_ID=vps-jakarta-primary`
   - `MRX_BACKEND_ROLE=primary`
   - `JAM_ALLOWED_ORIGINS=https://elfie-3harvard.com,https://www.elfie-3harvard.com` (remove `http://localhost:8000` in strict production)
   - `JAM_PUBLIC_ORIGIN=https://api.elfie-3harvard.com`
   - `RUST_LOG=mrx_music_backend=info,tower_http=info`
   - `DATABASE_URL=<neon-or-managed-pg-tls-uri>`
4. Keep Render service `mrx-music-rust-backend` (`music/release/backend-rust/render.yaml`) deployed from the same commit SHA with `MRX_BACKEND_ID=render-rust-secondary`, `MRX_BACKEND_ROLE=standby`, and the exact same `DATABASE_URL`.

---

## 4. Vercel Production Website (`https://elfie-3harvard.com`)

- **Project:** `web` (`prj_62pA4oyKVe9WxFzktXUgRAEEJbtI`, Root Directory `music/release/web`, Vite 8 + React 19).
- **Security Hardening Applied (`web/vercel.json` & `backendClient.ts`):**
  - Enforces `pnpm install --frozen-lockfile`.
  - Sets `X-Content-Type-Options: nosniff`, `X-Frame-Options: SAMEORIGIN`, `Referrer-Policy: strict-origin-when-cross-origin`, `Permissions-Policy: camera=(), microphone=(), geolocation=()`, and `Strict-Transport-Security: max-age=63072000; includeSubDomains; preload`.
  - Fixes `sanitizeBackendUrl` so non-loopback `http://` URLs are rejected unconditionally even if `allowLocalhostHttp = true` is passed, preventing plaintext downgrade off localhost.
- **No Mandatory Account Login:** App renders home browsing, search, library/playlists, chords, poster studio, offline queue, and local streak tracking in `localStorage` / IndexedDB with zero mandatory login.
- **API URL Post-Backend Cutover:** Once VPS/Render `/healthz` is live, set `VITE_PARTY_SERVER_URL` in Vercel (`web` project env) to `https://api.elfie-3harvard.com` (or Render URL during staging) and redeploy `vercel --prod`.

---

## 5. Android Production Signing & GitHub Release Runbook (`BLOCKED`)

### Exact Blockers Observed
1. GitHub repository Actions secrets (`gh secret list`) are empty (`0` configured).
2. No production release keystore exists locally (generating a substitute keystore is forbidden because future `com.mrx.music` APK upgrades depend on key continuity).

### Exact Operator Action Required to Unblock
Configure the 4 repository secrets in GitHub Settings -> Secrets and variables -> Actions:
- `KEYSTORE_BASE64`: base64-encoded production `.jks`/`.keystore` matching the existing `com.mrx.music` release certificate.
- `KEYSTORE_PASSWORD`: keystore store password.
- `KEY_ALIAS`: signing key alias.
- `KEY_PASSWORD`: signing key password.

Once added (and optionally `LISTEN_TOGETHER_SERVER=https://api.elfie-3harvard.com` or Render URL), trigger `.github/workflows/android.yml` (`workflow_dispatch` or merge to `main`), verify APK v2/v3/v4 signatures (`apksigner verify --print-certs`) & `sha256sum`, then publish the GitHub Release attaching Universal + ABI APKs and checksums.

---

## 6. Monitoring, Alerting & Incident Response

| Target | Endpoint / Signal | Expected Healthy State | Alert / Escalation Condition |
|---|---|---|---|
| **Website (Vercel)** | `GET https://elfie-3harvard.com/` | `HTTP 200`, TLS valid, `<title>MRX Music</title>` | Non-2xx status, asset hash 404, or TLS cert < 14 days to expiry |
| **VPS Primary Backend** | `GET https://api.elfie-3harvard.com/healthz` | `HTTP 200`, `"ok":true`, `"databaseHealthy":true` | 3 consecutive failures (`15s` interval) or `databaseHealthy:false` |
| **Render Standby** | `GET https://mrx-music-rust-backend.onrender.com/healthz` | `HTTP 200` (warm on probe), matching DB & version | HTTP 5xx, `db_ready:false`, or version skew vs VPS |
| **Structured Logs** | Container stdout JSON (`tracing_subscriber`) + `X-Request-Id` | Info-level HTTP traces, zero raw SQLx / token leakage | Spike in `503 db_error`, HTTP `429` floods, or WebSocket disconnect storms |
| **PostgreSQL** | Active connection count vs `MRX_DB_MAX_CONNECTIONS`, `pg_stat_activity` locks, WAL/snapshot age | `< 80%` pool saturation, zero failed backups | Pool exhaustion, connection timeouts, or missed backup window |

### Emergency Rollbacks
- **Website Domain Rollback:** Reassign `elfie-3harvard.com` to preserved `elfie-3harvard` deployment `dpl_HHBWQzogCm1F2w17w6Khqxcezm7U` (`elfie-3harvard-3conn7cnp-idzamshah79-7915s-projects.vercel.app`) and `www.elfie-3harvard.com` to `music-hsl1pgqwj-idzamshah79-7915s-projects.vercel.app`.
- **Backend Rollback:** Pin container image/tag to previous known-good release SHA; note migrations `0001` & `0002` are additive (`ADD COLUMN IF NOT EXISTS snapshot_seq` + index), so rolling back the Rust binary does not break existing database rows.
- **Git Rollback:** Never rewrite or force-push shared history; use `git revert <commit>` on target branch.
