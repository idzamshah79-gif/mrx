import {
  ArrowDown,
  ArrowUp,
  Copy,
  Download,
  Heart,
  ImagePlus,
  Pencil,
  Play,
  Plus,
  Trash2,
  Upload,
} from 'lucide-react';
import { useState } from 'react';
import { PageHeader } from '@/components/PageHeader';
import type { Track } from '@/data/music/types';
import {
  exportPlaylistToM3U,
  FAVORITES_PLAYLIST_ID,
  importPlaylistFromM3U,
  RECENT_PLAYLIST_ID,
  sortTracksByMode,
  useLocalPlaylists,
  type LocalPlaylist,
  type PlaylistSortMode,
} from '@/state/localPlaylists';
import { usePlayer } from '@/state/player';

export default function LocalPlaylistsPage() {
  const playlists = useLocalPlaylists((s) => s.playlists);
  const {
    createPlaylist,
    renamePlaylist,
    deletePlaylist,
    duplicatePlaylist,
    setPlaylistArtwork,
    setSortMode,
    addTrack,
    removeTrack,
    reorderTrack,
    importJson,
  } = useLocalPlaylists.getState();

  const nowPlaying = usePlayer((s) => s.nowPlaying);
  const { playTracks } = usePlayer.getState();

  const [selectedId, setSelectedId] = useState<string>(playlists[0]?.id ?? FAVORITES_PLAYLIST_ID);
  const [newName, setNewName] = useState('');
  const [renameDraft, setRenameDraft] = useState('');
  const [editingTitle, setEditingTitle] = useState(false);
  const [manualTitle, setManualTitle] = useState('');
  const [manualArtist, setManualArtist] = useState('');
  const [statusMessage, setStatusMessage] = useState<string | null>(null);

  const active: LocalPlaylist = playlists.find((p) => p.id === selectedId) ?? playlists[0]!;
  const sortedTracks = sortTracksByMode(active.tracks, active.sortMode);

  const handleCreate = () => {
    if (!newName.trim()) return;
    const created = createPlaylist(newName.trim());
    setSelectedId(created.id);
    setNewName('');
    setStatusMessage(`Created playlist "${created.title}".`);
  };

  const handleAddNowPlaying = () => {
    if (!nowPlaying) {
      setStatusMessage('Start playing a track first or add one manually below.');
      return;
    }
    const added = addTrack(active.id, {
      videoId: nowPlaying.videoId,
      title: nowPlaying.title,
      artists: [{ name: nowPlaying.artist, id: null }],
      album: null,
      durationSec: nowPlaying.durationSec,
      explicit: false,
      thumbnail: nowPlaying.artworkUrl,
      index: null,
      plays: null,
    });
    setStatusMessage(added ? `Added "${nowPlaying.title}" to ${active.title}.` : 'Track is already in this playlist.');
  };

  const handleManualAdd = () => {
    if (!manualTitle.trim()) return;
    const track: Track = {
      videoId: `manual-${Date.now().toString(36)}`,
      title: manualTitle.trim(),
      artists: [{ name: manualArtist.trim() || 'Unknown Artist', id: null }],
      album: null,
      durationSec: null,
      explicit: false,
      thumbnail: null,
      index: null,
      plays: null,
    };
    addTrack(active.id, track);
    setManualTitle('');
    setManualArtist('');
    setStatusMessage(`Added "${track.title}" to ${active.title}.`);
  };

  const handleArtworkPick = (files: FileList | null) => {
    const file = files?.[0];
    if (!file || !file.type.startsWith('image/')) return;
    const reader = new FileReader();
    reader.onload = () => {
      if (typeof reader.result === 'string') {
        setPlaylistArtwork(active.id, reader.result);
        setStatusMessage('Updated playlist artwork.');
      }
    };
    reader.readAsDataURL(file);
  };

  const handleExportM3u = () => {
    const content = exportPlaylistToM3U(active);
    const blob = new Blob([content], { type: 'audio/x-mpegurl;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `${active.title.toLowerCase().replace(/[^a-z0-9]+/g, '-') || 'playlist'}.m3u`;
    a.click();
    URL.revokeObjectURL(url);
    setStatusMessage(`Exported ${active.title} as M3U.`);
  };

  const handleExportJson = () => {
    const content = JSON.stringify(active, null, 2);
    const blob = new Blob([content], { type: 'application/json;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `${active.title.toLowerCase().replace(/[^a-z0-9]+/g, '-') || 'playlist'}.json`;
    a.click();
    URL.revokeObjectURL(url);
    setStatusMessage(`Exported ${active.title} as JSON.`);
  };

  const handleImportFile = (files: FileList | null) => {
    const file = files?.[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      const raw = typeof reader.result === 'string' ? reader.result : '';
      if (!raw) return;
      try {
        if (file.name.toLowerCase().endsWith('.json')) {
          const { imported } = importJson(raw);
          setStatusMessage(imported > 0 ? `Imported ${imported} playlist(s) from JSON.` : 'No valid playlists found in JSON.');
        } else {
          const parsed = importPlaylistFromM3U(raw, file.name.replace(/\.(m3u8?|txt)$/i, ''));
          const created = createPlaylist(parsed.title, parsed.tracks);
          setSelectedId(created.id);
          setStatusMessage(`Imported "${created.title}" (${parsed.tracks.length} tracks).`);
        }
      } catch {
        setStatusMessage('Failed to parse playlist file.');
      }
    };
    reader.readAsText(file);
  };

  const isSystemPlaylist = active.id === FAVORITES_PLAYLIST_ID || active.id === RECENT_PLAYLIST_ID;

  return (
    <div className="px-(--body-gutter) pb-10">
      <PageHeader title="My Playlists" />
      <p className="mt-1 mb-5 max-w-2xl type-body-reduced text-secondary">
        Create, duplicate, reorder, sort, and import/export persistent local playlists alongside Favorites and Recently Played.
      </p>

      {statusMessage && (
        <p role="status" className="mb-4 rounded-[8px] border border-divider bg-shelf px-3 py-2 type-callout text-primary">
          {statusMessage}
        </p>
      )}

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-[300px_minmax(0,1fr)]">
        {/* Playlist Sidebar */}
        <aside className="flex flex-col gap-4 rounded-[12px] border border-divider bg-shelf p-4">
          <div className="flex gap-2">
            <input
              type="text"
              aria-label="New playlist title"
              placeholder="New playlist name"
              value={newName}
              onChange={(e) => setNewName(e.target.value)}
              onKeyDown={(e) => e.key === 'Enter' && handleCreate()}
              className="min-h-10 min-w-0 flex-1 rounded-[8px] border border-search-border bg-page px-3 type-body text-primary"
            />
            <button
              type="button"
              onClick={handleCreate}
              aria-label="Create playlist"
              className="grid size-10 shrink-0 place-items-center rounded-[8px] bg-key text-white"
            >
              <Plus size={18} />
            </button>
          </div>

          <ul className="flex flex-col gap-1">
            {playlists.map((pl) => (
              <li key={pl.id}>
                <button
                  type="button"
                  onClick={() => {
                    setSelectedId(pl.id);
                    setEditingTitle(false);
                  }}
                  className={`flex min-h-11 w-full items-center justify-between gap-2 rounded-[8px] px-3 text-start ${
                    pl.id === active.id ? 'bg-nav-selected font-semibold text-key' : 'text-primary hover:bg-quinary'
                  }`}
                >
                  <span className="flex min-w-0 items-center gap-2">
                    {pl.id === FAVORITES_PLAYLIST_ID && <Heart size={14} className="shrink-0 text-key" aria-hidden="true" />}
                    <span className="truncate type-body">{pl.title}</span>
                  </span>
                  <span className="type-caption-2 tabular-nums text-secondary">{pl.tracks.length}</span>
                </button>
              </li>
            ))}
          </ul>

          <div className="border-t border-divider pt-3">
            <label className="inline-flex min-h-10 w-full cursor-pointer items-center justify-center gap-2 rounded-[8px] border border-divider bg-page px-3 type-callout-emphasized text-primary hover:bg-quinary">
              <Upload size={15} aria-hidden="true" />
              <span>Import M3U / JSON</span>
              <input type="file" accept=".m3u,.m3u8,.json" className="sr-only" onChange={(e) => handleImportFile(e.target.files)} />
            </label>
          </div>
        </aside>

        {/* Active Playlist Details */}
        <section className="rounded-[12px] border border-divider bg-shelf p-5">
          <div className="flex flex-wrap items-start justify-between gap-4 border-b border-divider pb-4">
            <div className="flex items-center gap-4">
              <div className="grid size-20 place-items-center overflow-hidden rounded-[10px] border border-divider bg-page">
                {active.artworkUrl ? (
                  <img src={active.artworkUrl} alt={active.title} className="size-full object-cover" />
                ) : (
                  <span className="type-large-title-emphasized text-key">{active.title.slice(0, 1).toUpperCase()}</span>
                )}
              </div>
              <div>
                {editingTitle && !isSystemPlaylist ? (
                  <div className="flex items-center gap-2">
                    <input
                      type="text"
                      value={renameDraft}
                      onChange={(e) => setRenameDraft(e.target.value)}
                      className="min-h-9 rounded-[8px] border border-search-border bg-page px-2.5 type-body text-primary"
                    />
                    <button
                      type="button"
                      onClick={() => {
                        renamePlaylist(active.id, renameDraft);
                        setEditingTitle(false);
                      }}
                      className="min-h-9 rounded-[8px] bg-key px-3 type-callout-emphasized text-white"
                    >
                      Save
                    </button>
                  </div>
                ) : (
                  <h2 className="type-title-1-emphasized text-primary">{active.title}</h2>
                )}
                <p className="mt-0.5 type-callout text-secondary">{active.tracks.length} tracks</p>
                <div className="mt-2 flex flex-wrap gap-2">
                  <button
                    type="button"
                    disabled={sortedTracks.length === 0}
                    onClick={() => playTracks(sortedTracks, 0, { title: active.title, type: 'playlist', id: active.id })}
                    className="inline-flex min-h-9 items-center gap-1.5 rounded-pill bg-pill-bg px-3.5 type-callout-emphasized text-pill disabled:opacity-40"
                  >
                    <Play size={14} aria-hidden="true" />
                    <span>Play All</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      const copy = duplicatePlaylist(active.id);
                      if (copy) {
                        setSelectedId(copy.id);
                        setStatusMessage(`Duplicated as "${copy.title}".`);
                      }
                    }}
                    className="inline-flex min-h-9 items-center gap-1.5 rounded-pill border border-divider bg-page px-3 type-callout text-primary hover:bg-quinary"
                  >
                    <Copy size={14} aria-hidden="true" />
                    <span>Duplicate</span>
                  </button>
                  <label className="inline-flex min-h-9 cursor-pointer items-center gap-1.5 rounded-pill border border-divider bg-page px-3 type-callout text-primary hover:bg-quinary">
                    <ImagePlus size={14} aria-hidden="true" />
                    <span>Artwork</span>
                    <input type="file" accept="image/*" className="sr-only" onChange={(e) => handleArtworkPick(e.target.files)} />
                  </label>
                  {!isSystemPlaylist && (
                    <>
                      <button
                        type="button"
                        onClick={() => {
                          setRenameDraft(active.title);
                          setEditingTitle(true);
                        }}
                        aria-label="Rename playlist"
                        className="inline-flex min-h-9 items-center gap-1 rounded-pill border border-divider bg-page px-3 type-callout text-primary hover:bg-quinary"
                      >
                        <Pencil size={14} aria-hidden="true" />
                        <span>Rename</span>
                      </button>
                      <button
                        type="button"
                        onClick={() => {
                          deletePlaylist(active.id);
                          setSelectedId(FAVORITES_PLAYLIST_ID);
                        }}
                        aria-label="Delete playlist"
                        className="inline-flex min-h-9 items-center gap-1 rounded-pill border border-divider bg-page px-3 type-callout text-destructive hover:bg-quinary"
                      >
                        <Trash2 size={14} aria-hidden="true" />
                        <span>Delete</span>
                      </button>
                    </>
                  )}
                </div>
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <select
                aria-label="Sort playlist tracks"
                value={active.sortMode}
                onChange={(e) => setSortMode(active.id, e.target.value as PlaylistSortMode)}
                className="min-h-9 rounded-[8px] border border-search-border bg-page px-2.5 type-callout text-primary"
              >
                <option value="custom">Sort: Custom Order</option>
                <option value="title">Sort: Title</option>
                <option value="artist">Sort: Artist</option>
                <option value="recent">Sort: Recent</option>
              </select>
              <button
                type="button"
                onClick={handleExportM3u}
                className="inline-flex min-h-9 items-center gap-1 rounded-[8px] border border-divider bg-page px-3 type-callout text-primary hover:bg-quinary"
              >
                <Download size={14} aria-hidden="true" />
                <span>M3U</span>
              </button>
              <button
                type="button"
                onClick={handleExportJson}
                className="inline-flex min-h-9 items-center gap-1 rounded-[8px] border border-divider bg-page px-3 type-callout text-primary hover:bg-quinary"
              >
                <Download size={14} aria-hidden="true" />
                <span>JSON</span>
              </button>
            </div>
          </div>

          {/* Add Track Bar */}
          <div className="my-4 flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={handleAddNowPlaying}
              className="min-h-9 rounded-[8px] border border-divider bg-page px-3 type-callout-emphasized text-primary hover:bg-quinary"
            >
              + Add Currently Playing Track
            </button>
            <input
              type="text"
              aria-label="Add track title"
              placeholder="Track title"
              value={manualTitle}
              onChange={(e) => setManualTitle(e.target.value)}
              className="min-h-9 rounded-[8px] border border-search-border bg-page px-2.5 type-body text-primary"
            />
            <input
              type="text"
              aria-label="Add track artist"
              placeholder="Artist"
              value={manualArtist}
              onChange={(e) => setManualArtist(e.target.value)}
              className="min-h-9 rounded-[8px] border border-search-border bg-page px-2.5 type-body text-primary"
            />
            <button
              type="button"
              onClick={handleManualAdd}
              disabled={!manualTitle.trim()}
              className="min-h-9 rounded-[8px] bg-key px-3 type-callout-emphasized text-white disabled:opacity-40"
            >
              Add Entry
            </button>
          </div>

          {/* Track List */}
          {sortedTracks.length === 0 ? (
            <div className="rounded-[10px] border border-dashed border-divider p-8 text-center">
              <p className="type-body-reduced text-secondary">No tracks in {active.title} yet. Add the current song, import an M3U playlist, or add a track entry above.</p>
            </div>
          ) : (
            <ul className="flex flex-col gap-1.5">
              {sortedTracks.map((track, idx) => (
                <li
                  key={`${track.videoId}-${idx}`}
                  className="flex min-h-12 items-center justify-between gap-3 rounded-[8px] border border-divider bg-page px-3 py-1.5"
                >
                  <button
                    type="button"
                    onClick={() => playTracks(sortedTracks, idx, { title: active.title, type: 'playlist', id: active.id })}
                    className="flex min-w-0 flex-1 flex-col text-start"
                  >
                    <span className="truncate type-body-emphasized text-primary">{track.title}</span>
                    <span className="truncate type-callout text-secondary">{track.artists.map((a) => a.name).join(', ')}</span>
                  </button>
                  <div className="flex items-center gap-1">
                    {active.sortMode === 'custom' && (
                      <>
                        <button
                          type="button"
                          disabled={idx === 0}
                          onClick={() => reorderTrack(active.id, idx, idx - 1)}
                          aria-label={`Move ${track.title} up`}
                          className="grid size-8 place-items-center rounded-[6px] text-secondary hover:bg-quinary disabled:opacity-30"
                        >
                          <ArrowUp size={14} />
                        </button>
                        <button
                          type="button"
                          disabled={idx === sortedTracks.length - 1}
                          onClick={() => reorderTrack(active.id, idx, idx + 1)}
                          aria-label={`Move ${track.title} down`}
                          className="grid size-8 place-items-center rounded-[6px] text-secondary hover:bg-quinary disabled:opacity-30"
                        >
                          <ArrowDown size={14} />
                        </button>
                      </>
                    )}
                    <button
                      type="button"
                      onClick={() => removeTrack(active.id, idx)}
                      aria-label={`Remove ${track.title}`}
                      className="grid size-8 place-items-center rounded-[6px] text-destructive hover:bg-quinary"
                    >
                      <Trash2 size={14} />
                    </button>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </section>
      </div>
    </div>
  );
}
