import { useEffect, useMemo, useRef, useSyncExternalStore } from 'react';
import { deriveEvents, type ActivityEvent } from '../domain/events';
import type { MarketClassificationResponse, MarketStatusResponse } from '../types/api';
import { useBackfillJobs, useInstruments, useLatestClassifications, useMarketStatus } from './queries';

// ── Service transitions observed by this browser session ────────────────────

let transitions: ActivityEvent[] = [];
const listeners = new Set<() => void>();
function push(e: ActivityEvent) {
  transitions = [e, ...transitions].slice(0, 200);
  listeners.forEach((l) => l());
}

/** Mount once (AppShell). Emits events when Python/MT5 reachability changes. */
export function useServiceTransitionWatcher(status: MarketStatusResponse | undefined, javaReachable: boolean | undefined) {
  const prev = useRef<{ py?: boolean; mt5?: boolean; java?: boolean }>({});
  useEffect(() => {
    const now = new Date().toISOString();
    const check = (key: 'py' | 'mt5' | 'java', value: boolean | undefined, name: string) => {
      if (value === undefined) return;
      const before = prev.current[key];
      if (before !== undefined && before !== value) {
        push({
          id: `svc-${key}-${now}`,
          at: now,
          type: value ? 'SERVICE_RECOVERED' : 'SERVICE_DISCONNECTED',
          component: name,
          severity: value ? 'SUCCESS' : 'ERROR',
          title: `${name} ${value ? 'recovered' : 'disconnected'}`,
          description: 'State change observed by this browser session while polling.',
          result: value ? 'UP' : 'DOWN',
          source: 'Client-side observation',
        });
      }
      prev.current[key] = value;
    };
    check('java', javaReachable, 'Java backend');
    check('py', status?.pythonServiceAvailable, 'Python service');
    check('mt5', status?.pythonServiceAvailable ? status.mt5Connected : undefined, 'MT5 connection');
  }, [status, javaReachable]);
}

export function useServiceTransitions(): ActivityEvent[] {
  return useSyncExternalStore(
    (l) => {
      listeners.add(l);
      return () => listeners.delete(l);
    },
    () => transitions,
    () => transitions,
  );
}

/** All derived activity: backfill jobs, sync, latest H1 analysis, service transitions. */
export function useActivityEvents(timeframe = 'H1') {
  const jobs = useBackfillJobs();
  const status = useMarketStatus();
  const instruments = useInstruments();
  const cls = useLatestClassifications(instruments.data ?? [], timeframe);
  const svc = useServiceTransitions();

  const latest = cls.map((q) => q.data).filter((c): c is MarketClassificationResponse => !!c);
  const latestKey = latest.map((c) => c.id).join('|');

  const events = useMemo(
    () =>
      deriveEvents({
        backfillJobs: jobs.data,
        marketStatus: status.data,
        latestClassifications: latest,
        serviceTransitions: svc,
      }),
    // `latest` is rebuilt every render; `latestKey` captures its identity.
    [jobs.data, status.data, latestKey, svc],
  );

  return {
    events,
    isPending: jobs.isPending || status.isPending || instruments.isPending,
    isError: jobs.isError && status.isError,
    latestClassifications: latest,
  };
}
