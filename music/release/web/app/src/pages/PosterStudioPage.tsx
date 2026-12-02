import { ArrowDown, ArrowUp, Download, ImagePlus, Plus, Redo2, Share2, Trash2, Undo2 } from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import { PageHeader } from '@/components/PageHeader';
import type { Track } from '@/data/music/types';
import {
  canAddPosterSong,
  DEFAULT_POSTER_CONFIG,
  MAX_POSTER_SONGS,
  MIN_POSTER_SONGS,
  renderPosterToCanvas,
  type PosterAspect,
  type PosterBackdrop,
  type PosterConfig,
  type PosterLayout,
} from '@/poster/posterRenderer';
import { useLocalPlaylists } from '@/state/localPlaylists';
import { usePlayer } from '@/state/player';

interface EditorSnapshot {
  config: PosterConfig;
  tracks: Track[];
}

function makeTrack(title: string, artist: string): Track {
  const cleanTitle = title.trim();
  const cleanArtist = artist.trim() || 'Unknown Artist';
  return {
    videoId: `custom-${cleanTitle.toLowerCase().replace(/[^a-z0-9]+/g, '-')}-${Date.now().toString(36)}`,
    title: cleanTitle,
    artists: [{ name: cleanArtist, id: null }],
    album: null,
    durationSec: 210,
    explicit: false,
    thumbnail: null,
    index: null,
    plays: null,
  };
}

export default function PosterStudioPage() {
  const queueTracks = usePlayer((s) => s.queue.map((e) => e.track));
  const nowPlaying = usePlayer((s) => s.nowPlaying);
  const localPlaylists = useLocalPlaylists((s) => s.playlists);

  const libraryPool = useMemo(() => {
    const map = new Map<string, Track>();
    if (nowPlaying) {
      map.set(nowPlaying.videoId, {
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
    }
    for (const t of queueTracks) map.set(t.videoId, t);
    for (const pl of localPlaylists) {
      for (const t of pl.tracks) map.set(t.videoId, t);
    }
    return Array.from(map.values());
  }, [nowPlaying, queueTracks, localPlaylists]);

  const [imageUrl, setImageUrl] = useState<string | null>(null);
  const [imageError, setImageError] = useState<string | null>(null);
  const [config, setConfig] = useState<PosterConfig>(DEFAULT_POSTER_CONFIG);
  const [selectedTracks, setSelectedTracks] = useState<Track[]>([]);
  const [undoStack, setUndoStack] = useState<EditorSnapshot[]>([]);
  const [redoStack, setRedoStack] = useState<EditorSnapshot[]>([]);
  const [songQuery, setSongQuery] = useState('');
  const [customTitle, setCustomTitle] = useState('');
  const [customArtist, setCustomArtist] = useState('');
  const [statusMessage, setStatusMessage] = useState<string | null>(null);
  const [rendering, setRendering] = useState(false);

  const canvasRef = useRef<HTMLCanvasElement>(null);

  const pushHistory = (nextConfig: PosterConfig, nextTracks: Track[]) => {
    setUndoStack((prev) => [...prev.slice(-19), { config, tracks: selectedTracks }]);
    setRedoStack([]);
    setConfig(nextConfig);
    setSelectedTracks(nextTracks);
  };

  const handleUndo = () => {
    const last = undoStack[undoStack.length - 1];
    if (!last) return;
    setRedoStack((prev) => [...prev, { config, tracks: selectedTracks }]);
    setUndoStack((prev) => prev.slice(0, -1));
    setConfig(last.config);
    setSelectedTracks(last.tracks);
  };

  const handleRedo = () => {
    const next = redoStack[redoStack.length - 1];
    if (!next) return;
    setUndoStack((prev) => [...prev, { config, tracks: selectedTracks }]);
    setRedoStack((prev) => prev.slice(0, -1));
    setConfig(next.config);
    setSelectedTracks(next.tracks);
  };

  const onImagePicked = (files: FileList | null) => {
    const file = files?.[0];
    if (!file) return;
    if (!['image/jpeg', 'image/png', 'image/webp'].includes(file.type)) {
      setImageError('Unsupported format. Please select a JPG, JPEG, PNG, or WEBP image.');
      return;
    }
    const reader = new FileReader();
    reader.onload = () => {
      if (typeof reader.result !== 'string') {
        setImageError('Could not read the selected image.');
        return;
      }
      const probe = new Image();
      probe.onload = () => {
        setImageError(null);
        setImageUrl(reader.result as string);
        setStatusMessage(null);
      };
      probe.onerror = () => {
        setImageError('Selected file appears corrupted and cannot be rendered.');
      };
      probe.src = reader.result;
    };
    reader.onerror = () => setImageError('Failed reading file from device storage.');
    reader.readAsDataURL(file);
  };

  const addSong = (track: Track) => {
    const check = canAddPosterSong(selectedTracks, track.videoId);
    if (!check.ok) {
      setStatusMessage(check.reason ?? 'Cannot add song.');
      return;
    }
    setStatusMessage(null);
    pushHistory(config, [...selectedTracks, track]);
  };

  const moveSong = (index: number, dir: -1 | 1) => {
    const target = index + dir;
    if (target < 0 || target >= selectedTracks.length) return;
    const copy = [...selectedTracks];
    const [item] = copy.splice(index, 1);
    copy.splice(target, 0, item!);
    pushHistory(config, copy);
  };

  const removeSong = (index: number) => {
    pushHistory(
      config,
      selectedTracks.filter((_, i) => i !== index),
    );
  };

  useEffect(() => {
    let active = true;
    const canvas = canvasRef.current;
    if (!canvas || !imageUrl || selectedTracks.length < MIN_POSTER_SONGS) return;
    setRendering(true);
    void renderPosterToCanvas(canvas, imageUrl, selectedTracks, config)
      .then(() => {
        if (active) setImageError(null);
      })
      .catch((err) => {
        if (active) setImageError(err instanceof Error ? err.message : 'Poster render failed.');
      })
      .finally(() => {
        if (active) setRendering(false);
      });
    return () => {
      active = false;
    };
  }, [imageUrl, selectedTracks, config]);

  const exportImage = async (format: 'png' | 'jpeg', share = false) => {
    const canvas = canvasRef.current;
    if (!canvas || !imageUrl || selectedTracks.length < MIN_POSTER_SONGS) {
      setStatusMessage('Select one image and 1 to 5 songs before exporting.');
      return;
    }
    const mime = format === 'png' ? 'image/png' : 'image/jpeg';
    const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, mime, 0.94));
    if (!blob) {
      setStatusMessage('Export failed while encoding image.');
      return;
    }
    const fileName = `mrx-music-poster-${Date.now()}.${format === 'jpeg' ? 'jpg' : 'png'}`;
    if (share && typeof navigator !== 'undefined' && navigator.share) {
      try {
        const file = new File([blob], fileName, { type: mime });
        await navigator.share({ title: 'MRX Music Poster', files: [file] });
        setStatusMessage('Poster shared.');
        return;
      } catch {
        // Fall through to file download if user canceled or File share isn't supported.
      }
    }
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = fileName;
    link.click();
    URL.revokeObjectURL(url);
    setStatusMessage(`Exported ${fileName}`);
  };

  const filteredPool = useMemo(() => {
    const q = songQuery.trim().toLowerCase();
    if (!q) return libraryPool.slice(0, 12);
    return libraryPool.filter(
      (t) => t.title.toLowerCase().includes(q) || t.artists.some((a) => a.name.toLowerCase().includes(q)),
    );
  }, [libraryPool, songQuery]);

  const readyToRender = Boolean(imageUrl) && selectedTracks.length >= MIN_POSTER_SONGS && selectedTracks.length <= MAX_POSTER_SONGS;

  return (
    <div className="px-(--body-gutter) pb-10">
      <PageHeader title="Poster Studio" />
      <p className="mt-1 mb-5 max-w-2xl type-body-reduced text-secondary">
        Combine a chosen photo with 1 to 5 tracks from your library, arrange floating cards, and export as PNG or JPG.
      </p>

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-[minmax(0,440px)_minmax(0,1fr)]">
        {/* Controls Column */}
        <div className="flex flex-col gap-5">
          {/* 1. Image Picker */}
          <section className="rounded-[12px] border border-divider bg-shelf p-4">
            <div className="flex items-center justify-between gap-2">
              <h2 className="type-title-3-emphasized text-primary">1. Hero Photo</h2>
              <label className="inline-flex min-h-11 cursor-pointer items-center gap-2 rounded-pill bg-pill-bg px-4 type-callout-emphasized text-pill hover:opacity-90">
                <ImagePlus size={16} aria-hidden="true" />
                <span>{imageUrl ? 'Replace Photo' : 'Choose Photo'}</span>
                <input
                  type="file"
                  accept="image/jpeg,image/png,image/webp"
                  className="sr-only"
                  onChange={(e) => onImagePicked(e.target.files)}
                />
              </label>
            </div>

            {imageError && (
              <p role="alert" className="mt-3 rounded-[8px] border border-red/40 bg-red/10 px-3 py-2 type-callout text-red">
                {imageError}
              </p>
            )}

            {imageUrl && (
              <div className="mt-4 grid grid-cols-1 gap-3 sm:grid-cols-2">
                <label className="flex flex-col gap-1 type-callout text-secondary">
                  <span>Crop Ratio</span>
                  <select
                    value={config.aspect}
                    onChange={(e) => pushHistory({ ...config, aspect: e.target.value as PosterAspect }, selectedTracks)}
                    className="min-h-10 rounded-[8px] border border-search-border bg-page px-2.5 text-primary"
                  >
                    <option value="9:16">Story (9:16)</option>
                    <option value="4:5">Portrait (4:5)</option>
                    <option value="1:1">Square (1:1)</option>
                  </select>
                </label>

                <label className="flex flex-col gap-1 type-callout text-secondary">
                  <span>Zoom ({config.zoom.toFixed(2)}x)</span>
                  <input
                    type="range"
                    min="1"
                    max="2.4"
                    step="0.05"
                    value={config.zoom}
                    onChange={(e) => setConfig({ ...config, zoom: Number(e.target.value) })}
                    className="accent-key"
                  />
                </label>

                <label className="flex flex-col gap-1 type-callout text-secondary">
                  <span>Horizontal Pan</span>
                  <input
                    type="range"
                    min="-1"
                    max="1"
                    step="0.05"
                    value={config.panX}
                    onChange={(e) => setConfig({ ...config, panX: Number(e.target.value) })}
                    className="accent-key"
                  />
                </label>

                <label className="flex flex-col gap-1 type-callout text-secondary">
                  <span>Vertical Pan</span>
                  <input
                    type="range"
                    min="-1"
                    max="1"
                    step="0.05"
                    value={config.panY}
                    onChange={(e) => setConfig({ ...config, panY: Number(e.target.value) })}
                    className="accent-key"
                  />
                </label>
              </div>
            )}
          </section>

          {/* 2. Song Selector (1-5) */}
          <section className="rounded-[12px] border border-divider bg-shelf p-4">
            <div className="flex items-center justify-between">
              <h2 className="type-title-3-emphasized text-primary">2. Tracks ({selectedTracks.length}/{MAX_POSTER_SONGS})</h2>
              <span className="type-callout text-secondary">Min 1, Max 5</span>
            </div>

            {selectedTracks.length > 0 && (
              <ul className="mt-3 flex flex-col gap-2">
                {selectedTracks.map((t, i) => (
                  <li key={t.videoId} className="flex items-center justify-between gap-2 rounded-[8px] border border-divider bg-page px-3 py-2">
                    <div className="min-w-0 flex-1">
                      <p className="truncate type-body-emphasized text-primary">{t.title}</p>
                      <p className="truncate type-callout text-secondary">{t.artists.map((a) => a.name).join(', ')}</p>
                    </div>
                    <div className="flex items-center gap-1">
                      <button
                        type="button"
                        onClick={() => moveSong(i, -1)}
                        disabled={i === 0}
                        aria-label={`Move ${t.title} up`}
                        className="grid size-8 place-items-center rounded-[6px] text-secondary hover:bg-quinary disabled:opacity-30"
                      >
                        <ArrowUp size={15} />
                      </button>
                      <button
                        type="button"
                        onClick={() => moveSong(i, 1)}
                        disabled={i === selectedTracks.length - 1}
                        aria-label={`Move ${t.title} down`}
                        className="grid size-8 place-items-center rounded-[6px] text-secondary hover:bg-quinary disabled:opacity-30"
                      >
                        <ArrowDown size={15} />
                      </button>
                      <button
                        type="button"
                        onClick={() => removeSong(i)}
                        aria-label={`Remove ${t.title}`}
                        className="grid size-8 place-items-center rounded-[6px] text-destructive hover:bg-quinary"
                      >
                        <Trash2 size={15} />
                      </button>
                    </div>
                  </li>
                ))}
              </ul>
            )}

            <div className="mt-3 flex flex-col gap-2 border-t border-divider pt-3">
              <label className="type-callout text-secondary" htmlFor="poster-song-search">
                Pick from queue or playlists
              </label>
              <input
                id="poster-song-search"
                type="search"
                placeholder="Filter library tracks"
                value={songQuery}
                onChange={(e) => setSongQuery(e.target.value)}
                className="min-h-10 rounded-[8px] border border-search-border bg-page px-3 type-body text-primary"
              />
              {filteredPool.length > 0 ? (
                <div className="flex max-h-40 flex-col gap-1 overflow-y-auto pr-1">
                  {filteredPool.map((t) => (
                    <button
                      key={t.videoId}
                      type="button"
                      onClick={() => addSong(t)}
                      className="flex min-h-10 items-center justify-between gap-2 rounded-[6px] px-2.5 text-start hover:bg-quinary"
                    >
                      <span className="truncate type-body text-primary">
                        {t.title} <span className="text-secondary">by {t.artists.map((a) => a.name).join(', ')}</span>
                      </span>
                      <Plus size={15} className="shrink-0 text-key" aria-hidden="true" />
                    </button>
                  ))}
                </div>
              ) : (
                <p className="type-callout text-tertiary">Play a track or add tracks in My Playlists to see them here, or enter one below.</p>
              )}

              <div className="mt-2 grid grid-cols-1 gap-2 sm:grid-cols-[1fr_1fr_auto]">
                <input
                  type="text"
                  aria-label="Track title"
                  placeholder="Track title"
                  value={customTitle}
                  onChange={(e) => setCustomTitle(e.target.value)}
                  className="min-h-10 rounded-[8px] border border-search-border bg-page px-3 type-body text-primary"
                />
                <input
                  type="text"
                  aria-label="Artist name"
                  placeholder="Artist"
                  value={customArtist}
                  onChange={(e) => setCustomArtist(e.target.value)}
                  className="min-h-10 rounded-[8px] border border-search-border bg-page px-3 type-body text-primary"
                />
                <button
                  type="button"
                  disabled={!customTitle.trim()}
                  onClick={() => {
                    if (!customTitle.trim()) return;
                    addSong(makeTrack(customTitle, customArtist));
                    setCustomTitle('');
                    setCustomArtist('');
                  }}
                  className="min-h-10 rounded-[8px] bg-key px-3 type-callout-emphasized text-white disabled:opacity-40"
                >
                  Add
                </button>
              </div>
            </div>
          </section>

          {/* 3. Poster Layout & Editor */}
          <section className="rounded-[12px] border border-divider bg-shelf p-4">
            <div className="flex items-center justify-between">
              <h2 className="type-title-3-emphasized text-primary">3. Composition</h2>
              <div className="flex items-center gap-1">
                <button
                  type="button"
                  onClick={handleUndo}
                  disabled={undoStack.length === 0}
                  aria-label="Undo edit"
                  className="grid size-9 place-items-center rounded-[8px] border border-divider bg-page text-primary disabled:opacity-35"
                >
                  <Undo2 size={15} />
                </button>
                <button
                  type="button"
                  onClick={handleRedo}
                  disabled={redoStack.length === 0}
                  aria-label="Redo edit"
                  className="grid size-9 place-items-center rounded-[8px] border border-divider bg-page text-primary disabled:opacity-35"
                >
                  <Redo2 size={15} />
                </button>
              </div>
            </div>

            <div className="mt-3 grid grid-cols-1 gap-3 sm:grid-cols-2">
              <label className="flex flex-col gap-1 type-callout text-secondary">
                <span>Card Arrangement</span>
                <select
                  value={config.layout}
                  onChange={(e) => pushHistory({ ...config, layout: e.target.value as PosterLayout }, selectedTracks)}
                  className="min-h-10 rounded-[8px] border border-search-border bg-page px-2.5 text-primary"
                >
                  <option value="floating">Floating Cards</option>
                  <option value="bottom-stack">Bottom Stack</option>
                  <option value="side-rail">Side Rail</option>
                  <option value="editorial">Editorial Split</option>
                </select>
              </label>

              <label className="flex flex-col gap-1 type-callout text-secondary">
                <span>Backdrop Style</span>
                <select
                  value={config.backdrop}
                  onChange={(e) => pushHistory({ ...config, backdrop: e.target.value as PosterBackdrop }, selectedTracks)}
                  className="min-h-10 rounded-[8px] border border-search-border bg-page px-2.5 text-primary"
                >
                  <option value="obsidian">Obsidian Dark</option>
                  <option value="artwork-blur">Blurred Photo Backdrop</option>
                  <option value="midnight-slate">Midnight Slate</option>
                  <option value="warm-light">Warm Light Surface</option>
                </select>
              </label>

              <label className="flex flex-col gap-1 type-callout text-secondary sm:col-span-2">
                <span>Card Size ({Math.round(config.cardScale * 100)}%)</span>
                <input
                  type="range"
                  min="0.75"
                  max="1.25"
                  step="0.05"
                  value={config.cardScale}
                  onChange={(e) => setConfig({ ...config, cardScale: Number(e.target.value) })}
                  className="accent-key"
                />
              </label>

              <label className="flex flex-col gap-1 type-callout text-secondary sm:col-span-2">
                <span>Poster Caption (optional)</span>
                <input
                  type="text"
                  maxLength={60}
                  placeholder="Session title or date"
                  value={config.caption}
                  onChange={(e) => setConfig({ ...config, caption: e.target.value })}
                  className="min-h-10 rounded-[8px] border border-search-border bg-page px-3 text-primary"
                />
              </label>
            </div>
          </section>

          {statusMessage && (
            <p role="status" className="rounded-[8px] border border-divider bg-shelf px-3 py-2 type-callout text-primary">
              {statusMessage}
            </p>
          )}
        </div>

        {/* Preview & Export Column */}
        <section className="flex flex-col items-center rounded-[14px] border border-divider bg-shelf p-5">
          <div className="mb-4 flex w-full flex-wrap items-center justify-between gap-2">
            <span className="type-title-3-emphasized text-primary">Poster Preview</span>
            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                disabled={!readyToRender || rendering}
                onClick={() => void exportImage('png')}
                className="inline-flex min-h-10 items-center gap-1.5 rounded-pill bg-pill-bg px-4 type-callout-emphasized text-pill disabled:opacity-40"
              >
                <Download size={15} aria-hidden="true" />
                <span>Export PNG</span>
              </button>
              <button
                type="button"
                disabled={!readyToRender || rendering}
                onClick={() => void exportImage('jpeg')}
                className="inline-flex min-h-10 items-center gap-1.5 rounded-pill border border-divider bg-page px-4 type-callout-emphasized text-primary disabled:opacity-40"
              >
                <Download size={15} aria-hidden="true" />
                <span>Export JPG</span>
              </button>
              <button
                type="button"
                disabled={!readyToRender || rendering}
                onClick={() => void exportImage('png', true)}
                aria-label="Share poster"
                className="inline-flex min-h-10 items-center gap-1.5 rounded-pill bg-key px-4 type-callout-emphasized text-white disabled:opacity-40"
              >
                <Share2 size={15} aria-hidden="true" />
                <span>Share</span>
              </button>
            </div>
          </div>

          {!readyToRender ? (
            <div className="grid aspect-[9/16] w-full max-w-[360px] place-items-center rounded-[12px] border border-dashed border-divider p-6 text-center">
              <p className="type-body-reduced text-secondary">
                Choose a photo and select between {MIN_POSTER_SONGS} and {MAX_POSTER_SONGS} tracks to generate the layered poster composition.
              </p>
            </div>
          ) : (
            <canvas
              ref={canvasRef}
              aria-label="Generated MRX Music poster preview"
              className="max-h-[72dvh] w-auto max-w-full rounded-[12px] shadow-glass"
            />
          )}
        </section>
      </div>
    </div>
  );
}
