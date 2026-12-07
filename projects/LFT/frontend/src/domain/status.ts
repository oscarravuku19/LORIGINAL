import type { MarketStatusResponse } from '../types/api';

/**
 * Operational status vocabulary. UNKNOWN is used when the backend does not report
 * a value or the reporting service is unreachable; it never means "probably fine".
 */
export type OpStatus = 'RUNNING' | 'STOPPED' | 'PAUSED' | 'WARNING' | 'ERROR' | 'DISABLED' | 'UNKNOWN';

export interface StatusItem {
  status: OpStatus;
  detail: string;
}

export interface QueryState<T> {
  data: T | undefined;
  isError: boolean;
  isPending: boolean;
}

/** Market data older than this is flagged as stale. */
export const MARKET_DATA_STALE_MS = 6 * 60 * 60 * 1000;

export function javaStatus(q: QueryState<{ status: string }>): StatusItem {
  if (q.isPending && !q.data) return { status: 'UNKNOWN', detail: 'Checking…' };
  if (q.isError) return { status: 'ERROR', detail: 'GET /api/v1/system/health failed.' };
  return q.data?.status === 'UP'
    ? { status: 'RUNNING', detail: 'Backend reports UP.' }
    : { status: 'WARNING', detail: `Backend reports ${q.data?.status ?? 'no status'}.` };
}

export function pythonStatus(q: QueryState<MarketStatusResponse>): StatusItem {
  if (q.isPending && !q.data) return { status: 'UNKNOWN', detail: 'Checking…' };
  if (q.isError || !q.data) return { status: 'UNKNOWN', detail: 'Market status unavailable from Java, so Python state is unknown.' };
  return q.data.pythonServiceAvailable
    ? { status: 'RUNNING', detail: 'Java reached the Python service health endpoint.' }
    : { status: 'ERROR', detail: 'Java could not reach the Python service.' };
}

export function mt5Status(q: QueryState<MarketStatusResponse>): StatusItem {
  if (q.isPending && !q.data) return { status: 'UNKNOWN', detail: 'Checking…' };
  if (q.isError || !q.data) return { status: 'UNKNOWN', detail: 'Market status unavailable.' };
  if (!q.data.pythonServiceAvailable) return { status: 'UNKNOWN', detail: 'Python service unavailable; MT5 state cannot be determined.' };
  return q.data.mt5Connected
    ? { status: 'RUNNING', detail: q.data.mt5StatusMessage || 'Connected.' }
    : { status: 'ERROR', detail: q.data.mt5StatusMessage || 'MT5 not connected.' };
}

export function marketDataStatus(q: QueryState<MarketStatusResponse>, now = Date.now()): StatusItem {
  if (q.isPending && !q.data) return { status: 'UNKNOWN', detail: 'Checking…' };
  if (q.isError || !q.data) return { status: 'UNKNOWN', detail: 'Market status unavailable.' };
  const last = q.data.lastSyncedAt ? new Date(q.data.lastSyncedAt).getTime() : null;
  if (!last) return { status: 'STOPPED', detail: 'No market data synchronisation recorded.' };
  return now - last > MARKET_DATA_STALE_MS
    ? { status: 'WARNING', detail: 'Last synchronisation is older than 6 hours (no scheduled ingestion exists yet).' }
    : { status: 'RUNNING', detail: 'Recent synchronisation recorded.' };
}

/**
 * Trading engine, execution and risk gateway: the backend exposes no endpoint for
 * these, and no execution path exists. They are DISABLED by policy and must never
 * be shown as enabled unless a future backend field explicitly reports otherwise.
 */
export interface ExecutionReport {
  executionEnabled?: boolean;
}

export function executionStatus(report: ExecutionReport | undefined): StatusItem {
  if (report?.executionEnabled === true) {
    return { status: 'WARNING', detail: 'Backend reports execution ENABLED.' };
  }
  return { status: 'DISABLED', detail: 'No execution path exists in the backend. Orders cannot be sent.' };
}

export function tradingEngineStatus(): StatusItem {
  return { status: 'DISABLED', detail: 'No trading engine is implemented in the backend yet.' };
}

export function automatedAnalysisStatus(): StatusItem {
  return {
    status: 'DISABLED',
    detail: 'No analysis scheduler exists. Analysis runs only when POST /api/v1/analysis/compute is called.',
  };
}

export function operatingMode(report: ExecutionReport | undefined): { label: string; detail: string } {
  return report?.executionEnabled === true
    ? { label: 'EXECUTION ENABLED', detail: 'Backend reports execution enabled.' }
    : { label: 'SUPERVISION ONLY', detail: 'Market data and analysis visibility. Execution disabled.' };
}
