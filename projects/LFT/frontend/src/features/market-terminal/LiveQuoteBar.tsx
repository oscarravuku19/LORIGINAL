import { useEffect, useState } from 'react';
import { StatusBadge, Tag } from '../../components/ui/StatusBadge';
import type { OpStatus } from '../../domain/status';
import { formatAge, formatPrice } from '../../utils/format';
import { spreadPoints } from '../../components/dashboard/Watchlist';
import { formatServerTime } from './brokerTime';
import { REJECTION_TEXT, type StreamState, type StreamStatus } from './ticks';
import { useStreamState } from './useTerminalData';
import type { TickStream } from './ticks';
import type { EngineStatus } from './TerminalChart';

const STATUS: Record<StreamStatus, { op: OpStatus; label: string }> = {
  idle: { op: 'STOPPED', label: 'Idle' },
  connecting: { op: 'UNKNOWN', label: 'Waiting for ticks' },
  live: { op: 'RUNNING', label: 'Live' },
  stale: { op: 'WARNING', label: 'Stale' },
  reconnecting: { op: 'ERROR', label: 'Reconnecting' },
  invalid: { op: 'ERROR', label: 'No valid quote' },
};

export function streamStatusView(s: StreamState | null): { op: OpStatus; label: string; detail: string } {
  if (!s) return { op: 'DISABLED', label: 'Live prices disabled', detail: 'VITE_PYTHON_BASE_URL is empty.' };
  const base = STATUS[s.status];
  let detail = '';
  if (s.status === 'invalid') detail = s.lastRejection ? REJECTION_TEXT[s.lastRejection] : 'Rejected.';
  else if (s.status === 'reconnecting') detail = `${s.lastError ?? 'Request failed.'} Retry ${s.consecutiveFailures}.`;
  else if (s.status === 'stale') detail = 'Quote is unchanged. The market may be closed (inferred; MT5 does not report session state here).';
  else if (s.status === 'connecting') detail = 'Connected; waiting for the quote to change.';
  else if (s.status === 'live') detail = 'Quote changing.';
  return { ...base, detail };
}

function useNow(ms = 1000) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const t = window.setInterval(() => setNow(Date.now()), ms);
    return () => window.clearInterval(t);
  }, [ms]);
  return now;
}

function Field({ label, children, mono = true, title }: { label: string; children: React.ReactNode; mono?: boolean; title?: string }) {
  return (
    <div className="min-w-0" title={title}>
      <div className="label-caps text-[10px]">{label}</div>
      <div className={mono ? 'num mt-0.5 truncate text-[13px] text-ink-50' : 'mt-0.5 truncate text-[12.5px] text-ink-100'}>{children}</div>
    </div>
  );
}

export function LiveQuoteBar({
  symbol,
  timeframe,
  stream,
  engine,
  mt5Connected,
  digits,
}: {
  symbol: string;
  timeframe: string;
  stream: TickStream | null;
  engine: EngineStatus | null;
  mt5Connected: boolean | undefined;
  /** MT5 instrument digits; authoritative for price precision and spread points. */
  digits?: number | null;
}) {
  const s = useStreamState(stream);
  const now = useNow();
  const view = streamStatusView(s);
  const t = s?.lastTick ?? null;
  const d = digits ?? t?.digits ?? 5;
  const spread = t ? spreadPoints(t.bid, t.ask, d) : null;
  const forming = engine?.forming;

  return (
    <div className="grid grid-cols-2 gap-x-5 gap-y-3 rounded-md border border-ink-700/80 bg-ink-850 px-4 py-3 sm:grid-cols-4 lg:grid-cols-8">
      <Field label="Instrument" mono={false}>
        <span className="num text-[15px] font-semibold text-ink-50">{symbol || '—'}</span>
        <span className="ml-2 rounded-sm bg-ink-700 px-1.5 py-0.5 text-[11px] font-semibold text-ink-100">{timeframe}</span>
      </Field>
      <Field label="Bid">{t ? formatPrice(t.bid, d) : '—'}</Field>
      <Field label="Ask">{t ? formatPrice(t.ask, d) : '—'}</Field>
      <Field label="Spread" title={digits !== undefined && digits !== null ? 'MT5 points (instrument digits)' : 'Points estimated from quote decimals (instrument digits unavailable)'}>{spread ?? '—'}{spread !== null && <span className="ml-1 text-[11px] text-ink-500">pts</span>}</Field>
      <Field label="Last tick" title="Broker server time reported by MT5 (not UTC)">{t ? formatServerTime(t.serverTime) : '—'}</Field>
      <Field label="Since last change" title="Measured with this browser's clock, independent of broker time">
        {s?.lastNewTickAt ? `${formatAge(s.lastNewTickAt, now)}` : s?.lastTick ? 'no change yet' : '—'}
      </Field>
      <Field label="Price feed" mono={false} title={view.detail}>
        <StatusBadge status={view.op} label="Price feed" /> <span className="ml-1 text-[11px] text-ink-400">{view.label}</span>
      </Field>
      <Field label="Forming candle" mono={false} title={engine?.alignment.safe === false ? engine.alignment.reason : 'Display only; never stored'}>
        {engine?.alignment.safe ? (
          <Tag tone={forming?.source === 'ticks' ? 'accent' : 'info'}>{forming ? (forming.source === 'ticks' ? 'TICKS + MT5' : 'MT5 BAR') : 'NONE'}</Tag>
        ) : (
          <Tag tone="neutral">DISABLED</Tag>
        )}
      </Field>
      <p className="col-span-full -mt-1 text-[11px] text-ink-500" aria-live="polite">
        {view.detail}
        {s && s.rejected > 0 && ` · ${s.rejected} invalid tick${s.rejected === 1 ? '' : 's'} rejected`}
        {mt5Connected === false && ' · Java reports MT5 disconnected'}
      </p>
    </div>
  );
}
