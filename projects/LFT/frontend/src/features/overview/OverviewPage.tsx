import { Link } from 'react-router';
import { ArrowUpRight } from 'lucide-react';
import { Card, KeyValue, Metric } from '../../components/ui/Card';
import { PageHeader } from '../../components/ui/PageHeader';
import { TimestampCaveat } from '../../components/ui/Notice';
import { Empty, Freshness, Loading } from '../../components/ui/States';
import { QueryView } from '../../components/ui/QueryView';
import { StatusBadge, Tag, trendTone, volatilityTone } from '../../components/ui/StatusBadge';
import { Watchlist } from '../../components/dashboard/Watchlist';
import { ActivityFeed } from '../../components/dashboard/ActivityFeed';
import { DataTable } from '../../components/tables/DataTable';
import { useMarketStatus, useSystemHealth } from '../../hooks/queries';
import { useBrokerAccount, useBrokerPositions, useCandidates, useExecutionStatus, useKillSwitch, useRiskExposure, useScannerStatus, useStrategies } from '../../hooks/ops';
import { useActivityEvents } from '../../hooks/useActivity';
import { automatedAnalysisStatus, executionStatus, javaStatus, marketDataStatus, mt5Status, operatingMode, pythonStatus, type StatusItem } from '../../domain/status';
import { refreshIntervals } from '../../lib/env';
import { ageOf, formatPrice, formatUtc } from '../../utils/format';
import { directionTone, formatMoney, formatPercent, formatSigned, statusTone, toneOfPnl } from '../../utils/formatOps';
import { ExecutionBanner } from '../trade-operations/ExecutionBanner';
import type { MarketClassificationResponse } from '../../types/api';
import type { CandidateView } from '../../types/ops';

export default function OverviewPage() {
  return (
    <>
      <PageHeader
        title="Overview"
        description="Account, risk, strategy and system state at a glance. A value the backend does not report is shown as unavailable, never estimated."
      />
      <ExecutionBanner className="mb-4" />
      <div className="grid grid-cols-1 gap-4 xl:grid-cols-3">
        <AccountOverview />
        <EngineStatus />
        <RiskOverview />
      </div>
      <div className="mt-4 grid grid-cols-1 gap-4 xl:grid-cols-2">
        <StrategyStatus />
        <RecentDecisions />
      </div>
      <div className="mt-4 grid grid-cols-1 gap-4 2xl:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
        <Card id="watchlist" title="Market overview" subtitle="Instruments monitored by LFT">
          <Watchlist />
        </Card>
        <RecentActivity />
      </div>
      <div className="mt-4">
        <AiActivity />
      </div>
      <TimestampCaveat className="mt-4" />
    </>
  );
}

// ── Account ──────────────────────────────────────────────────────────────────

function AccountOverview() {
  const account = useBrokerAccount();
  const positions = useBrokerPositions();
  const exposure = useRiskExposure();
  return (
    <Card
      id="account"
      title="Account"
      subtitle="GET /api/v1/broker/account"
      actions={
        account.data?.tradeMode ? (
          <Tag tone={account.data.tradeMode === 'DEMO' ? 'info' : 'warn'}>{account.data.tradeMode}</Tag>
        ) : (
          <Tag tone="neutral" title="The backend did not report the account type.">ACCOUNT TYPE: NOT REPORTED</Tag>
        )
      }
    >
      <QueryView query={account} what="Account">
        {(a) => (
          <div className="space-y-3">
            <div className="grid grid-cols-2 gap-x-4 gap-y-3">
              <Metric label="Balance" value={formatMoney(a.balance, a.currency)} />
              <Metric label="Equity" value={formatMoney(a.equity, a.currency)} />
              <Metric label="Free margin" value={formatMoney(a.marginFree, a.currency)} />
              <Metric
                label="Daily P/L"
                value={exposure.data ? formatSigned(exposure.data.dailyPnl) : 'Unavailable'}
                tone={exposure.data ? toneOfPnl(exposure.data.dailyPnl) : 'muted'}
                sub={exposure.data ? undefined : 'from /api/v1/risk/exposure'}
              />
              <Metric label="Open positions" value={positions.data ? positions.data.length : 'Unavailable'} tone={positions.data ? undefined : 'muted'} />
            </div>
            <dl>
              <KeyValue k="Broker server" v={a.server ?? 'Not reported'} mono />
              <KeyValue k="Trading allowed" v={a.tradeAllowed === null ? 'Not reported' : a.tradeAllowed ? 'Yes' : 'No'} />
            </dl>
          </div>
        )}
      </QueryView>
    </Card>
  );
}

// ── Engine / system health ───────────────────────────────────────────────────

function EngineStatus() {
  const health = useSystemHealth();
  const market = useMarketStatus();
  const exec = useExecutionStatus();
  const scanner = useScannerStatus();
  const { latestClassifications } = useActivityEvents();
  const latestCandle = latestClassifications.map((c) => c.candleTime).sort().at(-1);
  const mode = operatingMode(exec.data ? { executionEnabled: exec.data.enabled === true } : undefined);

  const scannerItem: StatusItem = scanner.data
    ? scanner.data.running
      ? { status: 'RUNNING', detail: 'A scan is running.' }
      : scanner.data.enabled === false
        ? { status: 'DISABLED', detail: 'Scanner is disabled.' }
        : scanner.data.lastError
          ? { status: 'WARNING', detail: scanner.data.lastError }
          : { status: 'RUNNING', detail: 'Scanner is idle between runs.' }
    : { status: 'UNKNOWN', detail: scanner.isPending ? 'Checking…' : 'Scanner status not available.' };

  const rows = [
    { k: 'Scanner', s: scannerItem },
    { k: 'Automated analysis', s: automatedAnalysisStatus() },
    { k: 'Trade execution', s: executionStatus(exec.data ? { executionEnabled: exec.data.enabled === true } : undefined) },
    { k: 'MT5 connection', s: mt5Status(market) },
    { k: 'Python analysis service', s: pythonStatus(market) },
    { k: 'Java backend', s: javaStatus(health) },
    { k: 'Market data', s: marketDataStatus(market) },
  ];

  return (
    <Card
      id="engine"
      title="System health"
      subtitle={mode.detail}
      actions={<Freshness updatedAt={market.dataUpdatedAt} isError={market.isError} isFetching={market.isFetching} staleAfterMs={refreshIntervals.marketStatus * 3} />}
    >
      <dl>
        {rows.map((r) => (
          <div key={r.k} className="flex items-center justify-between gap-3 border-b border-ink-750 py-1.5 last:border-0" title={r.s.detail}>
            <dt className="text-[12px] text-ink-300">{r.k}</dt>
            <dd>
              <StatusBadge status={r.s.status} label={r.k} />
            </dd>
          </div>
        ))}
        <KeyValue k="Last market data update" v={market.data?.lastSyncedAt ? `${formatUtc(market.data.lastSyncedAt)} · ${ageOf(market.data.lastSyncedAt)} ago` : '—'} mono />
        <KeyValue k="Latest analysed candle" v={latestCandle ? formatUtc(latestCandle) : '—'} mono />
        <KeyValue k="Operating mode" v={<span className="font-semibold tracking-wide text-ink-100">{mode.label}</span>} />
      </dl>
    </Card>
  );
}

// ── Risk ─────────────────────────────────────────────────────────────────────

function RiskOverview() {
  const exposure = useRiskExposure();
  const kill = useKillSwitch();
  return (
    <Card
      id="risk"
      title="Risk"
      subtitle="Open risk and limits"
      actions={
        kill.data?.engaged === null || !kill.data ? (
          <Tag tone="neutral">KILL SWITCH: NOT REPORTED</Tag>
        ) : (
          <Tag tone={kill.data.engaged ? 'down' : 'up'}>KILL SWITCH {kill.data.engaged ? 'ENGAGED' : 'RELEASED'}</Tag>
        )
      }
    >
      <QueryView query={exposure} what="Risk exposure" endpoint="GET /api/v1/risk/exposure">
        {(e) => (
          <dl>
            <KeyValue k="Open risk" v={`${formatMoney(e.openRiskAmount, e.currency)} (${formatPercent(e.openRiskPercent)})`} mono />
            <KeyValue k="Aggregate open risk limit" v={formatPercent(e.maxAggregateOpenRiskPercent)} mono />
            <KeyValue k="Open positions" v={`${e.openPositions ?? '—'} / ${e.maxOpenPositions ?? '—'}`} mono />
            <KeyValue k="Daily P/L" v={formatSigned(e.dailyPnl)} mono />
            <KeyValue k="Daily loss limit" v={formatPercent(e.dailyLossLimitPercent)} mono />
          </dl>
        )}
      </QueryView>
      <p className="mt-2 text-[11px] text-ink-500">
        <Link to="/risk" className="text-accent-400 hover:text-accent-500">Open Risk Centre</Link>
      </p>
    </Card>
  );
}

// ── Strategy status ──────────────────────────────────────────────────────────

function StrategyStatus() {
  const strategies = useStrategies();
  const scanner = useScannerStatus();
  return (
    <Card id="strategy" title="Strategy status" subtitle="GET /api/v1/strategies" actions={<Link to="/strategies" className="inline-flex items-center gap-1 text-[11.5px] text-accent-400 hover:text-accent-500">Strategy Intelligence <ArrowUpRight aria-hidden className="size-3" /></Link>}>
      <QueryView query={strategies} what="Strategies" endpoint="GET /api/v1/strategies">
        {(rows) =>
          rows.length === 0 ? (
            <Empty title="No strategy registered" />
          ) : (
            <ul className="space-y-3">
              {rows.map((s) => (
                <li key={s.id}>
                  <p className="text-[12.5px] font-semibold text-ink-100">{s.name} <span className="num text-[11px] text-ink-400">v{s.version}</span></p>
                  <p className="num text-[11.5px] text-ink-300">
                    Last scan {s.lastAnalysisAt ? `${formatUtc(s.lastAnalysisAt, true)} · ${ageOf(s.lastAnalysisAt)} ago` : 'none since backend start'}
                  </p>
                  <p className="mt-1 flex flex-wrap gap-1.5">
                    {Object.entries(s.lastStatusCounts ?? {}).length === 0 ? (
                      <span className="text-[11.5px] text-ink-500">No scan counts</span>
                    ) : (
                      Object.entries(s.lastStatusCounts).map(([k, v]) => <Tag key={k} tone={statusTone(k)}>{k} {v}</Tag>)
                    )}
                  </p>
                </li>
              ))}
            </ul>
          )
        }
      </QueryView>
      <p className="mt-3 text-[11.5px] text-ink-400">
        Scanner last success: {scanner.data?.lastSuccessAt ? `${formatUtc(scanner.data.lastSuccessAt, true)} (${ageOf(scanner.data.lastSuccessAt)} ago)` : scanner.isError ? 'not available' : 'none reported'}
      </p>
    </Card>
  );
}

function RecentDecisions() {
  const q = useCandidates('', 8);
  return (
    <Card id="decisions" title="Recent decisions" subtitle="Latest candidates · GET /api/v1/candidates" actions={<Link to="/trades" className="inline-flex items-center gap-1 text-[11.5px] text-accent-400 hover:text-accent-500">Trade Operations <ArrowUpRight aria-hidden className="size-3" /></Link>}>
      <QueryView query={q} what="Candidates" endpoint="GET /api/v1/candidates?limit">
        {(rows) => (
          <DataTable<CandidateView>
            dense
            caption="Recent candidates"
            rows={rows.slice(0, 8)}
            rowKey={(r) => r.id}
            empty={<Empty title="No candidates yet">The scanner has not stored any candidate.</Empty>}
            columns={[
              { key: 's', header: 'Instrument', cell: (r) => <span className="num font-semibold">{r.symbol ?? '—'}</span> },
              { key: 'd', header: 'Side', cell: (r) => <Tag tone={directionTone(r.direction)}>{r.direction ?? '—'}</Tag> },
              { key: 'st', header: 'State', cell: (r) => <Tag tone={statusTone(r.status)}>{r.status}</Tag> },
              { key: 'e', header: 'Entry', align: 'right', cell: (r) => <span className="num">{formatPrice(r.entry)}</span>, hideBelow: 'sm' },
              { key: 't', header: 'Created', align: 'right', cell: (r) => <span className="num text-[11.5px] text-ink-400">{formatUtc(r.createdAt)}</span> },
            ]}
          />
        )}
      </QueryView>
    </Card>
  );
}

// ── Recent activity ──────────────────────────────────────────────────────────

function RecentActivity() {
  const { events, isPending } = useActivityEvents();
  return (
    <Card
      id="activity"
      title="Recent activity"
      subtitle="Derived from backfill jobs, sync records, analysis results and observed service changes"
      actions={
        <Link to="/audit" className="inline-flex items-center gap-1 text-[11.5px] text-accent-400 hover:text-accent-500">
          Audit <ArrowUpRight aria-hidden className="size-3" />
        </Link>
      }
    >
      {isPending ? <Loading /> : <ActivityFeed events={events} limit={10} />}
    </Card>
  );
}

// ── Analysis output ──────────────────────────────────────────────────────────

function AiActivity() {
  const { latestClassifications, isPending } = useActivityEvents();
  const rows = [...latestClassifications].sort((a, b) => b.candleTime.localeCompare(a.candleTime)).slice(0, 8);
  return (
    <Card id="ai" title="Active instruments" subtitle="Latest analysis output per instrument (H1)">
      {isPending ? (
        <Loading />
      ) : (
        <DataTable<MarketClassificationResponse>
          caption="Latest analysis results"
          dense
          rows={rows}
          rowKey={(r) => r.id}
          empty={<Empty title="No analysis results">No instrument has stored H1 classifications yet.</Empty>}
          columns={[
            { key: 's', header: 'Instrument', cell: (r) => <span className="num font-semibold">{r.symbol}</span> },
            { key: 'tf', header: 'TF', cell: (r) => <span className="num text-ink-300">{r.timeframe}</span> },
            { key: 'd', header: 'Direction', cell: (r) => <Tag tone={trendTone(r.trendDirection)}>{r.trendDirection}</Tag> },
            { key: 'st', header: 'Strength', cell: (r) => r.trendStrength, hideBelow: 'sm' },
            { key: 'v', header: 'Volatility', cell: (r) => <Tag tone={volatilityTone(r.volatilityRegime)}>{r.volatilityRegime}</Tag>, hideBelow: 'sm' },
            { key: 't', header: 'Analysed candle', align: 'right', cell: (r) => <span className="num text-[11.5px] text-ink-400">{formatUtc(r.candleTime)}</span> },
          ]}
        />
      )}
    </Card>
  );
}
