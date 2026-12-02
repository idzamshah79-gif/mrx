import { create } from 'zustand';
import { config } from '@/config';

export const DEFAULT_RENDER_BACKEND_URL = 'https://mrx-music-rust-backend.onrender.com';
const CACHE_STORAGE_KEY = 'mrx-music:active-backend-url';
const NON_RETRYABLE_4XX = new Set([400, 401, 403, 404, 409, 422]);

export type BackendConnectionHealth = 'unknown' | 'checking' | 'online' | 'offline';

export interface BackendHealthIdentity {
  ok: boolean;
  status: string;
  backend: string;
  backendId: string;
  role: string;
  version: string;
  apiVersion: string;
  databaseConfigured: boolean;
  databaseHealthy: boolean;
}

export interface BackendStatusState {
  activeBaseUrl: string;
  primaryBaseUrl: string;
  secondaryBaseUrl: string;
  failoverEnabled: boolean;
  usingSecondary: boolean;
  health: BackendConnectionHealth;
  latencyMs: number;
  lastError: string | null;
  identity: BackendHealthIdentity | null;
}

export class BackendApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
    public readonly isOffline: boolean = false,
  ) {
    super(message);
    this.name = 'BackendApiError';
  }
}

export interface BackendClientOptions {
  primaryUrl?: string;
  secondaryUrl?: string;
  failoverEnabled?: boolean;
  allowLocalhostHttp?: boolean;
  fetchImpl?: typeof fetch;
}

export interface RequestOptions extends RequestInit {
  timeoutMs?: number;
  maxAttempts?: number;
  initialBackoffMs?: number;
  idempotencyKey?: string;
  baseUrlOverride?: string | null;
  fetchImpl?: typeof fetch;
}

export function isLoopbackHost(hostname: string): boolean {
  const h = hostname.toLowerCase();
  return h === 'localhost' || h === '127.0.0.1' || h === '[::1]';
}

export function sanitizeBackendUrl(
  raw: string | null | undefined,
  allowLocalhostHttp = typeof window !== 'undefined' && isLoopbackHost(window.location.hostname),
): string | null {
  const trimmed = raw?.trim().replace(/\/+$/, '');
  if (!trimmed) return null;
  try {
    const parsed = new URL(trimmed);
    if (!parsed.host) return null;
    if (parsed.protocol === 'https:') return `${parsed.protocol}//${parsed.host}`;
    if (parsed.protocol === 'http:' && allowLocalhostHttp && isLoopbackHost(parsed.hostname)) {
      return `${parsed.protocol}//${parsed.host}`;
    }
    return null;
  } catch {
    return null;
  }
}

let primaryUrl = sanitizeBackendUrl(config.partyServerUrl) ?? '';
let secondaryUrl = '';
let failoverEnabled = false;
let activeUrl = primaryUrl;
let defaultFetch: typeof fetch = (...args) => fetch(...args);
let primaryRecoveryStreak = 0;

function readCachedUrl(validTargets: string[]): string | null {
  try {
    const saved = localStorage.getItem(CACHE_STORAGE_KEY);
    if (saved && validTargets.includes(saved)) return saved;
  } catch {
    // storage unavailable in tests/private mode
  }
  return null;
}

function writeCachedUrl(url: string): void {
  try {
    if (url) localStorage.setItem(CACHE_STORAGE_KEY, url);
  } catch {
    // ignore storage errors
  }
}

export const useBackendStatus = create<BackendStatusState>(() => ({
  activeBaseUrl: activeUrl,
  primaryBaseUrl: primaryUrl,
  secondaryBaseUrl: secondaryUrl,
  failoverEnabled,
  usingSecondary: false,
  health: 'unknown',
  latencyMs: 0,
  lastError: null,
  identity: null,
}));

export function configureBackendClient(opts: BackendClientOptions = {}): void {
  const allowLocal =
    opts.allowLocalhostHttp ??
    (typeof window !== 'undefined' && isLoopbackHost(window.location.hostname));
  const nextPrimary = sanitizeBackendUrl(opts.primaryUrl ?? config.partyServerUrl, allowLocal) ?? '';
  const nextSecondary = sanitizeBackendUrl(opts.secondaryUrl, allowLocal) ?? '';
  const nextFailover = Boolean(opts.failoverEnabled && nextSecondary && nextSecondary !== nextPrimary);

  primaryUrl = nextPrimary;
  secondaryUrl = nextSecondary;
  failoverEnabled = nextFailover;
  defaultFetch = opts.fetchImpl ?? ((...args) => fetch(...args));
  primaryRecoveryStreak = 0;

  const valid = [primaryUrl, ...(failoverEnabled ? [secondaryUrl] : [])].filter(Boolean);
  activeUrl = readCachedUrl(valid) ?? primaryUrl;

  useBackendStatus.setState({
    activeBaseUrl: activeUrl,
    primaryBaseUrl: primaryUrl,
    secondaryBaseUrl: secondaryUrl,
    failoverEnabled,
    usingSecondary: Boolean(activeUrl && activeUrl !== primaryUrl),
    health: 'unknown',
    latencyMs: 0,
    lastError: null,
    identity: null,
  });
}

export function activeBackendBaseUrl(): string {
  return activeUrl || primaryUrl;
}

export function backendWebSocketUrl(baseUrl: string, path: string): string {
  const cleanBase = baseUrl.replace(/\/+$/, '').replace(/^http/i, 'ws');
  const cleanPath = path.startsWith('/') ? path : `/${path}`;
  return `${cleanBase}${cleanPath}`;
}

function sleep(ms: number): Promise<void> {
  if (ms <= 0) return Promise.resolve();
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function makeIdempotencyKey(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `mrx-${Date.now()}-${Math.random().toString(16).slice(2)}`;
}

async function fetchWithTimeout(
  url: string,
  init: RequestInit,
  timeoutMs: number,
  fetchImpl: typeof fetch,
): Promise<Response> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  if (init.signal) {
    init.signal.addEventListener('abort', () => controller.abort(), { once: true });
  }
  try {
    return await fetchImpl(url, { ...init, signal: controller.signal });
  } finally {
    clearTimeout(timer);
  }
}

export async function requestBackendRaw(
  path: string,
  options: RequestOptions = {},
): Promise<{ response: Response; baseUrl: string }> {
  const {
    timeoutMs = 10_000,
    maxAttempts = 3,
    initialBackoffMs = 300,
    idempotencyKey,
    baseUrlOverride,
    fetchImpl = defaultFetch,
    ...fetchInit
  } = options;

  const cleanPath = path.startsWith('/') ? path : `/${path}`;
  const override = sanitizeBackendUrl(baseUrlOverride);
  const targets = override
    ? [override]
    : failoverEnabled && secondaryUrl
      ? activeUrl === secondaryUrl
        ? [secondaryUrl, primaryUrl]
        : [primaryUrl, secondaryUrl]
      : activeBackendBaseUrl()
        ? [activeBackendBaseUrl()]
        : [];

  if (targets.length === 0) {
    useBackendStatus.setState({ health: 'offline', lastError: 'Backend URL is not configured.' });
    throw new BackendApiError(0, 'no_backend', 'Backend server URL is not configured.', true);
  }

  const method = (fetchInit.method ?? 'GET').toUpperCase();
  const headers = new Headers(fetchInit.headers);
  if (method === 'POST' || method === 'PUT') {
    if (!headers.has('Idempotency-Key')) {
      headers.set('Idempotency-Key', idempotencyKey || makeIdempotencyKey());
    }
    if (fetchInit.body && !headers.has('Content-Type')) {
      headers.set('Content-Type', 'application/json');
    }
  }

  let lastErr: BackendApiError | null = null;

  for (const target of targets) {
    let attempt = 0;
    const totalAttempts = Math.max(1, maxAttempts);
    while (attempt < totalAttempts) {
      attempt++;
      const started = performance.now();
      try {
        const response = await fetchWithTimeout(
          `${target}${cleanPath}`,
          { ...fetchInit, method, headers },
          timeoutMs,
          fetchImpl,
        );
        const latencyMs = Math.max(0, Math.round(performance.now() - started));

        if (response.ok) {
          if (!override && target !== activeUrl) {
            activeUrl = target;
            writeCachedUrl(target);
          }
          useBackendStatus.setState({
            activeBaseUrl: override ?? activeUrl,
            usingSecondary: Boolean(!override && activeUrl !== primaryUrl),
            health: 'online',
            latencyMs,
            lastError: null,
          });
          return { response, baseUrl: target };
        }

        const errBody = (await response.clone().json().catch(() => null)) as {
          error?: string;
          message?: string;
        } | null;
        const apiErr = new BackendApiError(
          response.status,
          errBody?.error || `http_${response.status}`,
          errBody?.message || `Server returned HTTP ${response.status}.`,
          false,
        );

        // Client/validation/auth errors NEVER trigger retry or failover
        if (NON_RETRYABLE_4XX.has(response.status)) {
          throw apiErr;
        }
        lastErr = apiErr;
      } catch (err) {
        if (err instanceof BackendApiError && NON_RETRYABLE_4XX.has(err.status)) {
          throw err;
        }
        const msg =
          err instanceof Error && err.name === 'AbortError'
            ? 'Backend request timed out.'
            : err instanceof BackendApiError
              ? err.message
              : 'Unable to reach MRX Music backend.';
        lastErr = err instanceof BackendApiError ? err : new BackendApiError(0, 'unreachable', msg, true);
      }

      if (attempt < totalAttempts && initialBackoffMs > 0) {
        await sleep(initialBackoffMs * 2 ** (attempt - 1));
      }
    }

    if (!override && target === primaryUrl && failoverEnabled && secondaryUrl) {
      activeUrl = secondaryUrl;
      writeCachedUrl(secondaryUrl);
      useBackendStatus.setState({ activeBaseUrl: activeUrl, usingSecondary: true });
    }
  }

  const finalError =
    lastErr ?? new BackendApiError(0, 'unreachable', 'Unable to reach MRX Music backend.', true);
  useBackendStatus.setState({
    health: 'offline',
    latencyMs: 0,
    lastError: finalError.message,
  });
  throw finalError;
}

export async function requestBackendJson<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const { response } = await requestBackendRaw(path, options);
  const text = await response.text();
  if (!text.trim()) {
    throw new BackendApiError(response.status, 'empty_response', 'Backend returned an empty response.');
  }
  try {
    return JSON.parse(text) as T;
  } catch {
    throw new BackendApiError(response.status, 'invalid_json', 'Backend returned invalid JSON.');
  }
}

export async function probeBackendHealth(fetchImpl: typeof fetch = defaultFetch): Promise<boolean> {
  const target = activeBackendBaseUrl();
  if (!target) {
    useBackendStatus.setState({ health: 'offline', lastError: 'Backend URL is not configured.' });
    return false;
  }
  useBackendStatus.setState({ health: 'checking' });
  const started = performance.now();
  try {
    const res = await fetchWithTimeout(`${target}/healthz`, { method: 'GET' }, 6_000, fetchImpl);
    const latencyMs = Math.max(0, Math.round(performance.now() - started));
    if (!res.ok) {
      useBackendStatus.setState({
        health: 'offline',
        latencyMs: 0,
        lastError: `Health check returned HTTP ${res.status}.`,
      });
      return false;
    }
    const body = (await res.json()) as Partial<BackendHealthIdentity>;
    if (!body?.ok && body?.status !== 'ok') {
      useBackendStatus.setState({ health: 'offline', latencyMs: 0, lastError: 'Invalid /healthz response.' });
      return false;
    }
    const identity: BackendHealthIdentity = {
      ok: Boolean(body.ok ?? true),
      status: body.status ?? 'ok',
      backend: body.backend ?? 'unknown',
      backendId: body.backendId ?? '',
      role: body.role ?? '',
      version: body.version ?? '',
      apiVersion: body.apiVersion ?? 'v1',
      databaseConfigured: Boolean(body.databaseConfigured),
      databaseHealthy: body.databaseHealthy ?? true,
    };
    useBackendStatus.setState({
      activeBaseUrl: target,
      usingSecondary: target !== primaryUrl,
      health: 'online',
      latencyMs,
      lastError: null,
      identity,
    });

    if (failoverEnabled && target === secondaryUrl && primaryUrl) {
      const pRes = await fetchWithTimeout(`${primaryUrl}/healthz`, { method: 'GET' }, 6_000, fetchImpl).catch(
        () => null,
      );
      if (pRes?.ok) {
        primaryRecoveryStreak++;
        if (primaryRecoveryStreak >= 2) {
          activeUrl = primaryUrl;
          writeCachedUrl(primaryUrl);
          primaryRecoveryStreak = 0;
          useBackendStatus.setState({ activeBaseUrl: primaryUrl, usingSecondary: false });
        }
      } else {
        primaryRecoveryStreak = 0;
      }
    }
    return true;
  } catch (err) {
    useBackendStatus.setState({
      health: 'offline',
      latencyMs: 0,
      lastError: err instanceof Error ? err.message : 'Backend offline',
    });
    return false;
  }
}
