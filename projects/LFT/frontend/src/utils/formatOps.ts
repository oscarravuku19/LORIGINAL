import { formatNumber } from './format';

/** "1 234.50 USD", or "—" when the backend did not report the value. */
export function formatMoney(v: number | null | undefined, currency?: string | null): string {
  if (v === null || v === undefined || !Number.isFinite(v)) return '—';
  return `${formatNumber(v, 2)}${currency ? ` ${currency}` : ''}`;
}

export function formatSigned(v: number | null | undefined, digits = 2): string {
  if (v === null || v === undefined || !Number.isFinite(v)) return '—';
  return `${v > 0 ? '+' : ''}${formatNumber(v, digits)}`;
}

/** Percent value that is already in percent units (0.25 -> "0.25 %"). */
export function formatPercent(v: number | null | undefined, digits = 2): string {
  if (v === null || v === undefined || !Number.isFinite(v)) return '—';
  return `${formatNumber(v, digits)} %`;
}

/** Fraction (0..1) shown as a percentage. */
export function formatFraction(v: number | null | undefined, digits = 1): string {
  if (v === null || v === undefined || !Number.isFinite(v)) return '—';
  return `${formatNumber(v * 100, digits)} %`;
}

export function toneOfPnl(v: number | null | undefined): 'up' | 'down' | undefined {
  if (v === null || v === undefined || v === 0) return undefined;
  return v > 0 ? 'up' : 'down';
}

const pad = (n: number) => String(n).padStart(2, '0');

/** Raw broker server wall-clock seconds -> "2026-12-04 23:59 server" (not UTC, not converted). */
export function formatRawServer(raw: number | null | undefined): string {
  if (raw === null || raw === undefined || !Number.isFinite(raw)) return '—';
  const d = new Date(raw * 1000);
  return `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())} ${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())} server`;
}

export function formatDayServer(raw: number): string {
  const d = new Date(raw * 1000);
  return `${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())}`;
}

export function directionTone(d: string | null | undefined): 'up' | 'down' | 'neutral' {
  const v = (d ?? '').toUpperCase();
  return v === 'BUY' ? 'up' : v === 'SELL' ? 'down' : 'neutral';
}

export function statusTone(s: string | null | undefined): 'up' | 'down' | 'warn' | 'info' | 'neutral' {
  switch ((s ?? '').toUpperCase()) {
    case 'EXECUTED':
    case 'RISK_APPROVED':
    case 'APPROVED':
    case 'CANDIDATE':
    case 'FILLED':
    case 'UP':
    case 'FRESH':
    case 'VALID':
      return 'up';
    case 'FAILED':
    case 'RISK_REJECTED':
    case 'REJECTED':
    case 'ERROR':
    case 'DOWN':
    case 'DATA_NOT_VALID':
    case 'INVALID':
      return 'down';
    case 'EXECUTION_PENDING':
    case 'UNCERTAIN':
    case 'DEGRADED':
    case 'STALE':
    case 'PARTIAL':
    case 'INSUFFICIENT':
    case 'BLOCKED':
      return 'warn';
    case 'CREATED':
    case 'STARTING':
      return 'info';
    default:
      return 'neutral';
  }
}
