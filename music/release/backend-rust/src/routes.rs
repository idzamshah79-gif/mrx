use crate::app_release::AppReleaseInfo;
use crate::clock;
use crate::codes;
use crate::config::AppConfig;
use crate::hub::{Hub, OutboundFrame};
use crate::party::{PartyError, PartyStore, Track};
use crate::presence::{is_valid_uuid, render_live_badge_svg, Platform, PresenceTracker};
use crate::protocol::{
    is_host_only_restricted_action, JoinRequest, ACTION_KICK, ACTION_NEXT, ACTION_PAUSE,
    ACTION_PLAY, ACTION_PREVIOUS, ACTION_QUEUE_ADD, ACTION_QUEUE_CLEAR, ACTION_QUEUE_MOVE,
    ACTION_QUEUE_REMOVE, ACTION_SEEK, ACTION_SET_AUTOPLAY, ACTION_SET_HOST_ONLY_CONTROL,
    ACTION_SET_MAX_MEMBERS, ACTION_SET_QUEUE, ACTION_SET_TRACK, FRAME_ACTIVITY, FRAME_BYE,
    FRAME_CONTROL, FRAME_ERROR, FRAME_MEMBERS, FRAME_PING, FRAME_PONG, FRAME_QUEUE, FRAME_REPORT,
    FRAME_STATE, FRAME_SYNC, FRAME_SYNC_QUEUE, FRAME_WELCOME,
};
use crate::rate_limit::{client_ip, IdempotencyStore, IpRateLimiter};
use crate::streak::{CheckInRequest, StreakError, StreakStore};
use axum::body::Bytes;
use axum::extract::ws::{Message, WebSocket, WebSocketUpgrade};
use axum::extract::{ConnectInfo, DefaultBodyLimit, Extension, Path, Query, Request, State};
use axum::http::{header, HeaderMap, HeaderName, HeaderValue, Method, StatusCode};
use axum::middleware::{self, Next};
use axum::response::{Html, IntoResponse, Redirect, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use futures_util::{SinkExt, StreamExt};
use percent_encoding::{utf8_percent_encode, NON_ALPHANUMERIC};
use serde::de::DeserializeOwned;
use serde::Deserialize;
use serde_json::{json, Value};
use sqlx::PgPool;
use std::collections::HashSet;
use std::net::SocketAddr;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, RwLock};
use std::time::Duration;
use tower_http::timeout::TimeoutLayer;
use tower_http::trace::TraceLayer;
use tracing::{info, warn};
use uuid::Uuid;

const SOCKET_PROTOCOL: &str = "mrxmusic.v1";
const SOCKET_TOKEN_PREFIX: &str = "mrxmusic.token.";
static X_REQUEST_ID: HeaderName = HeaderName::from_static("x-request-id");

#[derive(Clone, Debug)]
pub struct RequestId(pub String);

#[derive(Clone)]
pub struct AppState {
    pub cfg: Arc<AppConfig>,
    pub allowed_origins: Arc<RwLock<Vec<String>>>,
    pub public_origin_override: Arc<RwLock<Option<String>>>,
    pub trust_proxy_override: Arc<RwLock<Option<bool>>>,
    pub pg_pool: Option<PgPool>,
    pub db_ready: Arc<AtomicBool>,
    pub party_store: PartyStore,
    pub streak_store: StreakStore,
    pub hub: Arc<Hub>,
    pub presence_tracker: Arc<PresenceTracker>,
    pub create_limiter: Arc<IpRateLimiter>,
    pub presence_limiter: Arc<IpRateLimiter>,
    pub streak_limiter: Arc<IpRateLimiter>,
    pub idempotency: IdempotencyStore,
    pub next_conn_id: Arc<AtomicU64>,
}

impl AppState {
    pub fn new(cfg: AppConfig, pg_pool: Option<PgPool>) -> Self {
        let allowed_origins = Arc::new(RwLock::new(cfg.allowed_origins.clone()));
        let party_store = match &pg_pool {
            Some(pool) => PartyStore::new_postgres(pool.clone()),
            None => PartyStore::new_in_memory(),
        };
        let streak_store = match &pg_pool {
            Some(pool) => StreakStore::new_postgres(
                pool.clone(),
                cfg.streak_threshold_sec,
                cfg.streak_daily_goal_sec,
            ),
            None => StreakStore::new_in_memory(cfg.streak_threshold_sec, cfg.streak_daily_goal_sec),
        };
        let idempotency = match &pg_pool {
            Some(pool) => IdempotencyStore::postgres(pool.clone()),
            None => IdempotencyStore::in_memory(),
        };
        let presence_window_ms = (cfg.presence_interval_sec as i64 + cfg.presence_grace_sec) * 1000;

        Self {
            create_limiter: Arc::new(IpRateLimiter::new(
                Duration::from_secs(60),
                cfg.create_rate_per_minute,
                cfg.rate_limit_max_entries,
            )),
            presence_limiter: Arc::new(IpRateLimiter::new(
                Duration::from_secs(60),
                cfg.presence_pings_per_minute,
                cfg.presence_rate_limit_max_ips,
            )),
            streak_limiter: Arc::new(IpRateLimiter::new(
                Duration::from_secs(60),
                60,
                cfg.rate_limit_max_entries,
            )),
            presence_tracker: Arc::new(PresenceTracker::new(
                presence_window_ms,
                cfg.presence_max_entries,
            )),
            allowed_origins,
            public_origin_override: Arc::new(RwLock::new(None)),
            trust_proxy_override: Arc::new(RwLock::new(None)),
            cfg: Arc::new(cfg),
            db_ready: Arc::new(AtomicBool::new(true)),
            pg_pool,
            party_store,
            streak_store,
            hub: Arc::new(Hub::new()),
            idempotency,
            next_conn_id: Arc::new(AtomicU64::new(1)),
        }
    }

    pub fn set_db_ready(&mut self, ready: Arc<AtomicBool>) {
        self.db_ready = ready;
    }

    pub fn is_allowed_origin(&self, origin: &str) -> bool {
        if origin.is_empty() {
            return false;
        }
        self.allowed_origins
            .read()
            .expect("allowed_origins rwlock poisoned")
            .iter()
            .any(|allowed| allowed == origin)
    }

    pub fn set_allowed_origins_for_test(&self, origins: Vec<String>) {
        *self
            .allowed_origins
            .write()
            .expect("allowed_origins rwlock poisoned") = origins;
    }

    fn effective_trust_proxy(&self) -> bool {
        self.trust_proxy_override
            .read()
            .expect("trust_proxy rwlock poisoned")
            .unwrap_or(self.cfg.trust_proxy)
    }

    fn effective_public_origin(&self) -> String {
        self.public_origin_override
            .read()
            .expect("public_origin rwlock poisoned")
            .clone()
            .unwrap_or_else(|| self.cfg.public_origin.clone())
    }
}

pub fn build_router(state: AppState) -> Router {
    let body_cap = state.cfg.request_max_bytes.saturating_mul(4).max(64 * 1024);
    let timeout_dur = Duration::from_secs(state.cfg.request_timeout_sec);
    let trace_layer = TraceLayer::new_for_http().make_span_with(|req: &Request| {
        let req_id = req
            .extensions()
            .get::<RequestId>()
            .map(|r| r.0.as_str())
            .unwrap_or("-");
        // Record only method, normalized path, and correlation ID; never log query params or auth headers.
        tracing::info_span!(
            "http_request",
            method = %req.method(),
            path = %req.uri().path(),
            request_id = %req_id
        )
    });

    Router::new()
        .route("/", get(handle_root))
        .route("/healthz", get(handle_healthz))
        .route("/api/time", get(handle_time))
        .route("/api/parties", post(handle_create_party))
        .route("/api/parties/:code/join", post(handle_join_party))
        .route("/api/parties/:code/preview", get(handle_preview_party))
        .route("/api/parties/:code", get(handle_get_party))
        .route("/api/parties/:code/leave", post(handle_leave_party))
        .route("/api/v1/streak", get(handle_streak_summary))
        .route("/api/v1/streak/history", get(handle_streak_history))
        .route("/api/v1/streak/check-in", post(handle_streak_check_in))
        .route("/api/v1/streak/leaderboard", get(handle_streak_leaderboard))
        .route("/api/v1/app/version", get(handle_app_version))
        .route("/api/v1/app/releases", get(handle_app_releases))
        .route("/api/v1/app/download", get(handle_app_download))
        .route("/api/presence", post(handle_presence))
        .route("/api/stats/live", get(handle_live_stats))
        .route("/api/stats/live/badge.svg", get(handle_live_badge))
        .route("/invite/:code", get(handle_invite_landing))
        .route("/ws/parties/:code", get(handle_websocket))
        .layer(DefaultBodyLimit::max(body_cap))
        .layer(middleware::from_fn_with_state(
            state.clone(),
            cors_middleware,
        ))
        .layer(TimeoutLayer::with_status_code(
            StatusCode::REQUEST_TIMEOUT,
            timeout_dur,
        ))
        .layer(trace_layer)
        .layer(middleware::from_fn(request_id_middleware))
        .with_state(state)
}

fn sanitize_incoming_request_id(headers: &HeaderMap) -> String {
    if let Some(raw) = headers.get(&X_REQUEST_ID).and_then(|v| v.to_str().ok()) {
        let trimmed = raw.trim();
        if !trimmed.is_empty()
            && trimmed.len() <= 64
            && trimmed
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.'))
        {
            return trimmed.to_string();
        }
    }
    Uuid::new_v4().to_string()
}

async fn request_id_middleware(mut req: Request, next: Next) -> Response {
    let req_id = sanitize_incoming_request_id(req.headers());
    req.extensions_mut().insert(RequestId(req_id.clone()));
    let mut res = next.run(req).await;
    if let Ok(val) = HeaderValue::from_str(&req_id) {
        res.headers_mut().insert(X_REQUEST_ID.clone(), val);
    }
    res
}

pub fn spawn_background_tasks(state: AppState) {
    let sweeper_state = state.clone();
    tokio::spawn(async move {
        let mut interval = tokio::time::interval(Duration::from_secs(15));
        loop {
            interval.tick().await;
            sweeper_state.presence_tracker.sweep(clock::now_ms());
        }
    });

    let hb_state = state;
    tokio::spawn(async move {
        let ms = hb_state.cfg.state_heartbeat_ms.max(1000);
        let mut interval = tokio::time::interval(Duration::from_millis(ms));
        loop {
            interval.tick().await;
            heartbeat_pass(&hb_state).await;
        }
    });
}

async fn heartbeat_pass(state: &AppState) {
    let now = clock::now_ms();
    let all = state.party_store.all().await;
    let mut live_codes = HashSet::with_capacity(all.len());

    for party_arc in all {
        let code = {
            let p = party_arc.lock().await;
            p.code.clone()
        };
        live_codes.insert(code.clone());
        if state.hub.members_online(&code).is_empty() {
            continue;
        }
        let frame = {
            let p = party_arc.lock().await;
            state_frame(&p.playback)
        };
        state.hub.broadcast(&code, &frame, None);
    }

    let changed = state.party_store.sweep(now, &state.cfg).await;
    for party_arc in changed {
        let (code, frame) = {
            let p = party_arc.lock().await;
            (p.code.clone(), members_frame(&p))
        };
        state.hub.broadcast(&code, &frame, None);
    }

    for active_code in state.hub.active_codes() {
        if !live_codes.contains(&active_code) {
            state.hub.drop_party(&active_code);
        }
    }
}

async fn cors_middleware(State(state): State<AppState>, req: Request, next: Next) -> Response {
    let origin = req
        .headers()
        .get(header::ORIGIN)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("")
        .to_string();
    let allowed = !origin.is_empty() && state.is_allowed_origin(&origin);

    if req.method() == Method::OPTIONS {
        if !origin.is_empty() && !allowed {
            return (StatusCode::FORBIDDEN, "origin not allowed\n").into_response();
        }
        let mut res = StatusCode::NO_CONTENT.into_response();
        if allowed {
            apply_cors_headers(res.headers_mut(), &origin);
        }
        return res;
    }

    let mut res = next.run(req).await;
    if allowed
        && !res
            .headers()
            .contains_key(header::ACCESS_CONTROL_ALLOW_ORIGIN)
    {
        apply_cors_headers(res.headers_mut(), &origin);
    }
    res
}

fn apply_cors_headers(headers: &mut HeaderMap, origin: &str) {
    if let Ok(val) = HeaderValue::from_str(origin) {
        headers.insert(header::ACCESS_CONTROL_ALLOW_ORIGIN, val);
    }
    headers.insert(header::VARY, HeaderValue::from_static("Origin"));
    headers.insert(
        header::ACCESS_CONTROL_ALLOW_METHODS,
        HeaderValue::from_static("GET, POST, OPTIONS"),
    );
    headers.insert(
        header::ACCESS_CONTROL_ALLOW_HEADERS,
        HeaderValue::from_static("Content-Type, Authorization, X-Client-ID, Idempotency-Key"),
    );
}

fn json_error(status: StatusCode, err_code: &str, msg: &str) -> Response {
    (
        status,
        Json(json!({
            "error": err_code,
            "message": msg,
        })),
    )
        .into_response()
}

fn party_error_response(err: PartyError, req_id: &str) -> Response {
    let status = StatusCode::from_u16(err.status).unwrap_or(StatusCode::INTERNAL_SERVER_ERROR);
    if status == StatusCode::SERVICE_UNAVAILABLE && err.code == "db_error" {
        return (
            status,
            Json(json!({
                "error": "db_error",
                "message": "Service temporarily unavailable.",
                "requestId": req_id,
            })),
        )
            .into_response();
    }
    json_error(status, &err.code, &err.message)
}

fn parse_json_body<T: DeserializeOwned>(bytes: &Bytes, max_bytes: usize) -> Result<T, Response> {
    if bytes.len() > max_bytes {
        return Err(json_error(
            StatusCode::PAYLOAD_TOO_LARGE,
            "request_too_large",
            "Request body is too large.",
        ));
    }
    let mut de = serde_json::Deserializer::from_slice(bytes);
    let parsed = T::deserialize(&mut de).map_err(|_| {
        json_error(
            StatusCode::UNPROCESSABLE_ENTITY,
            "invalid_json",
            "Malformed JSON body.",
        )
    })?;
    if de.end().is_err() {
        return Err(json_error(
            StatusCode::UNPROCESSABLE_ENTITY,
            "invalid_json",
            "Request body must contain one JSON object.",
        ));
    }
    Ok(parsed)
}

fn parse_bearer_token(headers: &HeaderMap) -> String {
    let Some(raw) = headers
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
    else {
        return String::new();
    };
    let mut parts = raw.splitn(2, ' ');
    let Some(scheme) = parts.next() else {
        return String::new();
    };
    let Some(token) = parts.next() else {
        return String::new();
    };
    if scheme.eq_ignore_ascii_case("Bearer") {
        token.trim().to_string()
    } else {
        String::new()
    }
}

fn parse_socket_token(headers: &HeaderMap) -> String {
    let bearer = parse_bearer_token(headers);
    if !bearer.is_empty() {
        return bearer;
    }
    for value in headers.get_all(header::SEC_WEBSOCKET_PROTOCOL) {
        if let Ok(raw) = value.to_str() {
            for item in raw.split(',') {
                let candidate = item.trim();
                if let Some(tok) = candidate.strip_prefix(SOCKET_TOKEN_PREFIX) {
                    return tok.to_string();
                }
            }
        }
    }
    String::new()
}

fn idempotency_cache_key(method: &str, path: &str, headers: &HeaderMap) -> Option<String> {
    let raw = headers
        .get("idempotency-key")
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .filter(|s| !s.is_empty())?;
    let clipped: String = raw.chars().take(128).collect();
    Some(format!("{method}:{path}:{clipped}"))
}

async fn handle_root(State(state): State<AppState>) -> impl IntoResponse {
    let members = state.party_store.member_count().await;
    let parties = state.party_store.len().await;
    Json(json!({
        "service": "mrx-music-listen-together",
        "backend": "rust",
        "members": members,
        "parties": parties,
        "serverMs": clock::now_ms(),
    }))
}

async fn handle_healthz(State(state): State<AppState>) -> Response {
    let db_configured = state.pg_pool.is_some();
    let db_ping_ok = match &state.pg_pool {
        Some(pool) => match sqlx::query_scalar::<_, i32>("SELECT 1")
            .fetch_one(pool)
            .await
        {
            Ok(_) => true,
            Err(err) => {
                warn!(error = %err, "healthz database ping failed");
                false
            }
        },
        None => true,
    };
    let db_healthy = db_ping_ok && state.db_ready.load(Ordering::Acquire);

    let status = if db_healthy {
        StatusCode::OK
    } else {
        StatusCode::SERVICE_UNAVAILABLE
    };

    let mut res = (
        status,
        Json(json!({
            "ok": db_healthy,
            "status": if db_healthy { "ok" } else { "degraded" },
            "backend": "rust",
            "backendId": state.cfg.backend_id,
            "role": state.cfg.backend_role,
            "version": state.cfg.backend_version,
            "apiVersion": "v1",
            "databaseConfigured": db_configured,
            "databaseHealthy": db_healthy,
            "serverMs": clock::now_ms(),
        })),
    )
        .into_response();
    res.headers_mut()
        .insert(header::CACHE_CONTROL, HeaderValue::from_static("no-store"));
    res
}

async fn handle_time() -> impl IntoResponse {
    Json(json!({ "serverMs": clock::now_ms() }))
}

#[derive(Deserialize)]
struct PresenceBody {
    #[serde(default)]
    id: String,
    #[serde(default)]
    platform: String,
    open: Option<bool>,
}

async fn handle_presence(
    State(state): State<AppState>,
    connect_info: Option<ConnectInfo<SocketAddr>>,
    headers: HeaderMap,
    bytes: Bytes,
) -> Response {
    let ip = client_ip(
        &headers,
        connect_info.map(|c| c.0),
        state.effective_trust_proxy(),
    );
    if !state.presence_limiter.allow(&ip) {
        return json_error(
            StatusCode::TOO_MANY_REQUESTS,
            "rate_limited",
            "Too many presence pings from this address.",
        );
    }

    let body: PresenceBody = match parse_json_body(&bytes, state.cfg.request_max_bytes) {
        Ok(b) => b,
        Err(resp) => return resp,
    };
    if !is_valid_uuid(&body.id) {
        return json_error(
            StatusCode::UNPROCESSABLE_ENTITY,
            "invalid_id",
            "id must be a UUID.",
        );
    }
    let Some(platform) = Platform::parse(&body.platform) else {
        return json_error(
            StatusCode::UNPROCESSABLE_ENTITY,
            "invalid_platform",
            "platform must be android, pc or browser.",
        );
    };
    let Some(is_open) = body.open else {
        return json_error(
            StatusCode::UNPROCESSABLE_ENTITY,
            "invalid_open",
            "open must be true or false.",
        );
    };

    let origin = headers
        .get(header::ORIGIN)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("");
    let browser_mismatch = (platform == Platform::Browser) != !origin.is_empty();
    let origin_rejected = !origin.is_empty() && !state.is_allowed_origin(origin);
    if browser_mismatch || origin_rejected {
        return json_error(
            StatusCode::FORBIDDEN,
            "origin_not_allowed",
            "Presence is only accepted from the apps and the web player.",
        );
    }

    if is_open {
        state
            .presence_tracker
            .ping(&body.id, platform, clock::now_ms());
    } else {
        state.presence_tracker.close(&body.id);
    }

    (
        StatusCode::OK,
        Json(json!({ "intervalSec": state.cfg.presence_interval_sec })),
    )
        .into_response()
}

async fn handle_live_stats(State(state): State<AppState>) -> Response {
    let counts = state.presence_tracker.counts();
    let mut res = (StatusCode::OK, Json(counts)).into_response();
    res.headers_mut().insert(
        header::ACCESS_CONTROL_ALLOW_ORIGIN,
        HeaderValue::from_static("*"),
    );
    res.headers_mut().insert(
        header::CACHE_CONTROL,
        HeaderValue::from_static("public, max-age=15"),
    );
    res
}

async fn handle_live_badge(State(state): State<AppState>) -> Response {
    let counts = state.presence_tracker.counts();
    let svg = render_live_badge_svg(counts.online);
    let mut res = (StatusCode::OK, svg).into_response();
    let h = res.headers_mut();
    h.insert(
        header::ACCESS_CONTROL_ALLOW_ORIGIN,
        HeaderValue::from_static("*"),
    );
    h.insert(
        header::CONTENT_TYPE,
        HeaderValue::from_static("image/svg+xml;charset=utf-8"),
    );
    h.insert(
        header::CACHE_CONTROL,
        HeaderValue::from_static("no-cache, no-store, must-revalidate, max-age=0"),
    );
    res
}

async fn handle_create_party(
    State(state): State<AppState>,
    Extension(req_id): Extension<RequestId>,
    connect_info: Option<ConnectInfo<SocketAddr>>,
    headers: HeaderMap,
    bytes: Bytes,
) -> Response {
    if let Some(key) = idempotency_cache_key("POST", "/api/parties", &headers) {
        if let Some(cached) = state.idempotency.lookup(&key).await {
            let status = StatusCode::from_u16(cached.status).unwrap_or(StatusCode::CREATED);
            return (status, Json(cached.body)).into_response();
        }
    }

    let ip = client_ip(
        &headers,
        connect_info.map(|c| c.0),
        state.effective_trust_proxy(),
    );
    if !state.create_limiter.allow(&ip) {
        return json_error(
            StatusCode::TOO_MANY_REQUESTS,
            "create_rate_limited",
            "You can create up to two parties per minute. Please try again shortly.",
        );
    }

    let mut req: JoinRequest = match parse_json_body(&bytes, state.cfg.request_max_bytes) {
        Ok(r) => r,
        Err(resp) => return resp,
    };
    if let Err(msg) = req.validate_and_normalize() {
        return json_error(StatusCode::UNPROCESSABLE_ENTITY, "validation_error", &msg);
    }

    let max_members = req.max_members.unwrap_or(5) as usize;
    let party_arc = match state
        .party_store
        .create_with_limits(state.cfg.max_parties, max_members)
        .await
    {
        Ok(p) => p,
        Err(err) => return party_error_response(err, &req_id.0),
    };

    let (code, token, you_wire, party_wire, snapshot) = {
        let mut p = party_arc.lock().await;
        if let Some(autoplay) = req.autoplay_enabled {
            p.playback.autoplay_enabled = autoplay;
        }
        let m = match p.join(
            &req.user_id,
            &req.device_id,
            &req.display_name,
            req.avatar_url.clone(),
            "",
            state.cfg.control_rate_per_sec,
            state.cfg.frame_rate_per_sec,
        ) {
            Ok(m) => m,
            Err(err) => {
                let c = p.code.clone();
                drop(p);
                state.party_store.drop_party(&c).await;
                return party_error_response(err, &req_id.0);
            }
        };
        (
            p.code.clone(),
            m.token.clone(),
            m.to_wire(),
            p.to_wire(),
            p.clone(),
        )
    };

    if let Err(err) = state
        .party_store
        .persist_snapshot(&snapshot, &state.cfg)
        .await
    {
        state.party_store.drop_party(&code).await;
        return party_error_response(err, &req_id.0);
    }

    let payload = json!({
        "code": code,
        "token": token,
        "you": you_wire,
        "party": party_wire,
    });
    if let Some(key) = idempotency_cache_key("POST", "/api/parties", &headers) {
        state
            .idempotency
            .save(
                &key,
                StatusCode::CREATED.as_u16(),
                &payload,
                Duration::from_secs(300),
            )
            .await;
    }

    (StatusCode::CREATED, Json(payload)).into_response()
}

async fn handle_join_party(
    State(state): State<AppState>,
    Extension(req_id): Extension<RequestId>,
    Path(code): Path<String>,
    headers: HeaderMap,
    bytes: Bytes,
) -> Response {
    let path_str = format!("/api/parties/{code}/join");
    if let Some(key) = idempotency_cache_key("POST", &path_str, &headers) {
        if let Some(cached) = state.idempotency.lookup(&key).await {
            let status = StatusCode::from_u16(cached.status).unwrap_or(StatusCode::OK);
            return (status, Json(cached.body)).into_response();
        }
    }

    let mut req: JoinRequest = match parse_json_body(&bytes, state.cfg.request_max_bytes) {
        Ok(r) => r,
        Err(resp) => return resp,
    };
    if let Err(msg) = req.validate_and_normalize() {
        return json_error(StatusCode::UNPROCESSABLE_ENTITY, "validation_error", &msg);
    }

    let party_arc = match state.party_store.get(&code).await {
        Ok(p) => p,
        Err(err) => return party_error_response(err, &req_id.0),
    };

    let bearer = parse_bearer_token(&headers);
    let (p_code, token, you_wire, party_wire, snapshot, before_party) = {
        let mut p = party_arc.lock().await;
        if p.is_expired(
            clock::now_ms(),
            state.cfg.party_max_age_ms,
            state.cfg.empty_party_ttl_ms,
        ) {
            let expired_code = p.code.clone();
            drop(p);
            state.party_store.drop_party(&expired_code).await;
            return json_error(
                StatusCode::NOT_FOUND,
                "no_such_party",
                "No party with that code.",
            );
        }
        let before = p.clone();
        let m = match p.join(
            &req.user_id,
            &req.device_id,
            &req.display_name,
            req.avatar_url.clone(),
            &bearer,
            state.cfg.control_rate_per_sec,
            state.cfg.frame_rate_per_sec,
        ) {
            Ok(m) => m,
            Err(err) => return party_error_response(err, &req_id.0),
        };
        (
            p.code.clone(),
            m.token.clone(),
            m.to_wire(),
            p.to_wire(),
            p.clone(),
            before,
        )
    };

    if let Err(err) = state
        .party_store
        .persist_snapshot(&snapshot, &state.cfg)
        .await
    {
        let mut p = party_arc.lock().await;
        if p.snapshot_seq == snapshot.snapshot_seq {
            *p = before_party;
        }
        return party_error_response(err, &req_id.0);
    }

    let payload = json!({
        "code": p_code,
        "token": token,
        "you": you_wire,
        "party": party_wire,
    });
    if let Some(key) = idempotency_cache_key("POST", &path_str, &headers) {
        state
            .idempotency
            .save(
                &key,
                StatusCode::OK.as_u16(),
                &payload,
                Duration::from_secs(300),
            )
            .await;
    }

    (StatusCode::OK, Json(payload)).into_response()
}

async fn handle_preview_party(
    State(state): State<AppState>,
    Extension(req_id): Extension<RequestId>,
    Path(code): Path<String>,
) -> Response {
    let party_arc = match state.party_store.get(&code).await {
        Ok(p) => p,
        Err(err) => return party_error_response(err, &req_id.0),
    };
    let preview = {
        let p = party_arc.lock().await;
        if p.is_expired(
            clock::now_ms(),
            state.cfg.party_max_age_ms,
            state.cfg.empty_party_ttl_ms,
        ) {
            let expired_code = p.code.clone();
            drop(p);
            state.party_store.drop_party(&expired_code).await;
            return json_error(
                StatusCode::NOT_FOUND,
                "no_such_party",
                "No party with that code.",
            );
        }
        p.preview_wire()
    };
    (StatusCode::OK, Json(preview)).into_response()
}

async fn handle_get_party(
    State(state): State<AppState>,
    Extension(req_id): Extension<RequestId>,
    Path(code): Path<String>,
    headers: HeaderMap,
) -> Response {
    let token = parse_bearer_token(&headers);
    if token.is_empty() {
        return json_error(
            StatusCode::UNAUTHORIZED,
            "unauthorized",
            "Missing bearer token.",
        );
    }
    let party_arc = match state.party_store.get(&code).await {
        Ok(p) => p,
        Err(err) => return party_error_response(err, &req_id.0),
    };
    let p = party_arc.lock().await;
    if p.is_expired(
        clock::now_ms(),
        state.cfg.party_max_age_ms,
        state.cfg.empty_party_ttl_ms,
    ) {
        let expired_code = p.code.clone();
        drop(p);
        state.party_store.drop_party(&expired_code).await;
        return json_error(
            StatusCode::UNAUTHORIZED,
            "party_expired",
            "This party session has expired.",
        );
    }
    if let Err(err) = p.authenticate(&token) {
        return party_error_response(err, &req_id.0);
    }
    (StatusCode::OK, Json(p.to_wire())).into_response()
}

async fn handle_leave_party(
    State(state): State<AppState>,
    Extension(req_id): Extension<RequestId>,
    Path(code): Path<String>,
    headers: HeaderMap,
) -> Response {
    let token = parse_bearer_token(&headers);
    if token.is_empty() {
        return json_error(
            StatusCode::UNAUTHORIZED,
            "unauthorized",
            "Missing bearer token.",
        );
    }
    let party_arc = match state.party_store.get(&code).await {
        Ok(p) => p,
        Err(err) => return party_error_response(err, &req_id.0),
    };

    let (p_code, member_id, m_frame, snapshot) = {
        let mut p = party_arc.lock().await;
        if p.is_expired(
            clock::now_ms(),
            state.cfg.party_max_age_ms,
            state.cfg.empty_party_ttl_ms,
        ) {
            let expired_code = p.code.clone();
            drop(p);
            state.party_store.drop_party(&expired_code).await;
            return json_error(
                StatusCode::UNAUTHORIZED,
                "party_expired",
                "This party session has expired.",
            );
        }
        let member = match p.authenticate(&token) {
            Ok(m) => m,
            Err(err) => return party_error_response(err, &req_id.0),
        };
        let member_id = member.member_id.clone();
        p.remove(&member_id);
        (p.code.clone(), member_id, members_frame(&p), p.clone())
    };

    if let Err(err) = state
        .party_store
        .persist_snapshot(&snapshot, &state.cfg)
        .await
    {
        warn!(request_id = %req_id.0, party = %p_code, error = %err, "failed to persist leave snapshot");
    }
    state.hub.send(
        &p_code,
        &member_id,
        &json!({ "type": FRAME_BYE, "reason": "left" }),
    );
    state.hub.broadcast(&p_code, &m_frame, Some(&member_id));

    (StatusCode::OK, Json(json!({ "ok": true }))).into_response()
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct StreakQuery {
    #[serde(default)]
    client_id: String,
    #[serde(default)]
    month: String,
    #[serde(default)]
    tz_offset_minutes: i32,
}

#[derive(Deserialize)]
struct LeaderboardQuery {
    #[serde(default)]
    limit: Option<i32>,
    #[serde(default)]
    offset: Option<i32>,
    #[serde(default, rename = "tzOffsetMinutes")]
    tz_offset_minutes: i32,
}

fn resolve_client_id(query_id: &str, headers: &HeaderMap) -> String {
    let q = query_id.trim();
    if !q.is_empty() {
        return q.to_string();
    }
    headers
        .get("x-client-id")
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .unwrap_or("")
        .to_string()
}

fn streak_error_response(code: &str, err: StreakError, req_id: &str) -> Response {
    match err {
        StreakError::Storage(msg) => {
            tracing::error!(
                request_id = %req_id,
                error_code = %code,
                detail = %msg,
                "streak database operation failed"
            );
            (
                StatusCode::SERVICE_UNAVAILABLE,
                Json(json!({
                    "error": "db_error",
                    "message": "Service temporarily unavailable.",
                    "requestId": req_id,
                })),
            )
                .into_response()
        }
        other => json_error(StatusCode::UNPROCESSABLE_ENTITY, code, &other.to_string()),
    }
}

async fn handle_streak_summary(
    State(state): State<AppState>,
    Extension(req_id): Extension<RequestId>,
    Query(q): Query<StreakQuery>,
    headers: HeaderMap,
) -> Response {
    let cid = resolve_client_id(&q.client_id, &headers);
    match state
        .streak_store
        .get_summary(&cid, q.tz_offset_minutes)
        .await
    {
        Ok(summary) => (StatusCode::OK, Json(summary)).into_response(),
        Err(err) => streak_error_response("invalid_client_id", err, &req_id.0),
    }
}

async fn handle_streak_history(
    State(state): State<AppState>,
    Extension(req_id): Extension<RequestId>,
    Query(q): Query<StreakQuery>,
    headers: HeaderMap,
) -> Response {
    let cid = resolve_client_id(&q.client_id, &headers);
    match state
        .streak_store
        .get_history(&cid, &q.month, q.tz_offset_minutes)
        .await
    {
        Ok(history) => (StatusCode::OK, Json(history)).into_response(),
        Err(err) => streak_error_response("invalid_streak_query", err, &req_id.0),
    }
}

async fn handle_streak_check_in(
    State(state): State<AppState>,
    Extension(req_id): Extension<RequestId>,
    connect_info: Option<ConnectInfo<SocketAddr>>,
    headers: HeaderMap,
    bytes: Bytes,
) -> Response {
    let ip = client_ip(
        &headers,
        connect_info.map(|c| c.0),
        state.effective_trust_proxy(),
    );
    if !state.streak_limiter.allow(&ip) {
        return json_error(
            StatusCode::TOO_MANY_REQUESTS,
            "rate_limited",
            "Too many streak check-ins from this address.",
        );
    }

    let mut req: CheckInRequest = match parse_json_body(&bytes, state.cfg.request_max_bytes) {
        Ok(r) => r,
        Err(resp) => return resp,
    };
    if req.client_id.trim().is_empty() {
        req.client_id = resolve_client_id("", &headers);
    }
    if req.session_id.trim().is_empty() {
        if let Some(idem) = headers
            .get("idempotency-key")
            .and_then(|v| v.to_str().ok())
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            req.session_id = idem.to_string();
        }
    }

    match state.streak_store.check_in(req).await {
        Ok(res) => (StatusCode::OK, Json(res)).into_response(),
        Err(err) => streak_error_response("invalid_checkin", err, &req_id.0),
    }
}

async fn handle_streak_leaderboard(
    State(state): State<AppState>,
    Extension(req_id): Extension<RequestId>,
    Query(q): Query<LeaderboardQuery>,
) -> Response {
    let limit = q.limit.unwrap_or(10);
    let offset = q.offset.unwrap_or(0);
    match state
        .streak_store
        .leaderboard_page(limit, offset, q.tz_offset_minutes)
        .await
    {
        Ok(entries) => (StatusCode::OK, Json(json!({ "entries": entries }))).into_response(),
        Err(err) => streak_error_response("leaderboard_error", err, &req_id.0),
    }
}

async fn handle_app_version(State(state): State<AppState>) -> impl IntoResponse {
    Json(AppReleaseInfo::from_config(&state.cfg))
}

async fn handle_app_releases(State(state): State<AppState>) -> impl IntoResponse {
    let rel = AppReleaseInfo::from_config(&state.cfg);
    Json(json!({
        "packageId": rel.package_id,
        "releases": [rel],
    }))
}

async fn handle_app_download(State(state): State<AppState>) -> Response {
    let rel = AppReleaseInfo::from_config(&state.cfg);
    let target = if rel.apk_download_url.is_empty() {
        rel.releases_url
    } else {
        rel.apk_download_url
    };
    Redirect::to(&target).into_response()
}

pub fn request_origin_from_parts(
    headers: &HeaderMap,
    trust_proxy: bool,
    public_origin: &str,
) -> String {
    if !public_origin.is_empty() {
        return public_origin.to_string();
    }
    let mut proto = "http";
    if trust_proxy {
        if let Some(fp) = headers
            .get("x-forwarded-proto")
            .and_then(|v| v.to_str().ok())
        {
            let first = fp.split(',').next().unwrap_or("").trim();
            if first == "https" || first == "http" {
                proto = first;
            }
        }
    }
    let host = headers
        .get(header::HOST)
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .filter(|h| !h.is_empty())
        .unwrap_or("localhost");
    format!("{proto}://{host}")
}

fn escape_html(raw: &str) -> String {
    raw.replace('&', "&amp;")
        .replace('<', "&lt;")
        .replace('>', "&gt;")
        .replace('"', "&quot;")
        .replace('\'', "&#39;")
}

async fn handle_invite_landing(
    State(state): State<AppState>,
    Path(raw_code): Path<String>,
    headers: HeaderMap,
) -> Response {
    let code = codes::normalise(&raw_code);
    let origin = request_origin_from_parts(
        &headers,
        state.effective_trust_proxy(),
        &state.effective_public_origin(),
    );

    if code.len() != codes::CODE_LENGTH {
        let escaped = escape_html(&raw_code);
        return (
            StatusCode::BAD_REQUEST,
            Html(render_inactive_invite_html(&escaped)),
        )
            .into_response();
    }

    let Some(party_arc) = state.party_store.find(&code).await else {
        let escaped = escape_html(&code);
        return (
            StatusCode::NOT_FOUND,
            Html(render_inactive_invite_html(&escaped)),
        )
            .into_response();
    };

    let (title, artist, member_count) = {
        let p = party_arc.lock().await;
        let t = p
            .playback
            .track
            .as_ref()
            .map(|tr| tr.title.clone())
            .unwrap_or_default();
        let a = p
            .playback
            .track
            .as_ref()
            .map(|tr| tr.artist.clone())
            .unwrap_or_default();
        (t, a, p.members.len())
    };

    let encoded_code = utf8_percent_encode(&code, NON_ALPHANUMERIC).to_string();
    let encoded_origin: String = url::form_urlencoded::byte_serialize(origin.as_bytes()).collect();
    let deep_link = format!("mrx-music://party/{encoded_code}?server={encoded_origin}");
    let intent_uri = format!(
        "intent://party/{encoded_code}?server={encoded_origin}#Intent;scheme=mrx-music;end"
    );
    let now_playing_html = if title.is_empty() {
        String::new()
    } else {
        format!(
            "<div class=\"now-playing\">{} - {}</div>",
            escape_html(&title),
            escape_html(&artist)
        )
    };

    let html = format!(
        r#"<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>MRX Music Listen Together - Party {escaped_code}</title>
<style>
*{{box-sizing:border-box;margin:0;padding:0}}
body{{background:#0b0b0e;color:#f3f3f7;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;min-height:100vh;display:flex;align-items:center;justify-content:center;padding:24px}}
.container{{background:rgba(22,22,30,.85);border:1px solid rgba(255,255,255,.08);border-radius:28px;max-width:440px;width:100%;padding:36px 28px;text-align:center}}
.code-val{{font-size:32px;font-weight:700;letter-spacing:.18em;margin:12px 0}}
.btn{{display:inline-block;margin-top:16px;padding:12px 24px;border-radius:9999px;background:#7c4dff;color:#fff;text-decoration:none;font-weight:600}}
</style>
</head>
<body>
<div class="container">
<p>Listen Together • {member_count} in party</p>
<h1>Join the Music Party</h1>
<div class="code-val">{escaped_code}</div>
{now_playing_html}
<a id="joinBtn" href="{escaped_intent}" class="btn">Join Party in MRX Music</a>
<script>
var intentUri = {json_intent};
var deepLink = {json_deep};
setTimeout(function(){{window.location.href = /Android/i.test(navigator.userAgent) ? intentUri : deepLink;}}, 100);
</script>
</div>
</body>
</html>"#,
        escaped_code = escape_html(&code),
        escaped_intent = escape_html(&intent_uri),
        json_intent = serde_json::to_string(&intent_uri).unwrap_or_else(|_| "\"\"".into()),
        json_deep = serde_json::to_string(&deep_link).unwrap_or_else(|_| "\"\"".into()),
    );

    (StatusCode::OK, Html(html)).into_response()
}

fn render_inactive_invite_html(escaped_code: &str) -> String {
    format!(
        r#"<!DOCTYPE html>
<html lang="en">
<head><meta charset="UTF-8"><title>Party Not Found</title></head>
<body><h1>Party Not Found</h1><p>{escaped_code}</p></body>
</html>"#
    )
}

async fn handle_websocket(
    State(state): State<AppState>,
    Path(code): Path<String>,
    headers: HeaderMap,
    ws: WebSocketUpgrade,
) -> Response {
    let origin = headers
        .get(header::ORIGIN)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("");
    if !origin.is_empty() && !state.is_allowed_origin(origin) {
        return (StatusCode::FORBIDDEN, "origin not allowed").into_response();
    }

    let token = parse_socket_token(&headers);
    if token.is_empty() {
        return (StatusCode::UNAUTHORIZED, "missing token").into_response();
    }

    let party_arc = match state.party_store.get(&code).await {
        Ok(p) => p,
        Err(err) if err.status == 503 => {
            return (StatusCode::SERVICE_UNAVAILABLE, "service unavailable").into_response();
        }
        Err(_) => return (StatusCode::NOT_FOUND, "no such party").into_response(),
    };

    let member = {
        let p = party_arc.lock().await;
        if p.is_expired(
            clock::now_ms(),
            state.cfg.party_max_age_ms,
            state.cfg.empty_party_ttl_ms,
        ) {
            let expired_code = p.code.clone();
            drop(p);
            state.party_store.drop_party(&expired_code).await;
            return (StatusCode::UNAUTHORIZED, "party expired").into_response();
        }
        match p.authenticate(&token) {
            Ok(m) => m,
            Err(_) => return (StatusCode::UNAUTHORIZED, "bad token").into_response(),
        }
    };

    let max_bytes = state.cfg.websocket_max_bytes;
    ws.protocols([SOCKET_PROTOCOL])
        .max_message_size(max_bytes)
        .on_upgrade(move |socket| handle_socket(state, party_arc, member.member_id, socket))
}

async fn handle_socket(
    state: AppState,
    party_arc: Arc<tokio::sync::Mutex<crate::party::Party>>,
    member_id: String,
    socket: WebSocket,
) {
    let conn_id = state.next_conn_id.fetch_add(1, Ordering::Relaxed);
    let (code, welcome, m_frame, snapshot) = {
        let mut p = party_arc.lock().await;
        p.mark_connected(&member_id, true);
        let Some(member_wire) = p.members.get(&member_id).map(|m| m.to_wire()) else {
            return;
        };
        let welcome = json!({
            "type": FRAME_WELCOME,
            "you": member_wire,
            "party": p.to_wire(),
            "serverMs": clock::now_ms(),
        });
        (p.code.clone(), welcome, members_frame(&p), p.clone())
    };
    if let Err(err) = state
        .party_store
        .persist_snapshot(&snapshot, &state.cfg)
        .await
    {
        warn!(party = %code, error = %err, "failed to persist websocket connect snapshot");
    }

    let mut rx = state.hub.attach(&code, &member_id, conn_id);
    let (mut sink, mut stream) = socket.split();

    if sink.send(Message::Text(welcome.to_string())).await.is_err() {
        state.hub.detach(&code, &member_id, conn_id);
        return;
    }

    state.hub.broadcast(&code, &m_frame, None);

    let writer_task = tokio::spawn(async move {
        while let Some(cmd) = rx.recv().await {
            match cmd {
                OutboundFrame::Text(txt) => {
                    let sent = tokio::time::timeout(
                        Duration::from_secs(5),
                        sink.send(Message::Text(txt.to_string())),
                    )
                    .await;
                    if !matches!(sent, Ok(Ok(()))) {
                        break;
                    }
                }
                OutboundFrame::Close => {
                    let _ = sink.close().await;
                    break;
                }
            }
        }
    });

    let idle_dur = Duration::from_millis(state.cfg.connection_idle_ms.max(5_000));
    loop {
        let next_msg = tokio::time::timeout(idle_dur, stream.next()).await;
        match next_msg {
            Ok(Some(Ok(Message::Text(text)))) => {
                if text.len() > state.cfg.websocket_max_bytes {
                    break;
                }
                if let Ok(frame) = serde_json::from_str::<Value>(&text) {
                    handle_socket_frame(&state, &party_arc, &member_id, &frame).await;
                }
            }
            Ok(Some(Ok(Message::Ping(data)))) => {
                let _ = data; // tungstenite handles pong or ignore
            }
            Ok(Some(Ok(Message::Close(_)))) | Ok(None) | Ok(Some(Err(_))) | Err(_) => break,
            _ => {}
        }
    }

    state.hub.detach(&code, &member_id, conn_id);
    writer_task.abort();

    let (m_frame_after, snap_after) = {
        let mut p = party_arc.lock().await;
        p.mark_connected(&member_id, false);
        (members_frame(&p), p.clone())
    };
    if let Err(err) = state
        .party_store
        .persist_snapshot(&snap_after, &state.cfg)
        .await
    {
        warn!(party = %code, error = %err, "failed to persist websocket disconnect snapshot");
    }
    state.hub.broadcast(&code, &m_frame_after, None);
}

async fn handle_socket_frame(
    state: &AppState,
    party_arc: &Arc<tokio::sync::Mutex<crate::party::Party>>,
    member_id: &str,
    frame: &Value,
) {
    let Some(obj) = frame.as_object() else {
        return;
    };
    let Some(kind) = obj.get("type").and_then(|v| v.as_str()) else {
        return;
    };

    enum FollowUp {
        None,
        Persist(Box<crate::party::Party>),
    }

    let mut follow_up = FollowUp::None;
    let code: String;

    {
        let mut p = party_arc.lock().await;
        code = p.code.clone();
        if !p.spend_frame_budget(member_id, state.cfg.frame_rate_per_sec) {
            state.hub.send(
                &code,
                member_id,
                &json!({
                    "type": FRAME_ERROR,
                    "error": "rate_limited",
                    "message": "Too many messages at once.",
                }),
            );
            return;
        }
        if let Some(m) = p.members.get_mut(member_id) {
            m.last_seen_ms = clock::now_ms();
        }
        let actor_name = p
            .members
            .get(member_id)
            .map(|m| m.display_name.clone())
            .unwrap_or_default();

        match kind {
            FRAME_PING => {
                let pong = json!({
                    "type": FRAME_PONG,
                    "clientMs": obj.get("clientMs").cloned().unwrap_or(Value::Null),
                    "serverMs": clock::now_ms(),
                });
                state.hub.send(&code, member_id, &pong);
            }
            FRAME_SYNC => {
                state.hub.send(&code, member_id, &state_frame(&p.playback));
            }
            FRAME_SYNC_QUEUE => {
                state.hub.send(&code, member_id, &queue_frame(&p.playback));
            }
            FRAME_REPORT => {
                if let Some(pos) = obj.get("positionMs").and_then(|v| v.as_f64()) {
                    if p.playback.is_playing {
                        let drift = pos as i64 - p.playback.position_at(clock::now_ms());
                        if drift.abs() > 1500 {
                            info!(party = %code, member = %actor_name, drift_ms = drift, "playhead drift observed");
                        }
                    }
                }
            }
            FRAME_CONTROL => {
                if !p.spend_control_budget(member_id, state.cfg.control_rate_per_sec) {
                    state.hub.send(
                        &code,
                        member_id,
                        &json!({
                            "type": FRAME_ERROR,
                            "error": "rate_limited",
                            "message": "Too many controls at once.",
                        }),
                    );
                    return;
                }
                let queue_before = p.playback.queue_seq;
                let action = obj.get("action").and_then(|v| v.as_str()).unwrap_or("");
                match apply_control(&mut p, member_id, &actor_name, action, obj, state) {
                    Ok(kicked_member) => {
                        p.touch();
                        if p.playback.queue_seq != queue_before {
                            state.hub.broadcast(&code, &queue_frame(&p.playback), None);
                        }
                        state.hub.broadcast(&code, &state_frame(&p.playback), None);
                        if matches!(
                            action,
                            ACTION_KICK | ACTION_SET_MAX_MEMBERS | ACTION_SET_HOST_ONLY_CONTROL
                        ) {
                            state.hub.broadcast(&code, &members_frame(&p), None);
                        }
                        if let Some(target_id) = kicked_member {
                            state.hub.send(
                                &code,
                                &target_id,
                                &json!({
                                    "type": FRAME_BYE,
                                    "reason": "kicked",
                                    "message": "The host removed you from this party.",
                                }),
                            );
                            state.hub.close_member(&code, &target_id);
                        }
                        state
                            .hub
                            .broadcast(&code, &activity_frame(&actor_name, action, obj), None);
                        follow_up = FollowUp::Persist(Box::new(p.clone()));
                    }
                    Err((err_code, err_msg)) => {
                        state.hub.send(
                            &code,
                            member_id,
                            &json!({
                                "type": FRAME_ERROR,
                                "error": err_code,
                                "message": err_msg,
                            }),
                        );
                    }
                }
            }
            _ => {}
        }
    }

    if let FollowUp::Persist(snapshot) = follow_up {
        if let Err(err) = state
            .party_store
            .persist_snapshot(&snapshot, &state.cfg)
            .await
        {
            warn!(party = %code, error = %err, "failed to persist websocket control snapshot");
        }
    }
}

fn apply_control(
    p: &mut crate::party::Party,
    actor_id: &str,
    actor_name: &str,
    action: &str,
    frame: &serde_json::Map<String, Value>,
    state: &AppState,
) -> Result<Option<String>, (&'static str, String)> {
    if is_host_only_restricted_action(action) && !p.may_control(actor_id) {
        return Err((
            "host_only",
            "Only the host can control the music in this party.".to_string(),
        ));
    }
    let pos_ptr = frame
        .get("positionMs")
        .and_then(|v| v.as_f64())
        .map(|v| v as i64);
    let lead = state.cfg.play_lead_ms;

    match action {
        ACTION_PLAY => {
            p.playback.play(actor_id, pos_ptr, lead);
            Ok(None)
        }
        ACTION_PAUSE => {
            p.playback.pause(actor_id, pos_ptr);
            Ok(None)
        }
        ACTION_SEEK => {
            let Some(pos) = pos_ptr else {
                return Err(("missing_position", "seek requires positionMs".into()));
            };
            p.playback.seek(actor_id, pos, lead);
            Ok(None)
        }
        ACTION_SET_TRACK => {
            let Some(track) = frame.get("track").and_then(Track::from_wire) else {
                return Err(("invalid_track", "Track must include videoId".into()));
            };
            let is_playing = frame
                .get("isPlaying")
                .and_then(|v| v.as_bool())
                .unwrap_or(true);
            let q_index = frame
                .get("queueIndex")
                .and_then(|v| v.as_f64())
                .map(|v| v as isize);
            p.playback.set_track(
                actor_id,
                track,
                pos_ptr.unwrap_or(0),
                is_playing,
                q_index,
                actor_name,
                lead,
            );
            Ok(None)
        }
        ACTION_SET_QUEUE => {
            let items: Vec<Track> = frame
                .get("queue")
                .and_then(|v| v.as_array())
                .map(|arr| arr.iter().filter_map(Track::from_wire).collect())
                .unwrap_or_default();
            let q_idx = frame
                .get("queueIndex")
                .and_then(|v| v.as_f64())
                .map(|v| v as isize)
                .unwrap_or(-1);
            p.playback.set_queue(
                actor_id,
                items,
                q_idx,
                state.cfg.max_upcoming_queue,
                state.cfg.max_queue_length,
            );
            Ok(None)
        }
        ACTION_QUEUE_ADD => {
            let mut to_add = Vec::new();
            if let Some(single) = frame.get("track").and_then(Track::from_wire) {
                to_add.push(single);
            } else if let Some(arr) = frame.get("tracks").and_then(|v| v.as_array()) {
                to_add.extend(arr.iter().filter_map(Track::from_wire));
            }
            let play_next = frame
                .get("playNext")
                .and_then(|v| v.as_bool())
                .unwrap_or(false);
            p.playback
                .add_upcoming(actor_id, to_add, play_next, state.cfg.max_upcoming_queue)
                .map_err(|reason| {
                    if reason == "queue_full" {
                        (
                            "queue_full",
                            format!(
                                "Queue is full (maximum {} upcoming songs).",
                                state.cfg.max_upcoming_queue
                            ),
                        )
                    } else {
                        (reason, "Could not add track to queue.".to_string())
                    }
                })?;
            Ok(None)
        }
        ACTION_QUEUE_REMOVE => {
            let mut vid = frame
                .get("videoId")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            if vid.is_empty() {
                if let Some(idx) = frame
                    .get("index")
                    .and_then(|v| v.as_f64())
                    .map(|n| n as isize)
                {
                    if idx >= 0 && (idx as usize) < p.playback.queue.len() {
                        vid = p.playback.queue[idx as usize].video_id.clone();
                    }
                }
            }
            if vid.is_empty() {
                return Err((
                    "missing_track",
                    "queueRemove requires videoId or index".into(),
                ));
            }
            if !p.playback.remove_upcoming(actor_id, &vid) {
                return Err(("not_found", "Track is not in the upcoming queue".into()));
            }
            Ok(None)
        }
        ACTION_QUEUE_CLEAR => {
            if !p.playback.clear_upcoming(actor_id) {
                return Err(("no_upcoming", "No upcoming tracks to clear".into()));
            }
            Ok(None)
        }
        ACTION_QUEUE_MOVE => {
            let (Some(from_n), Some(to_n)) = (
                frame.get("fromIndex").and_then(|v| v.as_f64()),
                frame.get("toIndex").and_then(|v| v.as_f64()),
            ) else {
                return Err((
                    "missing_indices",
                    "queueMove requires fromIndex and toIndex".into(),
                ));
            };
            let vid = frame.get("videoId").and_then(|v| v.as_str());
            if !p
                .playback
                .move_upcoming(actor_id, from_n as isize, to_n as isize, vid)
            {
                return Err(("invalid_move", "Invalid queue move indices".into()));
            }
            Ok(None)
        }
        ACTION_NEXT => {
            if !p.playback.step(actor_id, 1, actor_name, lead) {
                return Err(("end_of_queue", "Already at the end of the queue.".into()));
            }
            Ok(None)
        }
        ACTION_PREVIOUS => {
            if !p.playback.step(actor_id, -1, actor_name, lead) {
                return Err((
                    "start_of_queue",
                    "Already at the beginning of the queue.".into(),
                ));
            }
            Ok(None)
        }
        ACTION_SET_MAX_MEMBERS => {
            let Some(val) = frame.get("maxMembers").and_then(|v| v.as_f64()) else {
                return Err((
                    "invalid_capacity",
                    "Choose a party size between 2 and 10.".into(),
                ));
            };
            p.set_max_members(actor_id, val as i32)
                .map_err(|e| (leak_err_code(&e.code), e.message))?;
            Ok(None)
        }
        ACTION_SET_AUTOPLAY => {
            let Some(enabled) = frame.get("enabled").and_then(|v| v.as_bool()) else {
                return Err((
                    "invalid_autoplay",
                    "AutoPlay must be enabled or disabled.".into(),
                ));
            };
            p.playback.set_autoplay(actor_id, enabled);
            Ok(None)
        }
        ACTION_SET_HOST_ONLY_CONTROL => {
            let Some(enabled) = frame.get("enabled").and_then(|v| v.as_bool()) else {
                return Err((
                    "invalid_control_policy",
                    "Host-only control must be enabled or disabled.".into(),
                ));
            };
            p.set_host_only_control(actor_id, enabled)
                .map_err(|e| (leak_err_code(&e.code), e.message))?;
            Ok(None)
        }
        ACTION_KICK => {
            let target_id = frame.get("memberId").and_then(|v| v.as_str()).unwrap_or("");
            let is_host = p.members.get(actor_id).is_some_and(|m| m.is_host);
            if !is_host {
                return Err(("host_only", "Only the host can remove listeners.".into()));
            }
            if target_id.is_empty() || target_id == actor_id {
                return Err((
                    "invalid_member",
                    "Choose another listener to remove.".into(),
                ));
            }
            if p.remove(target_id).is_none() {
                return Err((
                    "not_found",
                    "That listener is no longer in this party.".into(),
                ));
            }
            Ok(Some(target_id.to_string()))
        }
        other => {
            warn!(action = %other, "unknown websocket control action");
            Err((
                "unknown_action",
                format!("Unknown control action '{other}'"),
            ))
        }
    }
}

fn leak_err_code(code: &str) -> &'static str {
    match code {
        "host_only" => "host_only",
        "invalid_capacity" => "invalid_capacity",
        "party_too_small" => "party_too_small",
        _ => "control_rejected",
    }
}

fn state_frame(playback: &crate::party::PlaybackState) -> Value {
    let now = clock::now_ms();
    json!({
        "type": FRAME_STATE,
        "playback": playback.to_wire(now),
        "serverMs": now,
    })
}

fn queue_frame(playback: &crate::party::PlaybackState) -> Value {
    json!({
        "type": FRAME_QUEUE,
        "queue": playback.queue_to_wire(),
        "serverMs": clock::now_ms(),
    })
}

fn members_frame(p: &crate::party::Party) -> Value {
    let list: Vec<Value> = p
        .ordered_members()
        .into_iter()
        .map(crate::party::Member::to_wire)
        .collect();
    json!({
        "type": FRAME_MEMBERS,
        "members": list,
        "maxMembers": p.max_members,
        "hostOnlyControl": p.host_only_control,
        "serverMs": clock::now_ms(),
    })
}

fn activity_frame(actor_name: &str, action: &str, frame: &serde_json::Map<String, Value>) -> Value {
    let detail = match action {
        ACTION_SET_TRACK => frame
            .get("track")
            .and_then(|t| t.get("title"))
            .and_then(|v| v.as_str())
            .filter(|t| !t.is_empty())
            .map(|t| format!("Changed the song to \"{t}\""))
            .unwrap_or_else(|| action.to_string()),
        ACTION_QUEUE_ADD => {
            if let Some(arr) = frame.get("tracks").and_then(|v| v.as_array()) {
                let first_title = arr
                    .first()
                    .and_then(|t| t.get("title"))
                    .and_then(|v| v.as_str())
                    .unwrap_or("");
                if !first_title.is_empty() {
                    if arr.len() == 1 {
                        format!("Added \"{first_title}\" to the queue")
                    } else {
                        format!(
                            "Added \"{first_title}\" and {} more to the queue",
                            arr.len() - 1
                        )
                    }
                } else {
                    action.to_string()
                }
            } else {
                action.to_string()
            }
        }
        ACTION_SET_QUEUE => frame
            .get("queue")
            .and_then(|v| v.as_array())
            .map(|arr| format!("Replaced the queue with {} tracks", arr.len()))
            .unwrap_or_else(|| action.to_string()),
        ACTION_QUEUE_REMOVE => "Removed a track from the queue".to_string(),
        ACTION_QUEUE_CLEAR => "Cleared upcoming tracks".to_string(),
        ACTION_QUEUE_MOVE => "Reordered the upcoming queue".to_string(),
        ACTION_NEXT => "Skipped to the next song".to_string(),
        ACTION_PREVIOUS => "Went back to the previous song".to_string(),
        ACTION_PLAY => "Started playback".to_string(),
        ACTION_PAUSE => "Paused playback".to_string(),
        ACTION_SEEK => "Changed the playback position".to_string(),
        ACTION_KICK => "Removed a listener from the party".to_string(),
        ACTION_SET_MAX_MEMBERS => "Changed the party size".to_string(),
        ACTION_SET_AUTOPLAY => "Changed AutoPlay".to_string(),
        _ => action.to_string(),
    };
    json!({
        "type": FRAME_ACTIVITY,
        "action": action,
        "by": actor_name,
        "detail": detail,
        "atMs": clock::now_ms(),
    })
}
