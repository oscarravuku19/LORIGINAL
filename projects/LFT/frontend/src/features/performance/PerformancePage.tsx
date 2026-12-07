import { useMemo, useState } from 'react';
import { Card, Metric } from '../../components/ui/Card';
import { PageHeader } from '../../components/ui/PageHeader';
import { Segmented } from '../../components/ui/Controls';
import { Empty } from '../../components/ui/States';
import { QueryView } from '../../components/ui/QueryView';
import { Tag } from '../../components/ui/StatusBadge';
import { DataTable } from '../../components/tables/DataTable';
import { IndicatorChart } from '../../components/charts/IndicatorChart';
import { useBrokerDeals, useCandidates } from '../../hooks/ops';
import { closedTradesFromDeals, computeStats, groupStats, type PerfStats } from '../../domain/performance';
import { formatFraction, formatMoney, toneOfPnl } from '../../utils/formatOps';
import type { BrokerDealView } from '../../types/ops';
import { BacktestSection } from './BacktestSection';

type Range = '30' | '90' | '365';
const DAY_MS = 86_400_000;

export default function PerformancePage() {
  return (
    <>
      <PageHeader
        title="Performance"
        description="Backtest and demo results are shown in separate sections and are never combined. Demo figures come only from real broker deals."
      />
      <div className="space-y-6">
        <BacktestSection title="Backtest performance (simulated)" />
        <DemoSection />
      </div>
    </>
  );
}

function DemoSection() {
  const [range, setRange] = useState<Range>('90');
  const [{ now }] = useState(() => ({ now: Date.now() }));
  const from = useMemo(() => new Date(now - Number(range) * DAY_MS).toISOString(), [now, range]);
  const to = useMemo(() => new Date(now + DAY_MS).toISOString(), [now]);
  const deals = useBrokerDeals(from, to);
  const cands = useCandidates('', 200);

  const strategyByPosition = useMemo(() => {
    const m = new Map<number, string>();
    for (const c of cands.data ?? []) if (c.positionTicket !== null && c.strategyId) m.set(c.positionTicket, c.strategyId);
    return m;
  }, [cands.data]);

  return (
    <section aria-label="Demo account performance" className="rounded-md border border-warn-500/30 bg-warn-500/5 p-3">
      <div className="mb-2 flex flex-wrap items-center gap-2">
        <Tag tone="warn">DEMO</Tag>
        <h2 className="text-[13px] font-semibold text-ink-100">Demo account performance (real broker deals)</h2>
        <Segmented
          label="Window"
          value={range}
          onChange={setRange}
          options={[
            { value: '30', label: '30 d' },
            { value: '90', label: '90 d' },
            { value: '365', label: '1 y' },
          ]}
        />
      </div>
      <QueryView query={deals} what="Broker deals" endpoint="GET /api/v1/broker/deals?from&to">
        {(rows) => <DemoBody deals={rows} strategyByPosition={strategyByPosition} attributionKnown={!!cands.data} />}
      </QueryView>
    </section>
  );
}

function DemoBody({ deals, strategyByPosition, attributionKnown }: { deals: BrokerDealView[]; strategyByPosition: Map<number, string>; attributionKnown: boolean }) {
  const trades = useMemo(() => closedTradesFromDeals(deals, strategyByPosition), [deals, strategyByPosition]);
  const stats = useMemo(() => computeStats(trades), [trades]);
  const byInstrument = useMemo(() => groupStats(trades, (t) => t.symbol), [trades]);
  const byStrategy = useMemo(() => groupStats(trades, (t) => t.strategyId), [trades]);
  const curve = useMemo(() => stats.curve.map((p) => ({ t: new Date(p.time * 1000).toISOString(), equity: p.equity, drawdown: p.drawdown })), [stats.curve]);

  if (trades.length === 0) {
    return (
      <Empty title="No demo trades in this window">
        The broker reports no closed positions for this period, so no demo performance is shown. Nothing is estimated or simulated here.
      </Empty>
    );
  }
  return (
    <div className="space-y-4">
      <StatsGrid s={stats} />
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card id="demo-eq" title="Realised P/L curve" subtitle="Cumulative net P/L of closed positions · broker server time">
          <IndicatorChart ariaLabel="Demo realised P/L curve" data={curve} series={[{ key: 'equity', label: 'Realised P/L', color: '#3fb27f' }]} height={170} />
        </Card>
        <Card id="demo-dd" title="Drawdown" subtitle="Distance below the running peak of realised P/L">
          <IndicatorChart ariaLabel="Demo drawdown" data={curve} series={[{ key: 'drawdown', label: 'Drawdown', color: '#e05561' }]} height={170} />
        </Card>
      </div>
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card id="demo-inst" title="By instrument">
          <GroupTable caption="Demo performance by instrument" rows={byInstrument} />
        </Card>
        <Card id="demo-strat" title="By strategy">
          {byStrategy.length > 0 ? (
            <GroupTable caption="Demo performance by strategy" rows={byStrategy} />
          ) : (
            <Empty title="Strategy attribution not available">
              {attributionKnown
                ? 'No closed position could be matched to a candidate (needs the candidate position ticket).'
                : 'The candidates endpoint is not available, so deals cannot be attributed to a strategy.'}
            </Empty>
          )}
        </Card>
      </div>
      <p className="text-[11px] text-ink-500">
        P/L = profit + commission + swap + fee of each position's deals inside the window, in account currency. A position opened before the window omits its
        opening commission. The curve is realised P/L, not account equity history.
      </p>
    </div>
  );
}

function StatsGrid({ s }: { s: PerfStats }) {
  return (
    <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
      <Metric label="Closed trades" value={s.trades} sub={`${s.wins} wins · ${s.losses} losses`} />
      <Metric label="Win rate" value={formatFraction(s.winRate)} />
      <Metric label="Profit factor" value={s.profitFactor === null ? 'n/a' : s.profitFactor.toFixed(2)} sub={s.profitFactor === null ? 'no losing trades' : undefined} />
      <Metric label="Net P/L" value={formatMoney(s.netProfit)} tone={toneOfPnl(s.netProfit)} />
      <Metric label="Average win" value={formatMoney(s.averageWin)} />
      <Metric label="Average loss" value={formatMoney(s.averageLoss)} />
      <Metric label="Expectancy" value={formatMoney(s.expectancy)} />
      <Metric label="Max drawdown" value={formatMoney(s.maxDrawdown)} />
    </div>
  );
}

function GroupTable({ caption, rows }: { caption: string; rows: Array<{ key: string; stats: PerfStats }> }) {
  return (
    <DataTable<{ key: string; stats: PerfStats }>
      dense
      caption={caption}
      rows={rows}
      rowKey={(r) => r.key}
      columns={[
        { key: 'k', header: 'Name', cell: (r) => <span className="num font-semibold">{r.key}</span> },
        { key: 'n', header: 'Trades', align: 'right', cell: (r) => <span className="num">{r.stats.trades}</span> },
        { key: 'w', header: 'Win rate', align: 'right', cell: (r) => <span className="num">{formatFraction(r.stats.winRate)}</span> },
        { key: 'pf', header: 'PF', align: 'right', cell: (r) => <span className="num">{r.stats.profitFactor === null ? 'n/a' : r.stats.profitFactor.toFixed(2)}</span> },
        { key: 'net', header: 'Net', align: 'right', cell: (r) => <span className="num">{formatMoney(r.stats.netProfit)}</span> },
      ]}
    />
  );
}
