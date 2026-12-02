import { create } from 'zustand';

export type ThemePreference = 'system' | 'light' | 'dark';

const THEME_KEY = 'mrx-music:theme';

function readStoredTheme(): ThemePreference {
  try {
    const raw = localStorage.getItem(THEME_KEY);
    if (raw === 'light' || raw === 'dark' || raw === 'system') return raw;
  } catch {
    // Ignore storage read errors in restricted frames.
  }
  return 'system';
}

export function applyThemePreference(pref: ThemePreference): void {
  if (typeof document === 'undefined') return;
  const root = document.documentElement;
  if (pref === 'system') {
    root.removeAttribute('data-theme');
  } else {
    root.setAttribute('data-theme', pref);
  }
}

export const useTheme = create<{
  preference: ThemePreference;
  setPreference: (pref: ThemePreference) => void;
  cycle: () => void;
}>()((set, get) => ({
  preference: typeof localStorage === 'undefined' ? 'system' : readStoredTheme(),
  setPreference: (preference) => {
    try {
      localStorage.setItem(THEME_KEY, preference);
    } catch {
      // Ignore quota errors cleanly.
    }
    applyThemePreference(preference);
    set({ preference });
  },
  cycle: () => {
    const order: ThemePreference[] = ['system', 'dark', 'light'];
    const next = order[(order.indexOf(get().preference) + 1) % order.length]!;
    get().setPreference(next);
  },
}));
