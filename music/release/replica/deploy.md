# Deploy checklist: MRX Music (`com.mrx.music` · `elfie-3harvard.com`)

Date: 2026-12-02  Repository: `https://github.com/idzamshah79-gif/mrx` (`music/release/`)  Go from user: **PENDING APPROVAL**

## Preflight

- [x] Web typecheck, Vitest (`18` files, `175` tests), Vite + WXT build green on CI (`46878165538`)
- [x] Android dev unit tests + Go backend tests green on CI (`46884672466`) *(note: local new edits in `music/release/` must be pushed and re-run on CI)*
- [x] Parity: `100.0 / 100`, all `6/6` must-haves done (`replica/parity.md`)
- [x] WCAG 2.2 contrast: `15` pairs checked, `0` failing AA (`replica-design/contrast.py`)
- [x] Store listing lint: `listing.py` (`replica/launch/listing.json`)
- [x] Rebrand sweep clean across all shippable code (`app/`, `shared/`, `sharedUi/`, `tv/`, `wearos/`, `native/`, `backend/`, `web/`, `.github/`, `README.md`, `API_DOCUMENTATION.md`, `ARCHITECTURE.md`, `RELEASE_NOTES.md`, `TEST_REPORT.md`, `ADDITIONAL.md`, `MAINTAINERS.md`, `CODE_OF_CONDUCT.md`, `CONTRIBUTING.md`)
- [ ] **BLOCKER (User Secret Needed):** Android release signing keystore (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) in GitHub Secrets so CI builds signed installable APKs instead of `unsigned.apk`
- [ ] **BLOCKER (User Approval Needed):** Publish GitHub Release (`v1.10.1`) with signed `MrxMusic-v1.10.1*.apk` assets
- [ ] **BLOCKER (User Approval Needed):** Assign `elfie-3harvard.com` on Vercel from existing project `elfie-3harvard` to MRX Music `web` (`prj_62pA4oyKVe9WxFzktXUgRAEEJbtI`)
- [ ] **BLOCKER (User Hosting Needed):** Deploy Go backend (`music/release/backend/`) to `https://api.elfie-3harvard.com` (currently 404; `mrx-music-party.onrender.com` also 404)

## Production Services & Domain

- Web preview live at: `https://web-idzamshah79-7915s-projects.vercel.app`
- Current `https://elfie-3harvard.com`: serves existing Next.js project `elfie-3harvard` (`dpl_Ezs7xNiSE1ywMTuQbZ3hvcxozc9k`, deployed Aug 26, 2026)
- Required Vercel domain step (after approval): detach/move `elfie-3harvard.com` (and optionally `www.elfie-3harvard.com` redirect) to Vercel project `web`, and configure `VITE_PARTY_SERVER_URL` once backend is live.
