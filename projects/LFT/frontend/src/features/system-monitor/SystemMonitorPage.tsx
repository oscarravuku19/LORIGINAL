import type { ReactNode } from 'react';
import { Card, KeyValue } from '../../components/ui/Card';
import { PageHeader, SectionTitle } from '../../components/ui/PageHeader';
import { Notice } from '../../components/ui/Notice';
import { Empty, ErrorState, Freshness, Loading } from '../../components/ui/States';
import { StatusBadge, Tag } from '../../components/ui/StatusBadge';
import { DataTable } from '../../components/tables/DataTable';
import {
  useActuatorHealth,
  useBackfillJobs,
  useMarketStatus,
  usePythonHealth,
  usePythonMt5Status,
  useSystemHealth,
} from '../../hooks/queries';
import { useActivityEvents } from '../../hooks/useActivity';
import { useEndpointStatuses } from '../../lib/apiStatus';
import { pythonEnabled } from '../../lib/http';
import { refreshIntervals } from '../../lib/env';
import { describeError } from '../../lib/errors';
import { automatedAnalysisStatus, javaStatus, marketDataStatus, mt5Status, pythonStatus, type OpStatus, type StatusItem } from '../../domain/status';
import { ageOf, formatAge, formatInt, formatUtc } from '../../utils/format';
import type { BackfillJobResponse } from '../../types/api';
import { OpsMonitor } from './OpsMonitor';

function ServiceCard({ name, item, children, updatedAt, isError }: { name: string; item: StatusItem; children?: ReactNode; updatedAt?: number; isError?: boolean }) {
  return (
    <Card
      id={`svc-${name}`}
      title={name}
      actions={<StatusBadge status={item.status} label={name} />}
      subtitle={item.detail}
    >
      <dl>{children}</dl>
      {updatedAt !== undefined && (
        <div className="mt-2">
          <Freshness updatedAt={updatedAt} isError={isError} staleAfterMs={refreshIntervals.health * 4} />
        </div>
      )}
    </Card>
  );
}

function jobTone(s: string): 'up' | 'down' | 'warn' | 'info' | 'neutral' {
  if (s === 'COMPLETED') return 'up';
  if (s === 'FAILED') return 'down';
  if (s === 'CANCELLED') return 'warn';
  if (s === 'RUNNING') return 'info';
  return 'neutral';
}

export default function SystemMonitorPage() {
  const health = useSystemHealth();
  const actuator = useActuatorHealth();
  const market = useMarketStatus();
  const pyHealth = usePythonHealth();
  const pyMt5 = usePythonMt5Status();
  const jobs = useBackfillJobs();
  const endpoints = useEndpointStatuses();
  const { latestClassifications } = useActivityEvents();

  const db = actuator.data?.components?.db;
  const dbItem: StatusItem = actuator.isError
    ? { status: 'UNKNOWN', detail: 'Actuator health unavailable.' }
    : db
      ? { status: db.status === 'UP' ? 'RUNNING' : 'ERROR', detail: `Spring Boot datasource health: ${db.status}.` }
      : actuator.data
        ? { status: 'UNKNOWN', detail: 'Actuator does not expose component details to this session. Database health is not reported directly.' }
        : { status: 'UNKNOWN', detail: 'Checking…' };

  const pyDirect: StatusItem = !pythonEnabled
    ? { status: 'DISABLED', detail: 'Direct check disabled (VITE_PYTHON_BASE_URL empty).' }
    : pyHealth.isError
      ? { status: 'ERROR', detail: `Direct check failed: ${describeError(pyHealth.error)}` }
      : pyHealth.data?.status === 'ok'
        ? { status: 'RUNNING', detail: `Direct /health: ${pyHealth.data.service}` }
        : { status: 'UNKNOWN', detail: 'Checking…' };

  const latestCandle = latestClassifications.map((c) => c.candleTime).sort().at(-1);
  const failingJobs = (jobs.data ?? []).filter((j) => j.status === 'FAILED');

  const warnings: { s: OpStatus; text: string }[] = [];
  const add = (label: string, i: StatusItem) => {
    if (i.status === 'ERROR' || i.status === 'WARNING') warnings.push({ s: i.status, text: `${label}: ${i.detail}` });
  };
  add('Java backend', javaStatus(health));
  add('Python service', pythonStatus(market));
  add('MT5', mt5Status(market));
  add('Market data', marketDataStatus(market));
  add('Python (direct)', pyDirect);
  add('Database', dbItem);
  failingJobs.forEach((j) => warnings.push({ s: 'ERROR', text: `Backfill ${j.canonicalSymbol} ${j.timeframe} failed: ${j.errorMessage ?? 'no message'}` }));
  endpoints.filter((e) => !e.ok).forEach((e) => warnings.push({ s: 'WARNING', text: `${e.key} last returned ${e.lastStatus ?? 'network error'}` }));

  return (
    <>
      <PageHeader
        title="System Monitor"
        description="Each service is checked on its own. A healthy Java backend does not imply that Python, MT5 or the database is healthy."
      />

      <OpsMonitor />

      <SectionTitle>Services</SectionTitle>
      <div className="grid grid-cols-1 gap-4 md:grid-cols-2 2xl:grid-cols-4">
        <ServiceCard name="Java backend" item={javaStatus(health)} updatedAt={health.dataUpdatedAt} isError={health.isError}>
          <KeyValue k="Endpoint" v="GET /api/v1/system/health" mono />
          <KeyValue k="Application" v={health.data?.application ?? '—'} />
          <KeyValue k="Actuator" v={actuator.data?.status ?? (actuator.isError ? 'Unavailable' : '—')} mono />
        </ServiceCard>
        <ServiceCard name="Python analysis service" item={pythonStatus(market)} updatedAt={market.dataUpdatedAt} isError={market.isError}>
          <KeyValue k="Seen by Java" v={market.data ? (market.data.pythonServiceAvailable ? 'Reachable' : 'Unreachable') : '—'} />
          <KeyValue k="Direct browser check" v={<StatusBadge status={pyDirect.status} label="Direct Python check" />} />
          <p className="mt-1 text-[11px] text-ink-500">{pyDirect.detail}</p>
        </ServiceCard>
        <ServiceCard name="MT5 connection" item={mt5Status(market)} updatedAt={market.dataUpdatedAt} isError={market.isError}>
          <KeyValue k="Broker server" v={pyMt5.data?.server ?? '—'} mono />
          <KeyValue k="Python reports" v={pyMt5.data ? (pyMt5.data.connected ? 'Connected' : 'Disconnected') : pyMt5.isError ? 'Unavailable' : '—'} />
          <KeyValue k="Instruments known" v={formatInt(market.data?.availableInstruments)} mono />
          <p className="mt-1 text-[11px] text-ink-500">Connected does not mean the market is open. Weekend quotes are not refreshed.</p>
        </ServiceCard>
        <ServiceCard name="PostgreSQL" item={dbItem} updatedAt={actuator.dataUpdatedAt} isError={actuator.isError}>
          <KeyValue k="Source" v="GET /actuator/health → components.db" mono />
          <KeyValue k="Indirect signal" v={market.data ? 'Market status query succeeded' : '—'} />
        </ServiceCard>
      </div>

      <SectionTitle>Pipelines</SectionTitle>
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <ServiceCard name="Market data ingestion" item={marketDataStatus(market)}>
          <KeyValue k="Last successful sync" v={market.data?.lastSyncedAt ? `${formatUtc(market.data.lastSyncedAt)} · ${ageOf(market.data.lastSyncedAt)} ago` : '—'} mono />
          <KeyValue k="Scheduler" v={<Tag tone="neutral">NONE</Tag>} />
        </ServiceCard>
        <ServiceCard name="Analysis pipeline" item={automatedAnalysisStatus()}>
          <KeyValue k="Latest analysed candle (H1)" v={latestCandle ? formatUtc(latestCandle) : '—'} mono />
          <KeyValue k="Instruments with results" v={latestClassifications.length} mono />
        </ServiceCard>
      </div>

      <SectionTitle>Background jobs</SectionTitle>
      <Card id="jobs" title="Backfill jobs" subtitle="GET /api/v1/market/backfill" actions={<Freshness updatedAt={jobs.dataUpdatedAt} isError={jobs.isError} isFetching={jobs.isFetching} staleAfterMs={refreshIntervals.backfill * 3} />}>
        {jobs.isPending ? (
          <Loading />
        ) : jobs.isError ? (
          <ErrorState error={jobs.error} onRetry={() => void jobs.refetch()} />
        ) : (
          <DataTable<BackfillJobResponse>
            dense
            caption="Backfill jobs"
            rows={[...(jobs.data ?? [])].sort((a, b) => b.createdAt.localeCompare(a.createdAt))}
            rowKey={(j) => j.id}
            empty={<Empty title="No backfill jobs recorded" />}
            columns={[
              { key: 's', header: 'Instrument', cell: (j) => <span className="num font-semibold">{j.canonicalSymbol}</span> },
              { key: 'tf', header: 'TF', cell: (j) => <span className="num">{j.timeframe}</span> },
              { key: 'st', header: 'Status', cell: (j) => <Tag tone={jobTone(j.status)}>{j.status}</Tag> },
              { key: 'rng', header: 'Requested range', cell: (j) => <span className="num text-[11.5px] text-ink-300">{formatUtc(j.requestedFrom)} → {formatUtc(j.requestedTo)}</span>, hideBelow: 'md' },
              { key: 'p', header: 'Persisted / fetched', align: 'right', cell: (j) => <span className="num">{formatInt(j.totalPersisted)} / {formatInt(j.totalFetched)}</span> },
              { key: 'b', header: 'Batches', align: 'right', cell: (j) => <span className="num">{j.batchesCompleted}</span>, hideBelow: 'sm' },
              { key: 'c', header: 'Completed', align: 'right', cell: (j) => <span className="num text-[11.5px] text-ink-400">{formatUtc(j.completedAt)}</span>, hideBelow: 'lg' },
            ]}
          />
        )}
        <p className="mt-2 text-[11px] text-ink-500">Read-only. Starting, resuming or cancelling jobs is not available from the frontend in Phase 1.</p>
      </Card>

      <div className="mt-4 grid grid-cols-1 gap-4 xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
        <Card id="api" title="API response status" subtitle="Last response per endpoint observed by this browser session">
          <DataTable
            dense
            caption="API response status"
            rows={endpoints}
            rowKey={(e) => e.key}
            empty={<Empty title="No requests observed yet" />}
            columns={[
              { key: 'k', header: 'Endpoint', cell: (e) => <span className="num text-[11.5px]">{e.key}</span> },
              { key: 'svc', header: 'Service', cell: (e) => <span className="text-[11.5px] text-ink-400">{e.service}</span>, hideBelow: 'sm' },
              { key: 's', header: 'Status', align: 'right', cell: (e) => <Tag tone={e.ok ? 'up' : 'down'}>{e.lastStatus ?? 'NET'}</Tag> },
              { key: 'l', header: 'Latency', align: 'right', cell: (e) => <span className="num">{e.latencyMs} ms</span>, hideBelow: 'sm' },
              { key: 'ok', header: 'Last OK', align: 'right', cell: (e) => <span className="num text-[11.5px] text-ink-400">{e.lastOkAt ? `${formatAge(e.lastOkAt)} ago` : 'never'}</span>, hideBelow: 'md' },
            ]}
          />
        </Card>
        <Card id="warn" title="Errors & warnings" subtitle="Current conditions">
          {warnings.length === 0 ? (
            <Empty title="No active errors or warnings" />
          ) : (
            <ul className="space-y-1.5">
              {warnings.map((w, i) => (
                <li key={i} className="flex items-start gap-2 text-[12px]">
                  <StatusBadge status={w.s} />
                  <span className="text-ink-200">{w.text}</span>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>
      <Notice tone="info" title="What is not monitored yet" className="mt-4">
        Anything the operations monitor above marks as not available is not reported by the backend. The browser-side checks below cover the services that expose a health endpoint.
      </Notice>
    </>
  );
}
