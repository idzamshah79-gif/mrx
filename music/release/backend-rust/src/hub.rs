use serde_json::Value;
use std::collections::HashMap;
use std::sync::{Arc, RwLock};
use tokio::sync::mpsc;

#[derive(Debug, Clone)]
pub enum OutboundFrame {
    Text(Arc<str>),
    Close,
}

#[derive(Clone)]
pub struct ConnectionHandle {
    pub conn_id: u64,
    pub sender: mpsc::Sender<OutboundFrame>,
}

/// Hub coordinates active WebSocket rooms via bounded per-socket channels so
/// slow clients never stall broadcasts or party heartbeats.
pub struct Hub {
    rooms: RwLock<HashMap<String, HashMap<String, ConnectionHandle>>>,
}

impl Default for Hub {
    fn default() -> Self {
        Self::new()
    }
}

impl Hub {
    pub fn new() -> Self {
        Self {
            rooms: RwLock::new(HashMap::new()),
        }
    }

    pub fn attach(
        &self,
        code: &str,
        member_id: &str,
        conn_id: u64,
    ) -> mpsc::Receiver<OutboundFrame> {
        let (tx, rx) = mpsc::channel(64);
        let prev = {
            let mut rooms = self.rooms.write().expect("hub rwlock poisoned");
            let room = rooms.entry(code.to_string()).or_default();
            room.insert(
                member_id.to_string(),
                ConnectionHandle {
                    conn_id,
                    sender: tx,
                },
            )
        };
        if let Some(old) = prev {
            let _ = old.sender.try_send(OutboundFrame::Close);
        }
        rx
    }

    pub fn detach(&self, code: &str, member_id: &str, conn_id: u64) {
        let mut rooms = self.rooms.write().expect("hub rwlock poisoned");
        let Some(room) = rooms.get_mut(code) else {
            return;
        };
        let matches = room.get(member_id).is_some_and(|h| h.conn_id == conn_id);
        if matches {
            room.remove(member_id);
        }
        if room.is_empty() {
            rooms.remove(code);
        }
    }

    pub fn send(&self, code: &str, member_id: &str, payload: &Value) {
        let text: Arc<str> = Arc::from(payload.to_string());
        let sender = {
            let rooms = self.rooms.read().expect("hub rwlock poisoned");
            rooms
                .get(code)
                .and_then(|r| r.get(member_id))
                .map(|h| h.sender.clone())
        };
        if let Some(tx) = sender {
            let _ = tx.try_send(OutboundFrame::Text(text));
        }
    }

    pub fn close_member(&self, code: &str, member_id: &str) {
        let sender = {
            let rooms = self.rooms.read().expect("hub rwlock poisoned");
            rooms
                .get(code)
                .and_then(|r| r.get(member_id))
                .map(|h| h.sender.clone())
        };
        if let Some(tx) = sender {
            let _ = tx.try_send(OutboundFrame::Close);
        }
    }

    pub fn broadcast(&self, code: &str, payload: &Value, skip_member_id: Option<&str>) {
        let text: Arc<str> = Arc::from(payload.to_string());
        let targets: Vec<mpsc::Sender<OutboundFrame>> = {
            let rooms = self.rooms.read().expect("hub rwlock poisoned");
            let Some(room) = rooms.get(code) else {
                return;
            };
            room.iter()
                .filter(|(mid, _)| skip_member_id != Some(mid.as_str()))
                .map(|(_, handle)| handle.sender.clone())
                .collect()
        };
        for tx in targets {
            let _ = tx.try_send(OutboundFrame::Text(Arc::clone(&text)));
        }
    }

    pub fn members_online(&self, code: &str) -> Vec<String> {
        let rooms = self.rooms.read().expect("hub rwlock poisoned");
        rooms
            .get(code)
            .map(|room| room.keys().cloned().collect())
            .unwrap_or_default()
    }

    pub fn active_codes(&self) -> Vec<String> {
        let rooms = self.rooms.read().expect("hub rwlock poisoned");
        rooms.keys().cloned().collect()
    }

    pub fn drop_party(&self, code: &str) {
        let removed = {
            let mut rooms = self.rooms.write().expect("hub rwlock poisoned");
            rooms.remove(code)
        };
        if let Some(room) = removed {
            for handle in room.into_values() {
                let _ = handle.sender.try_send(OutboundFrame::Close);
            }
        }
    }
}
