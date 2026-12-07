import { Card, KeyValue } from '../../components/ui/Card';
import { SectionTitle } from '../../components/ui/PageHeader';
import { Empty, Freshness } from '../../components/ui/States';
import { QueryView } from '../../components/ui/QueryView';
import { Tag } from '../../components/ui/StatusBadge';
import { DataTable } from '../../components/tables/DataTable';
import { useDataHealth, useSystemMonitor } from '../../hooks/ops';
import { ageOf, formatUtc } from '../../utils/format';
import { statusTone } from '../../utils/formatOps';
import type { DataHealthRow, MonitorComponent } from '../../types/ops';

const NAMES: Record<string, string> = {
  java: 'Java backend', 'java-backend': 'Java backend', python: 'Python service', 'python-service': 'Python service',
  mt5: 'MT5', database: 'Database', db: 'Database', scanner: 'Scanner', 'kill-switch': 'Kill switch', execution: 'Execution',
};

/** LFT operations monitor (GET /api/v1/system/monitor) and per-instrument data freshness (GET /api/v1/market/data-health). */
export function OpsMonitor() {
  const monitor = useSystemMonitor();
  const health = useDataHealth();
  return (
    <>
      <SectionTitle>LFT operations monitor</SectionTitle>
      <Card
        id="ops-monitor"
        title="Services, scanner and errors"
        subtitle="GET /api/v1/system/monitor"
        actions={<Freshness updatedAt={monitor.dataUpdatedAt} isError={monitor.isError} isFetching={monitor.isFetching} staleAfterMs={60_000} />}
      >
        <QueryView query={monitor} what="System monitor" endpoint="GET /api/v1/system/monitor">
          {(m) => (
            <div className="space-y-4">
              {m.components.length === 0 ? (
                <Empty title="The monitor reported no components" />
              ) : (
                <ul className="grid grid-cols-1 gap-2 sm:grid-cols-2 xl:grid-cols-4">
                  {m.components.map((c: MonitorComponent) => (
                    <li key={c.name} className="rounded-sm border border-ink-700 p-2.5">
                      <p className="flex items-center justify-between gap-2 text-[12.5px] font-semibold text-ink-100">
                        {NAMES[c.name.toLowerCase()] ?? c.name}
                        <Tag tone={statusTone(c.status)}>{c.status}</Tag>
                      </p>
                      {c.detail && <p className="mt-1 text-[11.5px] text-ink-400">{c.detail}</p>}
                      {c.checkedAt && <p className="num mt-1 text-[11px] text-ink-500">checked {ageOf(c.checkedAt)} ago</p>}
                    </li>
                  ))}
                </ul>
              )}
              <dl>
                <KeyValue k="Scanner" v={m.scanner ? (m.scanner.running ? 'Running' : m.scanner.enabled === false ? 'Disabled' : 'Idle') : 'Not reported'} />
                <KeyValue k="Last successful scan" v={m.lastSuccessfulScanAt ? `${formatUtc(m.lastSuccessfulScanAt, true)} · ${ageOf(m.lastSuccessfulScanAt)} ago` : 'Not reported'} mono />
                <KeyValue k="Trading ready" v={m.tradingReady ? 'Yes' : 'No — execution is disabled or blocked'} />
              </dl>
              <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                <Messages title="Errors" tone="down" items={m.errors} />
                <Messages title="Warnings" tone="warn" items={m.warnings} />
              </div>
            </div>
          )}
        </QueryView>
      </Card>

      <Card
        id="data-health"
        title="Data freshness per instrument"
        subtitle="GET /api/v1/market/data-health"
        className="mt-4"
        actions={<Freshness updatedAt={health.dataUpdatedAt} isError={health.isError} isFetching={health.isFetching} staleAfterMs={120_000} />}
      >
        <QueryView query={health} what="Data health" endpoint="GET /api/v1/market/data-health">
          {(rows) => <HealthTable rows={rows} />}
        </QueryView>
      </Card>
    </>
  );
}

function Messages({ title, tone, items }: { title: string; tone: 'down' | 'warn'; items: string[] }) {
  return (
    <div>
      <h3 className="label-caps mb-1">{title}</h3>
      {items.length === 0 ? (
        <p className="text-[12px] text-ink-400">None reported.</p>
      ) : (
        <ul className="space-y-1">
          {items.map((t, i) => (
            <li key={`${i}-${t}`} className="flex items-start gap-2 text-[12px]">
              <Tag tone={tone}>{tone === 'down' ? 'ERROR' : 'WARN'}</Tag>
              <span className="text-ink-200">{t}</span>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

export function HealthTable({ rows }: { rows: DataHealthRow[] }) {
  return (
    <DataTable<DataHealthRow>
      dense
      caption="Data freshness per instrument"
      rows={rows}
      rowKey={(r) => `${r.symbol}-${r.timeframe ?? ''}`}
      empty={<Empty title="No data-health rows reported" />}
      columns={[
        { key: 's', header: 'Instrument', cell: (r) => <span className="num font-semibold">{r.symbol}</span> },
        { key: 'tf', header: 'TF', cell: (r) => <span className="num">{r.timeframe ?? '—'}</span>, hideBelow: 'sm' },
        { key: 'st', header: 'Status', cell: (r) => <Tag tone={statusTone(r.status)}>{r.status}</Tag> },
        { key: 'bar', header: 'Last bar (UTC)', cell: (r) => <span className="num text-[11.5px] text-ink-300">{formatUtc(r.lastBarUtc)}</span>, hideBelow: 'md' },
        { key: 'tick', header: 'Last tick (UTC)', cell: (r) => <span className="num text-[11.5px] text-ink-300">{formatUtc(r.lastTickUtc, true)}</span>, hideBelow: 'md' },
        { key: 'age', header: 'Age', align: 'right', cell: (r) => <span className="num">{r.ageSeconds === null ? '—' : `${Math.round(r.ageSeconds)} s`}</span> },
        { key: 'm', header: 'Detail', cell: (r) => <span className="text-[11.5px] text-ink-400">{r.message ?? ''}</span>, hideBelow: 'lg' },
      ]}
    />
  );
}
