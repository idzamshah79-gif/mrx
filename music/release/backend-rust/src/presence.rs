use serde::Serialize;
use std::collections::HashMap;
use std::sync::{Mutex, RwLock};
use uuid::Uuid;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Platform {
    Android,
    Pc,
    Browser,
}

impl Platform {
    pub fn parse(raw: &str) -> Option<Self> {
        match raw {
            "android" => Some(Self::Android),
            "pc" => Some(Self::Pc),
            "browser" => Some(Self::Browser),
            _ => None,
        }
    }
}

pub fn is_valid_uuid(raw: &str) -> bool {
    if raw.len() != 36 {
        return false;
    }
    let bytes = raw.as_bytes();
    if bytes[8] != b'-' || bytes[13] != b'-' || bytes[18] != b'-' || bytes[23] != b'-' {
        return false;
    }
    Uuid::parse_str(raw).is_ok()
}

#[derive(Debug, Clone, Copy, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Counts {
    pub online: usize,
    pub android: usize,
    pub pc: usize,
    pub browser: usize,
    pub updated_at: i64,
}

#[derive(Debug, Clone, Copy)]
struct Entry {
    last_ms: i64,
    platform: Platform,
}

pub struct PresenceTracker {
    window_ms: i64,
    max_entries: usize,
    seen: Mutex<HashMap<String, Entry>>,
    counts: RwLock<Counts>,
}

impl PresenceTracker {
    pub fn new(window_ms: i64, max_entries: usize) -> Self {
        Self {
            window_ms,
            max_entries,
            seen: Mutex::new(HashMap::new()),
            counts: RwLock::new(Counts::default()),
        }
    }

    pub fn ping(&self, id: &str, platform: Platform, now_ms: i64) {
        let mut seen = self.seen.lock().expect("presence mutex poisoned");
        let normalized = id.to_ascii_lowercase();
        if !seen.contains_key(&normalized)
            && self.max_entries > 0
            && seen.len() >= self.max_entries
        {
            return;
        }
        seen.insert(
            normalized,
            Entry {
                last_ms: now_ms,
                platform,
            },
        );
    }

    pub fn close(&self, id: &str) {
        let mut seen = self.seen.lock().expect("presence mutex poisoned");
        seen.remove(&id.to_ascii_lowercase());
    }

    pub fn sweep(&self, now_ms: i64) {
        let cutoff = now_ms - self.window_ms;
        let mut next = Counts {
            updated_at: now_ms,
            ..Counts::default()
        };
        {
            let mut seen = self.seen.lock().expect("presence mutex poisoned");
            seen.retain(|_, entry| {
                if entry.last_ms < cutoff {
                    return false;
                }
                match entry.platform {
                    Platform::Android => next.android += 1,
                    Platform::Pc => next.pc += 1,
                    Platform::Browser => next.browser += 1,
                }
                true
            });
        }
        next.online = next.android + next.pc + next.browser;
        *self.counts.write().expect("presence rwlock poisoned") = next;
    }

    pub fn counts(&self) -> Counts {
        *self.counts.read().expect("presence rwlock poisoned")
    }
}

pub fn render_live_badge_svg(online: usize) -> String {
    let value = online.to_string();
    let len = value.len() as f64;
    let value_width = 8.25 * len + 24.0;
    let total_width = 124.25 + value_width;
    let text_x = (124.25 + value_width / 2.0) * 10.0;
    let text_length = 82.5 * len;
    format!(
        r##"<svg xmlns="http://www.w3.org/2000/svg" width="{total_width}" height="28" role="img" aria-label="LISTENING NOW: {value}"><title>LISTENING NOW: {value}</title><g shape-rendering="crispEdges"><rect width="124.25" height="28" fill="#0d1117"/><rect x="124.25" width="{value_width}" height="28" fill="#fb4f67"/></g><g fill="#fff" text-anchor="middle" font-family="Verdana,Geneva,DejaVu Sans,sans-serif" text-rendering="geometricPrecision" font-size="100"><text transform="scale(.1)" x="621.25" y="175" textLength="1002.5">LISTENING NOW</text><text transform="scale(.1)" x="{text_x}" y="175" textLength="{text_length}" font-weight="bold">{value}</text></g></svg>"##
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn live_badge_matches_shields_geometry() {
        let svg = render_live_badge_svg(1);
        assert_eq!(
            svg,
            r##"<svg xmlns="http://www.w3.org/2000/svg" width="156.5" height="28" role="img" aria-label="LISTENING NOW: 1"><title>LISTENING NOW: 1</title><g shape-rendering="crispEdges"><rect width="124.25" height="28" fill="#0d1117"/><rect x="124.25" width="32.25" height="28" fill="#fb4f67"/></g><g fill="#fff" text-anchor="middle" font-family="Verdana,Geneva,DejaVu Sans,sans-serif" text-rendering="geometricPrecision" font-size="100"><text transform="scale(.1)" x="621.25" y="175" textLength="1002.5">LISTENING NOW</text><text transform="scale(.1)" x="1403.75" y="175" textLength="82.5" font-weight="bold">1</text></g></svg>"##
        );
    }

    #[test]
    fn presence_tracks_and_expires_platforms() {
        let tracker = PresenceTracker::new(1_000, 10);
        let id = "3f2b8c1e-9a4d-4e6f-8b7a-1c2d3e4f5a6b";
        assert!(is_valid_uuid(id));
        assert!(!is_valid_uuid("not-a-uuid"));
        tracker.ping(id, Platform::Android, 100);
        tracker.sweep(500);
        assert_eq!(tracker.counts().online, 1);
        tracker.sweep(2_000);
        assert_eq!(tracker.counts().online, 0);
    }
}
