import { ArrowDownToLine, HardDrive, ShieldCheck, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useBackendStatus } from '@/api/backendClient';
import { PageHeader } from '@/components/PageHeader';
import {
  clearDisposableCaches,
  fetchLatestApkMeta,
  inspectWebStorage,
  type ApkReleaseMeta,
  type StorageBreakdown,
} from '@/state/storageManager';

function formatBytes(bytes: number | null | undefined): string {
  if (bytes === null || bytes === undefined || !Number.isFinite(bytes)) return 'Unavailable';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
}

export default function StoragePage() {
  const [breakdown, setBreakdown] = useState<StorageBreakdown | null>(null);
  const [apkMeta, setApkMeta] = useState<ApkReleaseMeta | null>(null);
  const [loadingApk, setLoadingApk] = useState(true);
  const [clearing, setClearing] = useState(false);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);
  const backend = useBackendStatus();

  const refresh = async () => {
    const next = await inspectWebStorage();
    setBreakdown(next);
  };

  useEffect(() => {
    void refresh();
    let mounted = true;
    void fetchLatestApkMeta()
      .then((meta) => {
        if (mounted) setApkMeta(meta);
      })
      .finally(() => {
        if (mounted) setLoadingApk(false);
      });
    return () => {
      mounted = false;
    };
  }, []);

  const handleClearCaches = async () => {
    setClearing(true);
    try {
      const res = await clearDisposableCaches();
      await refresh();
      setStatusMessage(
        `Cleared ${res.removedCaches} HTTP cache bucket(s) and ${res.removedKeys} temporary cache entry(s). Playlists, streaks, and chord sheets were kept intact.`,
      );
    } finally {
      setClearing(false);
    }
  };

  return (
    <div className="px-(--body-gutter) pb-10">
      <PageHeader title="Storage & Android Releases" />
      <p className="mt-1 mb-5 max-w-2xl type-body-reduced text-secondary">
        Permanent user data (playlists, favorites, listening streaks, chord charts) is separated from disposable cache storage.
      </p>

      {statusMessage && (
        <p role="status" className="mb-4 rounded-[8px] border border-divider bg-shelf px-3 py-2 type-callout text-primary">
          {statusMessage}
        </p>
      )}
      {backend.health === 'offline' && !loadingApk && !apkMeta && (
        <p role="status" className="mb-4 rounded-[8px] border border-divider bg-shelf px-3 py-2 type-callout text-red">
          Unable to check backend releases ({backend.lastError ?? 'offline'}). Local storage tools remain active.
        </p>
      )}

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
        {/* Storage Breakdown */}
        <section className="rounded-[12px] border border-divider bg-shelf p-5">
          <div className="mb-4 flex items-center justify-between gap-2">
            <div className="flex items-center gap-2">
              <HardDrive size={18} className="text-primary" aria-hidden="true" />
              <h2 className="type-title-3-emphasized text-primary">Browser Storage & Cache</h2>
            </div>
            <button
              type="button"
              onClick={() => void handleClearCaches()}
              disabled={clearing}
              className="inline-flex min-h-9 items-center gap-1.5 rounded-pill border border-divider bg-page px-3.5 type-callout-emphasized text-destructive hover:bg-quinary disabled:opacity-50"
            >
              <Trash2 size={14} aria-hidden="true" />
              <span>{clearing ? 'Clearing' : 'Clear Disposable Caches'}</span>
            </button>
          </div>

          {!breakdown ? (
            <p className="type-body text-secondary">Inspecting local storage...</p>
          ) : (
            <dl className="flex flex-col gap-2.5">
              <div className="flex items-center justify-between border-b border-divider pb-2">
                <dt className="flex items-center gap-1.5 type-body-emphasized text-primary">
                  <ShieldCheck size={15} className="text-green" aria-hidden="true" />
                  <span>Protected User Data (Playlists, Streaks, Chords)</span>
                </dt>
                <dd className="type-body-emphasized tabular-nums text-primary">{formatBytes(breakdown.permanentBytes)}</dd>
              </div>
              <div className="flex justify-between type-callout text-secondary">
                <dt>Playlists & Favorites</dt>
                <dd className="tabular-nums">{formatBytes(breakdown.playlistsBytes)}</dd>
              </div>
              <div className="flex justify-between type-callout text-secondary">
                <dt>Listening Streak History</dt>
                <dd className="tabular-nums">{formatBytes(breakdown.streakBytes)}</dd>
              </div>
              <div className="flex justify-between type-callout text-secondary">
                <dt>Saved Guitar Chord Charts</dt>
                <dd className="tabular-nums">{formatBytes(breakdown.chordSheetsBytes)}</dd>
              </div>
              <div className="flex justify-between border-t border-divider pt-2 type-body-emphasized text-primary">
                <dt>Disposable Caches (Lyrics, Artwork, Poster Previews)</dt>
                <dd className="tabular-nums">{formatBytes(breakdown.disposableCacheBytes)}</dd>
              </div>
              <div className="flex justify-between type-callout text-secondary">
                <dt>Browser Storage Quota / Usage</dt>
                <dd className="tabular-nums">
                  {formatBytes(breakdown.usageBytes)} / {formatBytes(breakdown.quotaBytes)}
                </dd>
              </div>
            </dl>
          )}
        </section>

        {/* Official Android APK Updater Card */}
        <section className="rounded-[12px] border border-divider bg-shelf p-5">
          <div className="mb-3 flex items-center gap-2">
            <ArrowDownToLine size={18} className="text-key" aria-hidden="true" />
            <h2 className="type-title-3-emphasized text-primary">MRX Music Android APK (com.mrx.music)</h2>
          </div>

          {loadingApk ? (
            <p className="type-body text-secondary">Checking latest release metadata...</p>
          ) : apkMeta ? (
            <div className="flex flex-col gap-3">
              <div className="rounded-[8px] border border-divider bg-page p-3">
                <p className="type-body-emphasized text-primary">
                  Latest Version: v{apkMeta.versionName} {apkMeta.versionCode ? `(Build ${apkMeta.versionCode})` : ''}
                </p>
                <p className="mt-1 type-callout text-secondary">
                  Package: {apkMeta.packageId} · Source: {apkMeta.source === 'backend-v1' ? 'MRX API v1' : 'GitHub Releases'}
                </p>
                {apkMeta.apkFileSize && (
                  <p className="mt-1 type-callout text-secondary">APK Size: {formatBytes(apkMeta.apkFileSize)}</p>
                )}
                {apkMeta.apkSha256 && (
                  <p className="mt-1 break-all font-mono text-[11px] text-tertiary">SHA-256: {apkMeta.apkSha256}</p>
                )}
              </div>

              {apkMeta.releaseNotes && (
                <p className="max-h-36 overflow-y-auto rounded-[8px] border border-divider bg-page p-3 whitespace-pre-wrap type-callout text-secondary">
                  {apkMeta.releaseNotes}
                </p>
              )}

              <div className="flex flex-wrap gap-2">
                {apkMeta.apkDownloadUrl && (
                  <a
                    href={apkMeta.apkDownloadUrl}
                    target="_blank"
                    rel="noreferrer"
                    className="inline-flex min-h-10 items-center gap-1.5 rounded-pill bg-key px-4 type-callout-emphasized text-white"
                  >
                    <ArrowDownToLine size={15} aria-hidden="true" />
                    <span>Download APK</span>
                  </a>
                )}
                <a
                  href={apkMeta.releasesUrl}
                  target="_blank"
                  rel="noreferrer"
                  className="inline-flex min-h-10 items-center gap-1.5 rounded-pill border border-divider bg-page px-4 type-callout-emphasized text-primary hover:bg-quinary"
                >
                  <span>View Releases on GitHub</span>
                </a>
              </div>
            </div>
          ) : (
            <div className="flex flex-col gap-3">
              <p className="type-body-reduced text-secondary">
                No published GitHub release metadata is reachable right now. Visit the official repository releases page directly for signed/CI APKs.
              </p>
              <a
                href="https://github.com/idzamshah79-gif/mrx/releases"
                target="_blank"
                rel="noreferrer"
                className="inline-flex min-h-10 w-fit items-center gap-1.5 rounded-pill bg-pill-bg px-4 type-callout-emphasized text-pill"
              >
                <span>Open GitHub Releases</span>
              </a>
            </div>
          )}
        </section>
      </div>
    </div>
  );
}
