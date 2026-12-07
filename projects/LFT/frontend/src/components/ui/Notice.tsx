import { AlertTriangle, Info, ShieldOff } from 'lucide-react';
import type { ReactNode } from 'react';
import { cx } from './cx';

const TONE = {
  info: { cls: 'border-info-500/30 bg-info-500/6 text-info-400', Icon: Info },
  warn: { cls: 'border-warn-500/30 bg-warn-500/6 text-warn-400', Icon: AlertTriangle },
  safety: { cls: 'border-ink-600 bg-ink-800/70 text-ink-200', Icon: ShieldOff },
} as const;

export function Notice({ tone = 'info', title, children, className }: { tone?: keyof typeof TONE; title: string; children?: ReactNode; className?: string }) {
  const { cls, Icon } = TONE[tone];
  return (
    <div role="note" className={cx('flex items-start gap-2.5 rounded-md border px-3.5 py-2.5 text-[12px]', cls, className)}>
      <Icon aria-hidden className="mt-0.5 size-4 shrink-0" />
      <div className="min-w-0">
        <p className="font-semibold">{title}</p>
        {children && <div className="mt-0.5 text-ink-300">{children}</div>}
      </div>
    </div>
  );
}

/** Phase 0 finding: stored MT5 times are broker server time labelled as UTC. */
export function TimestampCaveat({ className }: { className?: string }) {
  return (
    <Notice tone="warn" title="Timestamp correction pending" className={className}>
      Candle and analysis times are currently broker server time (EET/EEST, UTC+2 winter / UTC+3 summer) stored as if
      they were UTC. Displayed times are therefore 2–3 hours ahead of true UTC until the approved conversion is
      implemented.
    </Notice>
  );
}
