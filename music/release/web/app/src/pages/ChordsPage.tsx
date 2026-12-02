import { Guitar, Minus, Plus, Save, Trash2 } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { PageHeader } from '@/components/PageHeader';
import { ChordDiagram } from '@/chords/ChordDiagram';
import {
  activeChordLineIndex,
  BUNDLED_CHORD_TEMPLATES,
  CHORD_DICTIONARY,
  GUITAR_TUNINGS,
  loadSavedChordCharts,
  lookupChordVoicing,
  parseChordPro,
  removeChordChart,
  saveChordChart,
  transposeChordSymbol,
  type StoredChordChart,
} from '@/chords/chordEngine';
import { getPlayhead, usePlayer } from '@/state/player';

const CORE_DIAGRAM_CHORDS = ['C', 'Cm', 'D', 'Dm', 'E', 'Em', 'F', 'Fm', 'G', 'Gm', 'A', 'Am', 'B', 'Bm'] as const;

export default function ChordsPage() {
  const nowPlaying = usePlayer((s) => s.nowPlaying);
  const status = usePlayer((s) => s.status);

  const [savedCharts, setSavedCharts] = useState<StoredChordChart[]>(() => loadSavedChordCharts());
  const activeTrackKey = nowPlaying ? `track:${nowPlaying.videoId}` : BUNDLED_CHORD_TEMPLATES[0]!.trackKey;
  const matchedChart = useMemo(
    () =>
      savedCharts.find((c) => c.trackKey === activeTrackKey) ??
      (nowPlaying ? null : BUNDLED_CHORD_TEMPLATES[0]!),
    [savedCharts, activeTrackKey, nowPlaying],
  );

  const [selectedTemplate, setSelectedTemplate] = useState<StoredChordChart | null>(matchedChart);
  const [editorOpen, setEditorOpen] = useState(false);
  const [draftChordPro, setDraftChordPro] = useState(
    matchedChart?.chordPro ?? BUNDLED_CHORD_TEMPLATES[0]!.chordPro,
  );
  const [transpose, setTranspose] = useState(0);
  const [capo, setCapo] = useState(0);
  const [tuningId, setTuningId] = useState(GUITAR_TUNINGS[0]!.id);
  const [playheadSec, setPlayheadSec] = useState(0);
  const [chordFilter, setChordFilter] = useState('');

  useEffect(() => {
    setSelectedTemplate(matchedChart);
    if (matchedChart) setDraftChordPro(matchedChart.chordPro);
  }, [matchedChart]);

  const parsedSheet = useMemo(
    () => (selectedTemplate ? parseChordPro(selectedTemplate.chordPro) : null),
    [selectedTemplate],
  );

  useEffect(() => {
    if (!parsedSheet?.hasTimestamps || status !== 'playing') return;
    const id = window.setInterval(() => {
      setPlayheadSec(getPlayhead()?.sec ?? 0);
    }, 250);
    return () => window.clearInterval(id);
  }, [parsedSheet?.hasTimestamps, status]);

  const effectiveShift = transpose - capo;
  const activeLine = parsedSheet ? activeChordLineIndex(parsedSheet, playheadSec) : -1;
  const activeTuning = GUITAR_TUNINGS.find((t) => t.id === tuningId) ?? GUITAR_TUNINGS[0]!;

  const visibleDictionaryChords = useMemo(() => {
    const q = chordFilter.trim().toLowerCase();
    const all = Object.keys(CHORD_DICTIONARY);
    if (!q) return [...CORE_DIAGRAM_CHORDS];
    return all.filter((name) => name.toLowerCase().includes(q));
  }, [chordFilter]);

  const songChordsWithVoicings = useMemo(() => {
    if (!parsedSheet) return [];
    return parsedSheet.uniqueChords.map((raw) => {
      const shaped = transposeChordSymbol(raw, effectiveShift);
      return {
        raw,
        shaped,
        sounding: transposeChordSymbol(raw, transpose),
        voicing: lookupChordVoicing(shaped),
      };
    });
  }, [parsedSheet, effectiveShift, transpose]);

  const handleSaveChart = () => {
    if (!draftChordPro.trim()) return;
    const key = nowPlaying ? `track:${nowPlaying.videoId}` : `custom:${Date.now().toString(36)}`;
    const parsed = parseChordPro(draftChordPro);
    const updated = saveChordChart({
      trackKey: key,
      title: parsed.title || nowPlaying?.title || 'Custom Chord Sheet',
      artist: parsed.artist || nowPlaying?.artist || 'User Supplied',
      chordPro: draftChordPro,
      sourceKind: 'user-imported',
      updatedAt: new Date().toISOString(),
    });
    setSavedCharts(updated);
    const created = updated.find((c) => c.trackKey === key) ?? null;
    setSelectedTemplate(created);
    setEditorOpen(false);
  };

  return (
    <div className="px-(--body-gutter) pb-10">
      <PageHeader title="Guitar Chords" />
      <p className="mt-1 mb-5 max-w-2xl type-body-reduced text-secondary">
        View chords alongside lyrics, transpose semitones or capo position cleanly, and inspect authentic guitar fretboard voicings.
      </p>

      {/* Guitar Settings Bar */}
      <section className="mb-6 grid grid-cols-1 gap-3 rounded-[12px] border border-divider bg-shelf p-4 md:grid-cols-4">
        <div className="flex flex-col gap-1">
          <span className="type-callout text-secondary">Current Song</span>
          <span className="truncate type-body-emphasized text-primary">
            {nowPlaying ? `${nowPlaying.title} · ${nowPlaying.artist}` : 'No track playing (using reference sheet)'}
          </span>
        </div>

        <div className="flex items-center justify-between gap-2 rounded-[8px] border border-divider bg-page px-3 py-2">
          <span className="type-callout text-secondary">Transpose ({transpose > 0 ? `+${transpose}` : transpose})</span>
          <div className="flex items-center gap-1">
            <button
              type="button"
              aria-label="Transpose down"
              onClick={() => setTranspose((v) => Math.max(-11, v - 1))}
              className="grid size-8 place-items-center rounded-[6px] hover:bg-quinary"
            >
              <Minus size={14} />
            </button>
            <button
              type="button"
              aria-label="Transpose up"
              onClick={() => setTranspose((v) => Math.min(11, v + 1))}
              className="grid size-8 place-items-center rounded-[6px] hover:bg-quinary"
            >
              <Plus size={14} />
            </button>
          </div>
        </div>

        <div className="flex items-center justify-between gap-2 rounded-[8px] border border-divider bg-page px-3 py-2">
          <span className="type-callout text-secondary">Capo (Fret {capo})</span>
          <div className="flex items-center gap-1">
            <button
              type="button"
              aria-label="Decrease capo fret"
              onClick={() => setCapo((v) => Math.max(0, v - 1))}
              className="grid size-8 place-items-center rounded-[6px] hover:bg-quinary"
            >
              <Minus size={14} />
            </button>
            <button
              type="button"
              aria-label="Increase capo fret"
              onClick={() => setCapo((v) => Math.min(11, v + 1))}
              className="grid size-8 place-items-center rounded-[6px] hover:bg-quinary"
            >
              <Plus size={14} />
            </button>
          </div>
        </div>

        <label className="flex flex-col gap-1 type-callout text-secondary">
          <span>Tuning</span>
          <select
            value={tuningId}
            onChange={(e) => setTuningId(e.target.value as (typeof GUITAR_TUNINGS)[number]['id'])}
            className="min-h-9 rounded-[8px] border border-search-border bg-page px-2.5 text-primary"
          >
            {GUITAR_TUNINGS.map((t) => (
              <option key={t.id} value={t.id}>
                {t.label}
              </option>
            ))}
          </select>
        </label>
      </section>

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-[minmax(0,1fr)_360px]">
        {/* Lyrics + Chords Viewer */}
        <section className="rounded-[12px] border border-divider bg-shelf p-5">
          <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
            <div>
              <h2 className="type-title-2-emphasized text-primary">
                {selectedTemplate ? selectedTemplate.title : 'No verified chord chart imported'}
              </h2>
              <p className="type-callout text-secondary">
                {selectedTemplate
                  ? selectedTemplate.sourceKind === 'reference-template'
                    ? 'Bundled public-domain progression'
                    : 'User-imported ChordPro sheet'
                  : 'MRX Music never fabricates unverified chords. Import ChordPro for this track or inspect the chord bank.'}
              </p>
            </div>
            <button
              type="button"
              onClick={() => setEditorOpen((v) => !v)}
              className="inline-flex min-h-10 items-center gap-1.5 rounded-pill bg-pill-bg px-4 type-callout-emphasized text-pill"
            >
              <Guitar size={15} aria-hidden="true" />
              <span>{editorOpen ? 'Close Editor' : 'Import / Edit ChordPro'}</span>
            </button>
          </div>

          {editorOpen && (
            <div className="mb-5 flex flex-col gap-2 rounded-[10px] border border-divider bg-page p-3.5">
              <label htmlFor="chordpro-editor" className="type-callout-emphasized text-primary">
                ChordPro Source (supports [Chord] inline tags and optional [mm:ss.xx] timestamps)
              </label>
              <textarea
                id="chordpro-editor"
                rows={7}
                value={draftChordPro}
                onChange={(e) => setDraftChordPro(e.target.value)}
                className="w-full rounded-[8px] border border-search-border bg-shelf p-3 font-mono text-[13px] text-primary"
              />
              <div className="flex justify-end gap-2">
                <button
                  type="button"
                  onClick={handleSaveChart}
                  className="inline-flex min-h-9 items-center gap-1.5 rounded-pill bg-key px-4 type-callout-emphasized text-white"
                >
                  <Save size={14} aria-hidden="true" />
                  <span>Save for {nowPlaying ? 'Current Song' : 'Custom Chart'}</span>
                </button>
              </div>
            </div>
          )}

          {parsedSheet ? (
            <>
              <div className="mb-4 flex flex-wrap items-center justify-between gap-2 rounded-[8px] border border-divider bg-page px-3 py-2">
                <span className="type-callout text-secondary">
                  {parsedSheet.hasTimestamps
                    ? 'Synchronized chord timestamps detected for active playback highlight.'
                    : 'Manual scroll mode: timestamp sync unavailable in this chart.'}
                </span>
                <span className="type-callout text-secondary">{activeTuning.note}</span>
              </div>

              {songChordsWithVoicings.length > 0 && (
                <div className="mb-4 flex flex-wrap gap-2">
                  {songChordsWithVoicings.map((item) => (
                    <span
                      key={item.raw}
                      className="inline-flex items-center gap-1.5 rounded-[8px] border border-divider bg-page px-2.5 py-1 type-callout-emphasized text-primary"
                    >
                      <span className="text-key">{item.shaped}</span>
                      {item.shaped !== item.raw && <span className="text-tertiary">(orig {item.raw})</span>}
                    </span>
                  ))}
                </div>
              )}

              <div className="flex flex-col gap-4 leading-relaxed">
                {parsedSheet.lines.map((line) => {
                  const isActive = line.index === activeLine;
                  return (
                    <div
                      key={line.index}
                      className={`rounded-[8px] px-2.5 py-1.5 transition-colors ${isActive ? 'bg-quinary ring-1 ring-key/50' : ''}`}
                    >
                      <div className="flex flex-wrap items-end gap-x-1 gap-y-2">
                        {line.tokens.map((tok, ti) => {
                          const shaped = tok.chord ? transposeChordSymbol(tok.chord, effectiveShift) : null;
                          return (
                            <span key={ti} className="inline-flex flex-col items-start">
                              <span className="min-h-4 type-callout-emphasized text-key">
                                {shaped ?? '\u00A0'}
                              </span>
                              <span className="type-body-reduced whitespace-pre-wrap text-primary">{tok.text}</span>
                            </span>
                          );
                        })}
                      </div>
                    </div>
                  );
                })}
              </div>
            </>
          ) : (
            <div className="rounded-[10px] border border-dashed border-divider p-6 text-center">
              <p className="type-body-reduced text-secondary">
                No verified chord sheet is stored for {nowPlaying?.title ?? 'this track'}. Select a saved sheet below or click Import / Edit ChordPro.
              </p>
            </div>
          )}
        </section>

        {/* Saved Sheets & Common Diagrams */}
        <aside className="flex flex-col gap-5">
          <section className="rounded-[12px] border border-divider bg-shelf p-4">
            <h3 className="mb-2.5 type-title-3-emphasized text-primary">Chord Sheets</h3>
            <ul className="flex flex-col gap-1.5">
              {[...savedCharts, ...BUNDLED_CHORD_TEMPLATES].map((item) => (
                <li key={item.trackKey} className="flex items-center gap-1">
                  <button
                    type="button"
                    onClick={() => {
                      setSelectedTemplate(item);
                      setDraftChordPro(item.chordPro);
                    }}
                    className={`min-h-10 flex-1 truncate rounded-[8px] px-2.5 text-start type-body ${
                      selectedTemplate?.trackKey === item.trackKey ? 'bg-nav-selected font-semibold text-key' : 'hover:bg-quinary text-primary'
                    }`}
                  >
                    {item.title}
                  </button>
                  {item.sourceKind === 'user-imported' && (
                    <button
                      type="button"
                      aria-label={`Delete ${item.title}`}
                      onClick={() => {
                        const updated = removeChordChart(item.trackKey);
                        setSavedCharts(updated);
                        if (selectedTemplate?.trackKey === item.trackKey) {
                          setSelectedTemplate(BUNDLED_CHORD_TEMPLATES[0]!);
                        }
                      }}
                      className="grid size-8 place-items-center rounded-[6px] text-destructive hover:bg-quinary"
                    >
                      <Trash2 size={14} />
                    </button>
                  )}
                </li>
              ))}
            </ul>
          </section>

          <section className="rounded-[12px] border border-divider bg-shelf p-4">
            <div className="mb-3 flex items-center justify-between gap-2">
              <h3 className="type-title-3-emphasized text-primary">Chord Diagrams</h3>
              <input
                type="search"
                aria-label="Filter guitar chords"
                placeholder="Search (Am, C, F)"
                value={chordFilter}
                onChange={(e) => setChordFilter(e.target.value)}
                className="w-32 rounded-[8px] border border-search-border bg-page px-2.5 py-1.5 type-callout text-primary"
              />
            </div>
            <div className="grid grid-cols-2 gap-2.5">
              {visibleDictionaryChords.map((name) => {
                const voicing = CHORD_DICTIONARY[name];
                return voicing ? <ChordDiagram key={name} voicing={voicing} compact /> : null;
              })}
            </div>
          </section>
        </aside>
      </div>
    </div>
  );
}
