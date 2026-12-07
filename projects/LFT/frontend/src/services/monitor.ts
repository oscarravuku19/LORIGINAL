import { api, unwrap } from '../lib/http';
import { asArr, asObj, isObj, listOf, num, pick, str, strList, type Obj } from '../lib/tolerant';
import { toScannerStatus } from './candidates';
import type { ApiEnvelope } from '../types/api';
import type { DataHealthRow, JavaTickView, MonitorComponent, SystemMonitorView } from '../types/ops';

const enc = encodeURIComponent;

function normStatus(v: unknown): string {
  const s = (str(v) ?? '').toUpperCase();
  if (['UP', 'OK', 'RUNNING', 'HEALTHY', 'CONNECTED', 'AVAILABLE', 'ENABLED'].includes(s)) return 'UP';
  if (['DOWN', 'ERROR', 'FAILED', 'UNAVAILABLE', 'DISCONNECTED', 'UNHEALTHY'].includes(s)) return 'DOWN';
  if (['DEGRADED', 'WARNING', 'WARN', 'STALE', 'PARTIAL'].includes(s)) return 'DEGRADED';
  // §19 component states: kept as their own vocabulary so the UI can show "blocked by a safety switch"
  if (s === 'STARTING') return 'STARTING';
  if (s === 'BLOCKED') return 'BLOCKED';
  return 'UNKNOWN';
}

function toComponent(name: string, v: unknown): MonitorComponent {
  if (isObj(v)) {
    const flag = pick(v, 'status', 'state', 'healthy', 'connected', 'available');
    return {
      name: str(pick(v, 'name')) ?? name,
      status: typeof flag === 'boolean' ? (flag ? 'UP' : 'DOWN') : normStatus(flag),
      detail: str(pick(v, 'detail', 'message', 'details')),
      checkedAt: str(pick(v, 'checkedAt', 'lastCheckedAt', 'at')),
    };
  }
  if (typeof v === 'boolean') return { name, status: v ? 'UP' : 'DOWN', detail: null, checkedAt: null };
  return { name, status: normStatus(v), detail: null, checkedAt: null };
}

const NON_COMPONENT_KEYS = new Set([
  'scanner', 'lastSuccessfulScan', 'lastSuccessfulScanAt', 'errors', 'warnings', 'components', 'services', 'checkedAt', 'timestamp',
]);

export function toSystemMonitor(raw: unknown): SystemMonitorView {
  const o: Obj = asObj(raw);
  const listed = asArr(pick(o, 'components', 'services'));
  let components: MonitorComponent[];
  if (listed.length) {
    components = listed.map((c, i) => toComponent(str(pick(asObj(c), 'name')) ?? `component-${i + 1}`, c));
  } else {
    // Object form: { java: {...}, python: {...}, mt5: {...}, database: {...} }
    components = Object.entries(o)
      .filter(([k, v]) => !NON_COMPONENT_KEYS.has(k) && (isObj(v) || typeof v === 'string' || typeof v === 'boolean'))
      .map(([k, v]) => toComponent(k, v));
  }
  const scannerRaw = o.scanner;
  const scanner = isObj(scannerRaw) ? toScannerStatus(scannerRaw) : null;
  return {
    components,
    scanner,
    lastSuccessfulScanAt: str(pick(o, 'lastSuccessfulScanAt', 'lastSuccessfulScan')) ?? scanner?.lastSuccessAt ?? null,
    errors: strList(pick(o, 'errors')),
    warnings: strList(pick(o, 'warnings')),
    // §19: absent means "not reported", which is never healthy or trading-ready
    systemState: (str(pick(o, 'systemState')) ?? 'UNKNOWN').toUpperCase(),
    tradingReady: pick(o, 'tradingReady') === true,
  };
}

export async function getSystemMonitor(): Promise<SystemMonitorView> {
  return toSystemMonitor(unwrap(await api.get<ApiEnvelope<unknown>>('/api/v1/system/monitor')));
}

export function toDataHealthRow(raw: unknown): DataHealthRow | null {
  const o = asObj(raw);
  const symbol = str(pick(o, 'symbol'));
  if (!symbol) return null;
  return {
    symbol,
    timeframe: str(pick(o, 'timeframe')),
    status: (str(pick(o, 'status', 'state')) ?? 'UNKNOWN').toUpperCase(),
    // Backend shape: { symbol, status, tick: {...}, h1: {...}, h4: {...} } (market.health.DataHealthResponse).
    lastBarUtc: str(pick(o, 'lastBarUtc', 'lastBarTime', 'lastCandleUtc', 'lastCloseUtc')) ?? str(pick(asObj(o.h1), 'latestBarCloseUtc')),
    lastTickUtc: str(pick(o, 'lastTickUtc', 'lastTickTime')) ?? str(pick(asObj(o.tick), 'timeUtc')),
    ageSeconds: num(pick(o, 'ageSeconds', 'age_seconds')) ?? num(pick(asObj(o.h1), 'ageSeconds')),
    message: str(pick(o, 'message', 'detail')) ?? (strList(pick(o, 'reasons')).join('; ') || null)
      ?? ([o.tick, o.h1, o.h4].map((p) => str(pick(asObj(p), 'reason'))).filter((x): x is string => !!x).join('; ') || null),
  };
}

/** Accepts an array, `{instruments|symbols|rows: [...]}` or `{SYMBOL: {...}}`. */
export async function getDataHealth(): Promise<DataHealthRow[]> {
  const data = unwrap(await api.get<ApiEnvelope<unknown>>('/api/v1/market/data-health'));
  let rows = listOf(data, 'instruments', 'symbols', 'rows');
  if (!rows.length && isObj(data)) {
    rows = Object.entries(data)
      .filter(([, v]) => isObj(v))
      .map(([k, v]) => ({ symbol: k, ...(v as Obj) }));
  }
  return rows.map(toDataHealthRow).filter((r): r is DataHealthRow => r !== null);
}

export function toJavaTick(raw: unknown, fallbackSymbol: string): JavaTickView {
  const o = asObj(Array.isArray(raw) ? raw[raw.length - 1] : raw);
  return {
    symbol: str(pick(o, 'symbol')) ?? fallbackSymbol,
    bid: num(pick(o, 'bid')),
    ask: num(pick(o, 'ask')),
    timeUtc: str(pick(o, 'timeUtc', 'time_utc', 'time')),
    timeRaw: num(pick(o, 'timeRaw', 'time_raw')),
    timeMsc: num(pick(o, 'timeMsc', 'time_msc')),
    spreadPoints: num(pick(o, 'spreadPoints', 'spread_points', 'spread')),
  };
}

export async function getJavaTick(symbol: string): Promise<JavaTickView> {
  return toJavaTick(unwrap(await api.get<ApiEnvelope<unknown>>(`/api/v1/market/ticks/${enc(symbol)}`)), symbol);
}
