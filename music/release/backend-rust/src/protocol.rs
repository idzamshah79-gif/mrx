use serde::{Deserialize, Serialize};
use url::Url;

pub const FRAME_WELCOME: &str = "welcome";
pub const FRAME_STATE: &str = "state";
pub const FRAME_QUEUE: &str = "queue";
pub const FRAME_MEMBERS: &str = "members";
pub const FRAME_PONG: &str = "pong";
pub const FRAME_ERROR: &str = "error";
pub const FRAME_BYE: &str = "bye";
pub const FRAME_ACTIVITY: &str = "activity";

pub const FRAME_PING: &str = "ping";
pub const FRAME_CONTROL: &str = "control";
pub const FRAME_SYNC: &str = "sync";
pub const FRAME_SYNC_QUEUE: &str = "syncQueue";
pub const FRAME_REPORT: &str = "report";

pub const ACTION_PLAY: &str = "play";
pub const ACTION_PAUSE: &str = "pause";
pub const ACTION_SEEK: &str = "seek";
pub const ACTION_SET_TRACK: &str = "setTrack";
pub const ACTION_SET_QUEUE: &str = "setQueue";
pub const ACTION_QUEUE_ADD: &str = "queueAdd";
pub const ACTION_QUEUE_REMOVE: &str = "queueRemove";
pub const ACTION_QUEUE_CLEAR: &str = "queueClear";
pub const ACTION_QUEUE_MOVE: &str = "queueMove";
pub const ACTION_NEXT: &str = "next";
pub const ACTION_PREVIOUS: &str = "previous";
pub const ACTION_KICK: &str = "kick";
pub const ACTION_SET_MAX_MEMBERS: &str = "setMaxMembers";
pub const ACTION_SET_AUTOPLAY: &str = "setAutoplay";
pub const ACTION_SET_HOST_ONLY_CONTROL: &str = "setHostOnlyControl";

pub fn is_host_only_restricted_action(action: &str) -> bool {
    matches!(
        action,
        ACTION_PLAY
            | ACTION_PAUSE
            | ACTION_SEEK
            | ACTION_SET_TRACK
            | ACTION_SET_QUEUE
            | ACTION_QUEUE_ADD
            | ACTION_QUEUE_REMOVE
            | ACTION_QUEUE_CLEAR
            | ACTION_QUEUE_MOVE
            | ACTION_NEXT
            | ACTION_PREVIOUS
            | ACTION_SET_AUTOPLAY
    )
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct JoinRequest {
    pub user_id: String,
    pub device_id: String,
    pub display_name: String,
    #[serde(default)]
    pub avatar_url: Option<String>,
    #[serde(default)]
    pub max_members: Option<i32>,
    #[serde(default)]
    pub autoplay_enabled: Option<bool>,
}

impl JoinRequest {
    pub fn validate_and_normalize(&mut self) -> Result<(), String> {
        self.user_id = self.user_id.trim().to_string();
        if self.user_id.is_empty() || self.user_id.len() > 128 {
            return Err("userId must be between 1 and 128 characters".to_string());
        }
        self.device_id = self.device_id.trim().to_string();
        if self.device_id.is_empty() || self.device_id.len() > 128 {
            return Err("deviceId must be between 1 and 128 characters".to_string());
        }
        self.display_name = self.display_name.trim().to_string();
        if self.display_name.is_empty() || self.display_name.len() > 80 {
            return Err("displayName must be between 1 and 80 characters".to_string());
        }
        if let Some(raw_avatar) = &self.avatar_url {
            let trimmed = raw_avatar.trim();
            if trimmed.is_empty() {
                self.avatar_url = None;
            } else if trimmed.len() > 1000 {
                return Err("avatarUrl must not exceed 1000 characters".to_string());
            } else {
                let valid = Url::parse(trimmed)
                    .ok()
                    .is_some_and(|u| u.scheme() == "http" || u.scheme() == "https");
                if !valid {
                    return Err("avatarUrl must be an http(s) URL".to_string());
                }
                self.avatar_url = Some(trimmed.to_string());
            }
        }
        if let Some(max) = self.max_members {
            if !(2..=10).contains(&max) {
                return Err("maxMembers must be between 2 and 10".to_string());
            }
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_invalid_join_requests() {
        let mut req = JoinRequest {
            user_id: "u1".into(),
            device_id: "d1".into(),
            display_name: "Alice".into(),
            avatar_url: Some("javascript:alert(1)".into()),
            max_members: Some(5),
            autoplay_enabled: Some(true),
        };
        assert!(req.validate_and_normalize().is_err());

        req.avatar_url = Some(" https://example.com/a.png ".into());
        assert!(req.validate_and_normalize().is_ok());
        assert_eq!(req.avatar_url.as_deref(), Some("https://example.com/a.png"));
    }
}
