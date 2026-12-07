import type { OpStatus } from '../../domain/status';
import { cx } from './cx';

const STYLES: Record<OpStatus, { dot: string; text: string; ring: string }> = {
  RUNNING: { dot: 'bg-up-500', text: 'text-up-400', ring: 'ring-up-500/25 bg-up-500/8' },
  STOPPED: { dot: 'bg-ink-400', text: 'text-ink-200', ring: 'ring-ink-500/40 bg-ink-700/40' },
  PAUSED: { dot: 'bg-info-500', text: 'text-info-400', ring: 'ring-info-500/25 bg-info-500/8' },
  WARNING: { dot: 'bg-warn-500', text: 'text-warn-400', ring: 'ring-warn-500/30 bg-warn-500/8' },
  ERROR: { dot: 'bg-down-500', text: 'text-down-400', ring: 'ring-down-500/30 bg-down-500/10' },
  DISABLED: { dot: 'bg-ink-500', text: 'text-ink-300', ring: 'ring-ink-500/40 bg-ink-800' },
  UNKNOWN: { dot: 'bg-ink-600 outline outline-1 outline-ink-400', text: 'text-ink-300', ring: 'ring-ink-600/60 bg-transparent' },
};

export function StatusBadge({ status, size = 'sm', label }: { status: OpStatus; size?: 'sm' | 'md'; label?: string }) {
  const s = STYLES[status];
  return (
    <span
      role="status"
      aria-label={`${label ? `${label}: ` : ''}${status}`}
      className={cx(
        'inline-flex items-center gap-1.5 rounded-sm font-semibold tracking-wide ring-1 ring-inset',
        size === 'sm' ? 'px-1.5 py-0.5 text-[10.5px]' : 'px-2 py-1 text-xs',
        s.ring,
        s.text,
      )}
    >
      <span aria-hidden className={cx('size-1.5 rounded-full', s.dot)} />
      {status}
    </span>
  );
}

type Tone = 'up' | 'down' | 'warn' | 'info' | 'neutral' | 'accent';
const TONES: Record<Tone, string> = {
  up: 'text-up-400 bg-up-500/10 ring-up-500/25',
  down: 'text-down-400 bg-down-500/10 ring-down-500/25',
  warn: 'text-warn-400 bg-warn-500/10 ring-warn-500/25',
  info: 'text-info-400 bg-info-500/10 ring-info-500/25',
  neutral: 'text-ink-200 bg-ink-700/50 ring-ink-600/50',
  accent: 'text-accent-400 bg-accent-500/10 ring-accent-500/25',
};

export function Tag({ tone = 'neutral', children, title }: { tone?: Tone; children: React.ReactNode; title?: string }) {
  return (
    <span title={title} className={cx('inline-flex items-center rounded-sm px-1.5 py-0.5 text-[10.5px] font-semibold tracking-wide ring-1 ring-inset', TONES[tone])}>
      {children}
    </span>
  );
}

export function trendTone(direction: string | undefined): Tone {
  if (direction === 'BULLISH') return 'up';
  if (direction === 'BEARISH') return 'down';
  return 'neutral';
}

export function volatilityTone(regime: string | undefined): Tone {
  if (regime === 'HIGH') return 'warn';
  if (regime === 'LOW') return 'info';
  return 'neutral';
}
