-- MRX Music PostgreSQL Schema — Migration 0002
-- Strictly additive & idempotent; never drops, alters destructively, or resets existing records.

-- Track monotonic party snapshot version to reject out-of-order stale snapshot writes.
ALTER TABLE parties
    ADD COLUMN IF NOT EXISTS snapshot_seq BIGINT NOT NULL DEFAULT 0;

-- Supporting covering index for bounded leaderboard streak aggregation.
CREATE INDEX IF NOT EXISTS idx_streak_days_secs_client_date
    ON streak_days (listened_seconds, client_id, activity_date);
