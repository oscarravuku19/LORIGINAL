import { toApiError } from './errors';

/**
 * Helpers for reading backend payloads whose exact shape is not final. Every reader returns null/[]
 * for a missing or malformed field, so the UI can show "not reported" instead of inventing a value.
 */

export type Obj = Record<string, unknown>;

export function isObj(v: unknown): v is Obj {
  return typeof v === 'object' && v !== null && !Array.isArray(v);
}

export function asObj(v: unknown): Obj {
  return isObj(v) ? v : {};
}

export function asArr(v: unknown): unknown[] {
  return Array.isArray(v) ? v : [];
}

/** First present value among the aliases (e.g. 'margin_free', 'marginFree'). */
export function pick(o: Obj, ...keys: string[]): unknown {
  for (const k of keys) {
    const v = o[k];
    if (v !== undefined && v !== null) return v;
  }
  return null;
}

/** Number from a JSON number or a numeric string (Python decimals). Null when absent or not finite. */
export function num(v: unknown): number | null {
  if (v === null || v === undefined || v === '') return null;
  const n = typeof v === 'number' ? v : typeof v === 'string' ? Number(v) : NaN;
  return Number.isFinite(n) ? n : null;
}

export function str(v: unknown): string | null {
  if (typeof v === 'string') return v;
  if (typeof v === 'number' || typeof v === 'boolean') return String(v);
  return null;
}

export function bool(v: unknown): boolean | null {
  if (typeof v === 'boolean') return v;
  if (v === 'true') return true;
  if (v === 'false') return false;
  return null;
}

export function strList(v: unknown): string[] {
  return asArr(v)
    .map((x) => (typeof x === 'string' ? x : isObj(x) ? str(pick(x, 'message', 'text', 'reason', 'detail')) : null))
    .filter((x): x is string => !!x);
}

/** Array payload, either bare or wrapped in `{ items | content | data | results: [...] }`. */
export function listOf(v: unknown, ...wrapperKeys: string[]): unknown[] {
  if (Array.isArray(v)) return v;
  if (isObj(v)) {
    for (const k of [...wrapperKeys, 'items', 'content', 'results', 'data']) {
      if (Array.isArray(v[k])) return v[k] as unknown[];
    }
  }
  return [];
}

/**
 * True when the backend says "this does not exist (yet) / is not running": 404, 501 or 503.
 * These render as "not available yet" rather than as a failure.
 */
export function isNotAvailable(err: unknown): boolean {
  const e = toApiError(err);
  return e.status === 404 || e.status === 501 || e.status === 503;
}

/** Retry only transient network/5xx errors, and never for "not available" statuses. */
export function retryUnlessUnavailable(count: number, err: unknown): boolean {
  if (isNotAvailable(err)) return false;
  const e = toApiError(err);
  return (e.kind === 'network' || e.kind === 'server') && count < 1;
}
