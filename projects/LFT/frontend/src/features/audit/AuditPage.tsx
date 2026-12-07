import { useMemo, useState } from 'react';
import { Search } from 'lucide-react';
import { Card } from '../../components/ui/Card';
import { PageHeader } from '../../components/ui/PageHeader';
import { Notice } from '../../components/ui/Notice';
import { Select, TextInput } from '../../components/ui/Controls';
import { Empty, Loading } from '../../components/ui/States';
import { Tag } from '../../components/ui/StatusBadge';
import { DataTable } from '../../components/tables/DataTable';
import { useActivityEvents } from '../../hooks/useActivity';
import { EVENT_TYPE_LABELS, type ActivityEvent, type EventType, type Severity } from '../../domain/events';
import { formatUtc } from '../../utils/format';

type Any = 'ANY';

export interface AuditFilters {
  from: string; // yyyy-mm-dd, inclusive (UTC)
  to: string; // yyyy-mm-dd, inclusive (UTC)
  type: EventType | Any;
  severity: Severity | Any;
  instrument: string | Any;
  q: string;
}

export function filterEvents(events: ActivityEvent[], f: AuditFilters): ActivityEvent[] {
  const fromMs = f.from ? Date.parse(`${f.from}T00:00:00Z`) : -Infinity;
  const toMs = f.to ? Date.parse(`${f.to}T23:59:59.999Z`) : Infinity;
  const q = f.q.trim().toLowerCase();
  return events.filter((e) => {
    const t = Date.parse(e.at);
    if (t < fromMs || t > toMs) return false;
    if (f.type !== 'ANY' && e.type !== f.type) return false;
    if (f.severity !== 'ANY' && e.severity !== f.severity) return false;
    if (f.instrument !== 'ANY' && e.instrument !== f.instrument) return false;
    if (q && !`${e.title} ${e.description} ${e.component} ${e.instrument ?? ''} ${e.result ?? ''}`.toLowerCase().includes(q)) return false;
    return true;
  });
}

const SEV_TONE: Record<Severity, 'info' | 'up' | 'warn' | 'down'> = { INFO: 'info', SUCCESS: 'up', WARNING: 'warn', ERROR: 'down' };

export default function AuditPage() {
  const { events, isPending } = useActivityEvents();
  const [f, setF] = useState<AuditFilters>({ from: '', to: '', type: 'ANY', severity: 'ANY', instrument: 'ANY', q: '' });
  const instruments = useMemo(() => [...new Set(events.map((e) => e.instrument).filter((x): x is string => !!x))].sort(), [events]);
  const rows = useMemo(() => filterEvents(events, f), [events, f]);

  return (
    <>
      <PageHeader title="Audit & Logs" description="Searchable record of what LFT has done. Secrets, tokens and credentials are never displayed." />
      <Notice tone="info" title="Derived activity record">
        The backend has an audit schema but no audit API yet. Events below come from backfill jobs, sync records, analysis results and
        service changes seen by this browser session. Integration boundary: <code className="num">GET /api/v1/audit/events</code> (not implemented).
      </Notice>

      <Card id="filters" className="mt-4" bodyClassName="p-3">
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-6">
          <TextInput label="From (UTC)" type="date" value={f.from} onChange={(e) => setF({ ...f, from: e.target.value })} />
          <TextInput label="To (UTC)" type="date" value={f.to} onChange={(e) => setF({ ...f, to: e.target.value })} />
          <div className="flex flex-col gap-1">
            <Select
              label="Event"
              value={f.type}
              onChange={(v) => setF({ ...f, type: v })}
              options={[{ value: 'ANY' as const, label: 'All events' }, ...(Object.keys(EVENT_TYPE_LABELS) as EventType[]).map((k) => ({ value: k, label: EVENT_TYPE_LABELS[k] }))]}
              className="flex-col items-start"
            />
          </div>
          <Select
            label="Severity"
            value={f.severity}
            onChange={(v) => setF({ ...f, severity: v })}
            options={[{ value: 'ANY' as const, label: 'All' }, ...(['INFO', 'SUCCESS', 'WARNING', 'ERROR'] as const).map((s) => ({ value: s, label: s }))]}
            className="flex-col items-start"
          />
          <Select
            label="Instrument"
            value={f.instrument}
            onChange={(v) => setF({ ...f, instrument: v })}
            options={[{ value: 'ANY', label: 'All' }, ...instruments.map((i) => ({ value: i, label: i }))]}
            className="flex-col items-start"
          />
          <div className="relative">
            <TextInput label="Search" type="search" placeholder="Text, component, result…" value={f.q} onChange={(e) => setF({ ...f, q: e.target.value })} />
            <Search aria-hidden className="pointer-events-none absolute right-2 top-[29px] size-3.5 text-ink-500" />
          </div>
        </div>
      </Card>

      <Card id="log" className="mt-4" title={`Events (${rows.length})`} subtitle="Newest first">
        {isPending ? (
          <Loading />
        ) : (
          <DataTable<ActivityEvent>
            caption="Audit events"
            rows={rows}
            rowKey={(e) => e.id}
            empty={<Empty title="No events match these filters" />}
            columns={[
              { key: 't', header: 'Timestamp', cell: (e) => <span className="num text-[11.5px] text-ink-300">{formatUtc(e.at, true)}</span> },
              { key: 'e', header: 'Event', cell: (e) => EVENT_TYPE_LABELS[e.type] },
              { key: 'c', header: 'Component', cell: (e) => <span className="text-ink-300">{e.component}</span>, hideBelow: 'md' },
              { key: 's', header: 'Severity', cell: (e) => <Tag tone={SEV_TONE[e.severity]}>{e.severity}</Tag> },
              { key: 'd', header: 'Description', cell: (e) => <span className="block max-w-[420px] truncate" title={`${e.title} — ${e.description}`}>{e.title}</span> },
              { key: 'i', header: 'Instrument', cell: (e) => <span className="num">{e.instrument ?? '—'}</span>, hideBelow: 'sm' },
              { key: 'r', header: 'Result', cell: (e) => <span className="num text-[11.5px]">{e.result ?? '—'}</span>, hideBelow: 'lg' },
            ]}
          />
        )}
      </Card>
    </>
  );
}
