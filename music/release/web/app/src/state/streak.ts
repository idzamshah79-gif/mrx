import { activeBackendBaseUrl, requestBackendJson } from '@/api/backendClient';
import { config } from '@/config';

export const STREAK_THRESHOLD_SECONDS = 60;
export const DEFAULT_DAILY_GOAL_SECONDS = 900; // 15 minutes
const STREAK_STORAGE_KEY = 'mrx-music:streak-v1';

export interface StreakDay {
  date: string;
  listenedSeconds: number;
  qualified: boolean;
}

export interface PendingCheckIn {
  sessionId: string;
  trackId: string;
  listenedSeconds: number;
  localDate: string;
  timezoneOffsetMinutes: number;
  createdAt: string;
}

export interface StreakStoreState {
  clientId: string;
  dailyGoalSeconds: number;
  days: Record<string, number>;
  pendingCheckIns: PendingCheckIn[];
  lastSyncedAt: string | null;
}

export interface StreakMetrics {
  currentStreak: number;
  longestStreak: number;
  totalListeningDays: number;
  todayListeningSeconds: number;
  qualifiedToday: boolean;
  todayDate: string;
  dailyGoalSeconds: number;
  weekDays: StreakDay[];
}

export function formatLocalDate(date: Date): string {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

function addDays(dateStr: string, delta: number): string {
  const [y, m, d] = dateStr.split('-').map((n) => Number.parseInt(n, 10));
  const dt = new Date(Date.UTC(y!, m! - 1, d! + delta));
  return `${dt.getUTCFullYear()}-${String(dt.getUTCMonth() + 1).padStart(2, '0')}-${String(dt.getUTCDate()).padStart(2, '0')}`;
}

function daysBetween(earlier: string, later: string): number {
  const [y1, m1, d1] = earlier.split('-').map((n) => Number.parseInt(n, 10));
  const [y2, m2, d2] = later.split('-').map((n) => Number.parseInt(n, 10));
  const t1 = Date.UTC(y1!, m1! - 1, d1!);
  const t2 = Date.UTC(y2!, m2! - 1, d2!);
  return Math.round((t2 - t1) / 86_400_000);
}

function createClientId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `web-${crypto.randomUUID().slice(0, 16)}`;
  }
  return `web-${Math.random().toString(36).slice(2, 14)}`;
}

export function readStreakState(): StreakStoreState {
  try {
    const raw = localStorage.getItem(STREAK_STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw) as Partial<StreakStoreState>;
      if (parsed && typeof parsed.clientId === 'string') {
        return {
          clientId: parsed.clientId,
          dailyGoalSeconds:
            typeof parsed.dailyGoalSeconds === 'number' && parsed.dailyGoalSeconds >= STREAK_THRESHOLD_SECONDS
              ? parsed.dailyGoalSeconds
              : DEFAULT_DAILY_GOAL_SECONDS,
          days: parsed.days && typeof parsed.days === 'object' ? parsed.days : {},
          pendingCheckIns: Array.isArray(parsed.pendingCheckIns) ? parsed.pendingCheckIns : [],
          lastSyncedAt: typeof parsed.lastSyncedAt === 'string' ? parsed.lastSyncedAt : null,
        };
      }
    }
  } catch {
    // Ignore corrupt local state gracefully.
  }
  const initial: StreakStoreState = {
    clientId: createClientId(),
    dailyGoalSeconds: DEFAULT_DAILY_GOAL_SECONDS,
    days: {},
    pendingCheckIns: [],
    lastSyncedAt: null,
  };
  saveStreakState(initial);
  return initial;
}

export function saveStreakState(state: StreakStoreState): void {
  try {
    localStorage.setItem(STREAK_STORAGE_KEY, JSON.stringify(state));
  } catch {
    // Ignore storage quota errors cleanly.
  }
}

export function recordListeningSeconds(
  state: StreakStoreState,
  seconds: number,
  trackId: string,
  now = new Date(),
  sessionId?: string,
): StreakStoreState {
  const clamped = Math.min(300, Math.max(0, Math.round(seconds)));
  if (clamped <= 0) return state;
  const dateKey = formatLocalDate(now);
  const sid = sessionId || `${dateKey}-${trackId || 'track'}-${Math.floor(now.getTime() / 30000)}`;
  if (state.pendingCheckIns.some((c) => c.sessionId === sid)) {
    return state;
  }

  const prevSec = state.days[dateKey] ?? 0;
  const nextDays = {
    ...state.days,
    [dateKey]: Math.min(86400, prevSec + clamped),
  };

  const entry: PendingCheckIn = {
    sessionId: sid,
    trackId: trackId || 'local',
    listenedSeconds: clamped,
    localDate: dateKey,
    // JS getTimezoneOffset() is minutes behind UTC; backend expects minutes ahead of UTC.
    timezoneOffsetMinutes: -now.getTimezoneOffset(),
    createdAt: now.toISOString(),
  };

  const next: StreakStoreState = {
    ...state,
    days: nextDays,
    pendingCheckIns: [...state.pendingCheckIns.slice(-127), entry],
  };
  saveStreakState(next);
  return next;
}

export function computeStreakMetrics(state: StreakStoreState, now = new Date()): StreakMetrics {
  const todayDate = formatLocalDate(now);
  const qualifiedDates = Object.entries(state.days)
    .filter(([, sec]) => sec >= STREAK_THRESHOLD_SECONDS)
    .map(([d]) => d)
    .sort();

  const qualifiedSet = new Set(qualifiedDates);
  const totalListeningDays = qualifiedDates.length;

  let longestStreak = 0;
  let run = 0;
  for (let i = 0; i < qualifiedDates.length; i++) {
    if (i === 0 || daysBetween(qualifiedDates[i - 1]!, qualifiedDates[i]!) === 1) {
      run += 1;
    } else {
      run = 1;
    }
    if (run > longestStreak) longestStreak = run;
  }

  let currentStreak = 0;
  let cursor = todayDate;
  if (!qualifiedSet.has(cursor)) {
    const yesterday = addDays(todayDate, -1);
    if (qualifiedSet.has(yesterday)) {
      cursor = yesterday;
    } else {
      cursor = '';
    }
  }
  while (cursor && qualifiedSet.has(cursor)) {
    currentStreak += 1;
    cursor = addDays(cursor, -1);
  }

  const todayListeningSeconds = state.days[todayDate] ?? 0;
  const weekDays: StreakDay[] = [];
  for (let offset = -6; offset <= 0; offset++) {
    const d = addDays(todayDate, offset);
    const sec = state.days[d] ?? 0;
    weekDays.push({
      date: d,
      listenedSeconds: sec,
      qualified: sec >= STREAK_THRESHOLD_SECONDS,
    });
  }

  return {
    currentStreak,
    longestStreak,
    totalListeningDays,
    todayListeningSeconds,
    qualifiedToday: todayListeningSeconds >= STREAK_THRESHOLD_SECONDS,
    todayDate,
    dailyGoalSeconds: state.dailyGoalSeconds,
    weekDays,
  };
}

export async function flushPendingCheckIns(
  fetchImpl: typeof fetch = fetch,
): Promise<StreakStoreState> {
  let state = readStreakState();
  const baseUrl = activeBackendBaseUrl() || config.partyServerUrl.trim().replace(/\/+$/, '');
  if (!baseUrl || state.pendingCheckIns.length === 0) return state;

  const remaining: PendingCheckIn[] = [];
  for (const item of state.pendingCheckIns) {
    try {
      await requestBackendJson('/api/v1/streak/check-in', {
        method: 'POST',
        baseUrlOverride: baseUrl,
        fetchImpl,
        idempotencyKey: item.sessionId,
        maxAttempts: 2,
        initialBackoffMs: 150,
        headers: { 'X-Client-ID': state.clientId },
        body: JSON.stringify({
          clientId: state.clientId,
          sessionId: item.sessionId,
          trackId: item.trackId,
          listenedSeconds: item.listenedSeconds,
          localDate: item.localDate,
          timezoneOffsetMinutes: item.timezoneOffsetMinutes,
        }),
      });
    } catch (err) {
      const status = typeof err === 'object' && err !== null && 'status' in err ? Number((err as { status: unknown }).status) : 0;
      if (status >= 400 && status < 500) continue; // drop invalid payload rather than wedge queue
      remaining.push(item);
    }
  }

  state = {
    ...state,
    pendingCheckIns: remaining,
    lastSyncedAt: remaining.length === 0 ? new Date().toISOString() : state.lastSyncedAt,
  };
  saveStreakState(state);
  return state;
}
