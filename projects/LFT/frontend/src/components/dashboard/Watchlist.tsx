import { useMemo, useState } from 'react';
import { DataTable, type Column } from '../tables/DataTable';
import { Segmented } from '../ui/Controls';
import { Empty, ErrorState, Freshness, Loading } from '../ui/States';
import { Tag, trendTone, volatilityTone } from '../ui/StatusBadge';
import { useInstruments, useLatestClassifications, useSymbolDigits, useTicks } from '../../hooks/queries';
import { pythonEnabled } from '../../lib/http';
import { refreshIntervals } from '../../lib/env';
import { decimalsOf, formatPrice, formatUtc, toNumber } from '../../utils/format';
import type { InstrumentCategory, InstrumentResponse, MarketClassificationResponse, PythonTick } from '../../types/api';

type Filter = 'ALL' | InstrumentCategory;
const FILTERS: ReadonlyArray<{ value: Filter; label: string }> = [
  { value: 'MAJOR', label: 'Majors' },
  { value: 'MINOR', label: 'Minors' },
  { value: 'EXOTIC', label: 'Exotics' },
  { value: 'METAL', label: 'Metals' },
  { value: 'ALL', label: 'All' },
];

interface Row {
  inst: InstrumentResponse;
  tick: PythonTick | undefined;
  tickError: boolean;
  cls: MarketClassificationResponse | null | undefined;
  clsPending: boolean;
  digits: number | null;
}

/**
 * Spread in points. Uses the instrument's MT5 `digits` when known (authoritative); otherwise falls
 * back to the decimals visible in the quote, which undercounts when both prices end in zero.
 */
export function spreadPoints(bid: string | number, ask: string | number, digits?: number | null): number | null {
  const b = toNumber(bid);
  const a = toNumber(ask);
  if (b === null || a === null) return null;
  const d = digits ?? Math.max(decimalsOf(bid), decimalsOf(ask));
  return Math.round((a - b) * 10 ** d);
}

export function Watchlist({ timeframe = 'H1', onSelect }: { timeframe?: string; onSelect?: (symbol: string) => void }) {
  const [filter, setFilter] = useState<Filter>('MAJOR');
  const instruments = useInstruments();
  const visible = useMemo(
    () => (instruments.data ?? []).filter((i) => filter === 'ALL' || i.category === filter).sort((a, b) => a.symbol.localeCompare(b.symbol)),
    [instruments.data, filter],
  );
  const ticks = useTicks(visible.map((i) => i.symbol));
  const digits = useSymbolDigits(visible.map((i) => i.symbol));
  const cls = useLatestClassifications(visible, timeframe);

  const rows: Row[] = visible.map((inst, i) => ({
    inst,
    tick: ticks[i]?.data,
    tickError: !!ticks[i]?.isError,
    digits: digits[i]?.data ?? null,
    cls: cls[i]?.data,
    clsPending: !!cls[i]?.isPending,
  }));

  const columns: Column<Row>[] = [
    {
      key: 'sym',
      header: 'Instrument',
      cell: (r) => (
        <button type="button" onClick={() => onSelect?.(r.inst.symbol)} disabled={!onSelect} className="text-left disabled:cursor-default">
          <span className="num font-semibold text-ink-50">{r.inst.symbol}</span>
          <span className="ml-2 hidden text-[11px] text-ink-400 xl:inline">{r.inst.displayName}</span>
        </button>
      ),
    },
    { key: 'cat', header: 'Class', cell: (r) => <span className="text-[11px] text-ink-400">{r.inst.category}</span>, hideBelow: 'md' },
    { key: 'bid', header: 'Bid', align: 'right', cell: (r) => <span className="num">{r.tick ? formatPrice(r.tick.bid, r.digits ?? undefined) : <Dash err={r.tickError} />}</span> },
    { key: 'ask', header: 'Ask', align: 'right', cell: (r) => <span className="num">{r.tick ? formatPrice(r.tick.ask, r.digits ?? undefined) : <Dash err={r.tickError} />}</span> },
    {
      key: 'spr',
      header: <span title="(ask − bid) in MT5 points, using the instrument's digits">Spread pts</span>,
      align: 'right',
      cell: (r) => <span className="num text-ink-300">{r.tick ? (spreadPoints(r.tick.bid, r.tick.ask, r.digits) ?? '—') : '—'}</span>,
      hideBelow: 'sm',
    },
    { key: 'trend', header: 'Trend', cell: (r) => <ClsCell r={r} render={(c) => <Tag tone={trendTone(c.trendDirection)}>{c.trendDirection}</Tag>} /> },
    { key: 'str', header: 'Strength', cell: (r) => <ClsCell r={r} render={(c) => <span className="text-[12px] text-ink-200">{c.trendStrength}</span>} />, hideBelow: 'sm' },
    { key: 'vol', header: 'Volatility', cell: (r) => <ClsCell r={r} render={(c) => <Tag tone={volatilityTone(c.volatilityRegime)}>{c.volatilityRegime}</Tag>} />, hideBelow: 'md' },
    {
      key: 'upd',
      header: <span title="Tick time (broker server clock) or analysed candle time">Last update</span>,
      align: 'right',
      hideBelow: 'lg',
      cell: (r) => <span className="num text-[11.5px] text-ink-400">{r.tick ? formatUtc(r.tick.time, true) : r.cls ? formatUtc(r.cls.candleTime) : '—'}</span>,
    },
  ];

  const tickUpdated = Math.max(0, ...ticks.map((t) => t.dataUpdatedAt));

  return (
    <div>
      <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
        <Segmented label="Instrument class" value={filter} options={FILTERS} onChange={setFilter} />
        <div className="flex items-center gap-3">
          {!pythonEnabled && <span className="text-[11px] text-ink-500">Live prices disabled (VITE_PYTHON_BASE_URL empty)</span>}
          <Freshness updatedAt={tickUpdated} isError={ticks.length > 0 && ticks.every((t) => t.isError)} staleAfterMs={refreshIntervals.ticks * 3} />
        </div>
      </div>
      {instruments.isPending ? (
        <Loading label="Loading instruments…" />
      ) : instruments.isError ? (
        <ErrorState error={instruments.error} onRetry={() => void instruments.refetch()} />
      ) : (
        <DataTable
          caption="Monitored instruments"
          columns={columns}
          rows={rows}
          rowKey={(r) => r.inst.id}
          dense
          empty={<Empty title="No instruments in this class">The backend reports no active instruments for this category.</Empty>}
        />
      )}
      <p className="mt-2 text-[11px] text-ink-500">
        Prices: Python <code className="num">/ticks/&#123;symbol&#125;</code> via dev proxy. Trend, strength and volatility: latest {timeframe} classification
        from <code className="num">/api/v1/analysis</code>. “—” means no analysis or price has been produced for that instrument.
      </p>
    </div>
  );
}

function Dash({ err }: { err: boolean }) {
  return <span className="text-ink-500" title={err ? 'Price unavailable from Python service' : 'Loading'}>—</span>;
}

function ClsCell({ r, render }: { r: Row; render: (c: MarketClassificationResponse) => React.ReactNode }) {
  if (r.cls) return <>{render(r.cls)}</>;
  return <span className="text-[11.5px] text-ink-500">{r.clsPending ? '…' : 'Not analysed'}</span>;
}
