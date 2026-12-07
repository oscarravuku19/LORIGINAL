import type { ReactNode } from 'react';
import { cx } from './cx';

export function Card({
  title,
  subtitle,
  actions,
  children,
  className,
  bodyClassName,
  id,
}: {
  title?: ReactNode;
  subtitle?: ReactNode;
  actions?: ReactNode;
  children: ReactNode;
  className?: string;
  bodyClassName?: string;
  id?: string;
}) {
  const headingId = id ? `${id}-title` : undefined;
  return (
    <section
      aria-labelledby={headingId}
      className={cx('flex min-w-0 flex-col rounded-md border border-ink-700/80 bg-ink-850', className)}
    >
      {(title || actions) && (
        <header className="flex items-start justify-between gap-3 border-b border-ink-700/70 px-4 py-2.5">
          <div className="min-w-0">
            {title && (
              <h2 id={headingId} className="truncate text-[13px] font-semibold text-ink-100">
                {title}
              </h2>
            )}
            {subtitle && <p className="mt-0.5 truncate text-[11.5px] text-ink-400">{subtitle}</p>}
          </div>
          {actions && <div className="flex shrink-0 items-center gap-2">{actions}</div>}
        </header>
      )}
      <div className={cx('min-w-0 flex-1 p-4', bodyClassName)}>{children}</div>
    </section>
  );
}

export function Metric({
  label,
  value,
  sub,
  tone,
}: {
  label: string;
  value: ReactNode;
  sub?: ReactNode;
  tone?: 'up' | 'down' | 'warn' | 'muted';
}) {
  return (
    <div className="min-w-0">
      <div className="label-caps">{label}</div>
      <div
        className={cx(
          'num mt-1 truncate text-lg font-medium',
          tone === 'up' && 'text-up-400',
          tone === 'down' && 'text-down-400',
          tone === 'warn' && 'text-warn-400',
          tone === 'muted' ? 'text-ink-500' : !tone && 'text-ink-50',
        )}
      >
        {value}
      </div>
      {sub && <div className="mt-0.5 truncate text-[11px] text-ink-400">{sub}</div>}
    </div>
  );
}

export function KeyValue({ k, v, mono = false }: { k: ReactNode; v: ReactNode; mono?: boolean }) {
  return (
    <div className="flex items-baseline justify-between gap-4 border-b border-ink-750 py-1.5 last:border-0">
      <dt className="shrink-0 text-[12px] text-ink-400">{k}</dt>
      <dd className={cx('min-w-0 truncate text-right text-[12.5px] text-ink-100', mono && 'num')}>{v}</dd>
    </div>
  );
}
