import { describe, expect, it, vi, beforeEach } from 'vitest';
import type { AxiosAdapter, AxiosResponse, InternalAxiosRequestConfig } from 'axios';
import { AxiosError } from 'axios';
import { createApiClient, unwrap } from './http';
import { tokenStore } from './tokenStore';
import { ApiError } from './errors';

type Handler = (config: InternalAxiosRequestConfig) => { status: number; data: unknown };

function adapterFrom(handler: Handler): AxiosAdapter & { calls: InternalAxiosRequestConfig[] } {
  const calls: InternalAxiosRequestConfig[] = [];
  const fn = (async (config: InternalAxiosRequestConfig) => {
    calls.push(config);
    const { status, data } = handler(config);
    const res: AxiosResponse = { data, status, statusText: String(status), headers: {}, config };
    if (status >= 400) throw new AxiosError(`HTTP ${status}`, String(status), config, null, res);
    return res;
  }) as AxiosAdapter & { calls: InternalAxiosRequestConfig[] };
  fn.calls = calls;
  return fn;
}

const loginData = (access: string, refresh: string) => ({
  success: true,
  message: 'Token refreshed.',
  timestamp: '2026-12-06T00:00:00Z',
  data: {
    tokenType: 'Bearer',
    accessToken: access,
    expiresInSeconds: 900,
    refreshToken: refresh,
    user: { id: 'u1', email: 'a@b.c', firstName: 'A', lastName: 'B', role: 'USER', createdAt: '2026-01-01T00:00:00Z' },
  },
});

const ok = (data: unknown) => ({ status: 200, data: { success: true, message: 'ok', data, timestamp: '' } });

beforeEach(() => {
  tokenStore.clear();
});

describe('API client authentication', () => {
  it('attaches the bearer token to protected requests but not to credential endpoints', async () => {
    tokenStore.set({ accessToken: 'AT1', expiresAt: Date.now() + 60_000, refreshToken: 'RT1' });
    const adapter = adapterFrom(() => ok({}));
    const { http } = createApiClient({ baseURL: '', adapter });
    await http.get('/api/v1/market/status');
    await http.post('/api/v1/accounts/login', { email: 'x', password: 'y' });
    expect(adapter.calls[0]?.headers.get('Authorization')).toBe('Bearer AT1');
    expect(adapter.calls[1]?.headers.get('Authorization')).toBeUndefined();
  });

  it('refreshes once for concurrent 401s, rotates tokens and retries both requests', async () => {
    tokenStore.set({ accessToken: 'OLD', expiresAt: Date.now() + 60_000, refreshToken: 'RT1' });
    let refreshCalls = 0;
    const adapter = adapterFrom((c) => {
      if (c.url?.endsWith('/accounts/refresh')) {
        refreshCalls++;
        expect(JSON.parse(String(c.data))).toEqual({ refreshToken: 'RT1' });
        return { status: 200, data: loginData('NEW', 'RT2') };
      }
      return c.headers.get('Authorization') === 'Bearer NEW' ? ok({ path: c.url }) : { status: 401, data: '' };
    });
    const { http } = createApiClient({ baseURL: '', adapter });
    const [a, b] = await Promise.all([http.get('/api/v1/market/status'), http.get('/api/v1/market/instruments')]);
    expect(refreshCalls).toBe(1);
    expect(a.status).toBe(200);
    expect(b.status).toBe(200);
    expect(tokenStore.getAccessToken()).toBe('NEW');
    expect(tokenStore.getRefreshToken()).toBe('RT2');
  });

  it('ends the session when the refresh token is rejected', async () => {
    tokenStore.set({ accessToken: 'OLD', expiresAt: Date.now() + 60_000, refreshToken: 'RT-REVOKED' });
    const onSessionExpired = vi.fn();
    const adapter = adapterFrom((c) =>
      c.url?.endsWith('/accounts/refresh')
        ? { status: 401, data: { success: false, message: 'Refresh token has been revoked.', data: null } }
        : { status: 401, data: '' },
    );
    const { http } = createApiClient({ baseURL: '', adapter, onSessionExpired });
    await expect(http.get('/api/v1/accounts/me')).rejects.toMatchObject({ kind: 'unauthorized', status: 401 });
    expect(onSessionExpired).toHaveBeenCalledTimes(1);
    expect(tokenStore.getAccessToken()).toBeNull();
    expect(tokenStore.getRefreshToken()).toBeNull();
  });

  it('keeps the session when refresh fails because the backend is unreachable', async () => {
    tokenStore.set({ accessToken: 'OLD', expiresAt: Date.now() + 60_000, refreshToken: 'RT1' });
    const onSessionExpired = vi.fn();
    const adapter = adapterFrom((c) => (c.url?.endsWith('/accounts/refresh') ? { status: 503, data: '' } : { status: 401, data: '' }));
    const { http } = createApiClient({ baseURL: '', adapter, onSessionExpired });
    await expect(http.get('/api/v1/market/status')).rejects.toBeInstanceOf(ApiError);
    expect(onSessionExpired).not.toHaveBeenCalled();
    expect(tokenStore.getRefreshToken()).toBe('RT1');
  });

  it('does not refresh on 403 and reports a forbidden error', async () => {
    tokenStore.set({ accessToken: 'AT', expiresAt: Date.now() + 60_000, refreshToken: 'RT1' });
    const adapter = adapterFrom(() => ({ status: 403, data: '' }));
    const { http } = createApiClient({ baseURL: '', adapter });
    await expect(http.get('/api/v1/market/backfill')).rejects.toMatchObject({ kind: 'forbidden', status: 403 });
    expect(adapter.calls).toHaveLength(1);
    expect(tokenStore.getAccessToken()).toBe('AT');
  });

  it('does not attempt refresh for a failed login', async () => {
    const adapter = adapterFrom(() => ({ status: 401, data: { success: false, message: 'Invalid email or password.', data: null } }));
    const { http } = createApiClient({ baseURL: '', adapter });
    await expect(http.post('/api/v1/accounts/login', {})).rejects.toMatchObject({ kind: 'unauthorized', message: 'Invalid email or password.' });
    expect(adapter.calls).toHaveLength(1);
  });
});

describe('error normalisation', () => {
  it('maps a network failure to a network error', async () => {
    const adapter = (async (config: InternalAxiosRequestConfig) => {
      throw new AxiosError('Network Error', 'ERR_NETWORK', config);
    }) as AxiosAdapter;
    const { http } = createApiClient({ baseURL: '', adapter });
    await expect(http.get('/api/v1/system/health')).rejects.toMatchObject({ kind: 'network', status: null });
  });

  it('treats a 502 from the dev proxy as an unreachable service', async () => {
    const adapter = adapterFrom(() => ({ status: 502, data: { success: false, message: 'Java backend is unreachable (dev proxy).', data: null } }));
    const { http } = createApiClient({ baseURL: '', adapter });
    await expect(http.get('/api/v1/system/health')).rejects.toMatchObject({ kind: 'network', message: 'Java backend is unreachable (dev proxy).' });
  });

  it('reports a timeout as a timeout, not as an unreachable service', async () => {
    const adapter = (async (config: InternalAxiosRequestConfig) => {
      throw new AxiosError('timeout of 30000ms exceeded', 'ECONNABORTED', { ...config, timeout: 30_000 });
    }) as AxiosAdapter;
    const { http } = createApiClient({ baseURL: '', adapter });
    await expect(http.get('/api/v1/market/candles/GBPUSD')).rejects.toMatchObject({ kind: 'network', message: expect.stringContaining('timed out after 30 s') });
  });

  it('uses the backend envelope message for validation errors', async () => {
    const adapter = adapterFrom(() => ({ status: 400, data: { success: false, message: 'Unknown timeframe: X9', data: null } }));
    const { http } = createApiClient({ baseURL: '', adapter });
    await expect(http.get('/api/v1/market/candles/EURUSD')).rejects.toMatchObject({ kind: 'validation', message: 'Unknown timeframe: X9' });
  });

  it('unwrap rejects envelopes with success=false', () => {
    const res = { data: { success: false, message: 'nope', data: null, timestamp: '' }, status: 200 } as AxiosResponse;
    expect(() => unwrap(res)).toThrow(ApiError);
  });
});
