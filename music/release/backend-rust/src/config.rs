use std::env;
use url::Url;

const DEFAULT_ALLOWED_ORIGINS: &str = "https://elfie-3harvard.com,https://www.elfie-3harvard.com,https://mrx-music.vercel.app,https://web-idzamshah79-7915s-projects.vercel.app,http://localhost:8000";
pub const OFFICIAL_RELEASES_PAGE: &str = "https://github.com/idzamshah79-gif/mrx/releases";

#[derive(Debug, Clone)]
pub struct AppConfig {
    pub port: u16,
    pub backend_id: String,
    pub backend_role: String,
    pub backend_version: String,

    pub database_url: Option<String>,
    pub db_max_connections: u32,
    pub db_min_connections: u32,
    pub db_connect_timeout_sec: u64,
    pub db_idle_timeout_sec: u64,
    pub db_max_lifetime_sec: u64,
    pub db_pooled_mode: bool,
    pub db_statement_cache_capacity: usize,
    pub request_timeout_sec: u64,

    pub max_members: usize,
    pub state_heartbeat_ms: u64,
    pub play_lead_ms: i64,
    pub disconnect_grace_ms: i64,
    pub empty_party_ttl_ms: i64,
    pub party_max_age_ms: i64,
    pub control_rate_per_sec: f64,
    pub frame_rate_per_sec: f64,
    pub max_upcoming_queue: usize,
    pub max_queue_length: usize,
    pub max_parties: usize,
    pub create_rate_per_minute: usize,
    pub rate_limit_max_entries: usize,
    pub request_max_bytes: usize,
    pub websocket_max_bytes: usize,
    pub connection_idle_ms: u64,
    pub allowed_origins: Vec<String>,
    pub trust_proxy: bool,
    pub public_origin: String,

    pub presence_interval_sec: i32,
    pub presence_grace_sec: i64,
    pub presence_max_entries: usize,
    pub presence_pings_per_minute: usize,
    pub presence_rate_limit_max_ips: usize,

    pub streak_threshold_sec: i32,
    pub streak_daily_goal_sec: i32,

    pub app_package_id: String,
    pub app_version_name: String,
    pub app_version_code: i32,
    pub app_min_version_code: i32,
    pub app_release_notes: String,
    pub app_apk_url: String,
    pub app_apk_size: i64,
    pub app_apk_sha256: String,
    pub app_channel: String,
    pub app_required: bool,
}

impl Default for AppConfig {
    fn default() -> Self {
        Self::from_env()
    }
}

impl AppConfig {
    pub fn from_env() -> Self {
        let max_upcoming = env_usize("JAM_MAX_UPCOMING_QUEUE", 25);
        let database_url = env_opt_string("DATABASE_URL");
        let db_max_connections = env_u32("MRX_DB_MAX_CONNECTIONS", 5).clamp(1, 50);
        let db_min_connections = env_u32("MRX_DB_MIN_CONNECTIONS", 0).min(db_max_connections);
        let db_pooled_mode = env_bool(
            "MRX_DB_POOLED",
            database_url
                .as_deref()
                .is_some_and(is_neon_pooled_url),
        );
        let default_stmt_cache = if db_pooled_mode { 0 } else { 100 };
        let db_statement_cache_capacity =
            env_usize("MRX_DB_STATEMENT_CACHE_CAPACITY", default_stmt_cache);
        Self {
            port: env_u16("PORT", 8000),
            backend_id: env_string("MRX_BACKEND_ID", "render-rust-testing"),
            backend_role: env_string("MRX_BACKEND_ROLE", "render-only"),
            backend_version: env_string("MRX_BACKEND_VERSION", env!("CARGO_PKG_VERSION")),
            database_url,
            db_max_connections,
            db_min_connections,
            db_connect_timeout_sec: env_u64("MRX_DB_CONNECT_TIMEOUT_SEC", 15).clamp(1, 60),
            db_idle_timeout_sec: env_u64("MRX_DB_IDLE_TIMEOUT_SEC", 180).clamp(10, 3600),
            db_max_lifetime_sec: env_u64("MRX_DB_MAX_LIFETIME_SEC", 1800).clamp(60, 7200),
            db_pooled_mode,
            db_statement_cache_capacity,
            request_timeout_sec: env_u64("MRX_REQUEST_TIMEOUT_SEC", 30).clamp(5, 300),

            max_members: env_usize("JAM_MAX_MEMBERS", 5),
            state_heartbeat_ms: env_u64("JAM_STATE_HEARTBEAT_MS", 5000),
            play_lead_ms: env_i64("JAM_PLAY_LEAD_MS", 350),
            disconnect_grace_ms: env_i64("JAM_DISCONNECT_GRACE_MS", 45_000),
            empty_party_ttl_ms: env_i64("JAM_EMPTY_PARTY_TTL_MS", 120_000),
            party_max_age_ms: env_i64("JAM_PARTY_MAX_AGE_MS", 12 * 60 * 60 * 1000),
            control_rate_per_sec: env_usize("JAM_CONTROL_RATE_PER_SECOND", 25) as f64,
            frame_rate_per_sec: env_usize("JAM_FRAME_RATE_PER_SECOND", 30) as f64,
            max_upcoming_queue: max_upcoming,
            max_queue_length: env_usize("JAM_MAX_QUEUE_LENGTH", 1 + max_upcoming),
            max_parties: env_usize("JAM_MAX_PARTIES", 50),
            create_rate_per_minute: env_usize("JAM_CREATE_RATE_PER_MINUTE", 2),
            rate_limit_max_entries: env_usize("JAM_RATE_LIMIT_MAX_ENTRIES", 10_000),
            request_max_bytes: env_usize("JAM_REQUEST_MAX_BYTES", 16 * 1024),
            websocket_max_bytes: env_usize("JAM_WEBSOCKET_MAX_BYTES", 16 * 1024),
            connection_idle_ms: env_u64("JAM_CONNECTION_IDLE_MS", 15 * 60 * 1000),
            allowed_origins: env_csv("JAM_ALLOWED_ORIGINS", DEFAULT_ALLOWED_ORIGINS),
            trust_proxy: env_bool("JAM_TRUST_PROXY", false),
            public_origin: env_origin("JAM_PUBLIC_ORIGIN"),

            presence_interval_sec: env_i32("JAM_PRESENCE_INTERVAL_SEC", 300),
            presence_grace_sec: env_i64("JAM_PRESENCE_GRACE_SEC", 90),
            presence_max_entries: env_usize("JAM_PRESENCE_MAX_ENTRIES", 200_000),
            presence_pings_per_minute: env_usize("JAM_PRESENCE_PINGS_PER_MINUTE", 20),
            presence_rate_limit_max_ips: env_usize("JAM_PRESENCE_RATE_LIMIT_MAX_IPS", 100_000),

            streak_threshold_sec: env_i32("MRX_STREAK_THRESHOLD_SEC", 60),
            streak_daily_goal_sec: env_i32("MRX_STREAK_DAILY_GOAL_SEC", 900),

            app_package_id: "com.mrx.music".to_string(),
            app_version_name: env_string("MRX_APP_VERSION_NAME", "1.10.1"),
            app_version_code: env_i32("MRX_APP_VERSION_CODE", 43),
            app_min_version_code: env_i32("MRX_APP_MIN_VERSION_CODE", 1),
            app_release_notes: env_string(
                "MRX_APP_RELEASE_NOTES",
                "MRX Music v1.10.1 with Liquid Glass UI, Poster Studio, Guitar Chords, Listening Streak, and Cache Manager.",
            ),
            app_apk_url: env_string("MRX_APP_APK_URL", ""),
            app_apk_size: env_i64("MRX_APP_APK_SIZE", 0),
            app_apk_sha256: env_string("MRX_APP_APK_SHA256", ""),
            app_channel: env_string("MRX_APP_CHANNEL", "stable"),
            app_required: env_bool("MRX_APP_REQUIRED", false),
        }
    }

    pub fn is_allowed_origin(&self, origin: &str) -> bool {
        if origin.is_empty() {
            return false;
        }
        self.allowed_origins.iter().any(|allowed| allowed == origin)
    }
}

pub fn is_neon_pooled_url(raw: &str) -> bool {
    let Ok(parsed) = Url::parse(raw.trim()) else {
        return false;
    };
    let pooled_host = parsed
        .host_str()
        .is_some_and(|h| h.to_ascii_lowercase().contains("-pooler"));
    let pooled_query = parsed
        .query()
        .is_some_and(|q| q.to_ascii_lowercase().contains("pgbouncer=true"));
    pooled_host || pooled_query
}

pub fn sanitize_origin(raw: &str) -> String {
    let trimmed = raw.trim().trim_end_matches('/');
    if trimmed.is_empty() {
        return String::new();
    }
    let Ok(parsed) = Url::parse(trimmed) else {
        return String::new();
    };
    let scheme_ok = parsed.scheme() == "http" || parsed.scheme() == "https";
    let has_host = parsed.host_str().is_some_and(|h| !h.is_empty());
    let path_empty = parsed.path().is_empty() || parsed.path() == "/";
    let no_extras =
        parsed.query().is_none() && parsed.fragment().is_none() && parsed.username().is_empty();
    if !scheme_ok || !has_host || !path_empty || !no_extras {
        return String::new();
    }
    trimmed.to_string()
}

pub fn sanitize_official_release_url(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let Ok(parsed) = Url::parse(trimmed) else {
        return String::new();
    };
    if parsed.scheme() != "https" {
        return String::new();
    }
    if !parsed
        .host_str()
        .is_some_and(|h| h.eq_ignore_ascii_case("github.com"))
    {
        return String::new();
    }
    if !parsed.path().starts_with("/idzamshah79-gif/mrx/releases/") {
        return String::new();
    }
    parsed.to_string()
}

fn env_opt_string(key: &str) -> Option<String> {
    env::var(key)
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
}

fn env_string(key: &str, fallback: &str) -> String {
    env_opt_string(key).unwrap_or_else(|| fallback.to_string())
}

fn env_origin(key: &str) -> String {
    env_opt_string(key)
        .map(|v| sanitize_origin(&v))
        .unwrap_or_default()
}

fn env_csv(key: &str, fallback: &str) -> Vec<String> {
    let raw = env_opt_string(key).unwrap_or_else(|| fallback.to_string());
    raw.split(',')
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToString::to_string)
        .collect()
}

fn env_bool(key: &str, fallback: bool) -> bool {
    let Some(raw) = env_opt_string(key) else {
        return fallback;
    };
    match raw.to_ascii_lowercase().as_str() {
        "1" | "t" | "true" => true,
        "0" | "f" | "false" => false,
        _ => fallback,
    }
}

fn env_u16(key: &str, fallback: u16) -> u16 {
    env_opt_string(key)
        .and_then(|v| v.parse().ok())
        .unwrap_or(fallback)
}

fn env_u32(key: &str, fallback: u32) -> u32 {
    env_opt_string(key)
        .and_then(|v| v.parse().ok())
        .unwrap_or(fallback)
}

fn env_u64(key: &str, fallback: u64) -> u64 {
    env_opt_string(key)
        .and_then(|v| v.parse().ok())
        .unwrap_or(fallback)
}

fn env_i32(key: &str, fallback: i32) -> i32 {
    env_opt_string(key)
        .and_then(|v| v.parse().ok())
        .unwrap_or(fallback)
}

fn env_i64(key: &str, fallback: i64) -> i64 {
    env_opt_string(key)
        .and_then(|v| v.parse().ok())
        .unwrap_or(fallback)
}

fn env_usize(key: &str, fallback: usize) -> usize {
    env_opt_string(key)
        .and_then(|v| v.parse().ok())
        .unwrap_or(fallback)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn origin_sanitization_matches_go_contract() {
        assert_eq!(
            sanitize_origin(" https://party.example.com/ "),
            "https://party.example.com"
        );
        assert_eq!(sanitize_origin("party.example.com"), "");
        assert_eq!(sanitize_origin("https://party.example.com/invite"), "");
        assert_eq!(sanitize_origin("https://party.example.com?a=b"), "");
        assert_eq!(sanitize_origin("https://party.example.com#frag"), "");
        assert_eq!(sanitize_origin("https://user@party.example.com"), "");
        assert_eq!(sanitize_origin(""), "");
    }

    #[test]
    fn official_release_allowlist_blocks_untrusted_hosts() {
        assert_eq!(
            sanitize_official_release_url("https://evil.example.com/app.apk"),
            ""
        );
        assert_eq!(
            sanitize_official_release_url(
                "http://github.com/idzamshah79-gif/mrx/releases/download/v1.10.1/app.apk"
            ),
            ""
        );
        assert_eq!(
            sanitize_official_release_url(
                "https://github.com/idzamshah79-gif/mrx/releases/download/v1.10.1/MrxMusic-v1.10.1.apk"
            ),
            "https://github.com/idzamshah79-gif/mrx/releases/download/v1.10.1/MrxMusic-v1.10.1.apk"
        );
    }

    #[test]
    fn detects_neon_pooled_urls_and_sets_conservative_pool_defaults() {
        assert!(is_neon_pooled_url(
            "postgresql://user:pass@ep-cool-mode-123-pooler.ap-southeast-1.aws.neon.tech/neondb?sslmode=require"
        ));
        assert!(is_neon_pooled_url(
            "postgresql://user:pass@db.example.com/neondb?pgbouncer=true"
        ));
        assert!(!is_neon_pooled_url(
            "postgresql://user:pass@ep-cool-mode-123.ap-southeast-1.aws.neon.tech/neondb?sslmode=require"
        ));

        let cfg = AppConfig::from_env();
        assert!(cfg.db_max_connections <= 10);
        assert_eq!(cfg.db_min_connections, 0);
        assert!(cfg.db_connect_timeout_sec >= 8);
        assert_eq!(cfg.db_idle_timeout_sec, 180);
        assert_eq!(cfg.db_max_lifetime_sec, 1800);
    }
}
