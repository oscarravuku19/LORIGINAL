/** Formatting helpers. All timestamps are rendered in UTC with an explicit suffix. */

export function toNumber(v: string | number | null | undefined): number | null {
  if (v === null || v === undefined || v === '') return null;
  const n = typeof v === 'number' ? v : Number(v);
  return Number.isFinite(n) ? n : null;
}

/**
 * Effective decimal places of a price, e.g. "1.08271" -> 5.
 * Ignores binary float noise: MT5 sends values such as "1.0830899999999999" (live, 2026-12-07),
 * which is 1.08309, not a 16-decimal price. Capped at 8. Trailing zeros are not visible here,
 * so prefer the instrument's MT5 `digits` when it is known.
 */
export function decimalsOf(v: string | number | null | undefined): number {
  if (v === null || v === undefined) return 0;
  const s = String(v);
  const i = s.indexOf('.');
  if (i < 0) return 0;
  const n = Number(s);
  if (!Number.isFinite(n)) return Math.min(s.length - i - 1, 8);
  for (let d = 0; d <= 8; d++) if (Math.abs(n - Number(n.toFixed(d))) < 1e-9) return d;
  return 8;
}

export function formatPrice(v: string | number | null | undefined, digits?: number): string {
  const n = toNumber(v);
  if (n === null) return '—';
  const d = digits ?? Math.min(Math.max(decimalsOf(v), 2), 6);
  return n.toFixed(d);
}

export function formatNumber(v: number | null | undefined, digits = 2): string {
  if (v === null || v === undefined || !Number.isFinite(v)) return '—';
  return v.toLocaleString('en-GB', { minimumFractionDigits: digits, maximumFractionDigits: digits });
}

export function formatInt(v: number | null | undefined): string {
  if (v === null || v === undefined || !Number.isFinite(v)) return '—';
  return Math.round(v).toLocaleString('en-GB');
}

const pad = (n: number) => String(n).padStart(2, '0');

/** "2026-12-04 23:00 UTC" (seconds optional). */
export function formatUtc(iso: string | null | undefined, withSeconds = false): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  const base = `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())} ${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())}`;
  return `${withSeconds ? `${base}:${pad(d.getUTCSeconds())}` : base} UTC`;
}

export function formatUtcShort(iso: string | number): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  return `${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())} ${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())}`;
}

/** Human age such as "45 s", "12 min", "3 h", "2 d". */
export function formatAge(fromMs: number | null | undefined, now = Date.now()): string {
  if (!fromMs) return '—';
  const s = Math.max(0, Math.round((now - fromMs) / 1000));
  if (s < 60) return `${s} s`;
  const min = Math.round(s / 60);
  if (min < 60) return `${min} min`;
  const h = Math.round(min / 60);
  if (h < 48) return `${h} h`;
  return `${Math.round(h / 24)} d`;
}

export function ageOf(iso: string | null | undefined, now = Date.now()): string {
  if (!iso) return '—';
  const t = new Date(iso).getTime();
  return Number.isNaN(t) ? '—' : formatAge(t, now);
}
