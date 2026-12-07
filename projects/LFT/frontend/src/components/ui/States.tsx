import { AlertTriangle, Ban, Inbox, Loader2, Plug, RotateCw } from 'lucide-react';
import type { ReactNode } from 'react';
import { describeError } from '../../lib/errors';
import { formatAge } from '../../utils/format';
import { cx } from './cx';

export function Loading({ label = 'Loading…', className }: { label?: string; className?: string }) {
  return (
    <div role="status" className={cx('flex items-center gap-2 py-6 text-[12.5px] text-ink-400', className)}>
      <Loader2 aria-hidden className="size-4 animate-spin" />
      {label}
    </div>
  );
}

export function ErrorState({ error, onRetry, compact }: { error: unknown; onRetry?: () => void; compact?: boolean }) {
  return (
    <div role="alert" className={cx('flex items-start gap-2.5 text-[12.5px] text-down-400', compact ? 'py-1' : 'py-4')}>
      <AlertTriangle aria-hidden className="mt-0.5 size-4 shrink-0" />
      <div className="min-w-0">
        <p className="text-ink-200">{describeError(error)}</p>
        {onRetry && (
          <button
            type="button"
            onClick={onRetry}
            className="mt-1.5 inline-flex items-center gap-1 rounded-sm text-[11.5px] font-medium text-accent-400 hover:text-accent-500"
          >
            <RotateCw aria-hidden className="size-3" /> Retry
          </button>
        )}
      </div>
    </div>
  );
}

export function Empty({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <div className="flex flex-col items-center justify-center gap-1.5 py-8 text-center">
      <Inbox aria-hidden className="size-5 text-ink-500" />
      <p className="text-[12.5px] font-medium text-ink-200">{title}</p>
      {children && <p className="max-w-md text-[11.5px] text-ink-400">{children}</p>}
    </div>
  );
}

/**
 * Explicit "the backend does not provide this" state. Used instead of invented values.
 * `planned` names the integration boundary (planned endpoint) when one is documented.
 */
export function Unavailable({
  title = 'Not available from backend',
  reason,
  planned,
  compact,
}: {
  title?: string;
  reason: ReactNode;
  planned?: string;
  compact?: boolean;
}) {
  return (
    <div
      className={cx(
        'flex items-start gap-2.5 rounded-sm border border-dashed border-ink-600 bg-ink-900/50 text-[12px]',
        compact ? 'px-3 py-2' : 'px-4 py-4',
      )}
    >
      <Plug aria-hidden className="mt-0.5 size-4 shrink-0 text-ink-400" />
      <div className="min-w-0">
        <p className="font-semibold text-ink-200">{title}</p>
        <p className="mt-0.5 text-ink-400">{reason}</p>
        {planned && (
          <p className="mt-1 text-[11px] text-ink-500">
            Integration boundary: <code className="num text-ink-300">{planned}</code>
          </p>
        )}
      </div>
    </div>
  );
}

export function UnavailableValue({ title = 'Not reported by backend' }: { title?: string }) {
  return (
    <span title={title} className="inline-flex items-center gap-1 text-ink-500">
      <Ban aria-hidden className="size-3" />
      <span className="text-[12px] font-sans">N/A</span>
    </span>
  );
}

/** "Updated 12 s ago" with a STALE flag when the query is failing or older than `staleAfterMs`. */
export function Freshness({
  updatedAt,
  isError,
  isFetching,
  staleAfterMs,
}: {
  updatedAt: number;
  isError?: boolean;
  isFetching?: boolean;
  staleAfterMs: number;
}) {
  const stale = !!updatedAt && (isError || Date.now() - updatedAt > staleAfterMs);
  return (
    <span className="inline-flex items-center gap-1.5 text-[11px] text-ink-400" aria-live="polite">
      {isFetching && <Loader2 aria-hidden className="size-3 animate-spin" />}
      {updatedAt ? `Updated ${formatAge(updatedAt)} ago` : 'Not loaded'}
      {stale && (
        <span className="rounded-sm bg-warn-500/15 px-1 text-[10px] font-semibold text-warn-400" title={isError ? 'Last refresh failed; showing cached data.' : 'Data older than expected refresh interval.'}>
          STALE
        </span>
      )}
    </span>
  );
}
