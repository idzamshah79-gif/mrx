# MRX Music — Hashing & Cryptography Security Review (Section 12)

- **Repository / Branch:** `idzamshah79-gif/mrx` · `fix/priority-2-backend-remediation` ([PR #2](https://github.com/idzamshah79-gif/mrx/pull/2))
- **Verified Code SHA:** `4d373fcbfc9670c6c03f3d048db298337af12815` (`Rust Backend CI` [Run 46971013637](https://github.com/idzamshah79-gif/mrx/actions/runs/46971013637))

---

## 12A. Password Hashing

### Audit Result: **N/A (No Password-Based Authentication in Backend)**
- Inspected `music/release/backend-rust/src/` (`routes.rs`, `party.rs`, `streak.rs`, `app_release.rs`, `config.rs`, `protocol.rs`, `db.rs`, `rate_limit.rs`): MRX Music Rust backend has **no user accounts, passwords, registration, login endpoints, or password storage**. Authentication inside MRX Music parties relies exclusively on ephemeral per-member 192-bit random bearer tokens scoped to temporary listening rooms.
- Cross-repo password references checked in earlier inventory belong solely to client-side user inputs for optional external integrations (e.g., Last.fm/WebDAV/SMB/Google WebView client inputs) and YouTube player cipher helper naming — none exist in `backend-rust` database tables (`migrations/0001_initial_schema.sql`, `migrations/0002_security_and_concurrency.sql`).
- **Policy if Password Authentication is Ever Added:** Must use `argon2` (**Argon2id**, RFC 9106 memory-hard profile, unique CSPRNG salt per user, strict memory/iterations parameters, constant-time verification); MD5, SHA-1, unsalted SHA-256, or plaintext storage remain strictly prohibited for passwords.

---

## 12B. Token Generation & Hashing (`party.rs`)

### Cryptographic Design Verified in `music/release/backend-rust/src/party.rs`
1. **Token Generation:** Ephemeral host/guest party tokens are generated via cryptographic RNG (`rand::rngs::OsRng` — 24 bytes / 192 bits random entropy encoded safely as bearer tokens).
2. **Token Storage & Verification:**
   - Stored persistently only as lowercase hex `SHA-256` digests in `party_members.token_hash`.
   - `verify_token(presented, stored_hash)` computes `SHA-256(presented)` and compares the digest bytes against `stored_hash` using `subtle::ConstantTimeEq` (`constant-time comparison`), preventing timing side-channels.
   - Explicitly rejects attempts to authenticate using a leaked `token_hash` string as a raw credential (`401` refusal), because `SHA-256(token_hash) != token_hash`.
   - Because 192-bit random bearer tokens are high-entropy CSPRNG secrets (unlike human-chosen low-entropy passwords), fast unkeyed/fast cryptographic hashing (`SHA-256`) with constant-time comparison is cryptographically sound against offline brute-force attacks while preserving O(1) join/reconnect verification latency.
3. **One-Time Issuance vs Persistence Boundary:**
   - Plaintext token is returned to the client once inside `POST /api/parties` or `POST /api/parties/:code/join`.
   - **Important Architectural Caveat (`idempotency_keys`):** To preserve retry idempotency (`Idempotency-Key` header), `idempotency_keys.response_json` temporarily caches the JSON HTTP response (including the newly created `token`) for a **300-second TTL** before background sweep deletion. However, `parties.state_json` NEVER serializes `Member.token` or `Member.token_hash`.

---

## 12C. Hashing vs Encryption Matrix

| Use Case | Current Mechanism | Appropriateness | Security / Architectural Notes |
| :--- | :--- | :--- | :--- |
| **1. Party Member Rejoin Tokens** | `OsRng` 192-bit random token -> `SHA-256` hex hash in `party_members.token_hash` + `subtle::ConstantTimeEq` verify | **Appropriate** | High-entropy machine-generated bearer secret; irreversible hash verification satisfies server authentication needs without decryption. Note `idempotency_keys.response_json` 300s retry window above. |
| **2. User Password Authentication** | **N/A** (not present in MRX backend) | **N/A** | No user-account password storage exists. Requires Argon2id if added in future. |
| **3. Streak Leaderboard Anonymized Handles** | Server-side `SHA-256` digest prefix over `client_id` (`streak.rs` SQL `SHA256` / unit helper) | **Acceptable with caveat** | Prevents exposing raw `client_id` values publicly, **but unsalted deterministic `SHA-256` is vulnerable to preimage lookup if `client_id` inputs follow predictable/low-entropy formats.** Recommendation: transition to HMAC-SHA-256 with a server-side salt/pepper env var if stronger pseudonymization is required. |
| **4. Database Credentials & Environment Secrets** | Injected via Render / CI environment variables (`DATABASE_URL`, never committed to git or logs; scheme validated without echo in `db.rs`) | **Appropriate** | Secret management relies on platform env stores (Render / GitHub Secrets); app never persists `DATABASE_URL` or secrets into Postgres tables. |
| **5. Data in Transit (HTTP / WS / PostgreSQL)** | `sqlx` compiled with `tls-rustls` (`Cargo.toml` / `Cargo.lock`); Render terminates external HTTPS/WSS | **Appropriate** | End-to-end TLS from client to Render relies on Render deployment (`BLOCKED` until deployed); Neon requires TLS (`sslmode=require` on Postgres connection strings). |
| **6. Client-Side Credentials (Android / Web)** | Out of backend Postgres scope; external client integrations remain on-device | **Not audited live in Priority 2 backend PR** | Priority 2 scoped to `backend-rust` and backend URL/config alignment; full mobile APK keystore/Web storage penetration testing remains outside this PR's backend scope. |

---

## 12D. Crypto Dependencies & Code Quality (`Cargo.toml`, `Cargo.lock`)

| Dependency | Version in `Cargo.lock` | Role & Assessment |
| :--- | :--- | :--- |
| `rand` | `0.8.8` | Supplies `OsRng` CSPRNG for 192-bit party tokens. Trusted standard crate. |
| `sha2` | `0.10.9` | Standard RustCrypto SHA-256 implementation used for `token_hash` and leaderboard handle derivation. |
| `subtle` | `2.6.1` | Supplies `ConstantTimeEq` to prevent timing leakage during hash verification. |
| `uuid` | `1.29.3` | Generates `X-Request-Id` / request correlation IDs and non-secret identifiers. |
| `hmac` | `0.12.1` | Declared in `Cargo.toml` (`hmac = "0.12"`), **currently unused anywhere in `backend-rust/src/`**. Retained untouched to avoid unrelated `Cargo.toml` churn; candidate for removal or future keyed HMAC leaderboard handles / webhook signing. |
| `sqlx` (`tls-rustls`) | `0.8.6` | Uses `rustls` rather than OpenSSL system packages, eliminating OpenSSL host-library drift inside Docker containers (`debian:bookworm-slim`). |

- **Debug / Log Redaction:** Custom `fmt::Debug` on `Member` (`src/party.rs` lines 480–524) replaces `token` and `token_hash` with `"[REDACTED]"`. `TraceLayer` (`src/routes.rs`) logs only `method`, `path`, and `request_id`.

---

## 12E. Database Security Posture

1. **`parties.state_json` Exclusion:** Verified by both Rust serde unit tests and live CI PostgreSQL `16.16` assertions that persisted `parties.state_json` contains neither plaintext `token` nor `token_hash`.
2. **`party_members.token_hash` Separation:** Rejoin authentication checks `token_hash` restored from `party_members`.
3. **Non-Destructive Legacy Behavior:** No database records are silently rewritten or purged; legacy state containing `"token"` can still deserialize into memory (`#[serde(skip_serializing, default)]`) and loses `"token"` from `state_json` upon any clean write, while manual cleanup procedures are documented in `SECURITY_REMEDIATION_REPORT.md`.

---

## 12F. Cryptographic & Security Regression Test Mapping

All 8 regression test cases specified in the Section 12 audit plan map directly to tests executed and passing in CI (`Rust Backend CI` [Run 46971013637](https://github.com/idzamshah79-gif/mrx/actions/runs/46971013637), SHA `4d373fc`, zero skipped/relaxed assertions):

| Required Case | Automated Test Coverage | CI Result (`4d373fc`) |
| :--- | :--- | :--- |
| **1. `parties.state_json` never exposes plaintext tokens (create & join)** | `party::tests::party_state_json_and_debug_never_expose_tokens_or_hashes` + `api_integration::postgres_migrations_and_streak_party_persistence` | `PASS` |
| **2. `Member.token` absent from public party API responses & `Debug` logs** | `party::tests::party_state_json_and_debug_never_expose_tokens_or_hashes` + `api_integration::rest_health_time_party_and_updater_contracts` | `PASS` |
| **3. Rejoin / WebSocket auth succeeds with original bearer token after cache clear / DB reload** | `party::tests::rejoin_without_matching_token_is_refused_and_valid_rejoin_keeps_token` + `api_integration::postgres_migrations_and_streak_party_persistence` | `PASS` |
| **4. Invalid token fails in constant-time verification without false match** | `party::tests::token_hash_verification_rejects_hash_as_credential_and_invalid_tokens` | `PASS` |
| **5. Presenting `token_hash` directly as a token fails (`401`)** | `party::tests::token_hash_verification_rejects_hash_as_credential_and_invalid_tokens` + `api_integration::postgres_migrations_and_streak_party_persistence` | `PASS` |
| **6. Expired party tokens rejected (`401 party_expired`)** | `api_integration::expired_party_tokens_are_rejected_and_request_ids_assigned` | `PASS` |
| **7. HTTP `503` DB errors sanitize internal `sqlx::Error` & include correlation ID** | `api_integration::db_errors_never_leak_sqlx_details_and_return_correlation_id` | `PASS` |
| **8. Request logs omit secrets / tokens / SQL params** | Verified by `TraceLayer` span configuration (`method`, `path`, `request_id` only), `Member` redacted `Debug`, `db::tests::rejects_malformed_database_url_without_leaking_credentials`, and clean `party_error_response` / `streak_error_response` logging. | `PASS` |

---

## 12G. Known Risks, Limitations & Recommendations

1. **Idempotency Retry Window (`idempotency_keys.response_json`):** Retains one-time join/create tokens for up to 300s to allow safe HTTP client retries. Acceptable for short-lived room tokens during Priority 2, though encrypting cached idempotency responses with an ephemeral key or scrubbing tokens post-TTL would further shrink exposure if an attacker gains DB read access within 5 minutes.
2. **Unsalted Leaderboard Handle Hash:** `anonymized_handle` uses plain `SHA-256` on `client_id`. If public `client_id` strings are predictable, switching to keyed `HMAC-SHA-256` (using the currently unused `hmac` dependency with a server-side secret/salt) would prevent offline correlation while keeping pagination deterministic.
3. **Unused Dependency (`hmac = "0.12"`):** Either wire `hmac` for leaderboard handle pseudonymization/future webhook signatures in a dedicated PR or remove it from `Cargo.toml` to keep dependencies minimal.
4. **Live Environment TLS / Rotation (`BLOCKED`):** Enforcement of TLS/HTTPS/WSS on `https://mrx-music-rust-backend.onrender.com` and Neon Postgres (`sslmode=require`) cannot be verified dynamically until Render/Neon deployment is approved by the user.
