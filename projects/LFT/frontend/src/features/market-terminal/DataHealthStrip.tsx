import { Tag } from '../../components/ui/StatusBadge';
import { useDataHealth, useJavaTick } from '../../hooks/ops';
import { isNotAvailable } from '../../lib/tolerant';
import { formatPrice, formatUtc } from '../../utils/format';
import { statusTone } from '../../utils/formatOps';
import type { DataHealthRow } from '../../types/ops';

/** Rows that apply to the charted symbol; the selected timeframe first. */
export function healthFor(rows: DataHealthRow[], symbol: string, tf: string): { selected: DataHealthRow | null; all: DataHealthRow[] } {
  const all = rows.filter((r) => r.symbol === symbol);
  return { selected: all.find((r) => r.timeframe === tf) ?? all.find((r) => r.timeframe === null) ?? null, all };
}

export function isHealthy(row: DataHealthRow | null): boolean {
  return !!row && ['FRESH', 'VALID', 'OK', 'UP'].includes(row.status);
}

/**
 * Freshness and last Java tick for the charted symbol. A non-fresh or missing status is shown as a
 * warning; an unavailable endpoint is stated explicitly instead of implying the data is fine.
 */
export function DataHealthStrip({ symbol, timeframe }: { symbol: string; timeframe: string }) {
  const health = useDataHealth();
  const tick = useJavaTick(symbol);
  const unavailable = health.isError && isNotAvailable(health.error);
  const { selected } = healthFor(health.data ?? [], symbol, timeframe);
  const warn = !!health.data && !isHealthy(selected);

  return (
    <div className="mb-3 space-y-2" aria-label="Data health">
      <div className="flex flex-wrap items-center gap-x-4 gap-y-1 rounded-md border border-ink-700/80 bg-ink-850 px-3 py-1.5 text-[11.5px]">
        <span className="label-caps">Data health</span>
        {health.isPending ? (
          <span className="text-ink-400">Checking…</span>
        ) : health.isError ? (
          <span className="text-ink-400">{unavailable ? 'Data-health endpoint not available yet. Freshness is unknown.' : 'Data-health check failed. Freshness is unknown.'}</span>
        ) : selected ? (
          <>
            <Tag tone={statusTone(selected.status)}>{selected.status}</Tag>
            <span className="text-ink-300">
              {symbol} {selected.timeframe ?? ''} · last bar {formatUtc(selected.lastBarUtc)}
              {selected.ageSeconds !== null ? ` · ${Math.round(selected.ageSeconds)} s old` : ''}
            </span>
            {selected.message && <span className="text-ink-400">{selected.message}</span>}
          </>
        ) : (
          <span className="text-warn-400">No data-health row for {symbol} {timeframe}.</span>
        )}
        <span className="ml-auto text-ink-300">
          {tick.data && tick.data.bid !== null && tick.data.ask !== null ? (
            <span className="num">
              Java tick {formatPrice(tick.data.bid)} / {formatPrice(tick.data.ask)}
              {tick.data.spreadPoints !== null ? ` · spr ${tick.data.spreadPoints}` : ''} · {formatUtc(tick.data.timeUtc, true)}
              {tick.data.timeMsc !== null ? ` (${tick.data.timeMsc} ms)` : ''}
              {tick.data.timeRaw !== null ? ` · raw ${tick.data.timeRaw}` : ''}
            </span>
          ) : tick.isError ? (
            <span className="text-ink-500">Java tick unavailable</span>
          ) : (
            <span className="text-ink-500">…</span>
          )}
        </span>
      </div>
      {warn && (
        <p role="alert" className="rounded-md border border-warn-500/40 bg-warn-500/10 px-3 py-1.5 text-[12px] text-warn-400">
          {selected
            ? `Indicators and signals for ${symbol} ${timeframe} may be out of date: data status is ${selected.status}.`
            : `No freshness information for ${symbol} ${timeframe}: treat indicators and signals as unverified.`}
        </p>
      )}
    </div>
  );
}
