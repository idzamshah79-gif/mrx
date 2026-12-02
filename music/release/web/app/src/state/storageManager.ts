import { activeBackendBaseUrl, requestBackendJson } from '@/api/backendClient';
import { config } from '@/config';

export interface StorageBreakdown {
  permanentBytes: number;
  playlistsBytes: number;
  streakBytes: number;
  chordSheetsBytes: number;
  offlineDownloadsBytes: number;
  disposableCacheBytes: number;
  lyricsCacheBytes: number;
  browserCacheApiBytes: number;
  quotaBytes: number | null;
  usageBytes: number | null;
}

export interface ApkReleaseMeta {
  packageId: string;
  versionName: string;
  versionCode: number | null;
  releaseNotes: string;
  apkDownloadUrl: string | null;
  apkFileSize: number | null;
  apkSha256: string | null;
  releasesUrl: string;
  source: 'backend-v1' | 'github-releases';
}

const PERMANENT_KEYS = [
  'mrx-music:local-playlists-v1',
  'mrx-music:streak-v1',
  'mrx-music:chord-sheets-v1',
  'mrx-music:downloads-v1',
  'mrx-music:player',
  'mrx-music:theme',
] as const;

const CACHE_KEY_PREFIXES = ['mrx-music:lyrics:', 'mrx-music:poster-preview:', 'mrx-music:cache:'] as const;

function utf8Bytes(str: string | null): number {
  if (!str) return 0;
  return new TextEncoder().encode(str).byteLength;
}

export async function inspectWebStorage(): Promise<StorageBreakdown> {
  const playlistsBytes = typeof localStorage === 'undefined' ? 0 : utf8Bytes(localStorage.getItem('mrx-music:local-playlists-v1'));
  const streakBytes = typeof localStorage === 'undefined' ? 0 : utf8Bytes(localStorage.getItem('mrx-music:streak-v1'));
  const chordSheetsBytes = typeof localStorage === 'undefined' ? 0 : utf8Bytes(localStorage.getItem('mrx-music:chord-sheets-v1'));
  const offlineDownloadsBytes = typeof localStorage === 'undefined' ? 0 : utf8Bytes(localStorage.getItem('mrx-music:downloads-v1'));
  let otherPerm = 0;
  let lyricsCacheBytes = 0;

  if (typeof localStorage !== 'undefined') {
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      if (!k) continue;
      const bytes = utf8Bytes(localStorage.getItem(k));
      if (PERMANENT_KEYS.includes(k as (typeof PERMANENT_KEYS)[number])) {
        if (k === 'mrx-music:player' || k === 'mrx-music:theme') otherPerm += bytes;
      } else if (CACHE_KEY_PREFIXES.some((p) => k.startsWith(p))) {
        lyricsCacheBytes += bytes;
      }
    }
  }

  let browserCacheApiBytes = 0;
  if (typeof caches !== 'undefined') {
    try {
      const names = await caches.keys();
      for (const name of names) {
        const cache = await caches.open(name);
        const requests = await cache.keys();
        for (const req of requests.slice(0, 64)) {
          const res = await cache.match(req);
          const lenHeader = res?.headers.get('content-length');
          if (lenHeader) {
            const parsed = Number.parseInt(lenHeader, 10);
            if (!Number.isNaN(parsed)) browserCacheApiBytes += parsed;
          }
        }
      }
    } catch {
      // Cache API may be blocked in strict private mode.
    }
  }

  let quotaBytes: number | null = null;
  let usageBytes: number | null = null;
  if (typeof navigator !== 'undefined' && navigator.storage?.estimate) {
    try {
      const est = await navigator.storage.estimate();
      quotaBytes = est.quota ?? null;
      usageBytes = est.usage ?? null;
    } catch {
      // Estimate unsupported.
    }
  }

  const permanentBytes = playlistsBytes + streakBytes + chordSheetsBytes + offlineDownloadsBytes + otherPerm;
  const disposableCacheBytes = lyricsCacheBytes + browserCacheApiBytes;

  return {
    permanentBytes,
    playlistsBytes,
    streakBytes,
    chordSheetsBytes,
    offlineDownloadsBytes,
    disposableCacheBytes,
    lyricsCacheBytes,
    browserCacheApiBytes,
    quotaBytes,
    usageBytes,
  };
}

/**
 * Clears ONLY disposable caches (lyrics/artwork/poster previews/HTTP Cache API).
 * Permanent user data (playlists, favorites, downloads, chord sheets, streak history) is never deleted.
 */
export async function clearDisposableCaches(): Promise<{ removedKeys: number; removedCaches: number }> {
  let removedKeys = 0;
  if (typeof localStorage !== 'undefined') {
    const keysToDelete: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      if (k && CACHE_KEY_PREFIXES.some((prefix) => k.startsWith(prefix))) {
        keysToDelete.push(k);
      }
    }
    for (const key of keysToDelete) {
      localStorage.removeItem(key);
      removedKeys += 1;
    }
  }

  let removedCaches = 0;
  if (typeof caches !== 'undefined') {
    try {
      const names = await caches.keys();
      for (const name of names) {
        if (await caches.delete(name)) removedCaches += 1;
      }
    } catch {
      // Ignore cache delete errors cleanly.
    }
  }

  return { removedKeys, removedCaches };
}

export async function fetchLatestApkMeta(fetchImpl: typeof fetch = fetch): Promise<ApkReleaseMeta | null> {
  const backend = activeBackendBaseUrl() || config.partyServerUrl.trim().replace(/\/+$/, '');
  if (backend) {
    try {
      const data = await requestBackendJson<Record<string, unknown>>('/api/v1/app/version', {
        baseUrlOverride: backend,
        fetchImpl,
        maxAttempts: 2,
        initialBackoffMs: 150,
        timeoutMs: 6_000,
      });
      return {
        packageId: String(data.packageId ?? 'com.mrx.music'),
        versionName: String(data.latestVersionName ?? '1.10.1'),
        versionCode: typeof data.latestVersionCode === 'number' ? data.latestVersionCode : null,
        releaseNotes: String(data.releaseNotes ?? ''),
        apkDownloadUrl: typeof data.apkDownloadUrl === 'string' && data.apkDownloadUrl ? data.apkDownloadUrl : null,
        apkFileSize: typeof data.apkFileSize === 'number' && data.apkFileSize > 0 ? data.apkFileSize : null,
        apkSha256: typeof data.apkSha256 === 'string' && data.apkSha256 ? data.apkSha256 : null,
        releasesUrl: String(data.releasesUrl ?? 'https://github.com/idzamshah79-gif/mrx/releases'),
        source: 'backend-v1',
      };
    } catch {
      // Fall back to GitHub Releases API below.
    }
  }

  try {
    const resp = await fetchImpl('https://api.github.com/repos/idzamshah79-gif/mrx/releases/latest');
    if (!resp.ok) return null;
    const rel = (await resp.json()) as {
      tag_name?: string;
      html_url?: string;
      body?: string;
      assets?: Array<{ name?: string; browser_download_url?: string; size?: number; digest?: string }>;
    };
    const apkAsset = rel.assets?.find(
      (a) => a.name && a.name.startsWith('MrxMusic-') && a.name.endsWith('.apk') && !a.name.startsWith('MrxMusicTV-'),
    ) ?? rel.assets?.find((a) => a.name?.endsWith('.apk'));

    return {
      packageId: 'com.mrx.music',
      versionName: (rel.tag_name ?? '1.10.1').replace(/^v/, ''),
      versionCode: null,
      releaseNotes: rel.body ?? '',
      apkDownloadUrl: apkAsset?.browser_download_url ?? null,
      apkFileSize: apkAsset?.size ?? null,
      apkSha256: apkAsset?.digest?.replace(/^sha256:/, '') ?? null,
      releasesUrl: rel.html_url ?? 'https://github.com/idzamshah79-gif/mrx/releases',
      source: 'github-releases',
    };
  } catch {
    return null;
  }
}
