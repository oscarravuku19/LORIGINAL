/**
 * Helpers for raw MT5 broker-server wall-clock timestamps.
 *
 * MT5 bar and tick timestamps are reported in the broker's wall-clock domain
 * (for example, MetaQuotes-Demo uses EET/EEST). The Python service preserves
 * that raw value for direct-terminal display and diagnostics.
 *
 * This module does not convert timestamps. Historical candles persisted by the
 * Java ingestion pipeline are converted to UTC using the approved, broker-specific
 * BrokerTimeConverter. Direct MT5 history and live ticks remain raw broker time.
 *
 * Keep the timestamp basis attached to the selected data source: the same epoch-
 * seconds representation is used by the chart for both normalized stored candles
 * and unconverted direct-MT5 candles, but those values are not interchangeable.
 */

declare const brand: unique symbol;
/** Raw MT5 broker-server wall-clock seconds. Not UTC-normalized. */
export type BrokerWallSeconds = number & { readonly [brand]: 'BrokerWallSeconds' };

/** Earliest plausible market timestamp; rejects MT5's "no data" epoch-0 ticks. */
const MIN_VALID = Date.UTC(2000, 0, 1) / 1000;

/**
 * Read a broker wall-clock value from an ISO string produced by the Python service
 * or the Java API (e.g. "2026-12-04T23:59:56Z"). The "Z" is part of the legacy encoding,
 * not a claim that the value is UTC. Returns null for anything invalid.
 */
export function readBrokerWall(iso: string | null | undefined): BrokerWallSeconds | null {
  if (typeof iso !== 'string' || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2}(\.\d+)?)?(Z|\+00:00)$/.test(iso)) return null;
  const ms = Date.parse(iso);
  if (!Number.isFinite(ms)) return null;
  const s = Math.floor(ms / 1000);
  return s >= MIN_VALID ? (s as BrokerWallSeconds) : null;
}

export const TERMINAL_TIMEFRAMES = ['M1', 'M5', 'M15', 'M30', 'H1', 'H4', 'D1', 'W1', 'MN1'] as const;
export type TerminalTimeframe = (typeof TERMINAL_TIMEFRAMES)[number];

const FIXED: Partial<Record<TerminalTimeframe, number>> = {
  M1: 60,
  M5: 300,
  M15: 900,
  M30: 1800,
  H1: 3600,
  H4: 14_400,
  D1: 86_400,
};

/**
 * Open time of the bar containing `t`, using MT5's own bar boundaries in server time:
 * fixed periods align to multiples of their length (D1 = server midnight); W1 opens on
 * Sunday 00:00 and MN1 on the 1st at 00:00 (both verified against live MT5 bars, Phase 1.1).
 */
export function barOpenTime(t: BrokerWallSeconds, tf: TerminalTimeframe): BrokerWallSeconds {
  const fixed = FIXED[tf];
  if (fixed) return (Math.floor(t / fixed) * fixed) as BrokerWallSeconds;
  const day = Math.floor(t / 86_400);
  if (tf === 'W1') {
    // 1970-01-01 was a Thursday; (day + 4) % 7 === 0 on Sundays.
    return ((day - ((day + 4) % 7)) * 86_400) as BrokerWallSeconds;
  }
  const d = new Date(t * 1000);
  return (Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), 1) / 1000) as BrokerWallSeconds;
}

export function isBarAligned(t: BrokerWallSeconds, tf: TerminalTimeframe): boolean {
  return barOpenTime(t, tf) === t;
}

const pad = (n: number) => String(n).padStart(2, '0');

/** "2026-12-04 23:59:56 server" — explicit that this is broker server time. */
export function formatServerTime(t: BrokerWallSeconds | null | undefined, withSeconds = true): string {
  if (t === null || t === undefined) return '—';
  const d = new Date(t * 1000);
  const base = `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())} ${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())}`;
  return `${withSeconds ? `${base}:${pad(d.getUTCSeconds())}` : base} server`;
}
