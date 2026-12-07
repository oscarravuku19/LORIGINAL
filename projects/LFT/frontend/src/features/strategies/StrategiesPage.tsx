import { Fragment, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { Card, KeyValue } from '../../components/ui/Card';
import { PageHeader } from '../../components/ui/PageHeader';
import { Notice } from '../../components/ui/Notice';
import { Select } from '../../components/ui/Controls';
import { Empty, Freshness } from '../../components/ui/States';
import { QueryView } from '../../components/ui/QueryView';
import { ActionButton, ConfirmDialog } from '../../components/ui/ConfirmDialog';
import { Tag, trendTone } from '../../components/ui/StatusBadge';
import { DataTable } from '../../components/tables/DataTable';
import { opsKeys, useLatestScan, useScannerRuns, useScannerStatus, useStrategies } from '../../hooks/ops';
import { isNotAvailable } from '../../lib/tolerant';
import { scanStrategy } from '../../services/strategy';
import { runScanner } from '../../services/candidates';
import { formatUtc } from '../../utils/format';
import { directionTone, statusTone } from '../../utils/formatOps';
import type { DataQuality, ScanReport, StrategyDecision, StrategyInfo } from '../../types/strategy';
import type { ScannerRunView } from '../../types/ops';
import { BacktestSection } from '../performance/BacktestSection';

/** Worst data-quality entry across timeframes (anything not VALID wins). */
export function worstQuality(d: StrategyDecision): { status: string; detail: string } {
  const entries = Object.entries(d.dataQuality ?? {}) as Array<[string, DataQuality]>;
  if (entries.length === 0) return { status: 'UNKNOWN', detail: 'No data-quality report' };
  const bad = entries.find(([, q]) => q.status !== 'VALID');
  const [tf, q] = bad ?? entries[0]!;
  return { status: q.status, detail: `${tf}: ${q.reasons.join('; ') || q.status}` };
}

export default function StrategiesPage() {
  const strategies = useStrategies();
  const [picked, setPicked] = useState<string | null>(null);
  const [dialog, setDialog] = useState<'scan' | 'scanner' | null>(null);
  const qc = useQueryClient();
  const list = strategies.data ?? [];
  const current: StrategyInfo | undefined = list.find((s) => s.id === picked) ?? list[0];

  return (
    <>
      <PageHeader
        title="Strategy Intelligence"
        description="What each strategy decided for each instrument, every check behind the decision, and how strategies performed in backtests. Candidates are analysis output, not orders."
        actions={
          <>
            <ActionButton disabled={!current} onClick={() => setDialog('scan')}>Run analysis scan…</ActionButton>
            <ActionButton onClick={() => setDialog('scanner')}>Run scanner…</ActionButton>
          </>
        }
      />
      <Notice tone="safety" title="Analysis only">
        A scan never places an order. The analysis scan computes decisions in memory. The scanner also stores candidates for the risk gateway.
      </Notice>

      <div className="mt-4 space-y-4">
        <Card id="strategies" title="Strategies" subtitle="GET /api/v1/strategies">
          <QueryView query={strategies} what="Strategies" endpoint="GET /api/v1/strategies">
            {(rows) =>
              rows.length === 0 ? (
                <Empty title="No strategy is registered" />
              ) : (
                <div className="space-y-3">
                  {rows.length > 1 && (
                    <Select label="Strategy" value={current?.id ?? ''} onChange={setPicked} options={rows.map((s) => ({ value: s.id, label: `${s.name} v${s.version}` }))} />
                  )}
                  {current && <StrategyInfoPanel s={current} />}
                </div>
              )
            }
          </QueryView>
        </Card>

        {current && <ScanResults strategy={current} />}
        <ScannerCard />
        <BacktestSection title="Historical strategy performance (backtests)" />
      </div>

      <ConfirmDialog
        open={dialog === 'scan'}
        title="Run an analysis scan?"
        description={<>Evaluates {current?.name} for its default symbols using live market data. Nothing is stored and no order is placed. It can take up to two minutes.</>}
        confirmLabel="Run scan"
        onConfirm={async () => {
          if (!current) return;
          const report = await scanStrategy(current.id);
          if (report) qc.setQueryData(opsKeys.latestScan(current.id), report);
          return `Scan finished: ${report?.results.length ?? 0} instruments evaluated, ${report?.candidates.length ?? 0} candidates.`;
        }}
        onClose={() => setDialog(null)}
      />
      <ConfirmDialog
        open={dialog === 'scanner'}
        title="Run the scanner now?"
        description="Runs every enabled strategy and stores new candidates in the database. Candidates are not orders, and execution stays disabled unless the backend says otherwise."
        confirmLabel="Run scanner"
        onConfirm={async () => (await runScanner()).message}
        onClose={() => {
          setDialog(null);
          void qc.invalidateQueries({ queryKey: ['scanner'] });
          void qc.invalidateQueries({ queryKey: ['candidates'] });
        }}
      />
    </>
  );
}

function StrategyInfoPanel({ s }: { s: StrategyInfo }) {
  const params = Object.entries(s.parameters ?? {});
  return (
    <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
      <div>
        <p className="mb-2 text-[12.5px] text-ink-300">{s.description}</p>
        <dl>
          <KeyValue k="Id / version" v={`${s.id} / ${s.version}`} mono />
          <KeyValue k="Signal timeframe" v={s.signalTimeframe} mono />
          <KeyValue k="Default symbols" v={s.defaultSymbols.join(', ') || '—'} mono />
          <KeyValue k="Last analysis" v={formatUtc(s.lastAnalysisAt, true)} mono />
          <KeyValue k="Execution" v={<Tag tone="neutral">{s.executionEnabled ? 'ENABLED' : 'NOT AVAILABLE FROM STRATEGY'}</Tag>} />
        </dl>
        {s.requirements?.length > 0 && (
          <p className="mt-2 text-[11.5px] text-ink-400">
            Data: {s.requirements.map((r) => `${r.timeframe} (${r.minBars}+ bars)`).join(', ')}
          </p>
        )}
      </div>
      <div>
        <h3 className="label-caps mb-1">Parameters</h3>
        {params.length === 0 ? (
          <p className="text-[12px] text-ink-400">The backend reported no parameters.</p>
        ) : (
          <dl>{params.map(([k, v]) => <KeyValue key={k} k={k} v={typeof v === 'object' ? JSON.stringify(v) : String(v)} mono />)}</dl>
        )}
      </div>
    </div>
  );
}

function ScanResults({ strategy }: { strategy: StrategyInfo }) {
  const q = useLatestScan(strategy.id);
  const none = q.isError && isNotAvailable(q.error);
  return (
    <Card
      id="scan"
      title="Latest scan"
      subtitle={`GET /api/v1/strategies/${strategy.id}/scan/latest · held in memory by the backend`}
      actions={<Freshness updatedAt={q.dataUpdatedAt} isError={q.isError && !none} isFetching={q.isFetching} staleAfterMs={120_000} />}
    >
      {none ? (
        <Empty title="No scan since the backend started">Run an analysis scan to see per-instrument decisions.</Empty>
      ) : (
        <QueryView query={q} what="Latest scan">
          {(r) => (r ? <ScanTable report={r} /> : <Empty title="The backend returned no scan" />)}
        </QueryView>
      )}
    </Card>
  );
}

function ScanTable({ report }: { report: ScanReport }) {
  const [open, setOpen] = useState<string | null>(null);
  const counts = Object.entries(report.statusCounts ?? {});
  return (
    <div className="space-y-3">
      <p className="text-[12px] text-ink-300">
        Scanned {formatUtc(report.completedAt, true)} · {report.results.length} instruments ·{' '}
        {counts.map(([k, v]) => `${v} ${k}`).join(' · ') || 'no status counts'}
      </p>
      {report.candidates.length > 0 && (
        <div>
          <h3 className="label-caps mb-1">Candidates</h3>
          <ul className="flex flex-wrap gap-2">
            {report.candidates.map((c) => (
              <li key={c.symbol} className="rounded-sm border border-up-500/40 bg-up-500/5 px-2 py-1 text-[12px]">
                <span className="num font-semibold">{c.symbol}</span> <Tag tone={directionTone(c.direction)}>{c.direction}</Tag>{' '}
                <span className="num text-ink-300">R:R {c.riskReward?.toFixed(2) ?? '—'}</span>
              </li>
            ))}
          </ul>
        </div>
      )}
      <DataTable<StrategyDecision>
        dense
        caption="Per-instrument scan results"
        rows={report.results}
        rowKey={(r) => r.symbol}
        empty={<Empty title="The scan returned no instruments" />}
        columns={[
          {
            key: 'sym',
            header: 'Instrument',
            cell: (r) => (
              <button type="button" aria-expanded={open === r.symbol} aria-label={`Details for ${r.symbol}`} onClick={() => setOpen(open === r.symbol ? null : r.symbol)} className="num font-semibold text-accent-400 hover:text-accent-500">
                {r.symbol}
              </button>
            ),
          },
          { key: 'st', header: 'Status', cell: (r) => <Tag tone={statusTone(r.status)}>{r.status}</Tag> },
          { key: 'dir', header: 'Side', cell: (r) => <Tag tone={directionTone(r.direction)}>{r.direction}</Tag> },
          { key: 'trend', header: 'Trend', cell: (r) => <Tag tone={trendTone(r.trend)}>{r.trend}</Tag>, hideBelow: 'sm' },
          {
            key: 'dq',
            header: 'Data quality',
            cell: (r) => {
              const w = worstQuality(r);
              return <span title={w.detail}><Tag tone={statusTone(w.status)}>{w.status}</Tag></span>;
            },
            hideBelow: 'sm',
          },
          { key: 'chk', header: 'Checks', align: 'right', cell: (r) => <span className="num">{r.checks.filter((c) => c.passed).length}/{r.checks.length}</span>, hideBelow: 'md' },
          { key: 'why', header: 'Reason', cell: (r) => <span className="block max-w-xs truncate text-[11.5px] text-ink-300" title={r.reasons.join('; ')}>{r.reasons[0] ?? '—'}</span>, hideBelow: 'md' },
        ]}
      />
      {open && <DecisionDetail d={report.results.find((r) => r.symbol === open)} />}
    </div>
  );
}

function DecisionDetail({ d }: { d: StrategyDecision | undefined }) {
  if (!d) return null;
  return (
    <section aria-label={`${d.symbol} decision detail`} className="rounded-sm border border-ink-700 bg-ink-900/50 p-3">
      <h3 className="mb-1 text-[13px] font-semibold text-ink-100">
        {d.symbol} · {d.status} · evaluated {formatUtc(d.evaluatedAt, true)}
      </h3>
      {d.reasons.length > 0 && (
        <ul className="mb-2 list-disc pl-4 text-[12px] text-ink-200">
          {d.reasons.map((r) => <li key={r}>{r}</li>)}
        </ul>
      )}
      <h4 className="label-caps mb-1">Checks</h4>
      <ul className="space-y-1">
        {d.checks.map((c) => (
          <li key={c.name} className="flex flex-wrap items-baseline gap-2 text-[12px]">
            <Tag tone={c.passed ? 'up' : 'down'}>{c.passed ? 'PASS' : 'FAIL'}</Tag>
            <span className="text-ink-100">{c.name}</span>
            <span className="text-ink-400">{c.detail}</span>
          </li>
        ))}
      </ul>
      <h4 className="label-caps mb-1 mt-3">Data quality</h4>
      <dl>
        {Object.entries(d.dataQuality ?? {}).map(([tf, q]) => (
          <Fragment key={tf}>
            <KeyValue k={tf} v={`${q.status} · ${q.completedBars} completed bars${q.reasons.length ? ` · ${q.reasons.join('; ')}` : ''}`} />
          </Fragment>
        ))}
      </dl>
      {d.status === 'CANDIDATE' && (
        <dl className="mt-2">
          <KeyValue k="Entry reference" v={String(d.entryReference ?? '—')} mono />
          <KeyValue k="Stop-loss" v={String(d.stopLoss ?? '—')} mono />
          <KeyValue k="Take-profit" v={String(d.takeProfit ?? '—')} mono />
        </dl>
      )}
    </section>
  );
}

function ScannerCard() {
  const status = useScannerStatus();
  const runs = useScannerRuns(10);
  return (
    <Card id="scanner" title="Scanner" subtitle="GET /api/v1/scanner/status and /runs">
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-[minmax(0,1fr)_minmax(0,2fr)]">
        <QueryView query={status} what="Scanner status" endpoint="GET /api/v1/scanner/status">
          {(s) => (
            <dl>
              <KeyValue k="Enabled" v={s.enabled === null ? '—' : s.enabled ? 'Yes' : 'No'} />
              <KeyValue k="Running now" v={s.running === null ? '—' : s.running ? 'Yes' : 'No'} />
              <KeyValue k="Interval" v={s.intervalSeconds === null ? '—' : `${s.intervalSeconds} s`} mono />
              <KeyValue k="Last run" v={formatUtc(s.lastRunAt, true)} mono />
              <KeyValue k="Last success" v={formatUtc(s.lastSuccessAt, true)} mono />
              <KeyValue k="Next run" v={formatUtc(s.nextRunAt, true)} mono />
              {s.lastError && <KeyValue k="Last error" v={<span className="text-down-400">{s.lastError}</span>} />}
            </dl>
          )}
        </QueryView>
        <QueryView query={runs} what="Scanner runs" endpoint="GET /api/v1/scanner/runs?limit">
          {(rows) => (
            <DataTable<ScannerRunView>
              dense
              caption="Scanner runs"
              rows={rows}
              rowKey={(r) => r.id}
              empty={<Empty title="No scanner runs recorded" />}
              columns={[
                { key: 's', header: 'Started', cell: (r) => <span className="num text-[11.5px]">{formatUtc(r.startedAt, true)}</span> },
                { key: 'st', header: 'Status', cell: (r) => <Tag tone={statusTone(r.status)}>{r.status ?? '—'}</Tag> },
                { key: 'n', header: 'Instruments', align: 'right', cell: (r) => <span className="num">{r.symbols ?? '—'}</span> },
                { key: 'c', header: 'Candidates', align: 'right', cell: (r) => <span className="num">{r.candidates ?? '—'}</span> },
                { key: 'e', header: 'Error', cell: (r) => <span className="text-down-400">{r.error ?? ''}</span> },
              ]}
            />
          )}
        </QueryView>
      </div>
    </Card>
  );
}
