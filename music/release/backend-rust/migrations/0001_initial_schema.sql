-- MRX Music PostgreSQL Schema — Migration 0001
-- Compatible with Neon PostgreSQL, Supabase PostgreSQL, Render Postgres, and self-hosted PostgreSQL 15+.
-- Strictly additive & idempotent; never drops or resets existing user data.

CREATE TABLE IF NOT EXISTS streak_clients (
    client_id TEXT PRIMARY KEY CHECK (char_length(client_id) BETWEEN 3 AND 64),
    last_active_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS streak_days (
    client_id TEXT NOT NULL REFERENCES streak_clients(client_id) ON DELETE CASCADE,
    activity_date DATE NOT NULL,
    listened_seconds INTEGER NOT NULL CHECK (listened_seconds >= 0 AND listened_seconds <= 86400),
    check_ins INTEGER NOT NULL DEFAULT 0 CHECK (check_ins >= 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (client_id, activity_date)
);

CREATE INDEX IF NOT EXISTS idx_streak_days_client_date
    ON streak_days (client_id, activity_date DESC);

CREATE TABLE IF NOT EXISTS streak_sessions (
    client_id TEXT NOT NULL REFERENCES streak_clients(client_id) ON DELETE CASCADE,
    session_id TEXT NOT NULL CHECK (char_length(session_id) BETWEEN 1 AND 128),
    activity_date DATE NOT NULL,
    listened_seconds INTEGER NOT NULL CHECK (listened_seconds BETWEEN 1 AND 86400),
    track_id TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (client_id, session_id)
);

CREATE INDEX IF NOT EXISTS idx_streak_sessions_client_created
    ON streak_sessions (client_id, created_at DESC);

CREATE TABLE IF NOT EXISTS parties (
    code TEXT PRIMARY KEY CHECK (char_length(code) = 6),
    max_members INTEGER NOT NULL CHECK (max_members BETWEEN 2 AND 10),
    host_only_control BOOLEAN NOT NULL DEFAULT FALSE,
    state_json JSONB NOT NULL,
    created_at_ms BIGINT NOT NULL,
    touched_at_ms BIGINT NOT NULL,
    empty_since_ms BIGINT,
    expires_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_parties_expires_at
    ON parties (expires_at);

CREATE TABLE IF NOT EXISTS party_members (
    party_code TEXT NOT NULL REFERENCES parties(code) ON DELETE CASCADE,
    member_id TEXT NOT NULL,
    user_id TEXT NOT NULL,
    device_id TEXT NOT NULL,
    display_name TEXT NOT NULL,
    avatar_url TEXT,
    token_hash TEXT NOT NULL,
    is_host BOOLEAN NOT NULL DEFAULT FALSE,
    joined_at_ms BIGINT NOT NULL,
    last_seen_ms BIGINT NOT NULL,
    PRIMARY KEY (party_code, member_id),
    UNIQUE (party_code, device_id)
);

CREATE INDEX IF NOT EXISTS idx_party_members_token_hash
    ON party_members (party_code, token_hash);

CREATE TABLE IF NOT EXISTS idempotency_keys (
    cache_key TEXT PRIMARY KEY CHECK (char_length(cache_key) BETWEEN 1 AND 256),
    status_code SMALLINT NOT NULL,
    response_json JSONB NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_idempotency_keys_expires_at
    ON idempotency_keys (expires_at);
