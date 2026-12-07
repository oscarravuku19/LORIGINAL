import { useMemo, useState } from 'react';
import { Card, Metric } from '../../components/ui/Card';
import { Empty } from '../../components/ui/States';
import { QueryView } from '../../components/ui/QueryView';
import { Tag } from '../../components/ui/StatusBadge';
import { DataTable } from '../../components/tables/DataTable';
import { IndicatorChart } from '../../components/charts/IndicatorChart';
import { useBacktest, useBacktests } from '../../hooks/ops';
import { formatUtc } from '../../utils/format';
import { formatFraction, formatMoney, toneOfPnl } from '../../utils/formatOps';
import type { BacktestDetail, BacktestMetrics, BacktestSummary } from '../../types/ops';

export function BacktestMetricsGrid({ m }: { m: BacktestMetrics }) {
  return (
    <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
      <Metric label="Trades" value={m.trades ?? '—'} />
      <Metric label="Win rate" value={formatFraction(m.winRate)} />
      <Metric label="Profit factor" value={m.profitFactor === null ? '—' : m.profitFactor.toFixed(2)} />
      <Metric label="Net profit" value={formatMoney(m.netProfit)} tone={toneOfPnl(m.netProfit)} />
      <Metric label="Max drawdown" value={formatMoney(m.maxDrawdown)} />
      <Metric label="Expectancy" value={formatMoney(m.expectancy)} />
      <Metric label="Average win" value={formatMoney(m.averageWin)} />
      <Metric label="Average loss" value={formatMoney(m.averageLoss)} />
    </div>
  );
}

/**
 * Historical backtest results. Always labelled BACKTEST: these are simulated on past data and are
 * not live or demo performance.
 */
export function BacktestSection({ title = 'Backtest results' }: { title?: string }) {
  const list = useBacktests();
  const [picked, setPicked] = useState<string | null>(null);
  const firstId = list.data?.[0]?.id ?? null;
  const selectedId = picked ?? firstId;
  const detail = useBacktest(selectedId);

  return (
    <section aria-label="Backtest results" className="rounded-md border border-info-500/30 bg-info-500/5 p-3">
      <div className="mb-2 flex flex-wrap items-center gap-2">
        <Tag tone="info">BACKTEST</Tag>
        <h2 className="text-[13px] font-semibold text-ink-100">{title}</h2>
        <span className="text-[11.5px] text-ink-400">Simulated on historical candles. Not live or demo trading results.</span>
      </div>
      <Card id="bt-list" title="Backtest runs" subtitle="GET /api/v1/backtests">
        <QueryView query={list} what="Backtests" endpoint="GET /api/v1/backtests">
          {(rows) => (
            <DataTable<BacktestSummary>
              dense
              caption="Backtest runs"
              rows={rows}
              rowKey={(r) => r.id}
              empty={<Empty title="No backtests have been run">Nothing is shown in place of results.</Empty>}
              columns={[
                {
                  key: 'id',
                  header: 'Run',
                  cell: (r) => (
                    <button type="button" aria-pressed={selectedId === r.id} onClick={() => setPicked(r.id)} className="num text-accent-400 hover:text-accent-500">
                      {r.id}
                    </button>
                  ),
                },
                { key: 's', header: 'Strategy', cell: (r) => r.strategyId ?? '—' },
                { key: 'sym', header: 'Instruments', cell: (r) => <span className="num">{r.symbols.join(', ') || '—'}</span>, hideBelow: 'sm' },
                { key: 'tf', header: 'TF', cell: (r) => <span className="num">{r.timeframe ?? '—'}</span>, hideBelow: 'md' },
                { key: 'range', header: 'Period', cell: (r) => <span className="num text-[11.5px] text-ink-300">{formatUtc(r.from)} → {formatUtc(r.to)}</span>, hideBelow: 'md' },
                { key: 'st', header: 'Status', cell: (r) => r.status ?? '—' },
              ]}
            />
          )}
        </QueryView>
      </Card>
      {selectedId && (
        <Card id="bt-detail" title={`BACKTEST ${selectedId}`} className="mt-3">
          <QueryView query={detail} what="Backtest detail" endpoint="GET /api/v1/backtests/{id}">
            {(d) => <BacktestBody d={d} />}
          </QueryView>
        </Card>
      )}
    </section>
  );
}

function BacktestBody({ d }: { d: BacktestDetail }) {
  const data = useMemo(() => d.equityCurve.map((p) => ({ t: p.time, equity: p.equity })), [d.equityCurve]);
  return (
    <div className="space-y-4">
      <BacktestMetricsGrid m={d.metrics} />
      {data.length > 1 ? (
        <IndicatorChart ariaLabel="Backtest equity curve" data={data} series={[{ key: 'equity', label: 'Backtest equity', color: '#5b8def' }]} height={180} />
      ) : (
        <p className="text-[12px] text-ink-400">The backend returned no equity curve for this backtest.</p>
      )}
      <p className="text-[11.5px] text-ink-400">{d.trades.length} simulated trades in the result.</p>
      {d.assumptions.length > 0 && (
        <ul className="list-disc pl-4 text-[11.5px] text-ink-400">
          {d.assumptions.map((a) => <li key={a}>{a}</li>)}
        </ul>
      )}
    </div>
  );
}
