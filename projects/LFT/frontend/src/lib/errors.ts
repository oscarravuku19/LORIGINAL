import { isAxiosError } from 'axios';

export type ApiErrorKind =
  | 'network'
  | 'unauthorized'
  | 'forbidden'
  | 'notFound'
  | 'validation'
  | 'conflict'
  | 'server'
  | 'envelope'
  | 'unknown';

/** Normalised error thrown by every API call. Never contains tokens or request bodies. */
export class ApiError extends Error {
  readonly kind: ApiErrorKind;
  readonly status: number | null;

  constructor(kind: ApiErrorKind, message: string, status: number | null = null) {
    super(message);
    this.name = 'ApiError';
    this.kind = kind;
    this.status = status;
  }
}

function kindForStatus(status: number): ApiErrorKind {
  if (status === 400 || status === 422) return 'validation';
  if (status === 401) return 'unauthorized';
  if (status === 403) return 'forbidden';
  if (status === 404) return 'notFound';
  if (status === 409) return 'conflict';
  // Gateway/proxy cannot reach the upstream service.
  if (status === 502 || status === 504) return 'network';
  if (status >= 500) return 'server';
  return 'unknown';
}

const DEFAULT_MESSAGES: Record<ApiErrorKind, string> = {
  network: 'Service unreachable. Check that the backend is running.',
  unauthorized: 'Your session is no longer valid. Please sign in again.',
  forbidden: 'You do not have permission to access this resource.',
  notFound: 'The requested resource was not found.',
  validation: 'The request was rejected by the server.',
  conflict: 'The request conflicts with existing data.',
  server: 'The server reported an internal error.',
  envelope: 'The server returned an unexpected response.',
  unknown: 'An unexpected error occurred.',
};

/** Extract the backend's ApiResponse.message (or FastAPI "detail") when present. */
function serverMessage(data: unknown): string | null {
  if (data && typeof data === 'object') {
    const d = data as Record<string, unknown>;
    if (typeof d.message === 'string' && d.message.trim()) return d.message;
    if (typeof d.detail === 'string' && d.detail.trim()) return d.detail;
  }
  return null;
}

export function toApiError(err: unknown): ApiError {
  if (err instanceof ApiError) return err;
  if (isAxiosError(err)) {
    if (!err.response) {
      // Say "timed out" explicitly; a slow MT5 history request is not the same as a service being down.
      if (err.code === 'ECONNABORTED' || err.code === 'ETIMEDOUT') {
        const secs = typeof err.config?.timeout === 'number' && err.config.timeout > 0 ? ` after ${Math.round(err.config.timeout / 1000)} s` : '';
        return new ApiError('network', `Request timed out${secs}. No data was received; nothing is shown in its place.`);
      }
      return new ApiError('network', DEFAULT_MESSAGES.network);
    }
    const status = err.response.status;
    const kind = kindForStatus(status);
    // Spring Security's 401 entry point returns an empty body; use our default text.
    return new ApiError(kind, serverMessage(err.response.data) ?? DEFAULT_MESSAGES[kind], status);
  }
  return new ApiError('unknown', err instanceof Error ? err.message : DEFAULT_MESSAGES.unknown);
}

export function describeError(err: unknown): string {
  return toApiError(err).message;
}

/** Retry policy for TanStack Query: never retry client errors or auth failures. */
export function shouldRetry(failureCount: number, err: unknown): boolean {
  const e = toApiError(err);
  if (e.kind === 'network' || e.kind === 'server') return failureCount < 2;
  return false;
}
