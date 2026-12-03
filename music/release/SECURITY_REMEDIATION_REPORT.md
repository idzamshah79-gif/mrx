# MRX Music — Security Remediation Report (Priority 2: 2A, 2B, 2C, 7, 8)

- **Repository / Branch:** `idzamshah79-gif/mrx` · `fix/priority-2-backend-remediation` ([PR #2](https://github.com/idzamshah79-gif/mrx/pull/2))
- **Verified Code SHA:** `4d373fcbfc9670c6c03f3d048db298337af12815` (`Rust Backend CI` [Run 46971013637](https://github.com/idzamshah79-gif/mrx/actions/runs/46971013637))

---

## 1. Plaintext Member Token Exposure (`2A` & `12E`)

### Confirmed Root Cause
In `music/release/backend-rust/src/party.rs`, the `Member` struct stored `pub token: String` without `serde` serialization exclusions. Whenever `PartyStore::persist_snapshot` serialized `Party` into `parties.state_json`, plaintext rejoin credentials for every member were written to PostgreSQL alongside `party_members.token_hash`. Derived `Debug` output could also expose secrets in logs if `Member` or `Party` were formatted.

### Code Changes (`music/release/backend-rust/src/party.rs`)
1. **Serialization & Debug Redaction (`Member`, lines 480–524):**
   - Annotated `pub token: String` with `#[serde(skip_serializing, default)]` so new JSON snapshots (`parties.state_json`) omit `"token"`, while legacy rows containing `"token"` can still deserialize into memory without breaking existing state.
   - Added `#[serde(skip)] pub token_hash: String` as the in-memory verification digest.
   - Implemented custom `fmt::Debug` on `Member` emitting `"[REDACTED]"` for both `token` and `token_hash`.
2. **Token Verification (`Party::join` lines 587–655, `Party::authenticate` lines 657–674, `verify_token`):**
   - Verified bearer/rejoin credentials by computing `SHA-256(presented)` hex digest and comparing against `member.token_hash` via `subtle::ConstantTimeEq` (constant-time equality).
   - Rejected presenting a stored `token_hash` directly as a token (`401` / refusal).
   - When `member.token` is empty after snapshot restoration from Postgres, rejoin validates against `token_hash` and re-issues the session response safely without returning `"token"` inside `parties.state_json`.
3. **Persistence & Restoration (`PartyStore::persist_snapshot` lines 1097–1188, `load_from_postgres` lines 1190–1260):**
   - `persist_snapshot` writes sanitized `Party` JSON (0 `"token"` or `"token_hash"` fields) to `parties.state_json` and syncs member `token_hash` values into `party_members`.
   - `load_from_postgres` restores `token_hash` from `party_members` onto deserialized `Party.members`. For legacy rows predating Priority 2 where `party_members.token_hash` might be absent while legacy `state_json` held `token`, `load_from_postgres` falls back in memory without destructively altering stored database rows.

### Residual Data Store Architectural Note (`idempotency_keys`)
- `POST /api/parties` and `POST /api/parties/:code/join` continue to cache their full HTTP response payload (including the one-time issued `token`) in `idempotency_keys.response_json` for a 300-second TTL so network retries sending the same `Idempotency-Key` header recover the original response consistently.
- Unlike `parties.state_json`, `idempotency_keys` rows expire after 300s (`sweep`), and `parties.state_json` contains neither `token` nor `token_hash`. Future hardening (e.g., short-lived per-request encryption or post-retry scrubbing) is noted in `HASHING_AND_CRYPTOGRAPHY_REVIEW.md`.

### Non-Executed Cleanup Guidance for Existing Databases
- **Do NOT run destructive cleanup automatically.** If an existing PostgreSQL database holds pre-Priority-2 rows in `parties.state_json` with plaintext `"token"` fields, operators may inspect and scrub expired/inactive rows or strip `"token"` JSON keys during a controlled maintenance window:
  1. Delete expired inactive parties safely after retention review (`DELETE FROM parties WHERE expires_at < NOW()` — cascades to `party_members`).
  2. For active legacy parties, trigger a controlled snapshot re-save after migrating any missing `party_members.token_hash` rows, or remove `"token"` keys from `members` elements in `state_json` once `party_members.token_hash` presence is confirmed for every member.

### Regression Evidence (`PASS` in [Run 46971013637](https://github.com/idzamshah79-gif/mrx/actions/runs/46971013637))
- `party::tests::party_state_json_and_debug_never_expose_tokens_or_hashes` (`ok`)
- `party::tests::token_hash_verification_rejects_hash_as_credential_and_invalid_tokens` (`ok`)
- `party::tests::rejoin_without_matching_token_is_refused_and_valid_rejoin_keeps_token` (`ok`)
- `tests/api_integration.rs::postgres_migrations_and_streak_party_persistence` (`ok` — asserts `parties.state_json` in Postgres contains neither member token nor token hash, verifies `party_members.token_hash` is populated, verifies hash-as-credential receives `401`, and verifies post-restart rejoin succeeds)

---

## 2. HTTP 503 SQLx Error Leakage & Correlation IDs (`2B`)

### Confirmed Root Cause
In `music/release/backend-rust/src/routes.rs`, database storage errors from `StreakError::Storage` and `PartyError` could bubble raw `sqlx::Error` descriptions directly into HTTP `503` response bodies, exposing schema/driver internals to unauthenticated callers.

### Code Changes (`music/release/backend-rust/src/routes.rs`)
- Added `request_id_middleware` (`build_router`, lines 161–212) issuing/propagating a `RequestId` (`X-Request-Id` response header) and passing request correlation context into error handlers.
- Updated `party_error_response` and `streak_error_response`:
  - Returns generic client-facing `503 Service Unavailable` JSON (`"Service temporarily unavailable."` with error `code` and `"requestId"`).
  - Logs detailed internal error context server-side with `request_id` using `tracing::error!` / `tracing::warn!` without logging credentials, party tokens, or SQL bind parameters.
- Wired `TraceLayer` to record only `method`, `path`, and `request_id` (excluding query parameters and `Authorization`/token headers).

### Regression Evidence (`PASS` in [Run 46971013637](https://github.com/idzamshah79-gif/mrx/actions/runs/46971013637))
- `tests/api_integration.rs::db_errors_never_leak_sqlx_details_and_return_correlation_id` (`ok` — forces DB failure with invalid/unreachable Postgres pool, confirms HTTP `503`, verifies `X-Request-Id` header and `requestId` body field, and asserts absence of `sqlx`, table/column names, IP/host/credentials, or driver errors in response body).
- `tests/api_integration.rs::expired_party_tokens_are_rejected_and_request_ids_assigned` (`ok`).

---

## 3. Suppressed Database Error Audit (`2C`)

### Audit Scope
Inspected every `let _ = ...` and `.ok()` discarding database operations across `backend-rust/src/party.rs`, `backend-rust/src/rate_limit.rs`, and `backend-rust/src/routes.rs`:

| Location / Operation | Classification | Action Taken |
| :--- | :--- | :--- |
| **`party.rs` critical party creation / join persistence (`create_with_limits`, `persist_snapshot`)** | Critical persistence / invariant enforcement | Propagate error (`Result<_, PartyError>`) so clients fail safely (`503`) rather than issuing untracked in-memory-only credentials when Postgres is configured. |
| **`party.rs` `drop_party` / `sweep` background eviction** | Recoverable background cleanup | Replaced silent ignore with structured `warn!` logging containing party/error metadata (without tokens) so operators observe cleanup failures while keeping background tasks alive. |
| **`routes.rs` HTTP handlers calling `persist_snapshot`** | Request-path state mutation | Properly propagated `persist_snapshot` errors into sanitized `party_error_response` (`503` + `requestId`) instead of silently returning `200 OK` on failed DB writes. |
| **`rate_limit.rs` bucket lookup / `try_save`** | Recoverable best-effort rate-limit sync | Removed silent `let _ =` / `.ok()`; added `try_save` and logged Postgres lookup/save failures via `tracing::warn!` without logging rate-limit keys, client IPs, or request payloads, falling back safely to in-memory sliding-window state so DB blips do not brick health/limiter responsiveness. |
| **`main.rs` signal handler (`tokio::signal::ctrl_c().await`)** | Non-DB OS shutdown signal | Kept `let _ =` intentionally (only awaits Ctrl+C channel termination before shutdown). |

---

## 4. Concurrency, Snapshot Ordering & Expiry Enforcement (`7`)

- **Cross-Instance `max_parties` Race:** `PartyStore::create_with_limits` (`src/party.rs` lines 911–1036) acquires an async mutex (`create_lock`) and starts a PostgreSQL transaction taking `pg_advisory_xact_lock(1297242192)` before checking active `parties` count in PostgreSQL and inserting atomically.
- **Double-Checked Lazy Cache Load:** `PartyStore::get` / `PartyStore::find` (lines 1038–1077) perform a double-checked write lock (`entry().or_insert_with(...)`) when populating in-memory cache from PostgreSQL to eliminate thundering-herd overwrites.
- **Monotonic Snapshot Versioning:** Migration `0002_security_and_concurrency.sql` adds `parties.snapshot_seq BIGINT NOT NULL DEFAULT 0`. `Party::touch` increments `snapshot_seq`, and `persist_snapshot` (lines 1097–1188) updates `parties` conditionally (`WHERE parties.snapshot_seq < EXCLUDED.snapshot_seq RETURNING snapshot_seq`), skipping `party_members` writes if an older in-flight snapshot lost a race.
- **Expired Party Enforcement:** `handle_get_party` (lines 859–896), `handle_leave_party` (lines 898–957), and `handle_websocket` (`src/routes.rs`) reject expired parties (`p.is_expired(...)`) with HTTP `401` (`party_expired`).

### Regression Evidence (`PASS` in [Run 46971013637](https://github.com/idzamshah79-gif/mrx/actions/runs/46971013637))
- `party::tests::concurrent_create_with_limits_never_exceeds_max_parties` (`ok`)
- `tests/api_integration.rs::postgres_migrations_and_streak_party_persistence` (`ok` — verifies monotonic `snapshot_seq` rejects stale overwrites and verifies cross-restart `max_parties` enforcement against Postgres 16)
- `tests/api_integration.rs::expired_party_tokens_are_rejected_and_request_ids_assigned` (`ok`)
