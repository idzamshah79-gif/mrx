import { create } from 'zustand';
import type { Track } from '@/data/music/types';

export type PlaylistSortMode = 'custom' | 'title' | 'artist' | 'recent';

export interface LocalPlaylist {
  id: string;
  title: string;
  description: string;
  artworkUrl: string | null;
  kind: 'favorites' | 'recent' | 'user';
  sortMode: PlaylistSortMode;
  tracks: Track[];
  createdAt: string;
  updatedAt: string;
}

const STORAGE_KEY = 'mrx-music:local-playlists-v1';
export const FAVORITES_PLAYLIST_ID = 'system-favorites';
export const RECENT_PLAYLIST_ID = 'system-recent';
export const MAX_RECENT_TRACKS = 100;

function nowIso(): string {
  return new Date().toISOString();
}

function makeDefaultPlaylists(): LocalPlaylist[] {
  const ts = nowIso();
  return [
    {
      id: FAVORITES_PLAYLIST_ID,
      title: 'Favorites',
      description: 'Liked tracks saved on this device.',
      artworkUrl: null,
      kind: 'favorites',
      sortMode: 'custom',
      tracks: [],
      createdAt: ts,
      updatedAt: ts,
    },
    {
      id: RECENT_PLAYLIST_ID,
      title: 'Recently Played',
      description: 'Recent playback history.',
      artworkUrl: null,
      kind: 'recent',
      sortMode: 'recent',
      tracks: [],
      createdAt: ts,
      updatedAt: ts,
    },
  ];
}

function readPlaylists(): LocalPlaylist[] {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return makeDefaultPlaylists();
    const parsed = JSON.parse(raw) as unknown;
    if (!Array.isArray(parsed) || parsed.length === 0) return makeDefaultPlaylists();
    const list = parsed as LocalPlaylist[];
    const defaults = makeDefaultPlaylists();
    const hasFav = list.some((p) => p.id === FAVORITES_PLAYLIST_ID);
    const hasRecent = list.some((p) => p.id === RECENT_PLAYLIST_ID);
    const missing: LocalPlaylist[] = [];
    if (!hasFav) missing.push(defaults[0]!);
    if (!hasRecent) missing.push(defaults[1]!);
    return [...missing, ...list];
  } catch {
    return makeDefaultPlaylists();
  }
}

function persist(playlists: LocalPlaylist[]): void {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(playlists));
  } catch {
    // Ignore quota errors cleanly.
  }
}

function newPlaylistId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `pl-${crypto.randomUUID().slice(0, 12)}`;
  }
  return `pl-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`;
}

export function sortTracksByMode(tracks: readonly Track[], mode: PlaylistSortMode): Track[] {
  const copy = [...tracks];
  if (mode === 'title') return copy.sort((a, b) => a.title.localeCompare(b.title));
  if (mode === 'artist') {
    return copy.sort((a, b) =>
      (a.artists[0]?.name ?? '').localeCompare(b.artists[0]?.name ?? ''),
    );
  }
  return copy;
}

export function exportPlaylistToM3U(playlist: LocalPlaylist): string {
  const lines = ['#EXTM3U', `#PLAYLIST:${playlist.title}`];
  for (const t of playlist.tracks) {
    const dur = t.durationSec ?? -1;
    const artist = t.artists.map((a) => a.name).join(', ') || 'Unknown Artist';
    lines.push(`#EXTINF:${dur},${artist} - ${t.title}`);
    lines.push(`https://music.youtube.com/watch?v=${t.videoId}`);
  }
  return `${lines.join('\n')}\n`;
}

export function importPlaylistFromM3U(raw: string, fallbackTitle = 'Imported M3U Playlist'): { title: string; tracks: Track[] } {
  const lines = raw.replace(/\r\n?/g, '\n').split('\n');
  let title = fallbackTitle;
  const tracks: Track[] = [];
  let pendingDuration: number | null = null;
  let pendingArtist = 'Unknown Artist';
  let pendingTitle = 'Untitled Track';

  for (const rawLine of lines) {
    const line = rawLine.trim();
    if (!line || line === '#EXTM3U') continue;
    if (line.startsWith('#PLAYLIST:')) {
      const candidate = line.slice('#PLAYLIST:'.length).trim();
      if (candidate) title = candidate;
      continue;
    }
    if (line.startsWith('#EXTINF:')) {
      const rest = line.slice('#EXTINF:'.length);
      const comma = rest.indexOf(',');
      const sec = Number.parseInt(comma >= 0 ? rest.slice(0, comma) : rest, 10);
      pendingDuration = !Number.isNaN(sec) && sec > 0 ? sec : null;
      const meta = (comma >= 0 ? rest.slice(comma + 1) : '').trim();
      const splitIdx = meta.indexOf(' - ');
      if (splitIdx > 0) {
        pendingArtist = meta.slice(0, splitIdx).trim() || 'Unknown Artist';
        pendingTitle = meta.slice(splitIdx + 3).trim() || 'Untitled Track';
      } else if (meta) {
        pendingTitle = meta;
        pendingArtist = 'Unknown Artist';
      }
      continue;
    }
    if (line.startsWith('#')) continue;
    const ytMatch = /(?:v=|youtu\.be\/)([A-Za-z0-9_-]{6,})/.exec(line);
    const id = ytMatch?.[1] ?? `local-${tracks.length + 1}-${line.slice(-12).replace(/[^A-Za-z0-9_-]/g, '')}`;
    tracks.push({
      videoId: id,
      title: pendingTitle,
      artists: [{ name: pendingArtist, id: null }],
      album: null,
      thumbnail: null,
      durationSec: pendingDuration,
      explicit: false,
      index: null,
      plays: null,
    });
    pendingDuration = null;
    pendingArtist = 'Unknown Artist';
    pendingTitle = 'Untitled Track';
  }
  return { title, tracks };
}

interface LocalPlaylistsStore {
  playlists: LocalPlaylist[];
  createPlaylist: (title: string, tracks?: Track[], description?: string) => LocalPlaylist;
  renamePlaylist: (id: string, title: string) => void;
  deletePlaylist: (id: string) => void;
  duplicatePlaylist: (id: string) => LocalPlaylist | null;
  setPlaylistArtwork: (id: string, artworkUrl: string | null) => void;
  setSortMode: (id: string, sortMode: PlaylistSortMode) => void;
  addTrack: (playlistId: string, track: Track) => boolean;
  removeTrack: (playlistId: string, index: number) => void;
  reorderTrack: (playlistId: string, fromIndex: number, toIndex: number) => void;
  toggleFavorite: (track: Track) => boolean;
  recordRecent: (track: Track) => void;
  importJson: (raw: string) => { imported: number };
}

export const useLocalPlaylists = create<LocalPlaylistsStore>()((set, get) => ({
  playlists: typeof localStorage === 'undefined' ? makeDefaultPlaylists() : readPlaylists(),

  createPlaylist: (title, tracks = [], description = '') => {
    const ts = nowIso();
    const clean = title.trim() || 'Untitled Playlist';
    const created: LocalPlaylist = {
      id: newPlaylistId(),
      title: clean,
      description: description.trim(),
      artworkUrl: tracks.find((t) => t.thumbnail)?.thumbnail ?? null,
      kind: 'user',
      sortMode: 'custom',
      tracks: [...tracks],
      createdAt: ts,
      updatedAt: ts,
    };
    set((s) => {
      const next = [...s.playlists, created];
      persist(next);
      return { playlists: next };
    });
    return created;
  },

  renamePlaylist: (id, title) => {
    const clean = title.trim();
    if (!clean) return;
    set((s) => {
      const next = s.playlists.map((p) =>
        p.id === id && p.kind === 'user' ? { ...p, title: clean, updatedAt: nowIso() } : p,
      );
      persist(next);
      return { playlists: next };
    });
  },

  deletePlaylist: (id) => {
    set((s) => {
      const next = s.playlists.filter((p) => !(p.id === id && p.kind === 'user'));
      persist(next);
      return { playlists: next };
    });
  },

  duplicatePlaylist: (id) => {
    const source = get().playlists.find((p) => p.id === id);
    if (!source) return null;
    const baseName = `${source.title} (Copy)`;
    const existingNames = new Set(get().playlists.map((p) => p.title.toLowerCase()));
    let title = baseName;
    let n = 2;
    while (existingNames.has(title.toLowerCase())) {
      title = `${source.title} (Copy ${n++})`;
    }
    return get().createPlaylist(title, source.tracks, source.description);
  },

  setPlaylistArtwork: (id, artworkUrl) => {
    set((s) => {
      const next = s.playlists.map((p) => (p.id === id ? { ...p, artworkUrl, updatedAt: nowIso() } : p));
      persist(next);
      return { playlists: next };
    });
  },

  setSortMode: (id, sortMode) => {
    set((s) => {
      const next = s.playlists.map((p) => (p.id === id ? { ...p, sortMode, updatedAt: nowIso() } : p));
      persist(next);
      return { playlists: next };
    });
  },

  addTrack: (playlistId, track) => {
    const target = get().playlists.find((p) => p.id === playlistId);
    if (!target) return false;
    if (target.tracks.some((t) => t.videoId === track.videoId)) return false;
    set((s) => {
      const next = s.playlists.map((p) =>
        p.id === playlistId
          ? {
              ...p,
              tracks: [...p.tracks, track],
              artworkUrl: p.artworkUrl ?? track.thumbnail,
              updatedAt: nowIso(),
            }
          : p,
      );
      persist(next);
      return { playlists: next };
    });
    return true;
  },

  removeTrack: (playlistId, index) => {
    set((s) => {
      const next = s.playlists.map((p) => {
        if (p.id !== playlistId) return p;
        const tracks = p.tracks.filter((_, idx) => idx !== index);
        return { ...p, tracks, updatedAt: nowIso() };
      });
      persist(next);
      return { playlists: next };
    });
  },

  reorderTrack: (playlistId, fromIndex, toIndex) => {
    set((s) => {
      const next = s.playlists.map((p) => {
        if (p.id !== playlistId) return p;
        if (fromIndex < 0 || toIndex < 0 || fromIndex >= p.tracks.length || toIndex >= p.tracks.length || fromIndex === toIndex) {
          return p;
        }
        const copy = [...p.tracks];
        const [moved] = copy.splice(fromIndex, 1);
        copy.splice(toIndex, 0, moved!);
        return { ...p, sortMode: 'custom' as const, tracks: copy, updatedAt: nowIso() };
      });
      persist(next);
      return { playlists: next };
    });
  },

  toggleFavorite: (track) => {
    const fav = get().playlists.find((p) => p.id === FAVORITES_PLAYLIST_ID);
    const exists = fav?.tracks.some((t) => t.videoId === track.videoId) ?? false;
    set((s) => {
      const next = s.playlists.map((p) => {
        if (p.id !== FAVORITES_PLAYLIST_ID) return p;
        const tracks = exists
          ? p.tracks.filter((t) => t.videoId !== track.videoId)
          : [track, ...p.tracks];
        return { ...p, tracks, updatedAt: nowIso() };
      });
      persist(next);
      return { playlists: next };
    });
    return !exists;
  },

  recordRecent: (track) => {
    set((s) => {
      const next = s.playlists.map((p) => {
        if (p.id !== RECENT_PLAYLIST_ID) return p;
        const filtered = p.tracks.filter((t) => t.videoId !== track.videoId);
        return { ...p, tracks: [track, ...filtered].slice(0, MAX_RECENT_TRACKS), updatedAt: nowIso() };
      });
      persist(next);
      return { playlists: next };
    });
  },

  importJson: (raw) => {
    const parsed = JSON.parse(raw) as unknown;
    const items: Array<{ title?: string; description?: string; tracks?: Track[] }> = Array.isArray(parsed)
      ? parsed
      : parsed && typeof parsed === 'object'
        ? [parsed as { title?: string; description?: string; tracks?: Track[] }]
        : [];
    let imported = 0;
    for (const item of items) {
      if (!item || typeof item.title !== 'string' || !Array.isArray(item.tracks)) continue;
      get().createPlaylist(item.title, item.tracks, item.description ?? '');
      imported += 1;
    }
    return { imported };
  },
}));
