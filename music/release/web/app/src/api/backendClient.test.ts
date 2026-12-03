// @vitest-environment happy-dom
import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  activeBackendBaseUrl,
  BackendApiError,
  backendWebSocketUrl,
  configureBackendClient,
  DEFAULT_RENDER_BACKEND_URL,
  probeBackendHealth,
  requestBackendJson,
  sanitizeBackendUrl,
  useBackendStatus,
} from './backendClient';

describe('centralized Web backendClient', () => {
  afterEach(() => {
    localStorage.clear();
    configureBackendClient({ primaryUrl: DEFAULT_RENDER_BACKEND_URL, failoverEnabled: false });
  });

  it('enforces HTTPS for non-loopback URLs and builds WebSocket URLs safely', () => {
    expect(sanitizeBackendUrl('http://mrx-music-rust-backend.onrender.com', false)).toBeNull();
    expect(sanitizeBackendUrl('http://mrx-music-rust-backend.onrender.com', true)).toBeNull();
    expect(sanitizeBackendUrl(`${DEFAULT_RENDER_BACKEND_URL}/`, false)).toBe(
      DEFAULT_RENDER_BACKEND_URL,
    );
    expect(sanitizeBackendUrl('http://127.0.0.1:8000/', true)).toBe('http://127.0.0.1:8000');
    expect(sanitizeBackendUrl('http://127.0.0.1:8000/', false)).toBeNull();
    expect(backendWebSocketUrl(DEFAULT_RENDER_BACKEND_URL, '/ws/parties/ABC123')).toBe(
      'wss://mrx-music-rust-backend.onrender.com/ws/parties/ABC123',
    );
  });

  it('retries transient 5xx responses with the same Idempotency-Key and updates online status', async () => {
    const fetchMock = vi
      .fn<typeof fetch>()
      .mockResolvedValueOnce(new Response(JSON.stringify({ error: 'busy' }), { status: 503 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ accepted: true }), { status: 200 }));

    configureBackendClient({
      primaryUrl: DEFAULT_RENDER_BACKEND_URL,
      failoverEnabled: false,
      fetchImpl: fetchMock,
    });

    const res = await requestBackendJson<{ accepted: boolean }>('/api/v1/streak/check-in', {
      method: 'POST',
      idempotencyKey: 'sess-web-1',
      maxAttempts: 2,
      initialBackoffMs: 0,
      body: JSON.stringify({ listenedSeconds: 60 }),
    });

    expect(res.accepted).toBe(true);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    const h1 = new Headers(fetchMock.mock.calls[0]?.[1]?.headers);
    const h2 = new Headers(fetchMock.mock.calls[1]?.[1]?.headers);
    expect(h1.get('Idempotency-Key')).toBe('sess-web-1');
    expect(h2.get('Idempotency-Key')).toBe('sess-web-1');
    expect(useBackendStatus.getState().health).toBe('online');
  });

  it('never retries HTTP 400, 401, 403, or 422 errors', async () => {
    for (const status of [400, 401, 403, 422]) {
      const fetchMock = vi
        .fn<typeof fetch>()
        .mockResolvedValue(new Response(JSON.stringify({ error: 'rejected', message: 'Denied' }), { status }));
      configureBackendClient({
        primaryUrl: DEFAULT_RENDER_BACKEND_URL,
        secondaryUrl: 'https://backup.example.com',
        failoverEnabled: true,
        fetchImpl: fetchMock,
      });

      await expect(
        requestBackendJson('/api/parties', { method: 'POST', maxAttempts: 3, initialBackoffMs: 0 }),
      ).rejects.toMatchObject({ status, code: 'rejected' });
      expect(fetchMock).toHaveBeenCalledTimes(1);
    }
  });

  it('rejects empty responses and invalid JSON cleanly', async () => {
    const emptyFetch = vi.fn<typeof fetch>().mockResolvedValue(new Response('', { status: 200 }));
    configureBackendClient({ primaryUrl: DEFAULT_RENDER_BACKEND_URL, fetchImpl: emptyFetch });
    await expect(
      requestBackendJson('/api/v1/app/version', { maxAttempts: 1, initialBackoffMs: 0 }),
    ).rejects.toMatchObject({ code: 'empty_response' });

    const invalidFetch = vi.fn<typeof fetch>().mockResolvedValue(new Response('{bad-json', { status: 200 }));
    configureBackendClient({ primaryUrl: DEFAULT_RENDER_BACKEND_URL, fetchImpl: invalidFetch });
    await expect(
      requestBackendJson('/api/v1/app/version', { maxAttempts: 1, initialBackoffMs: 0 }),
    ).rejects.toBeInstanceOf(BackendApiError);
  });

  it('handles timeouts, offline state, and /healthz identity verification', async () => {
    const healthFetch = vi.fn<typeof fetch>().mockResolvedValue(
      new Response(
        JSON.stringify({
          ok: true,
          status: 'ok',
          backend: 'rust',
          backendId: 'render-rust-testing',
          role: 'render-only',
          version: '1.10.1',
          apiVersion: 'v1',
          databaseConfigured: false,
          databaseHealthy: true,
        }),
        { status: 200 },
      ),
    );
    configureBackendClient({ primaryUrl: DEFAULT_RENDER_BACKEND_URL, fetchImpl: healthFetch });
    expect(await probeBackendHealth()).toBe(true);
    expect(useBackendStatus.getState().identity?.backend).toBe('rust');
    expect(activeBackendBaseUrl()).toBe(DEFAULT_RENDER_BACKEND_URL);

    const failFetch = vi.fn<typeof fetch>().mockRejectedValue(new TypeError('network down'));
    configureBackendClient({ primaryUrl: DEFAULT_RENDER_BACKEND_URL, fetchImpl: failFetch });
    await expect(
      requestBackendJson('/api/time', { maxAttempts: 1, initialBackoffMs: 0 }),
    ).rejects.toMatchObject({ isOffline: true, code: 'unreachable' });
    expect(useBackendStatus.getState().health).toBe('offline');
  });
});
