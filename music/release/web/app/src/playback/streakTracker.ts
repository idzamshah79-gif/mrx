import { flushPendingCheckIns, readStreakState, recordListeningSeconds } from '@/state/streak';
import { getAudio, usePlayer } from '@/state/player';

const TICK_MS = 5000;

export function startStreakTracker(): () => void {
  let lastTrackId = '';
  let lastMediaTime = 0;

  void flushPendingCheckIns();

  const timer = window.setInterval(() => {
    const state = usePlayer.getState();
    const audio = getAudio();
    const track = state.nowPlaying;
    if (!track || state.status !== 'playing' || !audio || audio.paused) {
      lastMediaTime = audio?.currentTime ?? 0;
      lastTrackId = track?.videoId ?? '';
      return;
    }

    const currentTime = Number.isFinite(audio.currentTime) ? audio.currentTime : 0;
    if (track.videoId !== lastTrackId) {
      lastTrackId = track.videoId;
      lastMediaTime = currentTime;
      return;
    }

    const delta = currentTime - lastMediaTime;
    lastMediaTime = currentTime;
    // Only credit forward playback deltas up to 15s per interval (ignores seeks).
    if (delta >= 1 && delta <= 15) {
      const current = readStreakState();
      recordListeningSeconds(current, Math.round(delta), track.videoId, new Date());
    }
  }, TICK_MS);

  const syncTimer = window.setInterval(() => {
    void flushPendingCheckIns();
  }, 60_000);

  const onOnline = () => {
    void flushPendingCheckIns();
  };
  window.addEventListener('online', onOnline);

  return () => {
    window.clearInterval(timer);
    window.clearInterval(syncTimer);
    window.removeEventListener('online', onOnline);
  };
}
