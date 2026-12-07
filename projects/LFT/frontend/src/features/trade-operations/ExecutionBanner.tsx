import { OctagonX, ShieldAlert } from 'lucide-react';
import { useExecutionStatus } from '../../hooks/ops';
import { describeError } from '../../lib/errors';
import { cx } from '../../components/ui/cx';
import type { ExecutionStatusView } from '../../types/ops';

/** Execution is enabled only when the backend explicitly says so. Everything else is "disabled". */
export function executionEnabled(s: ExecutionStatusView | undefined): boolean {
  return s?.enabled === true;
}

export function ExecutionBanner({ className }: { className?: string }) {
  const q = useExecutionStatus();
  const s = q.data;
  const enabled = executionEnabled(s);
  const unknown = !s;
  const title = enabled ? 'EXECUTION ENABLED (demo account only)' : 'EXECUTION DISABLED';
  const Icon = enabled ? ShieldAlert : OctagonX;
  return (
    <div
      role="status"
      aria-label={title}
      className={cx(
        'flex items-start gap-3 rounded-md border px-4 py-3',
        enabled ? 'border-warn-500/50 bg-warn-500/10 text-warn-400' : 'border-down-500/50 bg-down-500/10 text-down-400',
        className,
      )}
    >
      <Icon aria-hidden className="mt-0.5 size-5 shrink-0" />
      <div className="min-w-0 text-[12.5px]">
        <p className="text-[14px] font-bold tracking-wide">{title}</p>
        <p className="mt-0.5 text-ink-300">
          {enabled
            ? 'The backend reports execution is enabled. Every execution still requires a persisted risk approval and an explicit confirmation.'
            : unknown
              ? q.isPending
                ? 'Checking execution status. Execute actions stay hidden until the backend reports execution enabled.'
                : `Execution status is not available (${describeError(q.error)}). Treated as disabled: no execute action is shown.`
              : 'No order can be sent. Execute actions are hidden.'}
        </p>
        {s?.message && <p className="mt-0.5 text-ink-300">Backend: {s.message}</p>}
        {s && s.reasons.length > 0 && (
          <ul className="mt-1 list-disc pl-4 text-ink-300">
            {s.reasons.map((r) => (
              <li key={r}>{r}</li>
            ))}
          </ul>
        )}
        {s?.killSwitchEngaged === true && <p className="mt-0.5 font-semibold">Kill switch engaged.</p>}
      </div>
    </div>
  );
}
