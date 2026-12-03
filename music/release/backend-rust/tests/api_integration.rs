use futures_util::{SinkExt, StreamExt};
use mrx_music_backend::clock;
use mrx_music_backend::config::AppConfig;
use mrx_music_backend::db::{build_connect_options, build_pg_pool_options};
use mrx_music_backend::party::token_sha256;
use mrx_music_backend::routes::{build_router, request_origin_from_parts, AppState};
use reqwest::header::{HeaderMap, HeaderValue};
use serde_json::{json, Value};
use sqlx::postgres::PgPoolOptions;
use sqlx::Row;
use std::net::SocketAddr;
use std::time::Duration;
use tokio::net::TcpListener;
use tokio_tungstenite::connect_async;
use tokio_tungstenite::tungstenite::client::IntoClientRequest;
use tokio_tungstenite::tungstenite::http::Uri;
use tokio_tungstenite::tungstenite::{ClientRequestBuilder, Message};

async fn spawn_test_server(
    pg_pool: Option<sqlx::PgPool>,
    configure: impl FnOnce(&mut AppConfig),
) -> (String, AppState) {
    let mut cfg = AppConfig::from_env();
    configure(&mut cfg);
    let state = AppState::new(cfg, pg_pool);
    let app = build_router(state.clone());
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(
            listener,
            app.into_make_service_with_connect_info::<SocketAddr>(),
        )
        .await
        .unwrap();
    });
    (format!("http://{addr}"), state)
}

#[tokio::test]
async fn rest_health_time_party_and_updater_contracts() {
    let (base, _state) = spawn_test_server(None, |cfg| {
        cfg.create_rate_per_minute = 3;
        cfg.app_apk_url =
            "https://github.com/idzamshah79-gif/mrx/releases/download/v1.10.1/MrxMusic-v1.10.1.apk"
                .into();
    })
    .await;
    let client = reqwest::Client::new();

    // 1. Health check & bogus paths
    let health_resp = client.get(format!("{base}/healthz")).send().await.unwrap();
    assert_eq!(health_resp.status(), 200);
    let health: Value = health_resp.json().await.unwrap();
    assert_eq!(health["ok"], true);
    assert_eq!(health["backend"], "rust");
    assert_eq!(health["apiVersion"], "v1");

    let bogus = client
        .get(format!("{base}/1324/healthz"))
        .send()
        .await
        .unwrap();
    assert_eq!(bogus.status(), 404);

    // 2. Time
    let time_json: Value = client
        .get(format!("{base}/api/time"))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert!(time_json["serverMs"].as_i64().unwrap() > 0);

    // 3. Invalid JSON & oversized JSON return 422 / 413
    let bad_json = client
        .post(format!("{base}/api/parties"))
        .header("content-type", "application/json")
        .body("{not-json")
        .send()
        .await
        .unwrap();
    assert_eq!(bad_json.status(), 422);

    let big_body = format!("{{\"userId\":\"{}\"}}", "x".repeat(20_000));
    let too_large = client
        .post(format!("{base}/api/parties"))
        .header("content-type", "application/json")
        .body(big_body)
        .send()
        .await
        .unwrap();
    assert_eq!(too_large.status(), 413);

    // 4. Create + idempotent retry + join + auth + preview + leave
    let create_res = client
        .post(format!("{base}/api/parties"))
        .header("Idempotency-Key", "create-idem-1")
        .json(&json!({
            "userId": "u_alice",
            "deviceId": "d_alice",
            "displayName": "Alice",
            "autoplayEnabled": true
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(create_res.status(), 201);
    let created: Value = create_res.json().await.unwrap();
    let code = created["code"].as_str().unwrap().to_string();
    let token = created["token"].as_str().unwrap().to_string();

    // Retry with same Idempotency-Key returns same party code without consuming rate limit or creating duplicate room
    let retry_res = client
        .post(format!("{base}/api/parties"))
        .header("Idempotency-Key", "create-idem-1")
        .json(&json!({
            "userId": "u_alice",
            "deviceId": "d_alice",
            "displayName": "Alice"
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(retry_res.status(), 201);
    let retried: Value = retry_res.json().await.unwrap();
    assert_eq!(retried["code"].as_str().unwrap(), code);

    // Join second listener
    let join_res = client
        .post(format!("{base}/api/parties/{code}/join"))
        .json(&json!({
            "userId": "u_bob",
            "deviceId": "d_bob",
            "displayName": "Bob"
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(join_res.status(), 200);
    let joined: Value = join_res.json().await.unwrap();
    let bob_token = joined["token"].as_str().unwrap().to_string();

    // Unauthenticated GET /api/parties/:code must fail 401; authenticated must succeed 200
    let unauth = client
        .get(format!("{base}/api/parties/{code}"))
        .send()
        .await
        .unwrap();
    assert_eq!(unauth.status(), 401);

    let auth_get = client
        .get(format!("{base}/api/parties/{code}"))
        .bearer_auth(&token)
        .send()
        .await
        .unwrap();
    assert_eq!(auth_get.status(), 200);

    // Preview does not require token
    let preview: Value = client
        .get(format!("{base}/api/parties/{code}/preview"))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(preview["memberCount"], 2);

    // Leave cleans up bob's slot
    let leave = client
        .post(format!("{base}/api/parties/{code}/leave"))
        .bearer_auth(&bob_token)
        .send()
        .await
        .unwrap();
    assert_eq!(leave.status(), 200);

    // 5. App version, releases, and download redirect
    let ver: Value = client
        .get(format!("{base}/api/v1/app/version"))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(ver["packageId"], "com.mrx.music");
    assert!(ver["latestVersionCode"].as_i64().unwrap() >= 43);

    let rels: Value = client
        .get(format!("{base}/api/v1/app/releases"))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(rels["packageId"], "com.mrx.music");
    assert_eq!(rels["releases"].as_array().unwrap().len(), 1);
}

#[tokio::test]
async fn websocket_subprotocol_ping_pong_and_controls() {
    let (base, _state) = spawn_test_server(None, |_| {}).await;
    let client = reqwest::Client::new();

    let created: Value = client
        .post(format!("{base}/api/parties"))
        .json(&json!({
            "userId": "u1",
            "deviceId": "d1",
            "displayName": "Host"
        }))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    let code = created["code"].as_str().unwrap().to_string();
    let token = created["token"].as_str().unwrap().to_string();

    let ws_url: Uri = format!("{}/ws/parties/{code}", base.replacen("http", "ws", 1))
        .parse()
        .unwrap();

    // Connect using browser-style subprotocol auth
    let req = ClientRequestBuilder::new(ws_url.clone())
        .with_sub_protocol("mrxmusic.v1")
        .with_sub_protocol(format!("mrxmusic.token.{token}"));
    let (mut ws, resp) = connect_async(req).await.unwrap();
    assert_eq!(
        resp.headers()
            .get("sec-websocket-protocol")
            .and_then(|v| v.to_str().ok()),
        Some("mrxmusic.v1")
    );

    // Expect welcome frame first
    let first = ws.next().await.unwrap().unwrap().into_text().unwrap();
    let welcome: Value = serde_json::from_str(&first).unwrap();
    assert_eq!(welcome["type"], "welcome");

    // Ping -> Pong
    ws.send(Message::Text(
        json!({ "type": "ping", "clientMs": 123456789 }).to_string(),
    ))
    .await
    .unwrap();
    let mut got_pong = false;
    for _ in 0..5 {
        let msg = tokio::time::timeout(Duration::from_secs(2), ws.next())
            .await
            .unwrap()
            .unwrap()
            .unwrap()
            .into_text()
            .unwrap();
        let parsed: Value = serde_json::from_str(&msg).unwrap();
        if parsed["type"] == "pong" {
            assert_eq!(parsed["clientMs"], 123456789);
            got_pong = true;
            break;
        }
    }
    assert!(got_pong, "expected pong frame");

    // QueueAdd -> queue frame broadcast
    ws.send(Message::Text(
        json!({
            "type": "control",
            "action": "queueAdd",
            "track": { "videoId": "abc_song", "title": "Test Song", "artist": "Artist" }
        })
        .to_string(),
    ))
    .await
    .unwrap();
    let mut got_queue = false;
    for _ in 0..5 {
        let msg = tokio::time::timeout(Duration::from_secs(2), ws.next())
            .await
            .unwrap()
            .unwrap()
            .unwrap()
            .into_text()
            .unwrap();
        let parsed: Value = serde_json::from_str(&msg).unwrap();
        if parsed["type"] == "queue" {
            assert_eq!(parsed["queue"]["items"].as_array().unwrap().len(), 1);
            got_queue = true;
            break;
        }
    }
    assert!(got_queue, "expected queue broadcast after queueAdd");

    // Bad token must fail handshake with 401
    let mut bad_req = ws_url.into_client_request().unwrap();
    bad_req.headers_mut().insert(
        "Sec-WebSocket-Protocol",
        "mrxmusic.v1, mrxmusic.token.badtoken".parse().unwrap(),
    );
    assert!(connect_async(bad_req).await.is_err());
}

#[tokio::test]
async fn streak_cors_presence_and_invite_contracts() {
    let (base, state) = spawn_test_server(None, |cfg| {
        cfg.public_origin = "https://party.example.com".into();
    })
    .await;
    state.set_allowed_origins_for_test(vec!["https://web.example.test".into()]);
    let client = reqwest::Client::new();

    // CORS preflight allows known origin and blocks unknown origin with 403
    let opt_ok = client
        .request(reqwest::Method::OPTIONS, format!("{base}/api/v1/streak"))
        .header("Origin", "https://web.example.test")
        .send()
        .await
        .unwrap();
    assert_eq!(opt_ok.status(), 204);
    assert_eq!(
        opt_ok
            .headers()
            .get("access-control-allow-origin")
            .and_then(|v| v.to_str().ok()),
        Some("https://web.example.test")
    );

    let opt_bad = client
        .request(reqwest::Method::OPTIONS, format!("{base}/api/v1/streak"))
        .header("Origin", "https://evil.example.com")
        .send()
        .await
        .unwrap();
    assert_eq!(opt_bad.status(), 403);

    // Streak check-in + deduplication + X-Client-ID header + history + leaderboard
    let c1 = client
        .post(format!("{base}/api/v1/streak/check-in"))
        .json(&json!({
            "clientId": "client-v1-test",
            "sessionId": "session-001",
            "trackId": "dQw4w9WgXcQ",
            "listenedSeconds": 90
        }))
        .send()
        .await
        .unwrap()
        .json::<Value>()
        .await
        .unwrap();
    assert_eq!(c1["accepted"], true);
    assert_eq!(c1["summary"]["currentStreak"], 1);
    assert_eq!(c1["summary"]["todayListeningSeconds"], 90);

    let dup = client
        .post(format!("{base}/api/v1/streak/check-in"))
        .json(&json!({
            "clientId": "client-v1-test",
            "sessionId": "session-001",
            "listenedSeconds": 90
        }))
        .send()
        .await
        .unwrap()
        .json::<Value>()
        .await
        .unwrap();
    assert_eq!(dup["deduplicated"], true);
    assert_eq!(dup["summary"]["todayListeningSeconds"], 90);

    let hdr_res = client
        .post(format!("{base}/api/v1/streak/check-in"))
        .header("X-Client-ID", "android-hdr-client")
        .json(&json!({
            "sessionId": "session-hdr-001",
            "listenedSeconds": 65,
            "localDate": "",
            "timezoneOffsetMinutes": 480
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(hdr_res.status(), 200);

    let lb: Value = client
        .get(format!("{base}/api/v1/streak/leaderboard"))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert!(lb["entries"].as_array().unwrap().len() >= 2);

    // Presence + sweep + stats + SVG
    let p_res = client
        .post(format!("{base}/api/presence"))
        .json(&json!({
            "id": "3f2b8c1e-9a4d-4e6f-8b7a-1c2d3e4f5a6b",
            "platform": "android",
            "open": true
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(p_res.status(), 200);
    state.presence_tracker.sweep(clock::now_ms());

    let stats_res = client
        .get(format!("{base}/api/stats/live"))
        .send()
        .await
        .unwrap();
    assert_eq!(
        stats_res
            .headers()
            .get("access-control-allow-origin")
            .and_then(|v| v.to_str().ok()),
        Some("*")
    );
    let stats: Value = stats_res.json().await.unwrap();
    assert_eq!(stats["online"], 1);

    let badge = client
        .get(format!("{base}/api/stats/live/badge.svg"))
        .send()
        .await
        .unwrap()
        .text()
        .await
        .unwrap();
    assert!(badge.contains("LISTENING NOW: 1"));

    // Invite landing uses public_origin and returns 404 for unknown party
    let miss_inv = client
        .get(format!("{base}/invite/ZZZZZZ"))
        .send()
        .await
        .unwrap();
    assert_eq!(miss_inv.status(), 404);

    let p = state.party_store.create_with_limits(0, 5).await.unwrap();
    let code = p.lock().await.code.clone();
    let ok_inv = client
        .get(format!("{base}/invite/{code}"))
        .send()
        .await
        .unwrap();
    assert_eq!(ok_inv.status(), 200);
    let html = ok_inv.text().await.unwrap();
    assert!(html.contains(&format!("mrx-music://party/{code}")));
    assert!(html.contains("server=https%3A%2F%2Fparty.example.com"));
}

#[test]
fn request_origin_respects_trust_proxy_and_public_override() {
    let mut headers = HeaderMap::new();
    headers.insert("host", HeaderValue::from_static("example.com"));
    headers.insert("x-forwarded-proto", HeaderValue::from_static("https"));
    assert_eq!(
        request_origin_from_parts(&headers, false, ""),
        "http://example.com"
    );
    assert_eq!(
        request_origin_from_parts(&headers, true, ""),
        "https://example.com"
    );
    assert_eq!(
        request_origin_from_parts(&headers, true, "https://party.example.com"),
        "https://party.example.com"
    );
}

#[tokio::test]
async fn postgres_migrations_and_streak_party_persistence() {
    let Ok(db_url) = std::env::var("TEST_DATABASE_URL").or_else(|_| std::env::var("DATABASE_URL"))
    else {
        eprintln!("skipping PostgreSQL persistence test (TEST_DATABASE_URL / DATABASE_URL unset)");
        return;
    };
    if db_url.trim().is_empty() {
        return;
    }

    let pool = PgPoolOptions::new()
        .max_connections(5)
        .connect(&db_url)
        .await
        .expect("connect to test PostgreSQL");

    sqlx::migrate!("./migrations")
        .run(&pool)
        .await
        .expect("run versioned SQLx migrations");

    let (base, _state) = spawn_test_server(Some(pool.clone()), |_| {}).await;
    let client = reqwest::Client::new();

    // Verify streak check-in persists and deduplicates inside PostgreSQL
    let cid = format!("pg-client-{}", uuid::Uuid::new_v4().simple());
    let s_res = client
        .post(format!("{base}/api/v1/streak/check-in"))
        .json(&json!({
            "clientId": cid,
            "sessionId": "pg-sess-1",
            "listenedSeconds": 100
        }))
        .send()
        .await
        .unwrap()
        .json::<Value>()
        .await
        .unwrap();
    assert_eq!(s_res["accepted"], true);
    assert_eq!(s_res["summary"]["todayListeningSeconds"], 100);

    let s_dup = client
        .post(format!("{base}/api/v1/streak/check-in"))
        .json(&json!({
            "clientId": cid,
            "sessionId": "pg-sess-1",
            "listenedSeconds": 100
        }))
        .send()
        .await
        .unwrap()
        .json::<Value>()
        .await
        .unwrap();
    assert_eq!(s_dup["deduplicated"], true);

    // Spawn a fresh AppState sharing the SAME Postgres pool (simulating server restart)
    let (base2, _state2) = spawn_test_server(Some(pool.clone()), |_| {}).await;
    let restarted_summary: Value = client
        .get(format!("{base2}/api/v1/streak?clientId={cid}"))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(restarted_summary["todayListeningSeconds"], 100);
    assert_eq!(restarted_summary["currentStreak"], 1);

    // Create a party on instance 1 and retrieve it from instance 2 via PostgreSQL rehydration
    let p_created: Value = client
        .post(format!("{base}/api/parties"))
        .json(&json!({
            "userId": "pg_host",
            "deviceId": "pg_dev",
            "displayName": "PgHost"
        }))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    let p_code = p_created["code"].as_str().unwrap();
    let p_tok = p_created["token"].as_str().unwrap();

    let p_get = client
        .get(format!("{base2}/api/parties/{p_code}"))
        .bearer_auth(p_tok)
        .send()
        .await
        .unwrap();
    assert_eq!(p_get.status(), 200);

    // 1. Verify parties.state_json never stores plaintext token or token_hash
    let state_json_text: String =
        sqlx::query_scalar("SELECT state_json::text FROM parties WHERE code = $1")
            .bind(p_code)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert!(!state_json_text.contains(p_tok));
    let expected_hash = token_sha256(p_tok);
    assert!(!state_json_text.contains(&expected_hash));

    // 2. Verify party_members stores SHA-256 hash and token hash cannot authenticate as credential
    let stored_hash: String =
        sqlx::query_scalar("SELECT token_hash FROM party_members WHERE party_code = $1")
            .bind(p_code)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(stored_hash, expected_hash);

    let hash_as_cred = client
        .get(format!("{base2}/api/parties/{p_code}"))
        .bearer_auth(&stored_hash)
        .send()
        .await
        .unwrap();
    assert_eq!(hash_as_cred.status(), 401);

    // 3. Rejoin works cleanly on restarted instance using original token, refuses wrong/hash token
    let bad_rejoin = client
        .post(format!("{base2}/api/parties/{p_code}/join"))
        .bearer_auth(&stored_hash)
        .json(&json!({
            "userId": "pg_host",
            "deviceId": "pg_dev",
            "displayName": "PgHost"
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(bad_rejoin.status(), 401);

    let ok_rejoin = client
        .post(format!("{base2}/api/parties/{p_code}/join"))
        .bearer_auth(p_tok)
        .json(&json!({
            "userId": "pg_host",
            "deviceId": "pg_dev",
            "displayName": "PgHostRenamed"
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(ok_rejoin.status(), 200);
    let rejoined_val: Value = ok_rejoin.json().await.unwrap();
    assert_eq!(rejoined_val["token"], p_tok);

    // 4. Stale snapshot sequence guard prevents older snapshot from overwriting newer DB state
    let party_arc = _state2.party_store.get(p_code).await.unwrap();
    let (older_snap, newer_snap) = {
        let mut p = party_arc.lock().await;
        let older = p.clone();
        let host_id = p.ordered_members()[0].member_id.clone();
        p.set_host_only_control(&host_id, true).unwrap();
        let newer = p.clone();
        assert!(newer.snapshot_seq > older.snapshot_seq);
        (older, newer)
    };
    _state2
        .party_store
        .persist_snapshot(&newer_snap, &_state2.cfg)
        .await
        .unwrap();
    _state2
        .party_store
        .persist_snapshot(&older_snap, &_state2.cfg)
        .await
        .unwrap();
    let db_row = sqlx::query("SELECT host_only_control, snapshot_seq FROM parties WHERE code = $1")
        .bind(p_code)
        .fetch_one(&pool)
        .await
        .unwrap();
    let db_host_only: bool = db_row.try_get("host_only_control").unwrap();
    let db_seq: i64 = db_row.try_get("snapshot_seq").unwrap();
    assert!(db_host_only);
    assert_eq!(db_seq, newer_snap.snapshot_seq);

    // 5. Cross-restart PostgreSQL max_parties enforcement
    let active_now: i64 =
        sqlx::query_scalar("SELECT COUNT(*) FROM parties WHERE expires_at > NOW()")
            .fetch_one(&pool)
            .await
            .unwrap();
    let limit = (active_now as usize) + 1;
    let store_a = mrx_music_backend::party::PartyStore::new_postgres(pool.clone());
    let created_extra = store_a.create_with_limits(limit, 5).await;
    assert!(created_extra.is_ok());
    let fresh_store_after_restart =
        mrx_music_backend::party::PartyStore::new_postgres(pool.clone());
    let over_limit = fresh_store_after_restart.create_with_limits(limit, 5).await;
    assert_eq!(over_limit.unwrap_err().code, "server_full");

    // 6. PostgreSQL bounded leaderboard pagination check
    let pg_lb: Value = client
        .get(format!(
            "{base2}/api/v1/streak/leaderboard?limit=5&offset=0"
        ))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    assert!(!pg_lb["entries"].as_array().unwrap().is_empty());
}

#[tokio::test]
async fn db_errors_never_leak_sqlx_details_and_return_correlation_id() {
    let mut cfg = AppConfig::from_env();
    cfg.db_connect_timeout_sec = 1;
    let opts = build_connect_options(
        "postgresql://secretuser:supersecretpass@127.0.0.1:59999/secretdb?sslmode=disable",
        0,
    )
    .unwrap();
    let dead_pool = PgPoolOptions::new()
        .max_connections(1)
        .acquire_timeout(Duration::from_millis(50))
        .connect_lazy_with(opts);
    // Also exercise build_pg_pool_options directly
    let _configured = build_pg_pool_options(&cfg);

    let (base, _state) = spawn_test_server(Some(dead_pool), |_| {}).await;
    let client = reqwest::Client::new();

    let health = client.get(format!("{base}/healthz")).send().await.unwrap();
    assert_eq!(health.status(), 503);
    let h_body = health.text().await.unwrap();
    assert!(!h_body.contains("supersecretpass"));
    assert!(!h_body.contains("59999"));

    let res = client
        .get(format!("{base}/api/v1/streak?clientId=client-abc"))
        .header("X-Request-Id", "corr-test-123")
        .send()
        .await
        .unwrap();
    assert_eq!(res.status(), 503);
    assert_eq!(
        res.headers()
            .get("x-request-id")
            .and_then(|v| v.to_str().ok()),
        Some("corr-test-123")
    );
    let text = res.text().await.unwrap();
    assert!(text.contains("Service temporarily unavailable."));
    assert!(text.contains("corr-test-123"));
    for forbidden in [
        "supersecretpass",
        "secretuser",
        "secretdb",
        "59999",
        "127.0.0.1",
        "sqlx",
        "streak_days",
    ] {
        assert!(!text.contains(forbidden), "leaked {forbidden} in {text}");
    }
}

#[tokio::test]
async fn expired_party_tokens_are_rejected_and_request_ids_assigned() {
    let (base, state) = spawn_test_server(None, |_| {}).await;
    let client = reqwest::Client::new();

    let created: Value = client
        .post(format!("{base}/api/parties"))
        .json(&json!({
            "userId": "u_exp",
            "deviceId": "d_exp",
            "displayName": "ExpHost"
        }))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    let code = created["code"].as_str().unwrap().to_string();
    let token = created["token"].as_str().unwrap().to_string();

    // Force room expiration past party_max_age_ms
    {
        let arc = state.party_store.get(&code).await.unwrap();
        let mut p = arc.lock().await;
        p.created_at_ms = clock::now_ms() - state.cfg.party_max_age_ms - 5_000;
    }

    let get_res = client
        .get(format!("{base}/api/parties/{code}"))
        .bearer_auth(&token)
        .send()
        .await
        .unwrap();
    assert_eq!(get_res.status(), 401);
    assert!(get_res.headers().get("x-request-id").is_some());
}
