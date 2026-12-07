import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { Card, KeyValue, Metric } from '../../components/ui/Card';
import { PageHeader } from '../../components/ui/PageHeader';
import { Empty, Freshness } from '../../components/ui/States';
import { QueryView } from '../../components/ui/QueryView';
import { ActionButton, ConfirmDialog } from '../../components/ui/ConfirmDialog';
import { Tag } from '../../components/ui/StatusBadge';
import { DataTable } from '../../components/tables/DataTable';
import { useKillSwitch, useRiskConfig, useRiskDecisions, useRiskExposure } from '../../hooks/ops';
import { setKillSwitch } from '../../services/risk';
import { formatUtc } from '../../utils/format';
import { formatFraction, formatMoney, formatPercent, formatSigned, statusTone, toneOfPnl } from '../../utils/formatOps';
import type { ExposureLine, KillSwitchView, RiskDecisionView, RiskExposureView } from '../../types/ops';

const LABELS: Record<string, string> = {
  riskPerTradePercent: 'Risk per trade (%)',
  dailyLossLimitPercent: 'Daily loss limit (%)',
  maxOpenPositions: 'Max open positions',
  maxAggregateOpenRiskPercent: 'Max aggregate open risk (%)',
  maxPositionsPerInstrument: 'Max positions per instrument',
  minRewardRisk: 'Minimum reward:risk',
  maxCurrencyOpenRiskPercent: 'Max open risk per currency (%)',
  maxFloatingDrawdownPercent: 'Max floating drawdown (%)',
  maxPeakDrawdownPercent: 'Max peak drawdown (%)',
  maxSpreadFractionOfStop: 'Max spread as fraction of stop',
  maxEntryDeviationFractionOfStop: 'Max entry deviation as fraction of stop',
  blockedSessionsUtc: 'Blocked sessions (UTC)',
  weekendBlockEnabled: 'Weekend block',
  allowedAccountCurrencies: 'Allowed account currencies',
  requireDemoAccount: 'Require demo account',
};

function show(v: unknown): string {
  if (v === null || v === undefined) return '—';
  if (Array.isArray(v)) return v.length ? v.map(String).join(', ') : 'none';
  if (typeof v === 'boolean') return v ? 'Yes' : 'No';
  if (typeof v === 'object') return JSON.stringify(v);
  return String(v);
}

export default function RiskCentrePage() {
  return (
    <>
      <PageHeader
        title="Risk Centre"
        description="Configured risk limits, live exposure, the kill switch and every risk gateway decision. Limits are read-only here; only the kill switch can be changed, with a reason."
      />
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <KillSwitchCard />
        <ConfigCard />
      </div>
      <ExposureSection />
      <DecisionsCard />
    </>
  );
}

function KillSwitchCard() {
  const q = useKillSwitch();
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  return (
    <Card id="ks" title="Kill switch" subtitle="Blocks every new order while engaged" actions={<Freshness updatedAt={q.dataUpdatedAt} isError={q.isError} isFetching={q.isFetching} staleAfterMs={60_000} />}>
      <QueryView query={q} what="Kill switch" endpoint="GET /api/v1/risk/kill-switch">
        {(k: KillSwitchView) => {
          const engaged = k.engaged === true;
          return (
            <div className="space-y-3">
              <p className="flex items-center gap-2 text-[14px] font-bold">
                {k.engaged === null ? <Tag tone="neutral">NOT REPORTED</Tag> : <Tag tone={engaged ? 'down' : 'up'}>{engaged ? 'ENGAGED' : 'RELEASED'}</Tag>}
              </p>
              <dl>
                <KeyValue k="Reason" v={k.reason ?? '—'} />
                <KeyValue k="Changed by" v={k.actor ?? '—'} />
                <KeyValue k="Changed at" v={formatUtc(k.changedAt, true)} mono />
              </dl>
              {k.engaged !== null && (
                <ActionButton danger={!engaged} onClick={() => setOpen(true)}>
                  {engaged ? 'Release kill switch…' : 'Engage kill switch…'}
                </ActionButton>
              )}
              <ConfirmDialog
                open={open}
                title={engaged ? 'Release the kill switch?' : 'Engage the kill switch?'}
                description={engaged ? 'New orders may be accepted again once all other guards pass.' : 'All new orders will be blocked until the switch is released.'}
                confirmLabel={engaged ? 'Release' : 'Engage'}
                danger={!engaged}
                requireReason
                onConfirm={async (reason) => (await setKillSwitch(!engaged, reason)).message}
                onClose={() => {
                  setOpen(false);
                  void qc.invalidateQueries({ queryKey: ['risk'] });
                  void qc.invalidateQueries({ queryKey: ['execution'] });
                }}
              />
            </div>
          );
        }}
      </QueryView>
    </Card>
  );
}

function ConfigCard() {
  const q = useRiskConfig();
  return (
    <Card id="cfg" title="Risk configuration" subtitle="GET /api/v1/risk/config · read-only">
      <QueryView query={q} what="Risk configuration" endpoint="GET /api/v1/risk/config">
        {(cfg) =>
          cfg.entries.length === 0 ? (
            <Empty title="No configuration reported" />
          ) : (
            <dl>
              {cfg.entries.map((e) => (
                <KeyValue key={e.key} k={LABELS[e.key] ?? e.key} v={show(e.value)} mono />
              ))}
            </dl>
          )
        }
      </QueryView>
    </Card>
  );
}

function Bar({ fraction, label }: { fraction: number | null; label: string }) {
  if (fraction === null) return <span className="text-[11.5px] text-ink-500">limit usage not reported</span>;
  const pct = Math.max(0, Math.min(1, fraction)) * 100;
  const hot = fraction >= 0.8;
  return (
    <div role="progressbar" aria-label={label} aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(pct)} className="h-1.5 w-full rounded-full bg-ink-700">
      <div className={`h-1.5 rounded-full ${hot ? 'bg-down-500' : 'bg-accent-500'}`} style={{ width: `${pct}%` }} />
    </div>
  );
}

function ExposureSection() {
  const q = useRiskExposure();
  return (
    <div className="mt-4 space-y-4">
      <Card id="exp" title="Exposure and limits used" subtitle="GET /api/v1/risk/exposure" actions={<Freshness updatedAt={q.dataUpdatedAt} isError={q.isError} isFetching={q.isFetching} staleAfterMs={60_000} />}>
        <QueryView query={q} what="Risk exposure" endpoint="GET /api/v1/risk/exposure">
          {(e: RiskExposureView) => (
            <div className="space-y-4">
              <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
                <Metric label="Open risk" value={formatMoney(e.openRiskAmount, e.currency)} sub={`${formatPercent(e.openRiskPercent)} of ${formatPercent(e.maxAggregateOpenRiskPercent)} max`} />
                <Metric label="Open positions" value={`${e.openPositions ?? '—'} / ${e.maxOpenPositions ?? '—'}`} sub="current / limit" />
                <Metric label="Daily P/L" value={formatSigned(e.dailyPnl)} tone={toneOfPnl(e.dailyPnl)} sub={`limit ${formatPercent(e.dailyLossLimitPercent)}`} />
                <Metric label="Daily loss used" value={formatFraction(e.dailyLossUsed)} tone={e.dailyLossUsed !== null && e.dailyLossUsed >= 0.8 ? 'down' : undefined} />
              </div>
              <div>
                <p className="mb-1 text-[11.5px] text-ink-400">Daily loss versus limit</p>
                <Bar fraction={e.dailyLossUsed} label="Daily loss used" />
              </div>
              {(e.drawdownPercent !== null || e.maxDrawdownPercent !== null) && (
                <dl>
                  <KeyValue k="Drawdown" v={formatPercent(e.drawdownPercent)} mono />
                  <KeyValue k="Drawdown limit" v={formatPercent(e.maxDrawdownPercent)} mono />
                </dl>
              )}
              {e.other.length > 0 && (
                <dl>
                  {e.other.map((o) => <KeyValue key={o.key} k={o.key} v={o.value} mono />)}
                </dl>
              )}
            </div>
          )}
        </QueryView>
      </Card>
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card id="exp-ccy" title="Per-currency exposure">
          <QueryView query={q} what="Currency exposure">{(e) => <LineTable caption="Currency exposure" rows={e.perCurrency} />}</QueryView>
        </Card>
        <Card id="exp-sym" title="Per-instrument exposure">
          <QueryView query={q} what="Instrument exposure">{(e) => <LineTable caption="Instrument exposure" rows={e.perSymbol} />}</QueryView>
        </Card>
      </div>
    </div>
  );
}

function LineTable({ caption, rows }: { caption: string; rows: ExposureLine[] }) {
  return (
    <DataTable<ExposureLine>
      dense
      caption={caption}
      rows={rows}
      rowKey={(r) => r.name}
      empty={<Empty title="No exposure reported">The backend reported no breakdown (no open positions, or the field is not provided).</Empty>}
      columns={[
        { key: 'n', header: 'Name', cell: (r) => <span className="num font-semibold">{r.name}</span> },
        { key: 'r', header: 'Open risk', align: 'right', cell: (r) => <span className="num">{formatMoney(r.openRiskAmount)}</span> },
        { key: 'p', header: 'Risk %', align: 'right', cell: (r) => <span className="num">{formatPercent(r.openRiskPercent)}</span> },
        { key: 'x', header: 'Net', align: 'right', cell: (r) => <span className="num">{r.netExposure ?? '—'}</span> },
      ]}
    />
  );
}

function DecisionsCard() {
  const q = useRiskDecisions(50);
  return (
    <Card id="dec" title="Risk decision history" subtitle="Persisted decisions · GET /api/v1/risk/decisions?limit=50" className="mt-4">
      <QueryView query={q} what="Risk decisions" endpoint="GET /api/v1/risk/decisions?limit">
        {(rows) => (
          <DataTable<RiskDecisionView>
            dense
            caption="Risk decisions"
            rows={rows}
            rowKey={(r) => r.id}
            empty={<Empty title="No risk decisions recorded" />}
            columns={[
              { key: 'at', header: 'Evaluated', cell: (r) => <span className="num text-[11.5px] text-ink-300">{formatUtc(r.evaluatedAt)}</span> },
              { key: 'o', header: 'Outcome', cell: (r) => <Tag tone={statusTone(r.outcome)}>{r.outcome}</Tag> },
              { key: 's', header: 'Instrument', cell: (r) => <span className="num">{r.symbol ?? '—'} {r.side ?? ''}</span> },
              {
                key: 'why',
                header: 'Reasons and checks',
                cell: (r) => (
                  <details className="max-w-xl whitespace-normal">
                    <summary className="cursor-pointer text-[12px] text-ink-200">{r.reasons[0] ?? (r.outcome === 'APPROVED' ? 'All checks passed' : 'No reason reported')}{r.reasons.length > 1 ? ` (+${r.reasons.length - 1})` : ''}</summary>
                    <ul className="mt-1 space-y-0.5 text-[11.5px]">
                      {r.reasons.slice(1).map((x) => <li key={x} className="text-ink-300">{x}</li>)}
                      {r.checks.map((c) => (
                        <li key={c.name}>
                          <Tag tone={c.passed ? 'up' : 'down'}>{c.passed ? 'PASS' : 'FAIL'}</Tag> {c.name}
                          {c.detail && <span className="text-ink-400"> · {c.detail}</span>}
                        </li>
                      ))}
                    </ul>
                  </details>
                ),
              },
            ]}
          />
        )}
      </QueryView>
    </Card>
  );
}
