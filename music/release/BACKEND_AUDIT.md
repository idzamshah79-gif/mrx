# MRX Music — Backend Audit Report (Priority 0 Repair)

**Repository:** `https://github.com/idzamshah79-gif/mrx`  
**Branch:** `feat/render-rust-backend`  
**Historical Broken Commit:** `56a97fc9c54a92db5a535d8df65bc1b7740919e1`  
**Verified Repaired Code Commit:** `0866b58cf627c27503c174472cd2e5a3f1396d23`  
**Audit Scope:** Rust backend compilation failure (`music/release/backend-rust/src/presence.rs`), CI false-green masking (`.github/workflows/rust-backend.yml`), missing KMP shared JVM test execution (`.github/workflows/check.yml`), and regressions exposed once CI executed accurately.

---

## 1. Confirmed Root Causes (Original Failure State on `56a97fc`)

### 1.1 Rust Raw-String Compilation Failure (`src/presence.rs`) — CRITICAL
- **Affected File:** `music/release/backend-rust/src/presence.rs` lines `128` (`render_live_badge_svg`) and `141` (`live_badge_matches_shields_geometry` unit test).
- **Root Cause:** Both SVG strings used single-hash raw string literals `r#"..."#` around SVG attributes containing hex colors inside double quotes:
  - `fill="#0d1117"`
  - `fill="#fb4f67"`
  - `fill="#fff"`
- **Mechanism:** In Rust raw strings (`r#"..."#`), the two-character sequence `"#` terminates the literal immediately. Because `fill="#0d1117"` begins with `"#`, Rust terminated the string at `fill="` and parsed `0d1117"`, `fb4f67`, `fff`, and `serif` as invalid code/literal suffixes (`prefix fb4f67 is unknown`, `prefix fff is unknown`, `prefix serif is unknown`, `expected ',', found 0d1117`).
- **Evidence:** GitHub Actions run [`46921851229`](https://github.com/idzamshah79-gif/mrx/actions/runs/46921851229) (`Check formatting` parser error `failed to resolve mod presence: cannot parse ... src/presence.rs`, followed by `could not compile mrx-music-backend (lib) due to 7 previous errors` across Clippy, unit/integration tests, and release build).
- **Fix Applied:** Changed both SVG literals in `music/release/backend-rust/src/presence.rs` lines `128` and `141` to double-hash raw strings (`r##"..."##`). Other raw strings in `music/release/backend-rust/src/routes.rs` (lines `1021` and `1061`, CSS/HTML without `"#`) were checked and confirmed unaffected.

### 1.2 GitHub Actions False-Green Pipeline (`rust-backend.yml`) — CRITICAL
- **Affected File:** `.github/workflows/rust-backend.yml` lines `24–26` and `55–75`.
- **Root Cause:** All 5 verification steps piped Cargo output into `tee`:
  - `cargo fmt --check 2>&1 | tee /tmp/rust-fmt.log`
  - `cargo clippy --all-targets --all-features -- -D warnings 2>&1 | tee /tmp/rust-clippy.log`
  - `cargo test --all-targets -- --nocapture 2>&1 | tee /tmp/rust-test.log`
  - `cargo test --test api_integration postgres_migrations_and_streak_party_persistence -- --exact --nocapture 2>&1 | tee -a /tmp/rust-test.log`
  - `cargo build --release 2>&1 | tee /tmp/rust-release-build.log`
- **Mechanism:** GitHub Actions default `bash -e` only checks the exit status of the **last command** in a pipeline (`tee`, which exited `0`), hiding non-zero exit codes from `cargo fmt`, `cargo clippy`, `cargo test`, and `cargo build --release`. Consequently, run [`46921851229`](https://github.com/idzamshah79-gif/mrx/actions/runs/46921851229) reported `completed / success` even though **0 Rust tests compiled or ran** and `Upload CI logs on failure` was skipped.
- **Fix Applied:** Added `shell: bash` under `defaults.run` and explicit `shell: bash` + `set -euo pipefail` in all verification steps in `.github/workflows/rust-backend.yml` (`31f378e`). Verified failure propagation directly on subsequent runs [`46928119387`](https://github.com/idzamshah79-gif/mrx/actions/runs/46928119387) (`Check formatting` failed exit `1`), [`46928585236`](https://github.com/idzamshah79-gif/mrx/actions/runs/46928585236) (`Run Clippy lints` failed exit `101`), and [`46929358108`](https://github.com/idzamshah79-gif/mrx/actions/runs/46929358108) (`Run all unit, integration, contract, and PostgreSQL migration tests` failed exit `101`), each uploading `/tmp/rust-*.log` as expected.

### 1.3 Missing KMP `:shared:jvmTest` Execution in CI (`check.yml`) — HIGH
- **Affected File:** `.github/workflows/check.yml` (`Android` job).
- **Root Cause:** `.github/workflows/check.yml` ran `./gradlew testDevDebugUnitTest` (Android variant unit tests for `:app`, `:tv`, `:wearos`) and `./gradlew assembleDevDebug`, which compiled `:shared` (`compileDebugKotlinAndroid`) but never executed Kotlin Multiplatform `:shared:jvmTest` (`music/release/shared/src/jvmTest/kotlin/...`, including `BackendManagerTest` and `TrackLogRedactionTest`).
- **Fix Applied:** Added explicit `Shared JVM Tests` step running `./gradlew :shared:jvmTest` (with `shell: bash` + `set -euo pipefail`), added `music/release/shared/build/reports/tests/` to `Upload test reports` on failure (`31f378e`), and added `workflow_dispatch:` trigger (`049e5ca`). Existing `./gradlew testDevDebugUnitTest`, `./gradlew assembleDevDebug`, and `Backend · Go` jobs were preserved.

---

## 2. Secondary Defects Exposed & Fixed After Unmasking CI

Once `set -euo pipefail` and `:shared:jvmTest` executed in CI, 4 follow-on defect sets surfaced immediately and were repaired cleanly:

1. **Rustfmt style diffs (Run `46928119387`) — LOW:**
   - **Affected Files:** `music/release/backend-rust/src/{hub.rs,party.rs,presence.rs,rate_limit.rs,routes.rs,streak.rs}` (51 `cargo fmt --check` hunks).
   - **Fix Applied:** Applied all 51 exact `rustfmt` hunks from `rust-fmt.log` in commit `049e5ca`.
2. **Clippy `-D warnings` lints (Run `46928585236`) — MEDIUM:**
   - **Affected Files & Fixes (Commit `98d3d5d`):**
     - `music/release/backend-rust/src/party.rs:845`: added `pub async fn is_empty(&self) -> bool` alongside `len` (`clippy::len_without_is_empty`).
     - `music/release/backend-rust/src/party.rs:873`: replaced `contains_key` + `insert` with `map.entry(code)` (`clippy::map_entry`).
     - `music/release/backend-rust/src/routes.rs:1244,1344`: boxed `Party` in `FollowUp::Persist(Box<crate::party::Party>)` (`clippy::large_enum_variant`, avoiding a 392-byte enum).
     - `music/release/backend-rust/src/streak.rs:672`: removed redundant `&` in `format!` (`clippy::useless_borrows_in_formatting`).
3. **Real Secret-Redaction Regression in `TrackLog` (Run `46928588505`) — HIGH (Security):**
   - **Affected File:** `music/release/shared/src/jvmSharedMain/kotlin/com/mrx/music/data/TrackLog.kt:77`.
   - **Root Cause:** `REDACTIONS` matched `x-mrx-music-(?:token|proof):` (with hyphen), whereas `AddonAuth.kt:56-57` defines `X-MrxMusic-Token` and `X-MrxMusic-Proof` (without hyphen). This allowed addon auth tokens to pass unredacted through `redactSensitive`, failing `TrackLogRedactionTest.kt:24` (`expected:<X-MrxMusic-Token: [<redacted>]> but was:<X-MrxMusic-Token: [durable-token]>`).
   - **Fix Applied:** Updated regex to `(?i)(x-mrx-?music-(?:token|proof):\s*)[^\s,]+` in commit `98d3d5d`.
4. **Invite Query Encoding Parity & Contract Test Rate-Limit Budget (Run `46929358108`) — MEDIUM:**
   - **Affected Files & Root Causes:**
     - `music/release/backend-rust/src/routes.rs:1037`: `utf8_percent_encode(&origin, NON_ALPHANUMERIC)` encoded dots `.` as `%2E` (`https%3A%2F%2Fparty%2Eexample%2Ecom`), diverging from Go's `url.QueryEscape` contract (`server=https%3A%2F%2Fparty.example.com`). Replaced with `url::form_urlencoded::byte_serialize(origin.as_bytes()).collect()`.
     - `music/release/backend-rust/tests/api_integration.rs:39`: `rest_health_time_party_and_updater_contracts` sent 2 invalid `POST /api/parties` requests (`422` + `413`) before its first valid create (`201`) against the default `create_rate_per_minute = 2` limiter, causing request #3 to return `429 Too Many Requests` instead of `201`. Set `cfg.create_rate_per_minute = 3;` in that test server configuration (preserving the production default of `2/min` in `config.rs:88` and still exhausting the `3/min` budget right before verifying idempotent retry bypass).

---

## 3. Summary of Priority 0 Commits on `feat/render-rust-backend`

| Commit SHA | Summary |
|---|---|
| `31f378ecd5ad4982a1c5e3f166cb05b4381b4b9b` | Fix `presence.rs` SVG raw strings (`r##"..."##`), enforce `shell: bash` + `set -euo pipefail` in `rust-backend.yml`, add `./gradlew :shared:jvmTest` to `check.yml` |
| `049e5ca4c24e92e71018d002b77dacb8a15314e4` | Apply 51 exact `rustfmt` hunks from CI log; add `workflow_dispatch:` to `check.yml` |
| `98d3d5d41e53356815f80f1b34b52c9ef8bda4ae` | Fix 4 Clippy lints (`party.rs`, `routes.rs`, `streak.rs`) and `TrackLog.kt:77` `X-MrxMusic-Token` redaction regex |
| `0866b58cf627c27503c174472cd2e5a3f1396d23` | Match Go `url.QueryEscape` in `routes.rs:1037` and set `cfg.create_rate_per_minute = 3` in `api_integration.rs:40` |

---

## 4. Remaining Issues & Scope Boundaries

1. **Unused Manifest Dependency Warning (Non-Blocking):** `cargo build --release` emitted `warning: unused dependency 'tower-http'` at `music/release/backend-rust/Cargo.toml:22`. Left untouched in Priority 0 to minimize scope; remove when hardening `backend-rust` dependencies.
2. **GitHub Webhooks / Actions Incident During Verification:** During commits `31f378e`–`0866b58`, GitHub Status reported `Webhooks: degraded_performance` and `Actions: partial_outage` (`Incident with Webhooks and Actions`). Automatic `pull_request (synchronize)` webhooks did not dispatch Actions runs on PR `#1`, so the repaired verification runs (`46930301797` and `46930309766`) were executed explicitly on `0866b58` via `workflow_dispatch`.
3. **Transient Maven Dependency Fetch Flake Observed Once:** An intermediate `Check` run (`46929365136`) hit a transient `Could not find okhttp-jvm-5.3.2.jar` error from Maven Central; Maven Central returned HTTP `200 OK` directly and the subsequent run (`46930309766`) passed completely.
4. **Explicitly Deferred Items (Per Priority 0 Boundaries):** No legacy Go files (`music/release/backend/`) were deleted, no Render deployment or PostgreSQL/VPS provisioning occurred, no production data was touched, and general backend optimization/new features remain paused pending approval.
