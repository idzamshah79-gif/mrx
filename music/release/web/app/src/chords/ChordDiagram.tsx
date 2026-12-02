import type { ChordVoicing } from './chordEngine';

interface ChordDiagramProps {
  voicing: ChordVoicing;
  compact?: boolean;
}

const STRING_X = [18, 34, 50, 66, 82, 98] as const;
const FRET_Y = [24, 44, 64, 84, 104, 124] as const;

export function ChordDiagram({ voicing, compact = false }: ChordDiagramProps) {
  const maxFret = Math.max(...voicing.frets.filter((f) => f > 0), 4);
  const startFret = voicing.baseFret > 1 ? voicing.baseFret : maxFret > 4 ? maxFret - 3 : 1;
  const width = compact ? 96 : 124;
  const height = compact ? 114 : 146;

  return (
    <div className="flex flex-col items-center rounded-[10px] border border-divider bg-shelf p-3">
      <div className="mb-1.5 flex w-full items-center justify-between px-1">
        <span className="type-title-3-emphasized text-primary">{voicing.name}</span>
        {startFret > 1 && <span className="type-caption-2 text-secondary">{startFret}fr</span>}
      </div>
      <svg
        width={width}
        height={height}
        viewBox="0 0 116 136"
        role="img"
        aria-label={`${voicing.name} guitar chord diagram`}
      >
        {/* Nut or top fret */}
        <line
          x1={STRING_X[0]}
          y1={FRET_Y[0]}
          x2={STRING_X[5]}
          y2={FRET_Y[0]}
          stroke="currentColor"
          strokeWidth={startFret === 1 ? 4 : 1.5}
          className="text-primary"
        />
        {FRET_Y.slice(1).map((y) => (
          <line
            key={y}
            x1={STRING_X[0]}
            y1={y}
            x2={STRING_X[5]}
            y2={y}
            stroke="currentColor"
            strokeWidth={1.2}
            className="text-divider"
          />
        ))}
        {STRING_X.map((x, idx) => (
          <line
            key={x}
            x1={x}
            y1={FRET_Y[0]}
            x2={x}
            y2={FRET_Y[5]}
            stroke="currentColor"
            strokeWidth={1.1 + (5 - idx) * 0.14}
            className="text-tertiary"
          />
        ))}

        {/* Barre arc */}
        {voicing.barre && (() => {
          const row = voicing.barre.fret - startFret;
          if (row < 0 || row > 4) return null;
          const xStart = STRING_X[6 - voicing.barre.fromString]!;
          const xEnd = STRING_X[6 - voicing.barre.toString]!;
          const yCenter = FRET_Y[row]! + 10;
          return (
            <rect
              x={Math.min(xStart, xEnd) - 5}
              y={yCenter - 6}
              width={Math.abs(xEnd - xStart) + 10}
              height={12}
              rx={6}
              fill="var(--keyColor)"
              opacity={0.9}
            />
          );
        })()}

        {/* Open / Muted markers and finger dots */}
        {voicing.frets.map((fret, stringIdx) => {
          const x = STRING_X[stringIdx]!;
          if (fret < 0) {
            return (
              <text
                key={stringIdx}
                x={x}
                y={14}
                textAnchor="middle"
                fontSize="11"
                fontWeight="700"
                fill="currentColor"
                className="text-secondary"
              >
                ×
              </text>
            );
          }
          if (fret === 0) {
            return (
              <circle
                key={stringIdx}
                cx={x}
                cy={10}
                r={4.2}
                fill="none"
                stroke="currentColor"
                strokeWidth={1.6}
                className="text-primary"
              />
            );
          }
          const relRow = fret - startFret;
          if (relRow < 0 || relRow > 4) return null;
          const cy = FRET_Y[relRow]! + 10;
          const finger = voicing.fingers[stringIdx]!;
          return (
            <g key={stringIdx}>
              <circle cx={x} cy={cy} r={6.8} fill="var(--keyColor)" />
              {finger > 0 && (
                <text
                  x={x}
                  y={cy + 3.4}
                  textAnchor="middle"
                  fontSize="9"
                  fontWeight="700"
                  fill="#ffffff"
                >
                  {finger}
                </text>
              )}
            </g>
          );
        })}
      </svg>
    </div>
  );
}
