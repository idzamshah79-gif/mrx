# MRX Music — Pre-Deployment Backup & State Snapshot

- **Captured At:** `2026-12-03T07:26:00+08:00` (before PR #2 / PR #3 merges or Vercel domain routing changes)
- **Repository:** `https://github.com/idzamshah79-gif/mrx` (default branch: `main`)

---

## 1. GitHub Branches, Commits & Pull Requests (Pre-Merge State)

| Ref / PR | Branch / Mapping | Exact Commit SHA | Status |
|---|---|---|---|
| `origin/main` | `main` | `826ddc022f8758ea35c327a94bb9e5793194e08f` | Protected: No |
| [PR #1](https://github.com/idzamshah79-gif/mrx/pull/1) | `feat/render-rust-backend` -> `main` | `abc89c8d7331ae50ec8859ed25cade347a1ab43c` | `OPEN` (`MERGEABLE`) |
| [PR #2](https://github.com/idzamshah79-gif/mrx/pull/2) | `fix/priority-2-backend-remediation` -> `feat/render-rust-backend` | `3bec42e6e2eac02f0a517b888533e568e007c943` | `OPEN` (`MERGEABLE`, all checks pass) |
| [PR #3](https://github.com/idzamshah79-gif/mrx/pull/3) | `feat/local-first-android` -> `fix/priority-2-backend-remediation` | `007daa6889df6bcac90998e795e0e9927cc9c793` | `OPEN` (`Draft`, `MERGEABLE`, all checks pass) |

- **GitHub Actions Secrets (`gh secret list`):** Empty (`0` configured — `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`, `ORACLE_DEPLOY_KEY`, `ORACLE_HOST`, `ORACLE_KNOWN_HOSTS`, `DATABASE_URL` absent).
- **GitHub Actions Variables (`gh variable list`):** Empty (`0` configured).
- **GitHub Releases (`gh release list`):** Empty (`0` releases).

---

## 2. Vercel Projects, Deployments & Domain Backup (Pre-Cutover)

Owner team: `idzamshah79-7915s-projects`

| Project | Project ID | Runtime / Git Source | Production Backup Deployment | Current Domains / Aliases |
|---|---|---|---|---|
| `elfie-3harvard` | `prj_nc2xGQzr2RZQbEH3yVsv0xu68oLV` | Next.js (`idzamshah79-gif/mrx-`, `main`) | `dpl_HHBWQzogCm1F2w17w6Khqxcezm7U` (`https://elfie-3harvard-gcbwk0nkg-idzamshah79-7915s-projects.vercel.app`) & alias target `elfie-3harvard-3conn7cnp-idzamshah79-7915s-projects.vercel.app` | `elfie-3harvard.com`, `elfie-3harvard.vercel.app` |
| `music` | `prj_fU0AYRilMROTOBS7FhTOrhRaifV5` | Next.js (unlinked) | `https://music-f48n7agtr-idzamshah79-7915s-projects.vercel.app` & `https://music-hsl1pgqwj-idzamshah79-7915s-projects.vercel.app` | `www.elfie-3harvard.com`, `music-idzamshah79-7915s-projects.vercel.app` |
| `web` (MRX Web) | `prj_62pA4oyKVe9WxFzktXUgRAEEJbtI` | Vite (`idzamshah79-gif/mrx`, root `music/release/web`, Node `26.x`, branch `main`) | `dpl_YajZUGG2hK46fzT4gUo8bVqZZ3Fg` (`https://web-k82psyrqj-idzamshah79-7915s-projects.vercel.app`); Preview `dpl_3rWoqCiC3CvR6tDqcdeeqgJjKCjX` | `web-delta-ochre-82.vercel.app`, `web-idzamshah79-7915s-projects.vercel.app` |
| `website-dash` | — | Bot/dashboard project (UNTOUCHED) | `https://website-dash-n63s56fij-idzamshah79-7915s-projects.vercel.app` | `botwa.elfie-3harvard.com`, `bot-wa.elfie-3harvard.com`, `botwa-elfie.elfie-3harvard.com`, `botwa-elfie.com` |

- **Vercel Environment Variables (`web`):** None set (`vercel env ls` empty).
- **TLS Certificates (`elfie-3harvard.com`):**
  - `cert_d462FFUxbM2UhWMNLOh6WHeu`: `*.elfie-3harvard.com`, `elfie-3harvard.com` (auto-renew `yes`, expires in 50 days)
  - `cert_MFF5Bkco59G0iwZFKRrYH20g`: `elfie-3harvard.com` (auto-renew `yes`, expires in 50 days)

### Vercel Domain Rollback Procedure
If routing `elfie-3harvard.com` or `www.elfie-3harvard.com` to `web` ever needs rollback:
1. Restore apex domain alias back to the preserved `elfie-3harvard` production deployment (`elfie-3harvard-3conn7cnp-idzamshah79-7915s-projects.vercel.app` or `dpl_HHBWQzogCm1F2w17w6Khqxcezm7U`) / remove domain from `web` and attach to `elfie-3harvard` in Vercel Project Domains.
2. Restore `www.elfie-3harvard.com` alias to `music-hsl1pgqwj-idzamshah79-7915s-projects.vercel.app` if legacy `music` routing is needed.
3. Never alter `website-dash` subdomains (`botwa*`).

---

## 3. DNS Records Snapshot (`elfie-3harvard.com`)

- **Registrar:** Vercel (`Created: 2026-08-23`, `Expires: 2027-08-23`)
- **Authoritative Nameservers:** `ns1.vercel-dns.com` (`198.51.44.13`), `ns2.vercel-dns.com` (`198.51.45.13`)
- **Records (`vercel dns ls elfie-3harvard.com`):**
  - `@ CAA 0 issue "pki.goog"`
  - `@ CAA 0 issue "sectigo.com"`
  - `@ CAA 0 issue "letsencrypt.org"`
  - `* ALIAS cname.vercel-dns-017.com.`
  - `@ ALIAS 5cf44c26d6470e62.vercel-dns-017.com`
- **Observed DNS Resolution:**
  - `elfie-3harvard.com` -> `64.29.17.65`, `216.198.79.65`
  - `www.elfie-3harvard.com` -> `64.29.17.65`, `216.198.79.65`
  - `api.elfie-3harvard.com` -> `216.198.79.1`, `64.29.17.65` (returns `HTTP 404` `X-Vercel-Error: DEPLOYMENT_NOT_FOUND` — no VPS A/CNAME pointed yet)

---

## 4. Backend, Database & Signing Key Inventory (Pre-Execution)

| Subsystem | Observed State | Existing Data / Backup Impact |
|---|---|---|
| **Render (`mrx-music-rust-backend`)** | `GET https://mrx-music-rust-backend.onrender.com/healthz` -> `HTTP 404` (`x-render-routing: no-server`). `render` CLI and Render API tokens absent. | No live Render service or data exists to dump. |
| **PostgreSQL / Neon** | `neonctl` and `psql` absent; no `DATABASE_URL` or Postgres credentials in environment or GitHub Secrets. | No existing production database exists; migrations `0001` & `0002` remain additive (`CREATE IF NOT EXISTS` / `ADD COLUMN IF NOT EXISTS`). |
| **Jakarta VPS** | `C:\Users\USER\.ssh` empty; no host/IP or SSH key configured; `ORACLE_*` / `VPS_*` GitHub Secrets unset. | No live VPS state to snapshot over SSH. |
| **Android Signing Keystore** | No `.jks` / `.keystore` / `keystore.properties` on repo or host (`~/.android/debug.keystore` is debug-only); GitHub keystore secrets all unset. | Preserved untouched; will not generate substitute release key. |

---

## 5. Preserved Local Work & Unrelated Projects

- `C:\Users\USER\Music\Auralys` -> preserved read-only, untouched.
- `C:\Users\USER\Music\BitChord-1.10.1`, `BitChord-1.10.1.zip`, `BitChord-v1.10.1.apk` -> preserved untouched.
- `music/release/backend/` (legacy Go backend reference) -> preserved untouched.
- Untracked local historical reports (`music/release/DATABASE_READINESS.md`, `INTEGRATION_READINESS.md`, `POST_FIX_REVIEW.md`) -> preserved untouched.
