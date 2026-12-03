use std::sync::OnceLock;
use std::time::{Instant, SystemTime, UNIX_EPOCH};

struct ClockAnchor {
    epoch_wall_ms: i64,
    epoch_monotonic: Instant,
}

static ANCHOR: OnceLock<ClockAnchor> = OnceLock::new();

fn anchor() -> &'static ClockAnchor {
    ANCHOR.get_or_init(|| {
        let wall_ms = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis() as i64)
            .unwrap_or(0);
        ClockAnchor {
            epoch_wall_ms: wall_ms,
            epoch_monotonic: Instant::now(),
        }
    })
}

/// Returns Unix epoch milliseconds anchored monotonically from process start so
/// NTP adjustments never step the party playback clock backwards.
pub fn now_ms() -> i64 {
    let a = anchor();
    a.epoch_wall_ms + a.epoch_monotonic.elapsed().as_millis() as i64
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn monotonic_clock_never_steps_backwards() {
        let a = now_ms();
        std::thread::sleep(std::time::Duration::from_millis(2));
        let b = now_ms();
        assert!(b >= a);
    }
}
