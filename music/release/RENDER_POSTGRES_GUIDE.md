# MRX Music — Render Deployment, PostgreSQL Hosting Comparison & Future VPS Guide

## 1. Current Testing Topology (Render-Only)

```text
Android APK (com.mrx.music + TV) ──┐
                                   ├──▶ Render Rust Backend (music/release/backend-rust)
Web App (https://elfie-3harvard.com)┘            │
                                                 ▼
                                   PostgreSQL (via DATABASE_URL — deferred in initial CI/ephemeral test, Neon Free recommended)
```

No VPS is configured, purchased, or activated in this phase.

---

## 2. PostgreSQL Hosting Comparison (Evaluated Before Provisioning)

| Feature | **Neon Free Tier (Recommended)** | **Supabase Free Tier** | **Render PostgreSQL Free Tier** | **Render PostgreSQL Starter (Paid)** |
| :--- | :--- | :--- | :--- | :--- |
| **Monthly Cost** | **$0 / mo (permanent, no credit card)** | $0 / mo | $0 / mo **for 30 days only** | Starts at **$6–$7 / mo** |
| **Expiration Policy** | No 30-day expiry | **Pauses after 7 days of inactivity** (manual unpause) | **Expires & deleted 30 days after creation** (14-day grace period) | Continuous (no expiry) |
| **Storage Limit** | **1 GB** per project | 500 MB per project | 1 GB | Expandable (`+$0.30/GB/mo`) |
| **Compute / Memory** | Autoscaling up to **2 CU (8 GB RAM)**; 100 CU-hr/mo; scales to zero after 5 min idle & wakes automatically | Shared Nano (0.5 GB RAM) | 256 MB RAM | 256 MB+ RAM |
| **Connection Pooling** | Built-in PgBouncer pooler (up to 10,000 pooled conns) | Supavisor pooler (lower direct Nano ceiling) | None on Free tier | Included on paid tiers |
| **Automated Backups / PITR** | Branching + short history window | No automated backups on Free | **No PITR/backups on Free** | Included (3–7 day PITR retention) |
| **Suitability for Testing + Future VPS** | **Best:** Permanent `$0` test DB, connects equally from Render & future Jakarta VPS | Good, but 7-day pause disrupts infrequent testers | Poor for multi-month testing due to hard 30-day wipe | Good once production revenue/SLA warrants paid hosting |

### Recommended Provisioning Path (Zero Secrets in Git)

1. Provision a free PostgreSQL database on **Neon** (Singapore region `aws-ap-southeast-1` to minimize latency alongside Render Singapore).
2. Copy the PostgreSQL connection URI (`postgresql://<user>:<password>@<host>/<db>?sslmode=require`).
3. Do **not** commit this URI to Git or `.env`.
4. Add `DATABASE_URL` in Render Dashboard -> Service `mrx-music-rust-backend` -> **Environment**.
5. Deploy or restart the Render service; `sqlx::migrate!("./migrations")` executes `migrations/0001_initial_schema.sql` automatically at boot (`idempotent`, zero destructive resets).

---

## 3. Manual Render Deployment Checklist (Requires User Render Login)

1. Sign in via official Render Dashboard (`https://dashboard.render.com`) and connect GitHub repo `https://github.com/idzamshah79-gif/mrx`.
2. Create Web Service (or import Blueprint from `music/release/backend-rust/render.yaml`):
   - **Root Directory:** `music/release/backend-rust`
   - **Runtime:** `Docker` (`./Dockerfile`)
   - **Health Check Path:** `/healthz`
   - **Plan:** `Free`
   - **Region:** `Singapore`
3. Copy the real assigned URL (`https://<assigned-service>.onrender.com`) after the first live deploy finishes.
4. Verify live health endpoint:
   ```bash
   curl -fsS https://<assigned-service>.onrender.com/healthz
   ```
   Expected response includes `"ok":true`, `"backend":"rust"`, `"version":"1.10.1"`, `"apiVersion":"v1"`.
5. Update Vercel (`VITE_PARTY_SERVER_URL`) and Android build config (`LISTEN_TOGETHER_SERVER` secret in GitHub Actions) **only to that verified Render URL**.

---

## 4. Future VPS Expansion Path (Jakarta VPS + Render Secondary)

When you later purchase and provision your Jakarta VPS (`https://api.elfie-3harvard.com`):
1. Deploy the exact same `music/release/backend-rust` binary/container on the Jakarta VPS pointed at the same Neon/PostgreSQL `DATABASE_URL`.
2. Set `MRX_BACKEND_ID=vps-jakarta-primary` and `MRX_BACKEND_ROLE=primary` on the VPS; keep `MRX_BACKEND_ID=render-rust-secondary` on Render.
3. Update Android `BackendManager.configure(primaryUrl = "https://api.elfie-3harvard.com", secondaryUrl = "<render-url>", failoverEnabled = true)` and Web `configureBackendClient({ primaryUrl: "https://api.elfie-3harvard.com", secondaryUrl: "<render-url>", failoverEnabled: true })` to activate automatic failover + controlled failback.
