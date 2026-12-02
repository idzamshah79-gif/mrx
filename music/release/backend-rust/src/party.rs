use crate::clock;
use crate::codes;
use crate::config::AppConfig;
use rand::rngs::OsRng;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use sqlx::{PgPool, Row};
use std::collections::{HashMap, HashSet};
use std::sync::Arc;
use subtle::ConstantTimeEq;
use tokio::sync::{Mutex, RwLock};

#[derive(Debug, Clone)]
pub struct PartyError {
    pub status: u16,
    pub code: String,
    pub message: String,
}

impl PartyError {
    pub fn new(status: u16, code: impl Into<String>, message: impl Into<String>) -> Self {
        Self {
            status,
            code: code.into(),
            message: message.into(),
        }
    }
}

impl std::fmt::Display for PartyError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{}", self.message)
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct Track {
    pub video_id: String,
    pub title: String,
    pub artist: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub thumbnail_url: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub duration_ms: Option<i64>,
    #[serde(default)]
    pub from_autoplay: bool,
}

impl Track {
    pub fn from_wire(raw: &Value) -> Option<Self> {
        let obj = raw.as_object()?;
        let vid = obj.get("videoId")?.as_str()?.trim();
        if vid.is_empty() {
            return None;
        }
        let video_id: String = vid.chars().take(128).collect();
        let title: String = obj
            .get("title")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .chars()
            .take(300)
            .collect();
        let artist: String = obj
            .get("artist")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .chars()
            .take(300)
            .collect();
        let thumbnail_url = obj
            .get("thumbnailUrl")
            .and_then(|v| v.as_str())
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| s.chars().take(1000).collect());
        let duration_ms = obj
            .get("durationMs")
            .and_then(|v| v.as_f64())
            .filter(|d| *d > 0.0)
            .map(|d| d as i64);
        let from_autoplay = obj
            .get("fromAutoplay")
            .and_then(|v| v.as_bool())
            .unwrap_or(false);
        Some(Self {
            video_id,
            title,
            artist,
            thumbnail_url,
            duration_ms,
            from_autoplay,
        })
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlaybackState {
    pub track: Option<Track>,
    pub queue: Vec<Track>,
    pub queue_index: isize,
    pub is_playing: bool,
    pub position_ms: i64,
    pub anchor_ms: i64,
    pub seq: i64,
    pub queue_seq: i64,
    pub updated_by: Option<String>,
    pub updated_at_ms: i64,
    pub started_by: Option<String>,
    pub started_by_name: Option<String>,
    pub autoplay_enabled: bool,
}

impl PlaybackState {
    pub fn new() -> Self {
        let now = clock::now_ms();
        Self {
            track: None,
            queue: Vec::new(),
            queue_index: -1,
            is_playing: false,
            position_ms: 0,
            anchor_ms: now,
            seq: 0,
            queue_seq: 0,
            updated_by: None,
            updated_at_ms: now,
            started_by: None,
            started_by_name: None,
            autoplay_enabled: false,
        }
    }

    pub fn position_at(&self, server_ms: i64) -> i64 {
        if !self.is_playing {
            return self.position_ms;
        }
        let elapsed = (server_ms - self.anchor_ms).max(0);
        let pos = self.position_ms + elapsed;
        if let Some(dur) = self.track.as_ref().and_then(|t| t.duration_ms) {
            if dur > 0 && pos > dur {
                return dur;
            }
        }
        pos
    }

    fn touch(&mut self, member_id: Option<&str>) {
        self.seq += 1;
        self.updated_by = member_id.map(ToString::to_string);
        self.updated_at_ms = clock::now_ms();
    }

    fn touch_queue(&mut self, member_id: Option<&str>) {
        self.queue_seq += 1;
        self.updated_by = member_id.map(ToString::to_string);
        self.updated_at_ms = clock::now_ms();
    }

    pub fn play(&mut self, member_id: &str, pos_override: Option<i64>, play_lead_ms: i64) {
        let now = clock::now_ms();
        let start_at = pos_override.unwrap_or_else(|| self.position_at(now)).max(0);
        self.position_ms = start_at;
        self.is_playing = true;
        self.anchor_ms = now + play_lead_ms;
        self.touch(Some(member_id));
    }

    pub fn pause(&mut self, member_id: &str, pos_override: Option<i64>) {
        let now = clock::now_ms();
        let pause_at = pos_override.unwrap_or_else(|| self.position_at(now)).max(0);
        self.position_ms = pause_at;
        self.is_playing = false;
        self.anchor_ms = now;
        self.touch(Some(member_id));
    }

    pub fn seek(&mut self, member_id: &str, position_ms: i64, play_lead_ms: i64) {
        self.position_ms = position_ms.max(0);
        let lead = if self.is_playing { play_lead_ms } else { 0 };
        self.anchor_ms = clock::now_ms() + lead;
        self.touch(Some(member_id));
    }

    #[allow(clippy::too_many_arguments)]
    pub fn set_track(
        &mut self,
        member_id: &str,
        track: Track,
        position_ms: i64,
        is_playing: bool,
        queue_index: Option<isize>,
        member_name: &str,
        play_lead_ms: i64,
    ) {
        let vid = track.video_id.clone();
        self.track = Some(track);
        self.position_ms = position_ms.max(0);
        self.is_playing = is_playing;
        let lead = if self.is_playing { play_lead_ms } else { 0 };
        self.anchor_ms = clock::now_ms() + lead;

        if let Some(qi) = queue_index {
            if qi >= 0
                && (qi as usize) < self.queue.len()
                && self.queue[qi as usize].video_id == vid
            {
                self.queue_index = qi;
            } else {
                self.queue_index = nearest_index_of(&self.queue, &vid, self.queue_index);
            }
        } else {
            self.queue_index = nearest_index_of(&self.queue, &vid, self.queue_index);
        }

        self.started_by = Some(member_id.to_string());
        self.started_by_name = Some(member_name.to_string());
        self.touch(Some(member_id));
    }

    pub fn set_queue(
        &mut self,
        member_id: &str,
        queue: Vec<Track>,
        mut queue_index: isize,
        max_upcoming_queue: usize,
        max_queue_length: usize,
    ) {
        if let Some(current) = &self.track {
            let valid_at_idx = queue_index >= 0
                && (queue_index as usize) < queue.len()
                && queue[queue_index as usize].video_id == current.video_id;
            if !valid_at_idx {
                queue_index = nearest_index_of(&queue, &current.video_id, queue_index);
            }
        }

        if queue_index >= 0 && (queue_index as usize) < queue.len() {
            let qi = queue_index as usize;
            let end_upcoming = (qi + 1 + max_upcoming_queue).min(queue.len());
            self.queue = queue[..end_upcoming].to_vec();
            self.queue_index = queue_index;
        } else {
            let take_len = queue.len().min(max_queue_length);
            self.queue = queue[..take_len].to_vec();
            if queue_index >= 0 && (queue_index as usize) < self.queue.len() {
                self.queue_index = queue_index;
            } else {
                self.queue_index = -1;
            }
        }
        self.touch_queue(Some(member_id));
    }

    pub fn add_upcoming(
        &mut self,
        member_id: &str,
        tracks: Vec<Track>,
        play_next: bool,
        max_upcoming_queue: usize,
    ) -> Result<(), &'static str> {
        let current_upcoming = if self.queue_index >= 0 {
            self.queue
                .len()
                .saturating_sub(1 + self.queue_index as usize)
        } else {
            self.queue.len()
        };
        let slots_left = max_upcoming_queue.saturating_sub(current_upcoming);
        if slots_left == 0 {
            return Err("queue_full");
        }

        let mut to_add = without_queued_autoplay(&self.queue, self.queue_index, &tracks);
        if to_add.is_empty() && !tracks.is_empty() {
            return Ok(());
        }
        if to_add.len() > slots_left {
            to_add.truncate(slots_left);
        }
        if to_add.is_empty() {
            return Err("no_tracks");
        }

        if play_next && self.queue_index >= 0 && (self.queue_index as usize) < self.queue.len() {
            let insert_at = self.queue_index as usize + 1;
            let mut next_q = Vec::with_capacity(self.queue.len() + to_add.len());
            next_q.extend_from_slice(&self.queue[..insert_at]);
            next_q.extend(to_add);
            next_q.extend_from_slice(&self.queue[insert_at..]);
            self.queue = next_q;
        } else {
            self.queue.extend(to_add);
        }
        self.touch_queue(Some(member_id));
        Ok(())
    }

    pub fn remove_upcoming(&mut self, member_id: &str, video_id: &str) -> bool {
        let Some(match_idx) = self.queue.iter().position(|t| t.video_id == video_id) else {
            return false;
        };
        if self.queue_index >= 0 && match_idx == self.queue_index as usize {
            return false;
        }
        self.queue.remove(match_idx);
        if self.queue_index > match_idx as isize {
            self.queue_index -= 1;
        }
        self.touch_queue(Some(member_id));
        true
    }

    pub fn clear_upcoming(&mut self, member_id: &str) -> bool {
        if self.queue_index >= 0 {
            let qi = self.queue_index as usize;
            if self.queue.len() <= qi + 1 {
                return false;
            }
            self.queue.truncate(qi + 1);
        } else {
            if self.queue.is_empty() {
                return false;
            }
            self.queue.clear();
        }
        self.touch_queue(Some(member_id));
        true
    }

    pub fn move_upcoming(
        &mut self,
        member_id: &str,
        mut from_idx: isize,
        to_idx: isize,
        video_id: Option<&str>,
    ) -> bool {
        if let Some(vid) = video_id.filter(|v| !v.is_empty()) {
            let Some(found) = self.queue.iter().position(|t| t.video_id == vid) else {
                return false;
            };
            from_idx = found as isize;
        }
        let len = self.queue.len() as isize;
        if from_idx < 0 || from_idx >= len || to_idx < 0 || to_idx >= len {
            return false;
        }
        if from_idx <= self.queue_index || to_idx <= self.queue_index {
            return false;
        }
        if from_idx == to_idx {
            return true;
        }
        let item = self.queue.remove(from_idx as usize);
        self.queue.insert(to_idx as usize, item);
        self.touch_queue(Some(member_id));
        true
    }

    pub fn step(
        &mut self,
        member_id: &str,
        delta: isize,
        member_name: &str,
        play_lead_ms: i64,
    ) -> bool {
        let target = self.queue_index + delta;
        if target < 0 || (target as usize) >= self.queue.len() {
            return false;
        }
        let track = self.queue[target as usize].clone();
        self.set_track(
            member_id,
            track,
            0,
            true,
            Some(target),
            member_name,
            play_lead_ms,
        );
        true
    }

    pub fn set_autoplay(&mut self, member_id: &str, enabled: bool) {
        if self.autoplay_enabled == enabled {
            return;
        }
        self.autoplay_enabled = enabled;
        self.updated_by = Some(member_id.to_string());
        self.updated_at_ms = clock::now_ms();
    }

    pub fn to_wire(&self, server_ms: i64) -> Value {
        json!({
            "seq": self.seq,
            "track": self.track,
            "queueSeq": self.queue_seq,
            "queueIndex": self.queue_index,
            "queueLength": self.queue.len(),
            "isPlaying": self.is_playing,
            "positionMs": self.position_ms,
            "anchorMs": self.anchor_ms,
            "effectivePositionMs": self.position_at(server_ms),
            "updatedBy": self.updated_by,
            "startedBy": self.started_by,
            "startedByName": self.started_by_name,
            "autoplayEnabled": self.autoplay_enabled,
            "updatedAtMs": self.updated_at_ms,
        })
    }

    pub fn queue_to_wire(&self) -> Value {
        json!({
            "seq": self.queue_seq,
            "index": self.queue_index,
            "items": self.queue,
        })
    }
}

impl Default for PlaybackState {
    fn default() -> Self {
        Self::new()
    }
}

fn nearest_index_of(queue: &[Track], video_id: &str, around: isize) -> isize {
    let next_i = around + 1;
    if next_i >= 0 && (next_i as usize) < queue.len() && queue[next_i as usize].video_id == video_id
    {
        return next_i;
    }
    let prev_i = around - 1;
    if prev_i >= 0 && (prev_i as usize) < queue.len() && queue[prev_i as usize].video_id == video_id
    {
        return prev_i;
    }
    let mut best: isize = -1;
    let mut best_distance: isize = 0;
    for (i, item) in queue.iter().enumerate() {
        if item.video_id != video_id {
            continue;
        }
        let mut distance = i as isize - around;
        if distance < 0 {
            distance = -distance * 2 + 1;
        }
        if best == -1 || distance < best_distance {
            best = i as isize;
            best_distance = distance;
        }
    }
    best
}

fn without_queued_autoplay(queue: &[Track], queue_index: isize, tracks: &[Track]) -> Vec<Track> {
    let start = (queue_index + 1).max(0) as usize;
    let mut waiting = HashSet::new();
    for item in queue.iter().skip(start) {
        waiting.insert(item.video_id.clone());
    }
    let mut out = Vec::with_capacity(tracks.len());
    for tr in tracks {
        if tr.from_autoplay {
            if waiting.contains(&tr.video_id) {
                continue;
            }
            waiting.insert(tr.video_id.clone());
        }
        out.push(tr.clone());
    }
    out
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Member {
    pub member_id: String,
    pub user_id: String,
    pub device_id: String,
    pub display_name: String,
    pub avatar_url: Option<String>,
    pub token: String,
    pub is_host: bool,
    pub connected: bool,
    pub joined_at_ms: i64,
    pub last_seen_ms: i64,
    #[serde(skip)]
    pub control_budget: f64,
    #[serde(skip)]
    pub control_budget_at_ms: i64,
    #[serde(skip)]
    pub frame_budget: f64,
    #[serde(skip)]
    pub frame_budget_at_ms: i64,
}

impl Member {
    pub fn to_wire(&self) -> Value {
        json!({
            "memberId": self.member_id,
            "userId": self.user_id,
            "displayName": self.display_name,
            "avatarUrl": self.avatar_url,
            "isHost": self.is_host,
            "connected": self.connected,
            "joinedAtMs": self.joined_at_ms,
            "lastSeenMs": self.last_seen_ms,
        })
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Party {
    pub code: String,
    pub members: HashMap<String, Member>,
    pub playback: PlaybackState,
    pub max_members: usize,
    pub host_only_control: bool,
    pub created_at_ms: i64,
    pub touched_at_ms: i64,
    pub empty_since_ms: Option<i64>,
}

impl Party {
    pub fn new_with_max_members(code: String, max_members: usize) -> Self {
        let clamped = if !(2..=10).contains(&max_members) {
            5
        } else {
            max_members
        };
        let now = clock::now_ms();
        Self {
            code,
            members: HashMap::new(),
            playback: PlaybackState::new(),
            max_members: clamped,
            host_only_control: false,
            created_at_ms: now,
            touched_at_ms: now,
            empty_since_ms: Some(now),
        }
    }

    pub fn touch(&mut self) {
        self.touched_at_ms = clock::now_ms();
    }

    #[allow(clippy::too_many_arguments)]
    pub fn join(
        &mut self,
        user_id: &str,
        device_id: &str,
        display_name: &str,
        avatar_url: Option<String>,
        rejoin_token: &str,
        control_rps: f64,
        frame_rps: f64,
    ) -> Result<Member, PartyError> {
        let now = clock::now_ms();
        if let Some((_, existing)) = self
            .members
            .iter_mut()
            .find(|(_, m)| m.device_id == device_id)
        {
            if !constant_time_eq(&existing.token, rejoin_token) {
                return Err(PartyError::new(
                    401,
                    "rejoin_denied",
                    "This device is already in that party. Rejoin from the app it was joined from.",
                ));
            }
            existing.display_name = display_name.to_string();
            existing.avatar_url = avatar_url;
            existing.user_id = user_id.to_string();
            existing.last_seen_ms = now;
            let copy = existing.clone();
            self.touch();
            return Ok(copy);
        }

        if self.members.len() >= self.max_members {
            return Err(PartyError::new(
                409,
                "party_full",
                format!("This party is full ({} devices).", self.max_members),
            ));
        }

        let is_host = self.members.is_empty();
        let member = Member {
            member_id: random_hex(8),
            user_id: user_id.to_string(),
            device_id: device_id.to_string(),
            display_name: display_name.to_string(),
            avatar_url,
            token: random_hex(24),
            is_host,
            connected: false,
            joined_at_ms: now,
            last_seen_ms: now,
            control_budget: control_rps,
            control_budget_at_ms: now,
            frame_budget: frame_rps,
            frame_budget_at_ms: now,
        };
        self.members
            .insert(member.member_id.clone(), member.clone());
        self.touch();
        Ok(member)
    }

    pub fn authenticate(&self, token: &str) -> Result<Member, PartyError> {
        for m in self.members.values() {
            if constant_time_eq(&m.token, token) {
                return Ok(m.clone());
            }
        }
        Err(PartyError::new(
            401,
            "bad_token",
            "This device is not a member of that party.",
        ))
    }

    pub fn set_max_members(&mut self, actor_id: &str, max_members: i32) -> Result<(), PartyError> {
        let is_host = self.members.get(actor_id).is_some_and(|m| m.is_host);
        if !is_host {
            return Err(PartyError::new(
                403,
                "host_only",
                "Only the host can change the party size.",
            ));
        }
        if !(2..=10).contains(&max_members) {
            return Err(PartyError::new(
                422,
                "invalid_capacity",
                "Party size must be between 2 and 10.",
            ));
        }
        if (max_members as usize) < self.members.len() {
            return Err(PartyError::new(
                409,
                "party_too_small",
                "Party size cannot be smaller than the current member count.",
            ));
        }
        self.max_members = max_members as usize;
        self.touch();
        Ok(())
    }

    pub fn set_host_only_control(
        &mut self,
        actor_id: &str,
        enabled: bool,
    ) -> Result<(), PartyError> {
        let is_host = self.members.get(actor_id).is_some_and(|m| m.is_host);
        if !is_host {
            return Err(PartyError::new(
                403,
                "host_only",
                "Only the host can change who controls the music.",
            ));
        }
        if self.host_only_control == enabled {
            return Ok(());
        }
        self.host_only_control = enabled;
        self.touch();
        Ok(())
    }

    pub fn may_control(&self, member_id: &str) -> bool {
        if !self.host_only_control {
            return true;
        }
        self.members.get(member_id).is_some_and(|m| m.is_host)
    }

    pub fn remove(&mut self, member_id: &str) -> Option<Member> {
        let removed = self.members.remove(member_id)?;
        if removed.is_host && !self.members.is_empty() {
            if let Some(next_id) = self
                .members
                .values()
                .min_by_key(|m| m.joined_at_ms)
                .map(|m| m.member_id.clone())
            {
                if let Some(m) = self.members.get_mut(&next_id) {
                    m.is_host = true;
                }
            }
        }
        self.touch();
        self.refresh_emptiness();
        Some(removed)
    }

    pub fn spend_control_budget(&mut self, member_id: &str, rps: f64) -> bool {
        let Some(m) = self.members.get_mut(member_id) else {
            return false;
        };
        let now = clock::now_ms();
        let elapsed_s = ((now - m.control_budget_at_ms).max(0) as f64) / 1000.0;
        m.control_budget = (m.control_budget + elapsed_s * rps).min(rps);
        m.control_budget_at_ms = now;
        if m.control_budget < 1.0 {
            return false;
        }
        m.control_budget -= 1.0;
        true
    }

    pub fn spend_frame_budget(&mut self, member_id: &str, rps: f64) -> bool {
        let Some(m) = self.members.get_mut(member_id) else {
            return false;
        };
        let now = clock::now_ms();
        let elapsed_s = ((now - m.frame_budget_at_ms).max(0) as f64) / 1000.0;
        m.frame_budget = (m.frame_budget + elapsed_s * rps).min(rps);
        m.frame_budget_at_ms = now;
        if m.frame_budget < 1.0 {
            return false;
        }
        m.frame_budget -= 1.0;
        true
    }

    pub fn mark_connected(&mut self, member_id: &str, connected: bool) {
        if let Some(m) = self.members.get_mut(member_id) {
            m.connected = connected;
            m.last_seen_ms = clock::now_ms();
        }
        self.touch();
        self.refresh_emptiness();
    }

    pub fn refresh_emptiness(&mut self) {
        let any_conn = self.members.values().any(|m| m.connected);
        if any_conn {
            self.empty_since_ms = None;
        } else if self.empty_since_ms.is_none() {
            self.empty_since_ms = Some(clock::now_ms());
        }
    }

    pub fn expired_member_ids(&self, now_ms: i64, grace_ms: i64) -> Vec<String> {
        self.members
            .values()
            .filter(|m| !m.connected && now_ms - m.last_seen_ms > grace_ms)
            .map(|m| m.member_id.clone())
            .collect()
    }

    pub fn is_expired(&self, now_ms: i64, max_age_ms: i64, empty_ttl_ms: i64) -> bool {
        if now_ms - self.created_at_ms > max_age_ms {
            return true;
        }
        if let Some(empty_since) = self.empty_since_ms {
            return now_ms - empty_since > empty_ttl_ms;
        }
        false
    }

    pub fn ordered_members(&self) -> Vec<&Member> {
        let mut list: Vec<&Member> = self.members.values().collect();
        list.sort_by_key(|m| m.joined_at_ms);
        list
    }

    pub fn preview_wire(&self) -> Value {
        let ordered = self.ordered_members();
        let mut host_name = "";
        let members: Vec<Value> = ordered
            .iter()
            .map(|m| {
                if m.is_host {
                    host_name = &m.display_name;
                }
                json!({
                    "displayName": m.display_name,
                    "avatarUrl": m.avatar_url,
                    "isHost": m.is_host,
                })
            })
            .collect();
        json!({
            "code": self.code,
            "hostName": host_name,
            "memberCount": self.members.len(),
            "maxMembers": self.max_members,
            "isFull": self.members.len() >= self.max_members,
            "members": members,
        })
    }

    pub fn to_wire(&self) -> Value {
        let now = clock::now_ms();
        let members: Vec<Value> = self
            .ordered_members()
            .into_iter()
            .map(Member::to_wire)
            .collect();
        json!({
            "code": self.code,
            "createdAtMs": self.created_at_ms,
            "maxMembers": self.max_members,
            "hostOnlyControl": self.host_only_control,
            "members": members,
            "playback": self.playback.to_wire(now),
            "queue": self.playback.queue_to_wire(),
            "serverMs": now,
        })
    }
}

#[derive(Clone)]
pub struct PartyStore {
    parties: Arc<RwLock<HashMap<String, Arc<Mutex<Party>>>>>,
    pg_pool: Option<PgPool>,
}

impl PartyStore {
    pub fn new_in_memory() -> Self {
        Self {
            parties: Arc::new(RwLock::new(HashMap::new())),
            pg_pool: None,
        }
    }

    pub fn new_postgres(pool: PgPool) -> Self {
        Self {
            parties: Arc::new(RwLock::new(HashMap::new())),
            pg_pool: Some(pool),
        }
    }

    pub async fn len(&self) -> usize {
        self.parties.read().await.len()
    }

    pub async fn is_empty(&self) -> bool {
        self.parties.read().await.is_empty()
    }

    pub async fn member_count(&self) -> usize {
        let list: Vec<Arc<Mutex<Party>>> = self.parties.read().await.values().cloned().collect();
        let mut total = 0;
        for p in list {
            total += p.lock().await.members.len();
        }
        total
    }

    pub async fn create_with_limits(
        &self,
        max_parties: usize,
        max_members: usize,
    ) -> Result<Arc<Mutex<Party>>, PartyError> {
        let mut map = self.parties.write().await;
        if max_parties > 0 && map.len() >= max_parties {
            return Err(PartyError::new(
                503,
                "server_full",
                "The party server is busy. Please try again in a few minutes.",
            ));
        }
        for _ in 0..12 {
            let code = codes::new_code();
            if let std::collections::hash_map::Entry::Vacant(e) = map.entry(code) {
                let p = Arc::new(Mutex::new(Party::new_with_max_members(
                    e.key().clone(),
                    max_members,
                )));
                e.insert(Arc::clone(&p));
                return Ok(p);
            }
        }
        Err(PartyError::new(
            503,
            "code_exhausted",
            "Could not allocate a party code.",
        ))
    }

    pub async fn get(&self, code: &str) -> Result<Arc<Mutex<Party>>, PartyError> {
        let norm = codes::normalise(code);
        if let Some(p) = self.parties.read().await.get(&norm).cloned() {
            return Ok(p);
        }
        if let Some(pool) = &self.pg_pool {
            if let Some(restored) = self.load_from_postgres(pool, &norm).await {
                let arc = Arc::new(Mutex::new(restored));
                self.parties.write().await.insert(norm, Arc::clone(&arc));
                return Ok(arc);
            }
        }
        Err(PartyError::new(
            404,
            "no_such_party",
            "No party with that code.",
        ))
    }

    pub async fn find(&self, code: &str) -> Option<Arc<Mutex<Party>>> {
        let norm = codes::normalise(code);
        if let Some(p) = self.parties.read().await.get(&norm).cloned() {
            return Some(p);
        }
        if let Some(pool) = &self.pg_pool {
            if let Some(restored) = self.load_from_postgres(pool, &norm).await {
                let arc = Arc::new(Mutex::new(restored));
                self.parties.write().await.insert(norm, Arc::clone(&arc));
                return Some(arc);
            }
        }
        None
    }

    pub async fn drop_party(&self, code: &str) {
        let norm = codes::normalise(code);
        self.parties.write().await.remove(&norm);
        if let Some(pool) = &self.pg_pool {
            let _ = sqlx::query("DELETE FROM parties WHERE code = $1")
                .bind(&norm)
                .execute(pool)
                .await;
        }
    }

    pub async fn all(&self) -> Vec<Arc<Mutex<Party>>> {
        self.parties.read().await.values().cloned().collect()
    }

    pub async fn persist_snapshot(&self, party: &Party, cfg: &AppConfig) {
        let Some(pool) = &self.pg_pool else {
            return;
        };
        let Ok(state_json) = serde_json::to_value(party) else {
            return;
        };
        let ttl_secs = (cfg.party_max_age_ms / 1000).max(60) as f64;
        let Ok(mut tx) = pool.begin().await else {
            return;
        };
        let _ = sqlx::query(
            "INSERT INTO parties (code, max_members, host_only_control, state_json, created_at_ms, touched_at_ms, empty_since_ms, expires_at, updated_at)
             VALUES ($1, $2, $3, $4, $5, $6, $7, NOW() + ($8 * INTERVAL '1 second'), NOW())
             ON CONFLICT (code) DO UPDATE SET
               max_members = EXCLUDED.max_members,
               host_only_control = EXCLUDED.host_only_control,
               state_json = EXCLUDED.state_json,
               touched_at_ms = EXCLUDED.touched_at_ms,
               empty_since_ms = EXCLUDED.empty_since_ms,
               expires_at = EXCLUDED.expires_at,
               updated_at = NOW()",
        )
        .bind(&party.code)
        .bind(party.max_members as i32)
        .bind(party.host_only_control)
        .bind(state_json)
        .bind(party.created_at_ms)
        .bind(party.touched_at_ms)
        .bind(party.empty_since_ms)
        .bind(ttl_secs)
        .execute(&mut *tx)
        .await;

        let _ = sqlx::query("DELETE FROM party_members WHERE party_code = $1")
            .bind(&party.code)
            .execute(&mut *tx)
            .await;

        for m in party.members.values() {
            let _ = sqlx::query(
                "INSERT INTO party_members (party_code, member_id, user_id, device_id, display_name, avatar_url, token_hash, is_host, joined_at_ms, last_seen_ms)
                 VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10)",
            )
            .bind(&party.code)
            .bind(&m.member_id)
            .bind(&m.user_id)
            .bind(&m.device_id)
            .bind(&m.display_name)
            .bind(&m.avatar_url)
            .bind(token_sha256(&m.token))
            .bind(m.is_host)
            .bind(m.joined_at_ms)
            .bind(m.last_seen_ms)
            .execute(&mut *tx)
            .await;
        }
        let _ = tx.commit().await;
    }

    async fn load_from_postgres(&self, pool: &PgPool, code: &str) -> Option<Party> {
        let row =
            sqlx::query("SELECT state_json FROM parties WHERE code = $1 AND expires_at > NOW()")
                .bind(code)
                .fetch_optional(pool)
                .await
                .ok()
                .flatten()?;
        let val: Value = row.try_get("state_json").ok()?;
        let mut party: Party = serde_json::from_value(val).ok()?;
        let now = clock::now_ms();
        for m in party.members.values_mut() {
            m.connected = false;
            m.control_budget = 25.0;
            m.control_budget_at_ms = now;
            m.frame_budget = 30.0;
            m.frame_budget_at_ms = now;
        }
        party.refresh_emptiness();
        Some(party)
    }

    pub async fn sweep(&self, now_ms: i64, cfg: &AppConfig) -> Vec<Arc<Mutex<Party>>> {
        let entries: Vec<(String, Arc<Mutex<Party>>)> = {
            let map = self.parties.read().await;
            map.iter()
                .map(|(k, v)| (k.clone(), Arc::clone(v)))
                .collect()
        };
        let mut changed = Vec::new();
        let mut expired_codes = Vec::new();
        for (code, party_arc) in entries {
            let mut p = party_arc.lock().await;
            let gone = p.expired_member_ids(now_ms, cfg.disconnect_grace_ms);
            for mid in &gone {
                p.remove(mid);
            }
            let expired = p.is_expired(now_ms, cfg.party_max_age_ms, cfg.empty_party_ttl_ms);
            if expired {
                expired_codes.push(code);
            } else if !gone.is_empty() {
                drop(p);
                changed.push(party_arc);
            }
        }
        if !expired_codes.is_empty() {
            let mut map = self.parties.write().await;
            for code in &expired_codes {
                map.remove(code);
            }
            if let Some(pool) = &self.pg_pool {
                for code in &expired_codes {
                    let _ = sqlx::query("DELETE FROM parties WHERE code = $1")
                        .bind(code)
                        .execute(pool)
                        .await;
                }
            }
        }
        if let Some(pool) = &self.pg_pool {
            let _ = sqlx::query("DELETE FROM parties WHERE expires_at <= NOW()")
                .execute(pool)
                .await;
            let _ = sqlx::query("DELETE FROM idempotency_keys WHERE expires_at <= NOW()")
                .execute(pool)
                .await;
        }
        changed
    }
}

pub fn constant_time_eq(a: &str, b: &str) -> bool {
    if a.len() != b.len() {
        return false;
    }
    a.as_bytes().ct_eq(b.as_bytes()).into()
}

fn random_hex(num_bytes: usize) -> String {
    let mut buf = vec![0u8; num_bytes];
    OsRng.fill_bytes(&mut buf);
    hex::encode(buf)
}

fn token_sha256(token: &str) -> String {
    hex::encode(Sha256::digest(token.as_bytes()))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejoin_without_matching_token_is_refused_and_valid_rejoin_keeps_token() {
        let mut party = Party::new_with_max_members("ABC123".into(), 5);
        let host = party
            .join("u_host", "d_host", "Host", None, "", 25.0, 30.0)
            .unwrap();
        let err = party
            .join("u_attacker", "d_host", "Attacker", None, "", 25.0, 30.0)
            .unwrap_err();
        assert_eq!(err.status, 401);
        assert_eq!(err.code, "rejoin_denied");
        assert_eq!(party.members.len(), 1);

        let wrong_err = party
            .join("u_host", "d_host", "Host", None, "wrongtoken", 25.0, 30.0)
            .unwrap_err();
        assert_eq!(wrong_err.status, 401);

        let restored = party
            .join("u_host", "d_host", "Renamed", None, &host.token, 25.0, 30.0)
            .unwrap();
        assert_eq!(restored.member_id, host.member_id);
        assert_eq!(restored.token, host.token);
        assert_eq!(restored.display_name, "Renamed");
        assert!(restored.is_host);
    }

    #[test]
    fn host_only_control_enforces_host_role() {
        let mut party = Party::new_with_max_members("DEF456".into(), 5);
        let host = party
            .join("u1", "d1", "Host", None, "", 25.0, 30.0)
            .unwrap();
        let guest = party
            .join("u2", "d2", "Guest", None, "", 25.0, 30.0)
            .unwrap();

        assert!(party.may_control(&guest.member_id));
        assert!(party.set_host_only_control(&guest.member_id, true).is_err());
        party.set_host_only_control(&host.member_id, true).unwrap();
        assert!(!party.may_control(&guest.member_id));
        assert!(party.may_control(&host.member_id));
    }
}
