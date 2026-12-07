import { useSyncExternalStore } from 'react';

/** In-browser record of the last response per endpoint, shown on the System Monitor. */
export interface EndpointStatus {
  key: string;
  service: 'java' | 'python';
  lastStatus: number | null; // null = network failure
  ok: boolean;
  latencyMs: number;
  at: number;
  lastOkAt: number | null;
  failures: number;
}

const records = new Map<string, EndpointStatus>();
const listeners = new Set<() => void>();
let snapshot: EndpointStatus[] = [];

/** Collapse ids and symbols into a stable template, e.g. /api/v1/market/candles/{symbol}. */
export function endpointKey(method: string | undefined, url: string | undefined): string {
  const path = (url ?? '').split('?')[0] ?? '';
  const templ = path
    .replace(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/gi, '{id}')
    .replace(/\/(candles|instruments|ticks)\/(?!sync|ingest)[A-Za-z0-9._-]+/g, '/$1/{symbol}')
    .replace(/\/analysis\/(?!compute)[A-Za-z0-9._-]+\//, '/analysis/{symbol}/');
  return `${(method ?? 'GET').toUpperCase()} ${templ}`;
}

export function recordResponse(
  service: 'java' | 'python',
  key: string,
  status: number | null,
  latencyMs: number,
): void {
  const ok = status !== null && status >= 200 && status < 400;
  const prev = records.get(key);
  const now = Date.now();
  records.set(key, {
    key,
    service,
    lastStatus: status,
    ok,
    latencyMs: Math.round(latencyMs),
    at: now,
    lastOkAt: ok ? now : (prev?.lastOkAt ?? null),
    failures: ok ? 0 : (prev?.failures ?? 0) + 1,
  });
  snapshot = [...records.values()].sort((a, b) => a.key.localeCompare(b.key));
  listeners.forEach((l) => l());
}

export function useEndpointStatuses(): EndpointStatus[] {
  return useSyncExternalStore(
    (l) => {
      listeners.add(l);
      return () => listeners.delete(l);
    },
    () => snapshot,
    () => snapshot,
  );
}
