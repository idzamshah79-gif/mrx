use crate::config::AppConfig;
use sqlx::postgres::{PgConnectOptions, PgPoolOptions};
use sqlx::PgPool;
use std::str::FromStr;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tracing::{error, info, warn};

/// Builds SQLx PostgreSQL connection options without logging the connection string.
pub fn build_connect_options(
    database_url: &str,
    statement_cache_capacity: usize,
) -> Result<PgConnectOptions, &'static str> {
    let trimmed = database_url.trim();
    let parsed = url::Url::parse(trimmed).map_err(|_| "invalid DATABASE_URL format")?;
    if !matches!(parsed.scheme(), "postgres" | "postgresql") || parsed.host_str().is_none() {
        return Err("invalid DATABASE_URL format");
    }
    let opts = PgConnectOptions::from_str(trimmed).map_err(|_| "invalid DATABASE_URL format")?;
    Ok(opts.statement_cache_capacity(statement_cache_capacity))
}

/// Builds conservative PgPoolOptions suitable for Render + serverless PostgreSQL (e.g., Neon).
pub fn build_pg_pool_options(cfg: &AppConfig) -> PgPoolOptions {
    PgPoolOptions::new()
        .max_connections(cfg.db_max_connections)
        .min_connections(cfg.db_min_connections.min(cfg.db_max_connections))
        .acquire_timeout(Duration::from_secs(cfg.db_connect_timeout_sec))
        .idle_timeout(Some(Duration::from_secs(cfg.db_idle_timeout_sec)))
        .max_lifetime(Some(Duration::from_secs(cfg.db_max_lifetime_sec)))
        .test_before_acquire(true)
}

pub struct DatabaseHandle {
    pub pool: PgPool,
    pub migrations_ready: Arc<AtomicBool>,
}

/// Initializes PostgreSQL pooling and runs migrations gracefully without panicking on transient DB outages.
pub async fn init_database_graceful(cfg: &AppConfig) -> Option<DatabaseHandle> {
    let url = cfg.database_url.as_deref()?;

    info!(
        backend_id = %cfg.backend_id,
        role = %cfg.backend_role,
        max_connections = cfg.db_max_connections,
        min_connections = cfg.db_min_connections,
        pooled_mode = cfg.db_pooled_mode,
        statement_cache_capacity = cfg.db_statement_cache_capacity,
        "configuring PostgreSQL database pool"
    );

    let connect_opts = match build_connect_options(url, cfg.db_statement_cache_capacity) {
        Ok(opts) => opts,
        Err(reason) => {
            error!(reason = %reason, "failed to parse DATABASE_URL; starting without active DB pool");
            return None;
        }
    };

    let pool = build_pg_pool_options(cfg).connect_lazy_with(connect_opts);
    let migrations_ready = Arc::new(AtomicBool::new(false));

    let backoffs = [
        Duration::from_secs(1),
        Duration::from_secs(2),
        Duration::from_secs(4),
    ];
    for (idx, delay) in backoffs.iter().enumerate() {
        match sqlx::migrate!("./migrations").run(&pool).await {
            Ok(()) => {
                migrations_ready.store(true, Ordering::Release);
                info!("PostgreSQL migrations verified successfully");
                return Some(DatabaseHandle {
                    pool,
                    migrations_ready,
                });
            }
            Err(err) => {
                warn!(
                    attempt = idx + 1,
                    error = %err,
                    "PostgreSQL startup connect/migrate attempt failed"
                );
                if idx + 1 < backoffs.len() {
                    tokio::time::sleep(*delay).await;
                }
            }
        }
    }

    error!(
        "PostgreSQL unavailable after startup retries; starting HTTP listener in degraded mode with background migration retry"
    );
    let retry_pool = pool.clone();
    let retry_ready = Arc::clone(&migrations_ready);
    tokio::spawn(async move {
        let mut interval = tokio::time::interval(Duration::from_secs(15));
        loop {
            interval.tick().await;
            if retry_ready.load(Ordering::Acquire) {
                break;
            }
            match sqlx::migrate!("./migrations").run(&retry_pool).await {
                Ok(()) => {
                    retry_ready.store(true, Ordering::Release);
                    info!("PostgreSQL recovered and migrations completed");
                    break;
                }
                Err(err) => {
                    warn!(error = %err, "PostgreSQL background migration retry failed");
                }
            }
        }
    });

    Some(DatabaseHandle {
        pool,
        migrations_ready,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_malformed_database_url_without_leaking_credentials() {
        for bad in [
            "not-a-valid-pg-uri://secret-pass",
            "http://user:secret-pass@example.com/db",
            "postgresql://user:secret-pass@:notaport/db",
        ] {
            let err = build_connect_options(bad, 0).expect_err("invalid URI should fail");
            assert_eq!(err, "invalid DATABASE_URL format");
            assert!(!err.contains("secret-pass"));
        }
    }

    #[tokio::test]
    async fn builds_lazy_pool_without_panicking_when_database_is_unreachable() {
        let mut cfg = AppConfig::from_env();
        cfg.database_url =
            Some("postgresql://user:pass@127.0.0.1:59999/nonexistent?sslmode=disable".into());
        cfg.db_connect_timeout_sec = 1;
        let opts = build_connect_options(cfg.database_url.as_deref().unwrap(), 0).unwrap();
        let _pool = build_pg_pool_options(&cfg).connect_lazy_with(opts);
    }
}
