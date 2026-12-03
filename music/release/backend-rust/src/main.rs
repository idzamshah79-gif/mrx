use mrx_music_backend::config::AppConfig;
use mrx_music_backend::db::init_database_graceful;
use mrx_music_backend::routes::{build_router, spawn_background_tasks, AppState};
use std::net::SocketAddr;
use std::sync::atomic::AtomicBool;
use std::sync::Arc;
use tracing::info;
use tracing_subscriber::EnvFilter;

#[tokio::main]
async fn main() {
    let env_filter = EnvFilter::try_from_default_env()
        .unwrap_or_else(|_| EnvFilter::new("mrx_music_backend=info,tower_http=info"));
    tracing_subscriber::fmt()
        .with_env_filter(env_filter)
        .json()
        .init();

    let cfg = AppConfig::from_env();
    let (pg_pool, db_ready) = match init_database_graceful(&cfg).await {
        Some(handle) => (Some(handle.pool), handle.migrations_ready),
        None => {
            if cfg.database_url.is_none() {
                tracing::warn!(
                    "DATABASE_URL is not set; running with ephemeral in-memory storage (set DATABASE_URL to enable Neon/PostgreSQL persistence)"
                );
            }
            (None, Arc::new(AtomicBool::new(cfg.database_url.is_none())))
        }
    };

    let port = cfg.port;
    let backend_id = cfg.backend_id.clone();
    let backend_role = cfg.backend_role.clone();
    let backend_version = cfg.backend_version.clone();

    let mut state = AppState::new(cfg, pg_pool);
    state.set_db_ready(db_ready);
    spawn_background_tasks(state.clone());

    let app = build_router(state);
    let addr = SocketAddr::from(([0, 0, 0, 0], port));
    let listener = tokio::net::TcpListener::bind(addr)
        .await
        .expect("failed to bind TCP listener");

    info!(
        addr = %addr,
        backend_id = %backend_id,
        role = %backend_role,
        version = %backend_version,
        "MRX Music Rust backend listening"
    );

    axum::serve(
        listener,
        app.into_make_service_with_connect_info::<SocketAddr>(),
    )
    .with_graceful_shutdown(shutdown_signal())
    .await
    .expect("server exited with error");
}

async fn shutdown_signal() {
    let ctrl_c = async {
        let _ = tokio::signal::ctrl_c().await;
    };

    #[cfg(unix)]
    let terminate = async {
        if let Ok(mut sig) =
            tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate())
        {
            sig.recv().await;
        }
    };

    #[cfg(not(unix))]
    let terminate = std::future::pending::<()>();

    tokio::select! {
        _ = ctrl_c => {},
        _ = terminate => {},
    }
    info!("shutdown signal received, draining server");
}
