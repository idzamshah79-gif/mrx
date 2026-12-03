# MRX Music — Backend & Shared JVM Test Report (Priority 0)

**Repository:** `https://github.com/idzamshah79-gif/mrx`  
**Branch:** `feat/render-rust-backend`  
**Verified Code Commit SHA:** `0866b58cf627c27503c174472cd2e5a3f1396d23`  
**Runner Environment:** GitHub Actions `ubuntu-latest` (`Postgres 16-alpine` service container for Rust SQLx tests; JDK 17 Temurin + Gradle 8.11.1 + Android NDK `27.0.12077973` for Android/Shared/TV; Go `go1.27.0` for legacy Go baseline)  
**Trigger Mode Note:** GitHub Actions experienced an active `Webhooks: degraded_performance` / `Actions: partial_outage` incident that suppressed automatic `pull_request` workflow triggers on `31f378e`–`0866b58`. Final verification runs on commit `0866b58cf627c27503c174472cd2e5a3f1396d23` were executed via `workflow_dispatch`.

---

## 1. Verification Summary (`0866b58cf627c27503c174472cd2e5a3f1396d23`)

| Verification | Result | Evidence |
|---|---|---|
| `cargo fmt --check` | **PASS** | Run [`46930301797`](https://github.com/idzamshah79-gif/mrx/actions/runs/46930301797) (`Check formatting`, `shell: /usr/bin/bash --noprofile --norc -e -o pipefail`, exit `0`, 0 diffs) |
| `cargo clippy` | **PASS** | Run [`46930301797`](https://github.com/idzamshah79-gif/mrx/actions/runs/46930301797) (`Run Clippy lints`: `cargo clippy --all-targets --all-features -- -D warnings`, exit `0`, 0 errors / 0 lint warnings) |
| `cargo test` | **PASS** | Run [`46930301797`](https://github.com/idzamshah79-gif/mrx/actions/runs/46930301797): Unit `src/lib.rs` **`13 passed; 0 failed; 0 ignored`**, `src/main.rs` **`0 tests`**, Integration `tests/api_integration.rs` **`5 passed; 0 failed; 0 ignored`** |
| `cargo build --release` | **PASS** | Run [`46930301797`](https://github.com/idzamshah79-gif/mrx/actions/runs/46930301797) (`Finished 'release' profile [optimized] target(s) in 1m 10s`; non-blocking manifest warning: unused dependency `tower-http` in `Cargo.toml:22`) |
| `shared:jvmTest` | **PASS** | Run [`46930309766`](https://github.com/idzamshah79-gif/mrx/actions/runs/46930309766) (`Shared JVM Tests`: `./gradlew :shared:jvmTest` -> `BUILD SUCCESSFUL in 1m 36s`, `5 actionable tasks: 5 executed`) |
| PostgreSQL integration tests | **PASS** | Run [`46930301797`](https://github.com/idzamshah79-gif/mrx/actions/runs/46930301797): `postgres:16-alpine` service container (`TEST_DATABASE_URL=postgresql://postgres:***@127.0.0.1:5432/mrx_music_test`); `postgres_migrations_and_streak_party_persistence ... ok` passed in full suite **and** on explicit idempotency re-run (`1 passed; 0 failed; 4 filtered out`) |
| GitHub Actions (`Rust Backend CI` & `Check`) | **PASS** | Rust Backend CI: https://github.com/idzamshah79-gif/mrx/actions/runs/46930301797 (`success` in `3m1s`)<br>Check (`Android` + `Backend · Go`): https://github.com/idzamshah79-gif/mrx/actions/runs/46930309766 (`success` in `11m24s` / `17s`) |

---

## 2. Verbatim Rust Test Output (`46930301797`)

### 2.1 Unit Tests (`src/lib.rs`)
```text
running 13 tests
test config::tests::official_release_allowlist_blocks_untrusted_hosts ... ok
test codes::tests::generates_valid_codes_and_normalises_confusables ... ok
test config::tests::origin_sanitization_matches_go_contract ... ok
test party::tests::host_only_control_enforces_host_role ... ok
test party::tests::rejoin_without_matching_token_is_refused_and_valid_rejoin_keeps_token ... ok
test presence::tests::presence_tracks_and_expires_platforms ... ok
test presence::tests::live_badge_matches_shields_geometry ... ok
test protocol::tests::rejects_invalid_join_requests ... ok
test rate_limit::tests::forwarded_ip_takes_rightmost_valid_entry ... ok
test rate_limit::tests::rate_limiter_enforces_limit_and_evicts_expired ... ok
test streak::tests::rejects_forged_dates_and_bounds ... ok
test streak::tests::streak_lifecycle_and_deduplication ... ok
test clock::tests::monotonic_clock_never_steps_backwards ... ok
test result: ok. 13 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.00s
```

### 2.2 Integration & PostgreSQL Tests (`tests/api_integration.rs`)
```text
running 5 tests
test request_origin_respects_trust_proxy_and_public_override ... ok
test websocket_subprotocol_ping_pong_and_controls ... ok
test streak_cors_presence_and_invite_contracts ... ok
test rest_health_time_party_and_updater_contracts ... ok
test postgres_migrations_and_streak_party_persistence ... ok
test result: ok. 5 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.14s
```

### 2.3 PostgreSQL Migration Idempotency Re-Run
Command: `cargo test --test api_integration postgres_migrations_and_streak_party_persistence -- --exact --nocapture`
```text
running 1 test
test postgres_migrations_and_streak_party_persistence ... ok
test result: ok. 1 passed; 0 failed; 0 ignored; 4 filtered out; finished in 0.09s
```
*(In the explicit exact-filter re-run, the 4 non-PostgreSQL tests were filtered out by `--exact` because they already ran and passed in the preceding `--all-targets` step.)*

---

## 3. Verbatim Gradle & Go Output (`Check` · `46930309766`)

- **`Android` Job ([`143636790892`](https://github.com/idzamshah79-gif/mrx/actions/runs/46930309766/job/143636790892)):**
  - `Shared JVM Tests` (`./gradlew :shared:jvmTest`): `> Task :shared:jvmTest` -> `BUILD SUCCESSFUL in 1m 36s`, `5 actionable tasks: 5 executed`.
  - `Tests` (`./gradlew testDevDebugUnitTest`): `> Task :wearos:testDevDebugUnitTest NO-SOURCE`, `> Task :tv:testDevDebugUnitTest`, `> Task :app:testDevDebugUnitTest` -> `BUILD SUCCESSFUL in 3m 29s`, `108 actionable tasks: 108 executed`.
  - `Build the dev APK` (`./gradlew assembleDevDebug`): `> Task :app:assembleDevDebug`, `> Task :tv:assembleDevDebug` -> `BUILD SUCCESSFUL in 5m 39s`, `187 actionable tasks: 96 executed, 91 up-to-date`.
  - `Upload the dev APK`: uploaded `mrx-music-dev-debug` (Artifact ID `15633284104`, `361,214,597` bytes).
  - `Upload test reports`: `skipped` (configured `if: failure()`).
- **`Backend · Go` Job ([`143636791194`](https://github.com/idzamshah79-gif/mrx/actions/runs/46930309766/job/143636791194)):**
  - `go build ./...`, `go vet ./...`, and `go test ./...` all passed (`17s`; `ok` on `backend`, `codes`, `config`, `hub`, `party`, `presence`, `protocol`, `streak`; `clock` `[no test files]`).

---

## 4. Proof That CI Now Propagates Failures (Historical Repair Chain)

| Workflow & Run ID | Commit SHA | Status | Real Failure Caught & Root Error |
|---|---|---|---|
| `Rust Backend CI` [`46921851229`](https://github.com/idzamshah79-gif/mrx/actions/runs/46921851229) *(Baseline Bug)* | `56a97fc` | `success` *(FALSE GREEN)* | Masked `src/presence.rs:128,141` `r#"` compile failure because `\| tee` ran without `pipefail` |
| `Rust Backend CI` [`46928119387`](https://github.com/idzamshah79-gif/mrx/actions/runs/46928119387) | `31f378e` | `failure` (`exit 1`) | **Confirmed `pipefail` fix worked:** `Check formatting` failed with exit code `1` (51 `rustfmt` diffs) and uploaded `rust-fmt.log` |
| `Check` [`46928588505`](https://github.com/idzamshah79-gif/mrx/actions/runs/46928588505) | `049e5ca` | `failure` (`exit 1`) | **Confirmed `:shared:jvmTest` gate worked:** `163 tests completed, 1 failed` at `TrackLogRedactionTest.kt:24` (`X-MrxMusic-Token` unredacted) |
| `Rust Backend CI` [`46928585236`](https://github.com/idzamshah79-gif/mrx/actions/runs/46928585236) | `049e5ca` | `failure` (`exit 101`) | `Run Clippy lints` passed fmt and failed cleanly on 4 strict `-D warnings` lints (`party.rs`, `routes.rs`, `streak.rs`) |
| `Check` [`46929365136`](https://github.com/idzamshah79-gif/mrx/actions/runs/46929365136) | `98d3d5d` | `failure` (`exit 1`) | Transient Gradle Maven download error `Could not find okhttp-jvm-5.3.2.jar` (`Shared JVM Tests`) |
| `Rust Backend CI` [`46929358108`](https://github.com/idzamshah79-gif/mrx/actions/runs/46929358108) | `98d3d5d` | `failure` (`exit 101`) | `fmt` & `clippy` passed; 13 unit tests & Postgres test passed; caught 2 failures in `tests/api_integration.rs` (`429` vs `201` at line `106`; `%2E` in invite `server=` at line `455`) |
| **`Rust Backend CI` [`46930301797`](https://github.com/idzamshah79-gif/mrx/actions/runs/46930301797)** | **`0866b58`** | **`success`** | **All fmt, clippy, 13 unit, 5 integration, Postgres idempotency re-run, and release build steps passed** |
| **`Check` [`46930309766`](https://github.com/idzamshah79-gif/mrx/actions/runs/46930309766)** | **`0866b58`** | **`success`** | **`Shared JVM Tests`, `Tests`, `Build the dev APK`, and `Backend · Go` all passed** |

---

## 5. Tests Skipped & Reasons

- **No Rust tests were skipped** in the main test run (`cargo test --all-targets`: `0 ignored`, `0 filtered out`).
- In the idempotency re-run step (`cargo test --test api_integration postgres_migrations_and_streak_party_persistence -- --exact`), `4 filtered out` are the 4 non-PostgreSQL integration tests already executed in the previous step.
- `:wearos:testDevDebugUnitTest` logged `NO-SOURCE` (no JVM unit tests defined in `wearos/`).
- `Upload CI logs on failure` (`rust-backend.yml`) and `Upload test reports` (`check.yml`) were `skipped` on passing runs `46930301797` and `46930309766` because both steps are gated by `if: failure()`.
- Local Rust builds/tests and local Gradle tests remain `BLOCKED` on the Windows host (`rustc`/`cargo` not installed; insufficient disk space and missing cached artifacts on `C:\`) and were intentionally verified via GitHub Actions `ubuntu-latest` instead of installing toolchains locally.
