import { useMemo, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { Card, KeyValue } from '../../components/ui/Card';
import { PageHeader } from '../../components/ui/PageHeader';
import { Segmented } from '../../components/ui/Controls';
import { Empty, Freshness } from '../../components/ui/States';
import { QueryView } from '../../components/ui/QueryView';
import { ActionButton, ConfirmDialog } from '../../components/ui/ConfirmDialog';
import { Tag } from '../../components/ui/StatusBadge';
import { DataTable } from '../../components/tables/DataTable';
import { useBrokerDeals, useBrokerPositions, useCandidate, useCandidates, useExecutionStatus } from '../../hooks/ops';
import { cancelCandidate, confirmCandidate, prepareCandidate, type ExecutionPreviewView } from '../../services/candidates';
import { formatPrice, formatUtc } from '../../utils/format';
import { describeError } from '../../lib/errors';
import { directionTone, formatMoney, formatRawServer, formatSigned, statusTone, toneOfPnl } from '../../utils/formatOps';
import { CANDIDATE_STATES, type BrokerDealView, type BrokerPositionView, type CandidateDetailView, type CandidateView } from '../../types/ops';
import { ExecutionBanner, executionEnabled } from './ExecutionBanner';

type StateFilter = 'ALL' | (typeof CANDIDATE_STATES)[number];
const FILTERS = [{ value: 'ALL' as const, label: 'All' }, ...CANDIDATE_STATES.map((s) => ({ value: s, label: s.replace('_', ' ') }))];
const CANCELLABLE = new Set(['CREATED', 'RISK_APPROVED']);

export default function TradeOperationsPage() {
  const [filter, setFilter] = useState<StateFilter>('ALL');
  const [selected, setSelected] = useState<string | null>(null);

  return (
    <>
      <PageHeader
        title="Trade Operations"
        description="Candidates by lifecycle state, their immutable history, risk decisions and execution records, plus positions and fills reported by the broker."
      />
      <ExecutionBanner />

      <div className="mt-4 grid grid-cols-1 gap-4 xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
        <Card id="cands" title="Candidates" subtitle="A candidate is an analysis output, not an order">
          <div className="mb-3 overflow-x-auto">
            <Segmented label="Lifecycle state" value={filter} options={FILTERS} onChange={setFilter} />
          </div>
          <CandidateList filter={filter} selected={selected} onSelect={setSelected} />
        </Card>
        <CandidateDetailCard id={selected} onClose={() => setSelected(null)} />
      </div>

      <div className="mt-4 space-y-4">
        <PositionsCard />
        <DealsCard />
      </div>
    </>
  );
}

function CandidateList({ filter, selected, onSelect }: { filter: StateFilter; selected: string | null; onSelect: (id: string) => void }) {
  const q = useCandidates(filter === 'ALL' ? '' : filter, 100);
  return (
    <QueryView query={q} what="Candidates" endpoint="GET /api/v1/candidates?status=&limit=">
      {(rows) => (
        <DataTable<CandidateView>
          dense
          caption="Candidates"
          rows={rows}
          rowKey={(r) => r.id}
          empty={<Empty title={filter === 'ALL' ? 'No candidates recorded' : `No candidates in state ${filter}`}>The scanner has not persisted any candidate for this filter.</Empty>}
          columns={[
            {
              key: 'sym',
              header: 'Instrument',
              cell: (r) => (
                <button
                  type="button"
                  onClick={() => onSelect(r.id)}
                  aria-pressed={selected === r.id}
                  aria-label={`Open candidate ${r.symbol ?? r.id}`}
                  className="num font-semibold text-accent-400 hover:text-accent-500"
                >
                  {r.symbol ?? r.id}
                </button>
              ),
            },
            { key: 'dir', header: 'Side', cell: (r) => <Tag tone={directionTone(r.direction)}>{r.direction ?? '—'}</Tag> },
            { key: 'st', header: 'State', cell: (r) => <Tag tone={statusTone(r.status)}>{r.status}</Tag> },
            { key: 'strat', header: 'Strategy', cell: (r) => <span className="text-[11.5px] text-ink-300">{r.strategyId ?? '—'}</span>, hideBelow: 'md' },
            { key: 'tf', header: 'TF', cell: (r) => <span className="num">{r.timeframe ?? '—'}</span>, hideBelow: 'sm' },
            { key: 'rr', header: 'R:R', align: 'right', cell: (r) => <span className="num">{r.riskReward === null ? '—' : r.riskReward.toFixed(2)}</span>, hideBelow: 'md' },
            { key: 'at', header: 'Created', align: 'right', cell: (r) => <span className="num text-[11.5px] text-ink-400">{formatUtc(r.createdAt)}</span> },
          ]}
        />
      )}
    </QueryView>
  );
}

function CandidateDetailCard({ id, onClose }: { id: string | null; onClose: () => void }) {
  const q = useCandidate(id);
  const exec = useExecutionStatus();
  const qc = useQueryClient();
  const [dialog, setDialog] = useState<'cancel' | 'execute' | null>(null);
  const [preview, setPreview] = useState<ExecutionPreviewView | null>(null);
  const [preparing, setPreparing] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [executionError, setExecutionError] = useState<string | null>(null);
  const [executionMessage, setExecutionMessage] = useState<string | null>(null);
  const refresh = () => void qc.invalidateQueries({ queryKey: ['candidates'] });
  const openReview = async (candidateId: string) => {
    setDialog('execute');
    setPreview(null);
    setExecutionError(null);
    setExecutionMessage(null);
    setPreparing(true);
    try { setPreview(await prepareCandidate(candidateId)); }
    catch (err) { setExecutionError(describeError(err)); }
    finally { setPreparing(false); }
  };
  const closeReview = () => {
    if (preparing || confirming) return;
    setDialog(null); setPreview(null); setExecutionError(null); setExecutionMessage(null); refresh();
  };
  const confirmReview = async (candidateId: string) => {
    if (!preview) return;
    setConfirming(true); setExecutionError(null);
    try {
      const result = await confirmCandidate(candidateId, preview.confirmationToken);
      setExecutionMessage(result.message); refresh();
    } catch (err) { setExecutionError(describeError(err)); }
    finally { setConfirming(false); }
  };

  if (!id) {
    return (
      <Card id="cand-detail" title="Candidate detail">
        <Empty title="Select a candidate">Its event history, risk decision and execution records appear here.</Empty>
      </Card>
    );
  }
  const canExecute = executionEnabled(exec.data);
  return (
    <Card
      id="cand-detail"
      title="Candidate detail"
      subtitle={id}
      actions={
        <button type="button" onClick={onClose} className="text-[11.5px] text-ink-400 hover:text-ink-100">
          Close
        </button>
      }
    >
      <QueryView query={q} what="Candidate detail" endpoint="GET /api/v1/candidates/{id}">
        {(c) => (
          <div className="space-y-4">
            <Summary c={c} />
            <div className="flex flex-wrap gap-2">
              {CANCELLABLE.has(c.status) && <ActionButton onClick={() => setDialog('cancel')}>Cancel candidate</ActionButton>}
              {canExecute && c.status === 'RISK_APPROVED' && (
                <ActionButton danger onClick={() => void openReview(c.id)}>
                  Execute on demo account…
                </ActionButton>
              )}
            </div>
            <Events c={c} />
            <Decision c={c} />
            <Executions c={c} />
            <ConfirmDialog
              open={dialog === 'cancel'}
              title="Cancel this candidate?"
              description={<>The candidate {c.symbol} {c.direction} will be moved to CANCELLED. This is recorded in its event history and cannot be undone.</>}
              confirmLabel="Cancel candidate"
              danger
              requireReason
              onConfirm={async (reason) => (await cancelCandidate(c.id, reason)).message}
              onClose={() => {
                setDialog(null);
                refresh();
              }}
            />
            {dialog === 'execute' && (
              <div className="fixed inset-0 z-50 flex items-center justify-center bg-ink-950/80 p-4">
                <section role="dialog" aria-modal="true" aria-labelledby="execution-review-title" className="w-full max-w-lg rounded-md border border-ink-600 bg-ink-850 p-4 shadow-xl">
                  <h2 id="execution-review-title" className="text-[15px] font-semibold text-ink-50">Review DEMO order</h2>
                  <p className="mt-1 text-[12px] text-ink-300">Nothing is sent until you confirm. This preview is single-use and expires after 60 seconds.</p>
                  {preparing && <p role="status" className="mt-4 text-[12px] text-ink-300">Checking live quote, account and fresh risk approval…</p>}
                  {executionError && <p role="alert" className="mt-3 rounded-sm border border-down-500/40 p-2 text-[12px] text-down-400">{executionError}</p>}
                  {preview && (
                    <>
                      <div className="mt-4 grid grid-cols-2 gap-x-5 gap-y-2 text-[12px]">
                        <KeyValue k="Account" v={preview.account} />
                        <KeyValue k="Mode" v={preview.accountMode} />
                        <KeyValue k="Instrument" v={preview.symbol} />
                        <KeyValue k="Side" v={preview.side} />
                        <KeyValue k="Volume (lots)" v={preview.volume.toString()} mono />
                        <KeyValue k="Approved entry" v={formatPrice(preview.approvedEntry)} mono />
                        <KeyValue k="Live entry" v={formatPrice(preview.liveEntry)} mono />
                        <KeyValue k="Stop-loss" v={formatPrice(preview.stopLoss)} mono />
                        <KeyValue k="Take-profit" v={formatPrice(preview.takeProfit)} mono />
                        <KeyValue k="Cash risk" v={preview.riskAmount.toFixed(2) + ' ' + preview.accountCurrency} mono />
                        <KeyValue k="Risk %" v={preview.riskPercent.toFixed(3) + '%'} mono />
                        <KeyValue k="Reward : risk" v={preview.rewardRisk.toFixed(2)} mono />
                      </div>
                      <p className="mt-3 text-[11px] text-warn-400">Review every value. If the quote or risk approval changes, confirmation is refused and a new preview is required.</p>
                      <p className="mt-1 text-[11px] text-ink-400">Expires: {formatUtc(preview.expiresAt, true)}</p>
                    </>
                  )}
                  {executionMessage && <p role="status" className="mt-3 text-[12px] text-up-400">{executionMessage}</p>}
                  <div className="mt-4 flex justify-end gap-2">
                    <button type="button" onClick={closeReview} disabled={preparing || confirming} className="rounded-sm border border-ink-600 px-3 py-1.5 text-[12px] text-ink-200 disabled:opacity-50">{executionMessage ? 'Close' : 'Cancel'}</button>
                    {preview && !executionMessage && <button type="button" onClick={() => void confirmReview(c.id)} disabled={confirming || preparing} className="rounded-sm bg-down-500 px-3 py-1.5 text-[12px] font-semibold text-white disabled:opacity-50">{confirming ? 'Confirming…' : 'Confirm DEMO order'}</button>}
                  </div>
                </section>
              </div>
            )}
          </div>
        )}
      </QueryView>
    </Card>
  );
}

function Summary({ c }: { c: CandidateDetailView }) {
  return (
    <dl>
      <KeyValue k="Instrument" v={`${c.symbol ?? '—'} ${c.timeframe ?? ''}`} mono />
      <KeyValue k="State" v={<Tag tone={statusTone(c.status)}>{c.status}</Tag>} />
      <KeyValue k="Side" v={<Tag tone={directionTone(c.direction)}>{c.direction ?? '—'}</Tag>} />
      <KeyValue k="Entry reference" v={formatPrice(c.entry)} mono />
      <KeyValue k="Stop-loss" v={formatPrice(c.stopLoss)} mono />
      <KeyValue k="Take-profit" v={formatPrice(c.takeProfit)} mono />
      <KeyValue k="Strategy" v={c.strategyId ?? '—'} />
      <KeyValue k="Signal bar (UTC)" v={formatUtc(c.signalBarOpenUtc)} mono />
      <KeyValue k="Expires" v={formatUtc(c.expiresAt)} mono />
    </dl>
  );
}

function Events({ c }: { c: CandidateDetailView }) {
  return (
    <section aria-labelledby="ev-title">
      <h3 id="ev-title" className="label-caps mb-1">Event history</h3>
      <p className="mb-1 text-[11px] text-ink-500">Append-only: events cannot be edited or deleted.</p>
      {c.events.length === 0 ? (
        <p className="text-[12px] text-ink-400">The backend returned no events for this candidate.</p>
      ) : (
        <ol className="space-y-1.5 border-l border-ink-700 pl-3">
          {c.events.map((e) => (
            <li key={e.id} className="text-[12px]">
              <span className="num text-[11px] text-ink-400">{formatUtc(e.at, true)}</span>{' '}
              <span className="text-ink-100">{e.fromStatus ? `${e.fromStatus} → ` : ''}{e.toStatus ?? e.type ?? 'event'}</span>
              {e.actor && <span className="text-ink-400"> · {e.actor}</span>}
              {e.message && <p className="text-ink-300">{e.message}</p>}
            </li>
          ))}
        </ol>
      )}
    </section>
  );
}

function Decision({ c }: { c: CandidateDetailView }) {
  const d = c.riskDecision;
  return (
    <section aria-labelledby="rd-title">
      <h3 id="rd-title" className="label-caps mb-1">Risk decision</h3>
      {!d ? (
        <p className="text-[12px] text-ink-400">No risk decision is recorded for this candidate.</p>
      ) : (
        <div className="text-[12px]">
          <p>
            <Tag tone={statusTone(d.outcome)}>{d.outcome}</Tag>{' '}
            <span className="num text-ink-300">risk {d.riskPercent === null ? '—' : `${d.riskPercent} %`} · R:R {d.rewardRisk === null ? '—' : d.rewardRisk}</span>
          </p>
          {d.reasons.length > 0 && (
            <ul className="mt-1 list-disc pl-4 text-ink-200">
              {d.reasons.map((r) => <li key={r}>{r}</li>)}
            </ul>
          )}
          <ul className="mt-1 space-y-0.5">
            {d.checks.map((k) => (
              <li key={k.name} className="flex gap-2">
                <Tag tone={k.passed ? 'up' : 'down'}>{k.passed ? 'PASS' : 'FAIL'}</Tag>
                <span className="text-ink-200">{k.name}</span>
                {k.detail && <span className="text-ink-400">{k.detail}</span>}
              </li>
            ))}
          </ul>
        </div>
      )}
    </section>
  );
}

function Executions({ c }: { c: CandidateDetailView }) {
  return (
    <section aria-labelledby="ex-title">
      <h3 id="ex-title" className="label-caps mb-1">Execution records</h3>
      {c.executions.length === 0 ? (
        <p className="text-[12px] text-ink-400">No execution attempt is recorded for this candidate.</p>
      ) : (
        <ul className="space-y-2">
          {c.executions.map((e) => (
            <li key={e.id} className="rounded-sm border border-ink-700 p-2 text-[12px]">
              <p>
                <Tag tone={statusTone(e.status)}>{e.status}</Tag> <span className="num text-ink-400">{formatUtc(e.at, true)}</span>
              </p>
              <p className="num text-ink-300">
                retcode {e.retcode ?? '—'} {e.retcodeName ?? ''} · filled {e.volumeFilled ?? '—'} / {e.volumeRequested ?? '—'} @ {formatPrice(e.price)} · position {e.positionTicket ?? '—'}
              </p>
              {e.protectionVerified === false && <p className="text-down-400">SL/TP protection was NOT verified on the position.</p>}
              {(e.brokerComment || e.error) && (
                <p role="alert" className="text-down-400">
                  Broker: {e.error ?? e.brokerComment}
                </p>
              )}
              {e.details.map((d) => <p key={d} className="text-ink-400">{d}</p>)}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

function PositionsCard() {
  const q = useBrokerPositions();
  return (
    <Card id="open" title="Open positions" subtitle="GET /api/v1/broker/positions" actions={<Freshness updatedAt={q.dataUpdatedAt} isError={q.isError} isFetching={q.isFetching} staleAfterMs={60_000} />}>
      <QueryView query={q} what="Open positions" endpoint="GET /api/v1/broker/positions">
        {(rows) => (
          <DataTable<BrokerPositionView>
            dense
            caption="Open positions"
            rows={rows}
            rowKey={(r) => String(r.ticket)}
            empty={<Empty title="No open positions">The broker reports no open positions.</Empty>}
            columns={[
              { key: 'sym', header: 'Instrument', cell: (r) => <span className="num font-semibold">{r.symbol}</span> },
              { key: 'type', header: 'Side', cell: (r) => <Tag tone={directionTone(r.type)}>{r.type}</Tag> },
              { key: 'vol', header: 'Volume', align: 'right', cell: (r) => <span className="num">{r.volume ?? '—'}</span> },
              { key: 'open', header: 'Open', align: 'right', cell: (r) => <span className="num">{formatPrice(r.priceOpen)}</span> },
              { key: 'sl', header: 'SL', align: 'right', cell: (r) => <span className="num">{r.sl ? formatPrice(r.sl) : <span className="text-down-400">none</span>}</span> },
              { key: 'tp', header: 'TP', align: 'right', cell: (r) => <span className="num">{r.tp ? formatPrice(r.tp) : <span className="text-down-400">none</span>}</span> },
              { key: 'cur', header: 'Current', align: 'right', cell: (r) => <span className="num">{formatPrice(r.priceCurrent)}</span>, hideBelow: 'sm' },
              { key: 'pl', header: 'P/L', align: 'right', cell: (r) => <span className={`num ${toneOfPnl(r.profit) === 'up' ? 'text-up-400' : toneOfPnl(r.profit) === 'down' ? 'text-down-400' : ''}`}>{formatSigned(r.profit)}</span> },
              { key: 't', header: 'Opened', align: 'right', cell: (r) => <span className="num text-[11.5px] text-ink-400">{formatRawServer(r.timeRaw)}</span>, hideBelow: 'md' },
            ]}
          />
        )}
      </QueryView>
    </Card>
  );
}

const DAY_MS = 86_400_000;

function DealsCard() {
  // Stable window per mount so the query key does not change every render.
  const [{ from, to }] = useState(() => {
    const now = Date.now();
    return { from: new Date(now - 30 * DAY_MS).toISOString(), to: new Date(now + DAY_MS).toISOString() };
  });
  const q = useBrokerDeals(from, to);
  const rows = useMemo(() => [...(q.data ?? [])].sort((a, b) => (b.timeRaw ?? 0) - (a.timeRaw ?? 0)), [q.data]);
  return (
    <Card id="deals" title="Closed positions and fills" subtitle="Broker deals, last 30 days · GET /api/v1/broker/deals">
      <QueryView query={{ ...q, data: q.data ? rows : undefined }} what="Broker deals" endpoint="GET /api/v1/broker/deals?from&to">
        {(deals) => (
          <DataTable<BrokerDealView>
            dense
            caption="Broker deals"
            rows={deals}
            rowKey={(d) => String(d.ticket)}
            empty={<Empty title="No deals in the last 30 days">The broker reports no fills in this window. Nothing is shown in its place.</Empty>}
            columns={[
              { key: 't', header: 'Time', cell: (d) => <span className="num text-[11.5px] text-ink-300">{formatRawServer(d.timeRaw)}</span> },
              { key: 'sym', header: 'Instrument', cell: (d) => <span className="num font-semibold">{d.symbol}</span> },
              { key: 'type', header: 'Side', cell: (d) => <Tag tone={directionTone(d.type)}>{d.type}</Tag> },
              { key: 'entry', header: 'Entry', cell: (d) => <span className="text-[11.5px]">{d.entry}</span> },
              { key: 'vol', header: 'Volume', align: 'right', cell: (d) => <span className="num">{d.volume ?? '—'}</span> },
              { key: 'price', header: 'Price', align: 'right', cell: (d) => <span className="num">{formatPrice(d.price)}</span> },
              { key: 'pl', header: 'P/L', align: 'right', cell: (d) => <span className="num">{formatMoney(d.profit + d.commission + d.swap + d.fee)}</span> },
              { key: 'c', header: 'Comment', cell: (d) => <span className="text-[11.5px] text-ink-400">{d.comment ?? ''}</span>, hideBelow: 'lg' },
            ]}
          />
        )}
      </QueryView>
    </Card>
  );
}
