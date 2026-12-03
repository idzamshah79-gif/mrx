use chrono::{DateTime, Duration, FixedOffset, NaiveDate, Utc};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use sqlx::{PgPool, Row};
use std::collections::{HashMap, VecDeque};
use std::sync::{Arc, Mutex};

const MAX_SESSION_SECONDS: i32 = 24 * 60 * 60;
const MAX_SEEN_SESSIONS: usize = 512;
const MAX_TRACKED_CLIENTS: usize = 50_000;

#[derive(Debug, Clone)]
pub enum StreakError {
    InvalidClient,
    InvalidSession,
    InvalidSeconds,
    InvalidDate,
    InvalidMonth,
    Storage(String),
}

impl std::fmt::Display for StreakError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::InvalidClient => write!(
                f,
                "clientId must be 3-64 alphanumeric/hyphen/underscore characters"
            ),
            Self::InvalidSession => {
                write!(f, "sessionId must be non-empty and at most 128 characters")
            }
            Self::InvalidSeconds => write!(f, "listenedSeconds must be between 1 and 86400"),
            Self::InvalidDate => {
                write!(f, "localDate must match YYYY-MM-DD within +/- 1 day of UTC")
            }
            Self::InvalidMonth => write!(f, "month must be YYYY-MM"),
            Self::Storage(e) => write!(f, "database error: {e}"),
        }
    }
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CheckInRequest {
    #[serde(default)]
    pub client_id: String,
    #[serde(default)]
    pub session_id: String,
    #[serde(default)]
    pub track_id: Option<String>,
    pub listened_seconds: i32,
    #[serde(default)]
    pub local_date: String,
    #[serde(default)]
    pub timezone_offset_minutes: i32,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DayActivity {
    pub date: String,
    pub listened_seconds: i32,
    pub qualified: bool,
    pub check_ins: i32,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Summary {
    pub client_id: String,
    pub current_streak: i32,
    pub longest_streak: i32,
    pub total_listening_days: i32,
    pub today_listening_seconds: i32,
    pub daily_goal_seconds: i32,
    pub threshold_seconds: i32,
    pub qualified_today: bool,
    pub today_date: String,
    pub week_days: Vec<DayActivity>,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CheckInResult {
    pub accepted: bool,
    pub deduplicated: bool,
    pub summary: Summary,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryResponse {
    pub client_id: String,
    pub month: String,
    pub current_streak: i32,
    pub longest_streak: i32,
    pub total_listening_days: i32,
    pub threshold_seconds: i32,
    pub days: Vec<DayActivity>,
}

#[derive(Debug, Clone, Deserialize, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct LeaderboardEntry {
    pub handle: String,
    pub current_streak: i32,
    pub longest_streak: i32,
    pub total_listening_days: i32,
}

#[derive(Debug, Clone, Default)]
struct DayBucket {
    seconds: i32,
    check_ins: i32,
}

#[derive(Debug, Clone, Default)]
struct MemoryClientRecord {
    days: HashMap<NaiveDate, DayBucket>,
    seen_order: VecDeque<String>,
    seen_set: std::collections::HashSet<String>,
}

#[derive(Clone)]
enum Backend {
    InMemory(Arc<Mutex<HashMap<String, MemoryClientRecord>>>),
    Postgres(PgPool),
}

#[derive(Clone)]
pub struct StreakStore {
    threshold_seconds: i32,
    daily_goal_seconds: i32,
    backend: Backend,
    clock_override: Arc<Mutex<Option<DateTime<Utc>>>>,
}

impl StreakStore {
    pub fn new_in_memory(threshold_seconds: i32, daily_goal_seconds: i32) -> Self {
        let thresh = if threshold_seconds <= 0 {
            60
        } else {
            threshold_seconds
        };
        let goal = daily_goal_seconds.max(thresh);
        Self {
            threshold_seconds: thresh,
            daily_goal_seconds: goal,
            backend: Backend::InMemory(Arc::new(Mutex::new(HashMap::new()))),
            clock_override: Arc::new(Mutex::new(None)),
        }
    }

    pub fn new_postgres(pool: PgPool, threshold_seconds: i32, daily_goal_seconds: i32) -> Self {
        let thresh = if threshold_seconds <= 0 {
            60
        } else {
            threshold_seconds
        };
        let goal = daily_goal_seconds.max(thresh);
        Self {
            threshold_seconds: thresh,
            daily_goal_seconds: goal,
            backend: Backend::Postgres(pool),
            clock_override: Arc::new(Mutex::new(None)),
        }
    }

    pub fn uses_postgres(&self) -> bool {
        matches!(self.backend, Backend::Postgres(_))
    }

    pub fn set_clock_for_test(&self, fixed: Option<DateTime<Utc>>) {
        *self.clock_override.lock().expect("clock mutex poisoned") = fixed;
    }

    fn now_utc(&self) -> DateTime<Utc> {
        self.clock_override
            .lock()
            .expect("clock mutex poisoned")
            .unwrap_or_else(Utc::now)
    }

    pub async fn check_in(&self, req: CheckInRequest) -> Result<CheckInResult, StreakError> {
        let client_id = req.client_id.trim().to_string();
        if !is_valid_client_id(&client_id) {
            return Err(StreakError::InvalidClient);
        }
        let session_id = req.session_id.trim().to_string();
        if session_id.is_empty() || session_id.len() > 128 {
            return Err(StreakError::InvalidSession);
        }
        if req.listened_seconds < 1 || req.listened_seconds > MAX_SESSION_SECONDS {
            return Err(StreakError::InvalidSeconds);
        }

        let now = self.now_utc();
        let activity_date = resolve_local_date(now, &req.local_date, req.timezone_offset_minutes)?;
        let track_id = req
            .track_id
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| s.chars().take(128).collect::<String>());

        match &self.backend {
            Backend::InMemory(map) => {
                let deduplicated = {
                    let mut guard = map.lock().expect("streak mutex poisoned");
                    if !guard.contains_key(&client_id) && guard.len() >= MAX_TRACKED_CLIENTS {
                        let summary =
                            self.build_summary(&client_id, None, now, req.timezone_offset_minutes);
                        return Ok(CheckInResult {
                            accepted: false,
                            deduplicated: false,
                            summary,
                        });
                    }
                    let rec = guard.entry(client_id.clone()).or_default();
                    if rec.seen_set.contains(&session_id) {
                        true
                    } else {
                        rec.seen_set.insert(session_id.clone());
                        rec.seen_order.push_back(session_id);
                        if rec.seen_order.len() > MAX_SEEN_SESSIONS {
                            if let Some(evicted) = rec.seen_order.pop_front() {
                                rec.seen_set.remove(&evicted);
                            }
                        }
                        let bucket = rec.days.entry(activity_date).or_default();
                        bucket.seconds =
                            (bucket.seconds + req.listened_seconds).min(MAX_SESSION_SECONDS);
                        bucket.check_ins += 1;
                        false
                    }
                };
                let days = {
                    let guard = map.lock().expect("streak mutex poisoned");
                    guard.get(&client_id).map(|r| r.days.clone())
                };
                Ok(CheckInResult {
                    accepted: true,
                    deduplicated,
                    summary: self.build_summary(
                        &client_id,
                        days.as_ref(),
                        now,
                        req.timezone_offset_minutes,
                    ),
                })
            }
            Backend::Postgres(pool) => {
                let mut tx = pool
                    .begin()
                    .await
                    .map_err(|e| StreakError::Storage(e.to_string()))?;

                sqlx::query(
                    "INSERT INTO streak_clients (client_id, last_active_at)
                     VALUES ($1, NOW())
                     ON CONFLICT (client_id) DO UPDATE SET last_active_at = NOW()",
                )
                .bind(&client_id)
                .execute(&mut *tx)
                .await
                .map_err(|e| StreakError::Storage(e.to_string()))?;

                let inserted = sqlx::query_scalar::<_, String>(
                    "INSERT INTO streak_sessions (client_id, session_id, activity_date, listened_seconds, track_id)
                     VALUES ($1, $2, $3, $4, $5)
                     ON CONFLICT (client_id, session_id) DO NOTHING
                     RETURNING session_id",
                )
                .bind(&client_id)
                .bind(&session_id)
                .bind(activity_date)
                .bind(req.listened_seconds)
                .bind(track_id)
                .fetch_optional(&mut *tx)
                .await
                .map_err(|e| StreakError::Storage(e.to_string()))?;

                let deduplicated = inserted.is_none();
                if !deduplicated {
                    sqlx::query(
                        "INSERT INTO streak_days (client_id, activity_date, listened_seconds, check_ins)
                         VALUES ($1, $2, LEAST($3, 86400), 1)
                         ON CONFLICT (client_id, activity_date) DO UPDATE SET
                           listened_seconds = LEAST(streak_days.listened_seconds + EXCLUDED.listened_seconds, 86400),
                           check_ins = streak_days.check_ins + 1,
                           updated_at = NOW()",
                    )
                    .bind(&client_id)
                    .bind(activity_date)
                    .bind(req.listened_seconds)
                    .execute(&mut *tx)
                    .await
                    .map_err(|e| StreakError::Storage(e.to_string()))?;
                }

                tx.commit()
                    .await
                    .map_err(|e| StreakError::Storage(e.to_string()))?;

                let days = self.load_pg_client_days(pool, &client_id).await?;
                Ok(CheckInResult {
                    accepted: true,
                    deduplicated,
                    summary: self.build_summary(
                        &client_id,
                        Some(&days),
                        now,
                        req.timezone_offset_minutes,
                    ),
                })
            }
        }
    }

    pub async fn get_summary(
        &self,
        client_id: &str,
        tz_offset_min: i32,
    ) -> Result<Summary, StreakError> {
        let clean = client_id.trim();
        if !is_valid_client_id(clean) {
            return Err(StreakError::InvalidClient);
        }
        let now = self.now_utc();
        let days = match &self.backend {
            Backend::InMemory(map) => map
                .lock()
                .expect("streak mutex poisoned")
                .get(clean)
                .map(|r| r.days.clone()),
            Backend::Postgres(pool) => Some(self.load_pg_client_days(pool, clean).await?),
        };
        Ok(self.build_summary(clean, days.as_ref(), now, tz_offset_min))
    }

    pub async fn get_history(
        &self,
        client_id: &str,
        month: &str,
        tz_offset_min: i32,
    ) -> Result<HistoryResponse, StreakError> {
        let clean = client_id.trim();
        if !is_valid_client_id(clean) {
            return Err(StreakError::InvalidClient);
        }
        let now = self.now_utc();
        let today = local_today(now, tz_offset_min);
        let month_trimmed = month.trim();
        let month_start = if month_trimmed.is_empty() {
            NaiveDate::from_ymd_opt(today.year_num(), today.month_num(), 1)
                .ok_or(StreakError::InvalidMonth)?
        } else {
            let parsed_str = format!("{month_trimmed}-01");
            NaiveDate::parse_from_str(&parsed_str, "%Y-%m-%d")
                .map_err(|_| StreakError::InvalidMonth)?
        };
        let month_label = month_start.format("%Y-%m").to_string();

        let days_map = match &self.backend {
            Backend::InMemory(map) => map
                .lock()
                .expect("streak mutex poisoned")
                .get(clean)
                .map(|r| r.days.clone())
                .unwrap_or_default(),
            Backend::Postgres(pool) => self.load_pg_client_days(pool, clean).await?,
        };

        let (current, longest, total) = self.compute_streaks(&days_map, today);
        let mut cursor = month_start;
        let mut month_days = Vec::new();
        while cursor.month0_eq(month_start) {
            let b = days_map.get(&cursor).cloned().unwrap_or_default();
            month_days.push(DayActivity {
                date: cursor.format("%Y-%m-%d").to_string(),
                listened_seconds: b.seconds,
                qualified: b.seconds >= self.threshold_seconds,
                check_ins: b.check_ins,
            });
            cursor += Duration::days(1);
        }

        Ok(HistoryResponse {
            client_id: clean.to_string(),
            month: month_label,
            current_streak: current,
            longest_streak: longest,
            total_listening_days: total,
            threshold_seconds: self.threshold_seconds,
            days: month_days,
        })
    }

    pub async fn leaderboard(
        &self,
        limit: i32,
        tz_offset_min: i32,
    ) -> Result<Vec<LeaderboardEntry>, StreakError> {
        self.leaderboard_page(limit, 0, tz_offset_min).await
    }

    pub async fn leaderboard_page(
        &self,
        limit: i32,
        offset: i32,
        tz_offset_min: i32,
    ) -> Result<Vec<LeaderboardEntry>, StreakError> {
        let clamped_limit = limit.clamp(1, 50) as usize;
        let clamped_offset = offset.clamp(0, 500) as usize;
        let today = local_today(self.now_utc(), tz_offset_min);
        let yesterday = today - Duration::days(1);
        let mut entries = Vec::new();

        match &self.backend {
            Backend::InMemory(map) => {
                let guard = map.lock().expect("streak mutex poisoned");
                for (cid, rec) in guard.iter() {
                    let (current, longest, total) = self.compute_streaks(&rec.days, today);
                    if total == 0 {
                        continue;
                    }
                    entries.push(LeaderboardEntry {
                        handle: anonymized_handle(cid),
                        current_streak: current,
                        longest_streak: longest,
                        total_listening_days: total,
                    });
                }
                entries.sort_by(|a, b| {
                    b.current_streak
                        .cmp(&a.current_streak)
                        .then_with(|| b.longest_streak.cmp(&a.longest_streak))
                        .then_with(|| b.total_listening_days.cmp(&a.total_listening_days))
                        .then_with(|| a.handle.cmp(&b.handle))
                });
                entries = entries
                    .into_iter()
                    .skip(clamped_offset)
                    .take(clamped_limit)
                    .collect();
            }
            Backend::Postgres(pool) => {
                let rows = sqlx::query(
                    "WITH qualified AS (
                        SELECT
                            client_id,
                            activity_date,
                            (activity_date - (ROW_NUMBER() OVER (PARTITION BY client_id ORDER BY activity_date))::int) AS grp
                        FROM streak_days
                        WHERE listened_seconds >= $1
                    ),
                    runs AS (
                        SELECT
                            client_id,
                            grp,
                            COUNT(*)::int AS run_len,
                            MAX(activity_date) AS run_end
                        FROM qualified
                        GROUP BY client_id, grp
                    ),
                    agg AS (
                        SELECT
                            client_id,
                            COALESCE(MAX(CASE WHEN run_end IN ($2, $3) THEN run_len ELSE 0 END), 0)::int AS current_streak,
                            MAX(run_len)::int AS longest_streak,
                            SUM(run_len)::int AS total_listening_days,
                            ('Mrx-' || UPPER(SUBSTR(ENCODE(SHA256(CONVERT_TO(client_id, 'UTF8')), 'hex'), 1, 6))) AS handle
                        FROM runs
                        GROUP BY client_id
                    )
                    SELECT handle, current_streak, longest_streak, total_listening_days
                    FROM agg
                    WHERE total_listening_days > 0
                    ORDER BY current_streak DESC, longest_streak DESC, total_listening_days DESC, handle ASC
                    LIMIT $4 OFFSET $5",
                )
                .bind(self.threshold_seconds)
                .bind(today)
                .bind(yesterday)
                .bind(clamped_limit as i64)
                .bind(clamped_offset as i64)
                .fetch_all(pool)
                .await
                .map_err(|e| StreakError::Storage(e.to_string()))?;

                for row in rows {
                    entries.push(LeaderboardEntry {
                        handle: row
                            .try_get("handle")
                            .map_err(|e| StreakError::Storage(e.to_string()))?,
                        current_streak: row
                            .try_get("current_streak")
                            .map_err(|e| StreakError::Storage(e.to_string()))?,
                        longest_streak: row
                            .try_get("longest_streak")
                            .map_err(|e| StreakError::Storage(e.to_string()))?,
                        total_listening_days: row
                            .try_get("total_listening_days")
                            .map_err(|e| StreakError::Storage(e.to_string()))?,
                    });
                }
            }
        }

        Ok(entries)
    }

    async fn load_pg_client_days(
        &self,
        pool: &PgPool,
        client_id: &str,
    ) -> Result<HashMap<NaiveDate, DayBucket>, StreakError> {
        let rows = sqlx::query(
            "SELECT activity_date, listened_seconds, check_ins FROM streak_days WHERE client_id = $1",
        )
        .bind(client_id)
        .fetch_all(pool)
        .await
        .map_err(|e| StreakError::Storage(e.to_string()))?;

        let mut map = HashMap::with_capacity(rows.len());
        for row in rows {
            let d: NaiveDate = row
                .try_get("activity_date")
                .map_err(|e| StreakError::Storage(e.to_string()))?;
            let seconds: i32 = row
                .try_get("listened_seconds")
                .map_err(|e| StreakError::Storage(e.to_string()))?;
            let check_ins: i32 = row
                .try_get("check_ins")
                .map_err(|e| StreakError::Storage(e.to_string()))?;
            map.insert(d, DayBucket { seconds, check_ins });
        }
        Ok(map)
    }

    fn build_summary(
        &self,
        client_id: &str,
        days_opt: Option<&HashMap<NaiveDate, DayBucket>>,
        now: DateTime<Utc>,
        tz_offset_min: i32,
    ) -> Summary {
        let empty = HashMap::new();
        let days = days_opt.unwrap_or(&empty);
        let today = local_today(now, tz_offset_min);
        let today_key = today.format("%Y-%m-%d").to_string();
        let (current, longest, total_days) = self.compute_streaks(days, today);
        let today_sec = days.get(&today).map(|b| b.seconds).unwrap_or(0);

        let mut week_days = Vec::with_capacity(7);
        for offset in -6..=0 {
            let d = today + Duration::days(offset);
            let b = days.get(&d).cloned().unwrap_or_default();
            week_days.push(DayActivity {
                date: d.format("%Y-%m-%d").to_string(),
                listened_seconds: b.seconds,
                qualified: b.seconds >= self.threshold_seconds,
                check_ins: b.check_ins,
            });
        }

        Summary {
            client_id: client_id.to_string(),
            current_streak: current,
            longest_streak: longest,
            total_listening_days: total_days,
            today_listening_seconds: today_sec,
            daily_goal_seconds: self.daily_goal_seconds,
            threshold_seconds: self.threshold_seconds,
            qualified_today: today_sec >= self.threshold_seconds,
            today_date: today_key,
            week_days,
        }
    }

    fn compute_streaks(
        &self,
        days: &HashMap<NaiveDate, DayBucket>,
        today: NaiveDate,
    ) -> (i32, i32, i32) {
        if days.is_empty() {
            return (0, 0, 0);
        }
        let mut qualified: Vec<NaiveDate> = days
            .iter()
            .filter_map(|(d, b)| {
                if b.seconds >= self.threshold_seconds {
                    Some(*d)
                } else {
                    None
                }
            })
            .collect();
        let total = qualified.len() as i32;
        if total == 0 {
            return (0, 0, 0);
        }
        qualified.sort_unstable();

        let qualified_set: std::collections::HashSet<NaiveDate> =
            qualified.iter().copied().collect();
        let mut longest = 0;
        let mut run = 0;
        let mut prev: Option<NaiveDate> = None;
        for d in qualified {
            if prev.is_some_and(|p| (d - p).num_days() == 1) {
                run += 1;
            } else {
                run = 1;
            }
            if run > longest {
                longest = run;
            }
            prev = Some(d);
        }

        let mut cursor = if qualified_set.contains(&today) {
            today
        } else {
            let yesterday = today - Duration::days(1);
            if !qualified_set.contains(&yesterday) {
                return (0, longest, total);
            }
            yesterday
        };
        let mut current = 0;
        while qualified_set.contains(&cursor) {
            current += 1;
            cursor -= Duration::days(1);
        }
        (current, longest, total)
    }
}

trait NaiveDateExt {
    fn year_num(&self) -> i32;
    fn month_num(&self) -> u32;
    fn month0_eq(&self, other: Self) -> bool;
}

impl NaiveDateExt for NaiveDate {
    fn year_num(&self) -> i32 {
        chrono::Datelike::year(self)
    }
    fn month_num(&self) -> u32 {
        chrono::Datelike::month(self)
    }
    fn month0_eq(&self, other: Self) -> bool {
        chrono::Datelike::year(self) == chrono::Datelike::year(&other)
            && chrono::Datelike::month(self) == chrono::Datelike::month(&other)
    }
}

fn is_valid_client_id(raw: &str) -> bool {
    (3..=64).contains(&raw.len())
        && raw
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'_' | b'-'))
}

fn clamp_offset(offset_min: i32) -> i32 {
    offset_min.clamp(-720, 840)
}

fn local_today(now: DateTime<Utc>, tz_offset_min: i32) -> NaiveDate {
    let offset = FixedOffset::east_opt(clamp_offset(tz_offset_min) * 60)
        .unwrap_or_else(|| FixedOffset::east_opt(0).expect("zero offset valid"));
    now.with_timezone(&offset).date_naive()
}

fn resolve_local_date(
    now: DateTime<Utc>,
    requested: &str,
    tz_offset_min: i32,
) -> Result<NaiveDate, StreakError> {
    let trimmed = requested.trim();
    if trimmed.is_empty() {
        return Ok(local_today(now, tz_offset_min));
    }
    if trimmed.len() != 10 {
        return Err(StreakError::InvalidDate);
    }
    let parsed =
        NaiveDate::parse_from_str(trimmed, "%Y-%m-%d").map_err(|_| StreakError::InvalidDate)?;
    let parsed_utc = parsed
        .and_hms_opt(0, 0, 0)
        .expect("valid midnight")
        .and_utc();
    let diff_hours = (now - parsed_utc).num_seconds() as f64 / 3600.0;
    if !(-36.0..=48.0).contains(&diff_hours) {
        return Err(StreakError::InvalidDate);
    }
    Ok(parsed)
}

fn anonymized_handle(client_id: &str) -> String {
    let digest = Sha256::digest(client_id.as_bytes());
    let hex_str = hex::encode(digest);
    format!("Mrx-{}", hex_str[..6].to_ascii_uppercase())
}

#[cfg(test)]
mod tests {
    use super::*;
    use chrono::TimeZone;

    #[tokio::test]
    async fn streak_lifecycle_and_deduplication() {
        let store = StreakStore::new_in_memory(60, 900);
        let day1 = Utc.with_ymd_and_hms(2026, 12, 1, 10, 0, 0).unwrap();
        store.set_clock_for_test(Some(day1));

        let res = store
            .check_in(CheckInRequest {
                client_id: "device-alpha-01".into(),
                session_id: "sess-1".into(),
                track_id: Some("vid1".into()),
                listened_seconds: 30,
                local_date: String::new(),
                timezone_offset_minutes: 0,
            })
            .await
            .unwrap();
        assert!(!res.summary.qualified_today);
        assert_eq!(res.summary.current_streak, 0);

        let dup = store
            .check_in(CheckInRequest {
                client_id: "device-alpha-01".into(),
                session_id: "sess-1".into(),
                track_id: None,
                listened_seconds: 30,
                local_date: String::new(),
                timezone_offset_minutes: 0,
            })
            .await
            .unwrap();
        assert!(dup.deduplicated);
        assert_eq!(dup.summary.today_listening_seconds, 30);

        let qual = store
            .check_in(CheckInRequest {
                client_id: "device-alpha-01".into(),
                session_id: "sess-2".into(),
                track_id: None,
                listened_seconds: 45,
                local_date: String::new(),
                timezone_offset_minutes: 0,
            })
            .await
            .unwrap();
        assert!(qual.summary.qualified_today);
        assert_eq!(qual.summary.current_streak, 1);

        let day2 = day1 + Duration::days(1);
        store.set_clock_for_test(Some(day2));
        let d2 = store
            .check_in(CheckInRequest {
                client_id: "device-alpha-01".into(),
                session_id: "sess-3".into(),
                track_id: None,
                listened_seconds: 120,
                local_date: String::new(),
                timezone_offset_minutes: 0,
            })
            .await
            .unwrap();
        assert_eq!(d2.summary.current_streak, 2);
        assert_eq!(d2.summary.longest_streak, 2);

        let day4 = day1 + Duration::days(3);
        store.set_clock_for_test(Some(day4));
        let gap = store.get_summary("device-alpha-01", 0).await.unwrap();
        assert_eq!(gap.current_streak, 0);
        assert_eq!(gap.longest_streak, 2);
        assert_eq!(gap.total_listening_days, 2);
    }

    #[tokio::test]
    async fn rejects_forged_dates_and_bounds() {
        let store = StreakStore::new_in_memory(60, 900);
        store.set_clock_for_test(Some(Utc.with_ymd_and_hms(2026, 12, 2, 12, 0, 0).unwrap()));
        assert!(store
            .check_in(CheckInRequest {
                client_id: "valid-client-1".into(),
                session_id: "s1".into(),
                track_id: None,
                listened_seconds: 120,
                local_date: "2020-01-01".into(),
                timezone_offset_minutes: 0,
            })
            .await
            .is_err());
        assert!(store
            .check_in(CheckInRequest {
                client_id: "x".into(),
                session_id: "s1".into(),
                track_id: None,
                listened_seconds: 60,
                local_date: String::new(),
                timezone_offset_minutes: 0,
            })
            .await
            .is_err());
    }

    #[tokio::test]
    async fn leaderboard_enforces_deterministic_ordering_limits_and_pagination() {
        let store = StreakStore::new_in_memory(60, 900);
        let day1 = Utc.with_ymd_and_hms(2026, 12, 1, 10, 0, 0).unwrap();
        let day2 = day1 + Duration::days(1);
        store.set_clock_for_test(Some(day1));
        for (cid, sid) in [("alpha-1", "s1"), ("bravo-2", "s2"), ("charlie-3", "s3")] {
            store
                .check_in(CheckInRequest {
                    client_id: cid.into(),
                    session_id: sid.into(),
                    track_id: None,
                    listened_seconds: 120,
                    local_date: String::new(),
                    timezone_offset_minutes: 0,
                })
                .await
                .unwrap();
        }
        store.set_clock_for_test(Some(day2));
        store
            .check_in(CheckInRequest {
                client_id: "alpha-1".into(),
                session_id: "s1-d2".into(),
                track_id: None,
                listened_seconds: 120,
                local_date: String::new(),
                timezone_offset_minutes: 0,
            })
            .await
            .unwrap();

        let page1 = store.leaderboard_page(2, 0, 0).await.unwrap();
        let page2 = store.leaderboard_page(2, 2, 0).await.unwrap();
        assert_eq!(page1.len(), 2);
        assert_eq!(page2.len(), 1);
        assert_eq!(page1[0].handle, anonymized_handle("alpha-1"));
        assert_eq!(page1[0].current_streak, 2);
        assert!(page1[1].handle < page2[0].handle);
        assert!(store.leaderboard_page(100, -5, 0).await.unwrap().len() <= 50);
    }
}
