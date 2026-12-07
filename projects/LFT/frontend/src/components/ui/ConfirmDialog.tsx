import { useEffect, useId, useRef, useState, type ReactNode } from 'react';
import { describeError } from '../../lib/errors';
import { cx } from './cx';

/**
 * Confirmation for every mutation (scan, cancel, kill switch, execute).
 * `onConfirm` resolves with the backend's message, shown verbatim; a rejection shows the backend error.
 * Nothing is sent until the user presses the confirm button.
 */
export function ConfirmDialog({
  open,
  title,
  description,
  confirmLabel,
  danger,
  requireReason,
  reasonLabel = 'Reason',
  onConfirm,
  onClose,
}: {
  open: boolean;
  title: string;
  description: ReactNode;
  confirmLabel: string;
  danger?: boolean;
  /** When true the confirm button stays disabled until a non-empty reason is typed. */
  requireReason?: boolean;
  reasonLabel?: string;
  onConfirm: (reason: string) => Promise<string | void>;
  onClose: () => void;
}) {
  const titleId = useId();
  const descId = useId();
  const reasonId = useId();
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const [result, setResult] = useState<{ ok: boolean; message: string } | null>(null);
  const cancelRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (open) {
      setReason('');
      setResult(null);
      setBusy(false);
      cancelRef.current?.focus();
    }
  }, [open]);

  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !busy) onClose();
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [open, busy, onClose]);

  if (!open) return null;

  const canConfirm = !busy && !result?.ok && (!requireReason || reason.trim().length > 0);

  async function confirm() {
    setBusy(true);
    setResult(null);
    try {
      const message = await onConfirm(reason.trim());
      setResult({ ok: true, message: message || 'Done.' });
    } catch (err) {
      setResult({ ok: false, message: describeError(err) });
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-ink-950/70 p-4">
      <div
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        aria-describedby={descId}
        className="w-full max-w-md rounded-md border border-ink-600 bg-ink-850 p-4 shadow-xl"
      >
        <h2 id={titleId} className="text-[14px] font-semibold text-ink-50">
          {title}
        </h2>
        <div id={descId} className="mt-1.5 text-[12.5px] text-ink-300">
          {description}
        </div>
        {requireReason && !result?.ok && (
          <label htmlFor={reasonId} className="mt-3 flex flex-col gap-1 text-[12px] text-ink-400">
            <span>{reasonLabel}</span>
            <textarea
              id={reasonId}
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              rows={2}
              maxLength={300}
              className="rounded-sm border border-ink-600 bg-ink-900 px-2.5 py-1.5 text-[13px] text-ink-100 focus:border-accent-500"
            />
          </label>
        )}
        {result && (
          <p role={result.ok ? 'status' : 'alert'} className={cx('mt-3 text-[12.5px]', result.ok ? 'text-up-400' : 'text-down-400')}>
            {result.ok ? 'Backend: ' : 'Failed: '}
            {result.message}
          </p>
        )}
        <div className="mt-4 flex justify-end gap-2">
          <button
            ref={cancelRef}
            type="button"
            onClick={onClose}
            disabled={busy}
            className="rounded-sm border border-ink-600 px-3 py-1.5 text-[12.5px] text-ink-200 hover:bg-ink-800 disabled:opacity-50"
          >
            {result?.ok ? 'Close' : 'Cancel'}
          </button>
          {!result?.ok && (
            <button
              type="button"
              onClick={() => void confirm()}
              disabled={!canConfirm}
              className={cx(
                'rounded-sm px-3 py-1.5 text-[12.5px] font-semibold text-ink-50 disabled:cursor-not-allowed disabled:opacity-50',
                danger ? 'bg-down-500 hover:bg-down-400' : 'bg-accent-600 hover:bg-accent-500',
              )}
            >
              {busy ? 'Working…' : confirmLabel}
            </button>
          )}
        </div>
      </div>
    </div>
  );
}

/** Small button used by pages to open a ConfirmDialog. */
export function ActionButton({
  children,
  onClick,
  disabled,
  danger,
  title,
}: {
  children: ReactNode;
  onClick: () => void;
  disabled?: boolean;
  danger?: boolean;
  title?: string;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      disabled={disabled}
      title={title}
      className={cx(
        'rounded-sm border px-2.5 py-1 text-[12px] font-medium disabled:cursor-not-allowed disabled:opacity-50',
        danger ? 'border-down-500/50 text-down-400 hover:bg-down-500/10' : 'border-ink-600 text-ink-100 hover:bg-ink-800',
      )}
    >
      {children}
    </button>
  );
}
