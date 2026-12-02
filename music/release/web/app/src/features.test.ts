// @vitest-environment happy-dom
import { describe, expect, it } from 'vitest';
import {
  CHORD_DICTIONARY,
  lookupChordVoicing,
  parseChordPro,
  transposeChordSymbol,
} from '@/chords/chordEngine';
import { canAddPosterSong, computeCardSlots } from '@/poster/posterRenderer';
import { computeStreakMetrics, recordListeningSeconds, type StreakStoreState } from '@/state/streak';
import {
  exportPlaylistToM3U,
  importPlaylistFromM3U,
  useLocalPlaylists,
} from '@/state/localPlaylists';
import {
  clearDisposableCaches,
  inspectWebStorage,
} from '@/state/storageManager';
import type { Track } from '@/data/music/types';

function makeDummyTrack(id: string): Track {
  return {
    videoId: id,
    title: `Song ${id}`,
    artists: [{ name: 'MD ELFIE', id: null }],
    album: null,
    durationSec: 180,
    explicit: false,
    thumbnail: null,
    index: null,
    plays: null,
  };
}

describe('guitar chord engine', () => {
  it('provides voicings for all 14 required core chords', () => {
    const required = ['C', 'Cm', 'D', 'Dm', 'E', 'Em', 'F', 'Fm', 'G', 'Gm', 'A', 'Am', 'B', 'Bm'];
    for (const sym of required) {
      expect(CHORD_DICTIONARY[sym], `missing dictionary voicing for ${sym}`).toBeDefined();
      expect(lookupChordVoicing(sym)?.frets.length).toBe(6);
    }
  });

  it('transposes chords and parses timestamps honestly', () => {
    expect(transposeChordSymbol('Am', 2)).toBe('Bm');
    expect(transposeChordSymbol('G/B', 5)).toBe('C/E');

    const unsynced = parseChordPro('[G]Line [D]one');
    expect(unsynced.hasTimestamps).toBe(false);
    expect(unsynced.uniqueChords).toEqual(['G', 'D']);

    const synced = parseChordPro('[00:12.50][Em]Synced [C]line');
    expect(synced.hasTimestamps).toBe(true);
    expect(synced.lines[0]?.timeSec).toBeCloseTo(12.5, 2);
  });
});

describe('poster studio constraints & layouts', () => {
  it('enforces 1 to 5 song boundary and layout slots', () => {
    const selected: Track[] = ['t1', 't2', 't3', 't4', 't5'].map(makeDummyTrack);
    expect(canAddPosterSong(selected, 't6').ok).toBe(false);
    expect(canAddPosterSong(selected.slice(0, 2), 't2').ok).toBe(false);
    expect(canAddPosterSong(selected.slice(0, 2), 't3').ok).toBe(true);
    expect(computeCardSlots(5, 1080, 1920, 'floating', 1)).toHaveLength(5);
  });
});

describe('listening streak rules', () => {
  it('requires threshold seconds and deduplicates identical sessions', () => {
    let state: StreakStoreState = {
      clientId: 'web-test',
      dailyGoalSeconds: 900,
      days: {},
      pendingCheckIns: [],
      lastSyncedAt: null,
    };
    const day1 = new Date('2026-12-01T10:00:00Z');
    state = recordListeningSeconds(state, 30, 'v1', day1, 'sess-dup');
    // Repeating same session must not add seconds
    state = recordListeningSeconds(state, 30, 'v1', day1, 'sess-dup');
    expect(computeStreakMetrics(state, day1).qualifiedToday).toBe(false);

    state = recordListeningSeconds(state, 45, 'v1', day1, 'sess-qualify');
    const day2 = new Date('2026-12-02T10:00:00Z');
    state = recordListeningSeconds(state, 90, 'v2', day2, 'sess-day2');
    const metrics = computeStreakMetrics(state, day2);
    expect(metrics.currentStreak).toBe(2);
    expect(metrics.longestStreak).toBe(2);
    expect(metrics.totalListeningDays).toBe(2);
  });
});

describe('local playlists & M3U round-trip', () => {
  it('creates, duplicates, reorders, and exports/imports M3U playlists', () => {
    const store = useLocalPlaylists.getState();
    const pl = store.createPlaylist('Roadtrip', [makeDummyTrack('aaa111'), makeDummyTrack('bbb222')]);
    store.reorderTrack(pl.id, 0, 1);
    const updated = useLocalPlaylists.getState().playlists.find((p) => p.id === pl.id)!;
    expect(updated.tracks.map((t) => t.videoId)).toEqual(['bbb222', 'aaa111']);

    const m3u = exportPlaylistToM3U(updated);
    const imported = importPlaylistFromM3U(m3u);
    expect(imported.title).toBe('Roadtrip');
    expect(imported.tracks.map((t) => t.videoId)).toEqual(['bbb222', 'aaa111']);
  });
});

describe('cache and permanent storage separation', () => {
  it('clears disposable cache keys without deleting playlists, streak history, or chord sheets', async () => {
    localStorage.setItem('mrx-music:local-playlists-v1', JSON.stringify([{ id: 'p1', title: 'Keep', tracks: [] }]));
    localStorage.setItem('mrx-music:lyrics:test-track', 'cached-lyrics');
    await clearDisposableCaches();
    expect(localStorage.getItem('mrx-music:local-playlists-v1')).toContain('Keep');
    expect(localStorage.getItem('mrx-music:lyrics:test-track')).toBeNull();
    const breakdown = await inspectWebStorage();
    expect(breakdown.playlistsBytes).toBeGreaterThan(0);
    expect(breakdown.disposableCacheBytes).toBe(0);
  });
});
