use axum::http::HeaderMap;
use serde_json::Value;
use sqlx::{PgPool, Row};
use std::collections::HashMap;
use std::net::{IpAddr, SocketAddr};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tracing::warn;

#[derive(Debug, Clone)]
struct RateEntry {
    started: Instant,
    count: usize,
}

#[derive(Debug)]
pub struct IpRateLimiter {
    window: Duration,
    limit: usize,
    max_keys: usize,
    entries: Mutex<HashMap<String, RateEntry>>,
}

impl IpRateLimiter {
    pub fn new(window: Duration, limit: usize, max_keys: usize) -> Self {
        Self {
            window,
            limit,
            max_keys,
            entries: Mutex::new(HashMap::new()),
        }
    }

    pub fn allow(&self, ip: &str) -> bool {
        if self.limit == 0 {
            return false;
        }
        let now = Instant::now();
        let mut map = self.entries.lock().expect("rate limiter mutex poisoned");
        if self.max_keys > 0 && map.len() >= self.max_keys && !map.contains_key(ip) {
            map.retain(|_, v| now.duration_since(v.started) < self.window);
            if map.len() >= self.max_keys {
                return false;
            }
        }
        match map.get_mut(ip) {
            Some(entry) if now.duration_since(entry.started) < self.window => {
                if entry.count >= self.limit {
                    return false;
                }
                entry.count += 1;
                true
            }
            _ => {
                map.insert(
                    ip.to_string(),
                    RateEntry {
                        started: now,
                        count: 1,
                    },
                );
                true
            }
        }
    }
}

/// Parses the rightmost valid IP in `X-Forwarded-For`, preventing client header spoofing.
pub fn forwarded_client_ip(header: &str) -> Option<String> {
    for part in header.split(',').rev() {
        let candidate = part.trim();
        if candidate.is_empty() {
            continue;
        }
        let host = if let Ok(sa) = candidate.parse::<SocketAddr>() {
            sa.ip().to_string()
        } else if let Ok(ip) = candidate.parse::<IpAddr>() {
            ip.to_string()
        } else {
            return None;
        };
        return Some(host);
    }
    None
}

pub fn client_ip(headers: &HeaderMap, peer: Option<SocketAddr>, trust_proxy: bool) -> String {
    if trust_proxy {
        if let Some(xff) = headers.get("x-forwarded-for").and_then(|v| v.to_str().ok()) {
            if let Some(ip) = forwarded_client_ip(xff) {
                return ip;
            }
        }
    }
    peer.map(|p| p.ip().to_string())
        .unwrap_or_else(|| "unknown".to_string())
}

#[derive(Debug, Clone)]
pub struct CachedIdempotentResponse {
    pub status: u16,
    pub body: Value,
}

#[derive(Clone)]
pub enum IdempotencyStore {
    InMemory(Arc<Mutex<HashMap<String, (CachedIdempotentResponse, Instant)>>>),
    Postgres(PgPool),
}

impl IdempotencyStore {
    pub fn in_memory() -> Self {
        Self::InMemory(Arc::new(Mutex::new(HashMap::new())))
    }

    pub fn postgres(pool: PgPool) -> Self {
        Self::Postgres(pool)
    }

    pub async fn lookup(&self, key: &str) -> Option<CachedIdempotentResponse> {
        let clean = key.trim();
        if clean.is_empty() {
            return None;
        }
        match self {
            Self::InMemory(map) => {
                let now = Instant::now();
                let mut guard = map.lock().expect("idempotency mutex poisoned");
                if let Some((resp, expires_at)) = guard.get(clean) {
                    if now < *expires_at {
                        return Some(resp.clone());
                    }
                    guard.remove(clean);
                }
                None
            }
            Self::Postgres(pool) => {
                let row = match sqlx::query(
                    "SELECT status_code, response_json FROM idempotency_keys WHERE cache_key = $1 AND expires_at > NOW()",
                )
                .bind(clean)
                .fetch_optional(pool)
                .await
                {
                    Ok(opt) => opt?,
                    Err(err) => {
                        warn!(error = %err, "idempotency lookup failed in PostgreSQL; bypassing cache");
                        return None;
                    }
                };
                let status_code: i16 = match row.try_get("status_code") {
                    Ok(code) => code,
                    Err(err) => {
                        warn!(error = %err, "idempotency status_code decode failed");
                        return None;
                    }
                };
                let body: Value = match row.try_get("response_json") {
                    Ok(val) => val,
                    Err(err) => {
                        warn!(error = %err, "idempotency response_json decode failed");
                        return None;
                    }
                };
                Some(CachedIdempotentResponse {
                    status: status_code as u16,
                    body,
                })
            }
        }
    }

    pub async fn try_save(
        &self,
        key: &str,
        status: u16,
        body: &Value,
        ttl: Duration,
    ) -> Result<(), sqlx::Error> {
        let clean = key.trim();
        if clean.is_empty() || clean.len() > 256 {
            return Ok(());
        }
        match self {
            Self::InMemory(map) => {
                let now = Instant::now();
                let mut guard = map.lock().expect("idempotency mutex poisoned");
                if guard.len() >= 4096 {
                    guard.retain(|_, (_, exp)| now < *exp);
                    if guard.len() >= 4096 {
                        if let Some(first) = guard.keys().next().cloned() {
                            guard.remove(&first);
                        }
                    }
                }
                guard.insert(
                    clean.to_string(),
                    (
                        CachedIdempotentResponse {
                            status,
                            body: body.clone(),
                        },
                        now + ttl,
                    ),
                );
                Ok(())
            }
            Self::Postgres(pool) => {
                let ttl_secs = ttl.as_secs().max(60) as f64;
                sqlx::query(
                    "INSERT INTO idempotency_keys (cache_key, status_code, response_json, expires_at)
                     VALUES ($1, $2, $3, NOW() + ($4 * INTERVAL '1 second'))
                     ON CONFLICT (cache_key) DO NOTHING",
                )
                .bind(clean)
                .bind(status as i16)
                .bind(body)
                .bind(ttl_secs)
                .execute(pool)
                .await?;
                Ok(())
            }
        }
    }

    pub async fn save(&self, key: &str, status: u16, body: &Value, ttl: Duration) {
        if let Err(err) = self.try_save(key, status, body, ttl).await {
            warn!(error = %err, "failed to persist idempotency response in PostgreSQL");
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn forwarded_ip_takes_rightmost_valid_entry() {
        assert_eq!(
            forwarded_client_ip("1.2.3.4, 203.0.113.9"),
            Some("203.0.113.9".into())
        );
        assert_eq!(
            forwarded_client_ip("spoof, 198.51.100.7"),
            Some("198.51.100.7".into())
        );
        assert_eq!(forwarded_client_ip("198.51.100.7, notanip"), None);
    }

    #[test]
    fn rate_limiter_enforces_limit_and_evicts_expired() {
        let limiter = IpRateLimiter::new(Duration::from_secs(60), 2, 1);
        assert!(limiter.allow("203.0.113.10"));
        assert!(limiter.allow("203.0.113.10"));
        assert!(!limiter.allow("203.0.113.10"));
        // Table is full at 1 key; active entry must block new IP
        assert!(!limiter.allow("203.0.113.11"));
    }
}
