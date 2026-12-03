import { Calendar, Flame, RefreshCw, Trophy } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { activeBackendBaseUrl, probeBackendHealth, useBackendStatus } from '@/api/backendClient';
import { PageHeader } from '@/components/PageHeader';
import {
  computeStreakMetrics,
  flushPendingCheckIns,
  formatLocalDate,
  readStreakState,
  saveStreakState,
  STREAK_THRESHOLD_SECONDS,
  type StreakStoreState,
} from '@/state/streak';

function formatMinutes(seconds: number): string {
  const m = Math.floor(seconds / 60);
  const s = seconds % 60;
  return m > 0 ? `${m}m ${s}s` : `${s}s`;
}

export default function StreakPage() {
  const [storeState, setStoreState] = useState<StreakStoreState>(() => readStreakState());
  const [syncing, setSyncing] = useState(false);
  const [syncStatus, setSyncStatus] = useState<string | null>(null);
  const [selectedMonth, setSelectedMonth] = useState(() => formatLocalDate(new Date()).slice(0, 7));

  useEffect(() => {
    const id = window.setInterval(() => {
      setStoreState(readStreakState());
    }, 3000);
    return () => window.clearInterval(id);
  }, []);

  const metrics = useMemo(() => computeStreakMetrics(storeState), [storeState]);

  const monthDays = useMemo(() => {
    const [yStr, mStr] = selectedMonth.split('-');
    const year = Number.parseInt(yStr ?? '2026', 10);
    const month = Number.parseInt(mStr ?? '12', 10);
    const totalDays = new Date(year, month, 0).getDate();
    return Array.from({ length: totalDays }, (_, i) => {
      const date = `${selectedMonth}-${String(i + 1).padStart(2, '0')}`;
      const sec = storeState.days[date] ?? 0;
      return { day: i + 1, date, sec, qualified: sec >= STREAK_THRESHOLD_SECONDS };
    });
  }, [selectedMonth, storeState.days]);

  const progressFraction = Math.min(1, metrics.todayListeningSeconds / Math.max(1, metrics.dailyGoalSeconds));

  const updateDailyGoal = (seconds: number) => {
    const next = { ...storeState, dailyGoalSeconds: seconds };
    saveStreakState(next);
    setStoreState(next);
  };

  const backend = useBackendStatus();
  const handleSync = async () => {
    setSyncing(true);
    try {
      await probeBackendHealth();
      const updated = await flushPendingCheckIns();
      setStoreState(updated);
      const base = activeBackendBaseUrl();
      setSyncStatus(
        base
          ? updated.pendingCheckIns.length === 0
            ? 'Synced with MRX Music Render backend.'
            : `${updated.pendingCheckIns.length} check-in(s) queued offline.`
          : 'Running in local device mode (configure VITE_PARTY_SERVER_URL to sync across devices).',
      );
    } finally {
      setSyncing(false);
    }
  };

  return (
    <div className="px-(--body-gutter) pb-10">
      <PageHeader title="Listening Streak" />
      <p className="mt-1 mb-5 max-w-2xl type-body-reduced text-secondary">
        Active listening is measured during playback. Listening at least {STREAK_THRESHOLD_SECONDS} seconds in a calendar day counts once toward your daily streak.
      </p>

      {/* Summary Cards */}
      <section className="mb-6 grid grid-cols-1 gap-4 sm:grid-cols-3">
        <div className="rounded-[12px] border border-divider bg-shelf p-4">
          <div className="flex items-center gap-2 text-key">
            <Flame size={18} aria-hidden="true" />
            <span className="type-callout-emphasized">Current Streak</span>
          </div>
          <p className="mt-2 type-header-emphasized tabular-nums text-primary">{metrics.currentStreak} days</p>
          <p className="mt-1 type-callout text-secondary">
            {metrics.qualifiedToday ? 'Qualified today' : `${Math.max(0, STREAK_THRESHOLD_SECONDS - metrics.todayListeningSeconds)}s left to qualify today`}
          </p>
        </div>

        <div className="rounded-[12px] border border-divider bg-shelf p-4">
          <div className="flex items-center gap-2 text-primary">
            <Trophy size={18} aria-hidden="true" />
            <span className="type-callout-emphasized">Longest Streak</span>
          </div>
          <p className="mt-2 type-header-emphasized tabular-nums text-primary">{metrics.longestStreak} days</p>
          <p className="mt-1 type-callout text-secondary">Total qualifying days: {metrics.totalListeningDays}</p>
        </div>

        <div className="rounded-[12px] border border-divider bg-shelf p-4">
          <div className="flex items-center justify-between gap-2">
            <span className="type-callout-emphasized text-primary">Daily Goal</span>
            <select
              aria-label="Daily listening goal"
              value={storeState.dailyGoalSeconds}
              onChange={(e) => updateDailyGoal(Number(e.target.value))}
              className="rounded-[8px] border border-search-border bg-page px-2 py-1 type-callout text-primary"
            >
              <option value={300}>5 min</option>
              <option value={900}>15 min</option>
              <option value={1800}>30 min</option>
              <option value={3600}>60 min</option>
            </select>
          </div>
          <p className="mt-2 type-title-1-emphasized tabular-nums text-primary">
            {formatMinutes(metrics.todayListeningSeconds)} / {formatMinutes(metrics.dailyGoalSeconds)}
          </p>
          <div className="mt-2 h-2 w-full overflow-hidden rounded-full bg-quaternary">
            <div
              className="h-full rounded-full bg-key transition-[width] duration-200 ease-out"
              style={{ width: `${Math.round(progressFraction * 100)}%` }}
            />
          </div>
        </div>
      </section>

      {/* Weekly Calendar Strip */}
      <section className="mb-6 rounded-[12px] border border-divider bg-shelf p-5">
        <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
          <h2 className="type-title-3-emphasized text-primary">Last 7 Days</h2>
          <button
            type="button"
            onClick={() => void handleSync()}
            disabled={syncing}
            className="inline-flex min-h-9 items-center gap-1.5 rounded-pill border border-divider bg-page px-3.5 type-callout-emphasized text-primary hover:bg-quinary disabled:opacity-50"
          >
            <RefreshCw size={14} className={syncing ? 'animate-spin' : ''} aria-hidden="true" />
            <span>{syncing ? 'Syncing' : `Sync Queue (${storeState.pendingCheckIns.length})`}</span>
          </button>
        </div>
        {syncStatus && <p className="mb-3 type-callout text-secondary">{syncStatus}</p>}
        {backend.health === 'offline' && !syncStatus && (
          <p className="mb-3 type-callout text-red">
            Backend offline ({backend.lastError ?? 'unreachable'}). Listening progress is saved locally and queued.
          </p>
        )}
        <div className="grid grid-cols-7 gap-2">
          {metrics.weekDays.map((day) => {
            const label = new Date(`${day.date}T12:00:00`).toLocaleDateString(undefined, { weekday: 'short' });
            return (
              <div
                key={day.date}
                className={`flex flex-col items-center rounded-[10px] border p-2.5 ${
                  day.qualified ? 'border-key/40 bg-key/15' : 'border-divider bg-page'
                }`}
              >
                <span className="type-caption-2 text-secondary">{label}</span>
                <span className="mt-1 type-body-emphasized tabular-nums text-primary">{day.date.slice(-2)}</span>
                <span className="mt-1 type-caption-2 tabular-nums text-secondary">{formatMinutes(day.listenedSeconds)}</span>
              </div>
            );
          })}
        </div>
      </section>

      {/* Monthly Calendar */}
      <section className="rounded-[12px] border border-divider bg-shelf p-5">
        <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Calendar size={16} className="text-primary" aria-hidden="true" />
            <h2 className="type-title-3-emphasized text-primary">Monthly Activity</h2>
          </div>
          <input
            type="month"
            aria-label="Select streak month"
            value={selectedMonth}
            onChange={(e) => setSelectedMonth(e.target.value)}
            className="min-h-9 rounded-[8px] border border-search-border bg-page px-2.5 type-callout text-primary"
          />
        </div>
        <div className="grid grid-cols-7 gap-2 sm:grid-cols-10">
          {monthDays.map((cell) => (
            <div
              key={cell.date}
              title={`${cell.date}: ${formatMinutes(cell.sec)}`}
              className={`flex flex-col items-center justify-center rounded-[8px] border py-2 ${
                cell.qualified
                  ? 'border-key/50 bg-key/20 text-primary'
                  : cell.sec > 0
                    ? 'border-divider bg-quinary text-primary'
                    : 'border-divider bg-page text-tertiary'
              }`}
            >
              <span className="type-callout-emphasized tabular-nums">{cell.day}</span>
              <span className="type-caption-2 tabular-nums">{cell.sec > 0 ? `${Math.floor(cell.sec / 60)}m` : '-'}</span>
            </div>
          ))}
        </div>
      </section>
    </div>
  );
}
