import { AlertTriangle, CheckCircle2, CircleDot, XCircle } from 'lucide-react';
import type { ActivityEvent, Severity } from '../../domain/events';
import { EVENT_TYPE_LABELS } from '../../domain/events';
import { formatUtc } from '../../utils/format';
import { cx } from '../ui/cx';
import { Empty } from '../ui/States';

const SEV: Record<Severity, { Icon: typeof CircleDot; cls: string }> = {
  INFO: { Icon: CircleDot, cls: 'text-info-400' },
  SUCCESS: { Icon: CheckCircle2, cls: 'text-up-400' },
  WARNING: { Icon: AlertTriangle, cls: 'text-warn-400' },
  ERROR: { Icon: XCircle, cls: 'text-down-400' },
};

export function ActivityFeed({ events, limit = 12 }: { events: ActivityEvent[]; limit?: number }) {
  if (events.length === 0) {
    return <Empty title="No activity recorded">No backfill jobs, synchronisations or analysis results were returned by the backend.</Empty>;
  }
  return (
    <ol className="relative space-y-0">
      {events.slice(0, limit).map((e) => {
        const { Icon, cls } = SEV[e.severity];
        return (
          <li key={e.id} className="flex gap-3 border-b border-ink-750 py-2 last:border-0">
            <Icon aria-label={e.severity} className={cx('mt-0.5 size-3.5 shrink-0', cls)} />
            <div className="min-w-0 flex-1">
              <div className="flex flex-wrap items-baseline justify-between gap-x-3">
                <p className="truncate text-[12.5px] text-ink-100">{e.title}</p>
                <time dateTime={e.at} className="num shrink-0 text-[11px] text-ink-500">
                  {formatUtc(e.at)}
                </time>
              </div>
              <p className="truncate text-[11.5px] text-ink-400">
                <span className="text-ink-300">{EVENT_TYPE_LABELS[e.type]}</span> · {e.description}
              </p>
            </div>
          </li>
        );
      })}
    </ol>
  );
}
