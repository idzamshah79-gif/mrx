import { Menu, Moon, Sun, SunMoon } from 'lucide-react';
import { PrefetchLink } from '@/components/PrefetchLink';
import { LogoMark } from '@/components/icons/LogoMark';
import { useTheme } from '@/state/theme';
import { useUi } from '@/state/ui';

/** Below 484px the sidebar folds into this bar and a drawer (report §11). */
export function MobileTopBar() {
  const setDrawerOpen = useUi((s) => s.setDrawerOpen);
  const theme = useTheme((s) => s.preference);
  const cycleTheme = useTheme((s) => s.cycle);
  const ThemeIcon = theme === 'dark' ? Moon : theme === 'light' ? Sun : SunMoon;
  return (
    <header className="hidden max-sm:absolute max-sm:inset-x-0 max-sm:top-0 max-sm:z-[calc(var(--z-web-chrome)-2)] max-sm:grid max-sm:min-h-(--mobile-top-bar-height) max-sm:pt-[env(safe-area-inset-top)] max-sm:grid-cols-[44px_1fr_44px] max-sm:items-center max-sm:px-3.5 max-sm:glass-material">
      <button className="grid size-11 place-items-center rounded-full" aria-label="Open menu" onClick={() => setDrawerOpen(true)}>
        <Menu size={22} strokeWidth={2} />
      </button>
      <PrefetchLink to="/home" className="inline-flex items-center gap-1.5 justify-self-center type-[700_16px/20px]" aria-label="MRX Music, Home">
        <LogoMark size={20} className="text-primary" />
        <span>MRX Music</span>
      </PrefetchLink>
      <button
        type="button"
        onClick={cycleTheme}
        className="grid size-11 place-items-center rounded-full text-secondary"
        aria-label={`Theme mode: ${theme}`}
      >
        <ThemeIcon size={18} strokeWidth={2} />
      </button>
    </header>
  );
}
