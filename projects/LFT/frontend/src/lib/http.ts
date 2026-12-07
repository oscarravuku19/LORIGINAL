import axios, { type AxiosAdapter, type AxiosInstance, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios';
import { ApiError, toApiError } from './errors';
import { endpointKey, recordResponse } from './apiStatus';
import { tokenStore, type SessionTokens } from './tokenStore';
import { env } from './env';
import type { ApiEnvelope, LoginResponse } from '../types/api';

export const AUTH_PATHS = {
  login: '/api/v1/accounts/login',
  register: '/api/v1/accounts/register',
  refresh: '/api/v1/accounts/refresh',
  logout: '/api/v1/accounts/logout',
  me: '/api/v1/accounts/me',
} as const;

const CREDENTIAL_PATHS: readonly string[] = [AUTH_PATHS.login, AUTH_PATHS.register, AUTH_PATHS.refresh, AUTH_PATHS.logout];

function isCredentialEndpoint(url: string | undefined): boolean {
  const path = (url ?? '').split('?')[0] ?? '';
  return CREDENTIAL_PATHS.some((p) => path.endsWith(p));
}

export function tokensFromLogin(data: LoginResponse, now = Date.now()): SessionTokens {
  return {
    accessToken: data.accessToken,
    expiresAt: now + Math.max(0, data.expiresInSeconds) * 1000,
    refreshToken: data.refreshToken,
  };
}

/** Validate the ApiResponse envelope and return its data. */
export function unwrap<T>(res: AxiosResponse<ApiEnvelope<T>>): T {
  const body = res.data;
  if (!body || typeof body !== 'object' || body.success !== true) {
    const msg = body && typeof body === 'object' && typeof body.message === 'string' ? body.message : 'Unexpected response format.';
    throw new ApiError('envelope', msg, res.status);
  }
  return body.data as T;
}

export type RefreshOutcome = 'refreshed' | 'invalid' | 'unavailable';

export interface ApiClientOptions {
  baseURL: string;
  adapter?: AxiosAdapter;
  tokens?: typeof tokenStore;
  onSessionExpired?: () => void;
}

export interface ApiClient {
  http: AxiosInstance;
  /** Single-flight refresh-token rotation. Concurrent callers share one request. */
  refresh: () => Promise<RefreshOutcome>;
}

const startTimes = new WeakMap<object, number>();

export function createApiClient(opts: ApiClientOptions): ApiClient {
  const tokens = opts.tokens ?? tokenStore;
  const http = axios.create({
    baseURL: opts.baseURL,
    timeout: 20_000,
    headers: { Accept: 'application/json' },
    ...(opts.adapter ? { adapter: opts.adapter } : {}),
  });
  // Separate instance without interceptors so refresh can never recurse.
  const bare = axios.create({
    baseURL: opts.baseURL,
    timeout: 15_000,
    headers: { Accept: 'application/json' },
    ...(opts.adapter ? { adapter: opts.adapter } : {}),
  });

  let inflight: Promise<RefreshOutcome> | null = null;

  function refresh(): Promise<RefreshOutcome> {
    if (inflight) return inflight;
    const rt = tokens.getRefreshToken();
    if (!rt) return Promise.resolve('invalid');
    inflight = (async (): Promise<RefreshOutcome> => {
      try {
        const res = await bare.post<ApiEnvelope<LoginResponse>>(AUTH_PATHS.refresh, { refreshToken: rt });
        tokens.set(tokensFromLogin(unwrap(res)));
        return 'refreshed';
      } catch (err) {
        const e = toApiError(err);
        if (e.kind === 'network' || e.kind === 'server') return 'unavailable';
        tokens.clear(); // revoked, expired, reused or malformed: the session is over
        return 'invalid';
      } finally {
        inflight = null;
      }
    })();
    return inflight;
  }

  http.interceptors.request.use((config) => {
    startTimes.set(config, performance.now());
    const token = tokens.getAccessToken();
    if (token && !isCredentialEndpoint(config.url)) {
      config.headers.set('Authorization', `Bearer ${token}`);
    }
    return config;
  });

  http.interceptors.response.use(
    (res) => {
      record(res.config, res.status);
      return res;
    },
    async (err: unknown) => {
      const config = axios.isAxiosError(err) ? (err.config as (InternalAxiosRequestConfig & { _lftRetried?: boolean }) | undefined) : undefined;
      const status = axios.isAxiosError(err) ? (err.response?.status ?? null) : null;
      if (config) record(config, status);

      if (status === 401 && config && !config._lftRetried && !isCredentialEndpoint(config.url)) {
        config._lftRetried = true;
        // Another request may already have rotated the token while this one was in flight.
        const current = tokens.getAccessToken();
        const used = config.headers.get('Authorization');
        if (current && used !== `Bearer ${current}`) {
          config.headers.set('Authorization', `Bearer ${current}`);
          return http.request(config);
        }
        const outcome = await refresh();
        if (outcome === 'refreshed') {
          config.headers.set('Authorization', `Bearer ${tokens.getAccessToken() ?? ''}`);
          return http.request(config);
        }
        if (outcome === 'invalid') {
          tokens.clear();
          opts.onSessionExpired?.();
        }
      }
      throw toApiError(err);
    },
  );

  function record(config: InternalAxiosRequestConfig, status: number | null) {
    const start = startTimes.get(config);
    recordResponse('java', endpointKey(config.method, config.url), status, start ? performance.now() - start : 0);
  }

  return { http, refresh };
}

// ── Session-expiry notifications (consumed by AuthProvider) ──────────────────

const expiredListeners = new Set<() => void>();
export function onSessionExpired(listener: () => void): () => void {
  expiredListeners.add(listener);
  return () => expiredListeners.delete(listener);
}

export const apiClient = createApiClient({
  baseURL: env.apiBaseUrl,
  onSessionExpired: () => expiredListeners.forEach((l) => l()),
});
export const api = apiClient.http;

// ── Python service (read-only, unauthenticated, GET only) ────────────────────

export const pythonEnabled = env.pythonBaseUrl !== '';

export const py = axios.create({
  baseURL: env.pythonBaseUrl,
  timeout: 8_000,
  headers: { Accept: 'application/json' },
});
py.interceptors.request.use((config) => {
  if ((config.method ?? 'get').toLowerCase() !== 'get') {
    throw new ApiError('validation', 'Only read-only GET requests are permitted to the Python service.');
  }
  startTimes.set(config, performance.now());
  return config;
});
py.interceptors.response.use(
  (res) => {
    const s = startTimes.get(res.config);
    recordResponse('python', endpointKey('GET', `/py${res.config.url ?? ''}`), res.status, s ? performance.now() - s : 0);
    return res;
  },
  (err: unknown) => {
    if (axios.isAxiosError(err) && err.config) {
      const s = startTimes.get(err.config);
      recordResponse('python', endpointKey('GET', `/py${err.config.url ?? ''}`), err.response?.status ?? null, s ? performance.now() - s : 0);
    }
    throw toApiError(err);
  },
);
