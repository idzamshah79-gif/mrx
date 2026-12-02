export interface BarreSpan {
  fret: number;
  /** 1-indexed from high E (1) to low E (6), displayed from left (6) to right (1). */
  fromString: number;
  toString: number;
  finger: number;
}

export interface ChordVoicing {
  name: string;
  /** 6 elements from string 6 (low E) to string 1 (high E): -1 = muted (X), 0 = open (O), >=1 = fret. */
  frets: readonly [number, number, number, number, number, number];
  /** Finger numbers for each string (0 = none/open/muted, 1..4 = index..pinky). */
  fingers: readonly [number, number, number, number, number, number];
  baseFret: number;
  barre?: BarreSpan;
  category: 'major' | 'minor' | 'seventh' | 'suspended';
}

export interface GuitarTuning {
  id: 'standard' | 'drop-d' | 'open-g' | 'dadgad';
  label: string;
  strings: readonly [string, string, string, string, string, string];
  note: string;
}

export const GUITAR_TUNINGS: readonly GuitarTuning[] = [
  { id: 'standard', label: 'Standard (E A D G B E)', strings: ['E', 'A', 'D', 'G', 'B', 'E'], note: 'Diagram fingerings match standard E A D G B E tuning.' },
  { id: 'drop-d', label: 'Drop D (D A D G B E)', strings: ['D', 'A', 'D', 'G', 'B', 'E'], note: 'Low 6th string tuned down 2 semitones; chord boxes retain standard reference.' },
  { id: 'open-g', label: 'Open G (D G D G B D)', strings: ['D', 'G', 'D', 'G', 'B', 'D'], note: 'Alternate open tuning selected; verify fingerings per string offset.' },
  { id: 'dadgad', label: 'DADGAD (D A D G A D)', strings: ['D', 'A', 'D', 'G', 'A', 'D'], note: 'Modal tuning selected; verify fingerings per string offset.' },
];

/** Core required chords + common extensions with authentic guitar voicings. */
export const CHORD_DICTIONARY: Readonly<Record<string, ChordVoicing>> = {
  C: { name: 'C', frets: [-1, 3, 2, 0, 1, 0], fingers: [0, 3, 2, 0, 1, 0], baseFret: 1, category: 'major' },
  Cm: { name: 'Cm', frets: [-1, 3, 5, 5, 4, 3], fingers: [0, 1, 3, 4, 2, 1], baseFret: 3, barre: { fret: 3, fromString: 5, toString: 1, finger: 1 }, category: 'minor' },
  D: { name: 'D', frets: [-1, -1, 0, 2, 3, 2], fingers: [0, 0, 0, 1, 3, 2], baseFret: 1, category: 'major' },
  Dm: { name: 'Dm', frets: [-1, -1, 0, 2, 3, 1], fingers: [0, 0, 0, 2, 3, 1], baseFret: 1, category: 'minor' },
  E: { name: 'E', frets: [0, 2, 2, 1, 0, 0], fingers: [0, 2, 3, 1, 0, 0], baseFret: 1, category: 'major' },
  Em: { name: 'Em', frets: [0, 2, 2, 0, 0, 0], fingers: [0, 2, 3, 0, 0, 0], baseFret: 1, category: 'minor' },
  F: { name: 'F', frets: [1, 3, 3, 2, 1, 1], fingers: [1, 3, 4, 2, 1, 1], baseFret: 1, barre: { fret: 1, fromString: 6, toString: 1, finger: 1 }, category: 'major' },
  Fm: { name: 'Fm', frets: [1, 3, 3, 1, 1, 1], fingers: [1, 3, 4, 1, 1, 1], baseFret: 1, barre: { fret: 1, fromString: 6, toString: 1, finger: 1 }, category: 'minor' },
  G: { name: 'G', frets: [3, 2, 0, 0, 0, 3], fingers: [2, 1, 0, 0, 0, 3], baseFret: 1, category: 'major' },
  Gm: { name: 'Gm', frets: [3, 5, 5, 3, 3, 3], fingers: [1, 3, 4, 1, 1, 1], baseFret: 3, barre: { fret: 3, fromString: 6, toString: 1, finger: 1 }, category: 'minor' },
  A: { name: 'A', frets: [-1, 0, 2, 2, 2, 0], fingers: [0, 0, 1, 2, 3, 0], baseFret: 1, category: 'major' },
  Am: { name: 'Am', frets: [-1, 0, 2, 2, 1, 0], fingers: [0, 0, 2, 3, 1, 0], baseFret: 1, category: 'minor' },
  B: { name: 'B', frets: [-1, 2, 4, 4, 4, 2], fingers: [0, 1, 2, 3, 4, 1], baseFret: 2, barre: { fret: 2, fromString: 5, toString: 1, finger: 1 }, category: 'major' },
  Bm: { name: 'Bm', frets: [-1, 2, 4, 4, 3, 2], fingers: [0, 1, 3, 4, 2, 1], baseFret: 2, barre: { fret: 2, fromString: 5, toString: 1, finger: 1 }, category: 'minor' },
  // Common extensions
  C7: { name: 'C7', frets: [-1, 3, 2, 3, 1, 0], fingers: [0, 3, 2, 4, 1, 0], baseFret: 1, category: 'seventh' },
  Cmaj7: { name: 'Cmaj7', frets: [-1, 3, 2, 0, 0, 0], fingers: [0, 3, 2, 0, 0, 0], baseFret: 1, category: 'seventh' },
  D7: { name: 'D7', frets: [-1, -1, 0, 2, 1, 2], fingers: [0, 0, 0, 2, 1, 3], baseFret: 1, category: 'seventh' },
  E7: { name: 'E7', frets: [0, 2, 0, 1, 0, 0], fingers: [0, 2, 0, 1, 0, 0], baseFret: 1, category: 'seventh' },
  G7: { name: 'G7', frets: [3, 2, 0, 0, 0, 1], fingers: [3, 2, 0, 0, 0, 1], baseFret: 1, category: 'seventh' },
  A7: { name: 'A7', frets: [-1, 0, 2, 0, 2, 0], fingers: [0, 0, 2, 0, 3, 0], baseFret: 1, category: 'seventh' },
  Am7: { name: 'Am7', frets: [-1, 0, 2, 0, 1, 0], fingers: [0, 0, 2, 0, 1, 0], baseFret: 1, category: 'seventh' },
  Em7: { name: 'Em7', frets: [0, 2, 2, 0, 3, 0], fingers: [0, 1, 2, 0, 3, 0], baseFret: 1, category: 'seventh' },
  Fmaj7: { name: 'Fmaj7', frets: [-1, -1, 3, 2, 1, 0], fingers: [0, 0, 3, 2, 1, 0], baseFret: 1, category: 'seventh' },
  B7: { name: 'B7', frets: [-1, 2, 1, 2, 0, 2], fingers: [0, 2, 1, 3, 0, 4], baseFret: 1, category: 'seventh' },
  Asus2: { name: 'Asus2', frets: [-1, 0, 2, 2, 0, 0], fingers: [0, 0, 1, 2, 0, 0], baseFret: 1, category: 'suspended' },
  Asus4: { name: 'Asus4', frets: [-1, 0, 2, 2, 3, 0], fingers: [0, 0, 1, 2, 3, 0], baseFret: 1, category: 'suspended' },
  Dsus2: { name: 'Dsus2', frets: [-1, -1, 0, 2, 3, 0], fingers: [0, 0, 0, 1, 2, 0], baseFret: 1, category: 'suspended' },
  Dsus4: { name: 'Dsus4', frets: [-1, -1, 0, 2, 3, 3], fingers: [0, 0, 0, 1, 2, 3], baseFret: 1, category: 'suspended' },
  Cadd9: { name: 'Cadd9', frets: [-1, 3, 2, 0, 3, 0], fingers: [0, 2, 1, 0, 3, 0], baseFret: 1, category: 'major' },
};

const SHARP_NOTES = ['C', 'C#', 'D', 'D#', 'E', 'F', 'F#', 'G', 'G#', 'A', 'A#', 'B'] as const;
const FLAT_NOTES = ['C', 'Db', 'D', 'Eb', 'E', 'F', 'Gb', 'G', 'Ab', 'A', 'Bb', 'B'] as const;

const NOTE_TO_INDEX: Record<string, number> = {
  C: 0, 'B#': 0,
  'C#': 1, Db: 1,
  D: 2,
  'D#': 3, Eb: 3,
  E: 4, Fb: 4,
  F: 5, 'E#': 5,
  'F#': 6, Gb: 6,
  G: 7,
  'G#': 8, Ab: 8,
  A: 9,
  'A#': 10, Bb: 10,
  B: 11, Cb: 11,
};

const ENHARMONIC_LOOKUP: Record<string, string> = {
  'A#m': 'Bbm',
  Db: 'C#',
  Eb: 'D#',
  Gb: 'F#',
  Ab: 'G#',
  'Bb': 'A#',
};

export function normalizeSemitones(semitones: number): number {
  return ((semitones % 12) + 12) % 12;
}

export function transposeNote(note: string, semitones: number, preferFlat = false): string {
  const idx = NOTE_TO_INDEX[note];
  if (idx === undefined) return note;
  const shifted = normalizeSemitones(idx + semitones);
  return preferFlat ? FLAT_NOTES[shifted]! : SHARP_NOTES[shifted]!;
}

/**
 * Transposes a chord symbol (supporting slash bass notes like G/B).
 * Net semitone shift combines user transposition minus capo fret when computing fretboard shapes.
 */
export function transposeChordSymbol(chord: string, semitones: number): string {
  const trimmed = chord.trim();
  if (!trimmed) return trimmed;
  if (normalizeSemitones(semitones) === 0) return trimmed;

  const [mainPart, bassPart] = trimmed.split('/', 2);
  const rootMatch = /^([A-G](?:#|b)?)(.*)$/.exec(mainPart ?? '');
  if (!rootMatch) return trimmed;
  const preferFlat = mainPart!.includes('b');
  const nextRoot = transposeNote(rootMatch[1]!, semitones, preferFlat);
  const nextMain = `${nextRoot}${rootMatch[2] ?? ''}`;

  if (bassPart) {
    const bassMatch = /^([A-G](?:#|b)?)(.*)$/.exec(bassPart);
    if (bassMatch) {
      return `${nextMain}/${transposeNote(bassMatch[1]!, semitones, preferFlat)}${bassMatch[2] ?? ''}`;
    }
  }
  return nextMain;
}

export function lookupChordVoicing(chordSymbol: string): ChordVoicing | null {
  const base = chordSymbol.trim().split('/')[0] ?? '';
  if (!base) return null;
  if (CHORD_DICTIONARY[base]) return CHORD_DICTIONARY[base]!;
  const alias = ENHARMONIC_LOOKUP[base];
  if (alias && CHORD_DICTIONARY[alias]) return CHORD_DICTIONARY[alias]!;
  // Movable fallback via root semitone offset for sharp/flat chords (e.g. F# -> F shifted, C#m -> Cm shifted)
  const m = /^([A-G](?:#|b)?)(m?)$/.exec(base);
  if (!m) return null;
  const noteIdx = NOTE_TO_INDEX[m[1]!];
  if (noteIdx === undefined) return null;
  const quality = m[2] ?? '';
  // Nearest E-shape or A-shape root below
  if (noteIdx >= 5 && noteIdx <= 11) {
    const fBase = quality === 'm' ? CHORD_DICTIONARY.Fm! : CHORD_DICTIONARY.F!;
    const shift = noteIdx - 5;
    if (shift === 0) return fBase;
    return {
      name: base,
      frets: [
        fBase.frets[0] <= 0 ? fBase.frets[0] : fBase.frets[0] + shift,
        fBase.frets[1] <= 0 ? fBase.frets[1] : fBase.frets[1] + shift,
        fBase.frets[2] <= 0 ? fBase.frets[2] : fBase.frets[2] + shift,
        fBase.frets[3] <= 0 ? fBase.frets[3] : fBase.frets[3] + shift,
        fBase.frets[4] <= 0 ? fBase.frets[4] : fBase.frets[4] + shift,
        fBase.frets[5] <= 0 ? fBase.frets[5] : fBase.frets[5] + shift,
      ],
      fingers: fBase.fingers,
      baseFret: 1 + shift,
      barre: { fret: 1 + shift, fromString: 6, toString: 1, finger: 1 },
      category: quality === 'm' ? 'minor' : 'major',
    };
  }
  return null;
}

export interface ChordToken {
  chord: string | null;
  text: string;
}

export interface ParsedChordLine {
  index: number;
  timeSec: number | null;
  tokens: ChordToken[];
  raw: string;
}

export interface ParsedChordSheet {
  title?: string;
  artist?: string;
  key?: string;
  capo?: number;
  hasTimestamps: boolean;
  lines: ParsedChordLine[];
  uniqueChords: string[];
}

const TIMESTAMP_PREFIX = /^\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?\]\s*/;

export function parseChordPro(source: string): ParsedChordSheet {
  const lines: ParsedChordLine[] = [];
  let title: string | undefined;
  let artist: string | undefined;
  let key: string | undefined;
  let capo: number | undefined;
  let hasTimestamps = false;
  const chordSet = new Set<string>();

  const rawLines = source.replace(/\r\n?/g, '\n').split('\n');
  rawLines.forEach((rawLine, idx) => {
    const directive = /^\{\s*([a-zA-Z_-]+)\s*:\s*([^}]*)\s*\}$/.exec(rawLine.trim());
    if (directive) {
      const k = directive[1]!.toLowerCase();
      const v = directive[2]!.trim();
      if (k === 'title' || k === 't') title = v;
      else if (k === 'artist' || k === 'subtitle' || k === 'st') artist = v;
      else if (k === 'key') key = v;
      else if (k === 'capo') {
        const parsedCapo = Number.parseInt(v, 10);
        if (!Number.isNaN(parsedCapo) && parsedCapo >= 0 && parsedCapo <= 11) capo = parsedCapo;
      }
      return;
    }

    let remainder = rawLine;
    let timeSec: number | null = null;
    const tsMatch = TIMESTAMP_PREFIX.exec(remainder);
    if (tsMatch) {
      const min = Number.parseInt(tsMatch[1]!, 10);
      const sec = Number.parseInt(tsMatch[2]!, 10);
      const fracRaw = tsMatch[3] ?? '0';
      const frac = Number.parseInt(fracRaw.padEnd(3, '0').slice(0, 3), 10);
      timeSec = min * 60 + sec + frac / 1000;
      hasTimestamps = true;
      remainder = remainder.slice(tsMatch[0].length);
    }

    const tokens: ChordToken[] = [];
    const bracketRe = /\[([^\]]+)\]/g;
    let lastPos = 0;
    let pendingChord: string | null = null;

    for (;;) {
      const match = bracketRe.exec(remainder);
      if (!match) break;
      const chunk = remainder.slice(lastPos, match.index);
      if (chunk || pendingChord !== null) {
        tokens.push({ chord: pendingChord, text: chunk });
      }
      pendingChord = match[1]!.trim();
      if (pendingChord) chordSet.add(pendingChord);
      lastPos = match.index + match[0].length;
    }

    const tail = remainder.slice(lastPos);
    if (tail || pendingChord !== null || tokens.length === 0) {
      tokens.push({ chord: pendingChord, text: tail });
    }

    lines.push({
      index: idx,
      timeSec,
      tokens,
      raw: rawLine,
    });
  });

  return {
    title,
    artist,
    key,
    capo,
    hasTimestamps,
    lines,
    uniqueChords: Array.from(chordSet),
  };
}

export interface StoredChordChart {
  trackKey: string;
  title: string;
  artist: string;
  chordPro: string;
  sourceKind: 'user-imported' | 'reference-template';
  updatedAt: string;
}

const CHORD_STORE_KEY = 'mrx-music:chord-sheets-v1';

export const BUNDLED_CHORD_TEMPLATES: readonly StoredChordChart[] = [
  {
    trackKey: 'template:folk-cadence-g',
    title: 'Four-Chord Acoustic Reference (G - D - Em - C)',
    artist: 'Public Domain Progression',
    sourceKind: 'reference-template',
    updatedAt: '2026-12-02T00:00:00Z',
    chordPro: `{title: Four-Chord Acoustic Reference}
{artist: Public Domain Progression}
{key: G}
{capo: 0}
[G]Warm open strings lead cleanly into the [D]dominant turn
While [Em]minor colour softens every [C]passing lyrical line
[G]Steady strumming locks the beat across [D]each changing bar
And [Em]resolves on a bright open [C]tonic home`,
  },
  {
    trackKey: 'template:minor-ballad-am',
    title: 'Minor Ballad Progression (Am - F - C - G)',
    artist: 'Public Domain Progression',
    sourceKind: 'reference-template',
    updatedAt: '2026-12-02T00:00:00Z',
    chordPro: `{title: Minor Ballad Progression}
{artist: Public Domain Progression}
{key: Am}
{capo: 0}
[Am]Slow arpeggios breathe inside the [F]opening measure
[C]Clear fifth voicings lift the [G]chorus cadence
[Am]Drop a fret or shift the capo [F]up for vocal range
Then [C]land softly back onto [G]home harmony`,
  },
];

export function loadSavedChordCharts(): StoredChordChart[] {
  try {
    const raw = localStorage.getItem(CHORD_STORE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw) as unknown;
    return Array.isArray(parsed) ? (parsed as StoredChordChart[]) : [];
  } catch {
    return [];
  }
}

export function saveChordChart(chart: StoredChordChart): StoredChordChart[] {
  const existing = loadSavedChordCharts().filter((c) => c.trackKey !== chart.trackKey);
  const next = [{ ...chart, updatedAt: new Date().toISOString() }, ...existing];
  try {
    localStorage.setItem(CHORD_STORE_KEY, JSON.stringify(next));
  } catch {
    // Ignore storage quota errors safely.
  }
  return next;
}

export function removeChordChart(trackKey: string): StoredChordChart[] {
  const next = loadSavedChordCharts().filter((c) => c.trackKey !== trackKey);
  try {
    localStorage.setItem(CHORD_STORE_KEY, JSON.stringify(next));
  } catch {
    // Ignore storage quota errors safely.
  }
  return next;
}

export function activeChordLineIndex(sheet: ParsedChordSheet, positionSec: number): number {
  if (!sheet.hasTimestamps) return -1;
  let active = -1;
  for (let i = 0; i < sheet.lines.length; i++) {
    const t = sheet.lines[i]!.timeSec;
    if (t !== null && t <= positionSec + 0.15) active = i;
  }
  return active;
}
