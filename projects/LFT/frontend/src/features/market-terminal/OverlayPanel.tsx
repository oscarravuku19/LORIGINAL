import { Eye, EyeOff } from 'lucide-react';
import { cx } from '../../components/ui/cx';
import { GROUP_LABELS, ORIGIN_LABELS, OVERLAYS, overlayVisibility, useOverlayVisibility, type OverlayGroup, type OverlayId } from './overlays';

const GROUPS = Object.keys(GROUP_LABELS) as OverlayGroup[];

/** Presentation-only controls. Nothing here changes LFT analysis, strategies or risk. */
export function OverlayPanel({ counts }: { counts: Partial<Record<OverlayId, number>> }) {
  const vis = useOverlayVisibility();
  return (
    <section aria-labelledby="ovl-title" className="rounded-md border border-ink-700/80 bg-ink-850">
      <header className="flex items-center justify-between gap-2 border-b border-ink-700/70 px-3 py-2">
        <h2 id="ovl-title" className="text-[13px] font-semibold text-ink-100">LFT overlays</h2>
        <div className="flex gap-1">
          <button type="button" onClick={() => overlayVisibility.setAll(true)} className="rounded-sm border border-ink-600 px-1.5 py-0.5 text-[11px] text-ink-200 hover:bg-ink-800">
            Show all
          </button>
          <button type="button" onClick={() => overlayVisibility.setAll(false)} className="rounded-sm border border-ink-600 px-1.5 py-0.5 text-[11px] text-ink-200 hover:bg-ink-800">
            Hide all
          </button>
        </div>
      </header>
      <div className="max-h-[560px] overflow-y-auto px-3 py-2">
        {GROUPS.map((g) => {
          const items = OVERLAYS.filter((o) => o.group === g);
          const anyAvailable = items.some((o) => o.availability === 'available');
          return (
            <fieldset key={g} className="mb-3 last:mb-0">
              <div className="mb-1 flex items-center justify-between">
                <legend className="label-caps text-[10px]">{GROUP_LABELS[g]}</legend>
                {anyAvailable && (
                  <div className="flex gap-0.5">
                    <button type="button" aria-label={`Show ${GROUP_LABELS[g]}`} onClick={() => overlayVisibility.setGroup(g, true)} className="rounded-sm p-0.5 text-ink-400 hover:text-ink-100">
                      <Eye className="size-3.5" />
                    </button>
                    <button type="button" aria-label={`Hide ${GROUP_LABELS[g]}`} onClick={() => overlayVisibility.setGroup(g, false)} className="rounded-sm p-0.5 text-ink-400 hover:text-ink-100">
                      <EyeOff className="size-3.5" />
                    </button>
                  </div>
                )}
              </div>
              <ul className="space-y-px">
                {items.map((o) => {
                  const planned = o.availability === 'planned';
                  const on = vis[o.id];
                  return (
                    <li key={o.id} className="flex items-center gap-2 py-0.5">
                      <button
                        type="button"
                        role="switch"
                        aria-checked={on}
                        aria-label={o.label}
                        disabled={planned}
                        onClick={() => overlayVisibility.set(o.id, !on)}
                        className={cx(
                          'relative h-3.5 w-6 shrink-0 rounded-full transition-colors disabled:cursor-not-allowed',
                          planned ? 'bg-ink-750' : on ? 'bg-accent-600' : 'bg-ink-600',
                        )}
                      >
                        <span aria-hidden className={cx('absolute top-0.5 size-2.5 rounded-full bg-ink-50 transition-[left]', on ? 'left-3' : 'left-0.5', planned && 'bg-ink-500')} />
                      </button>
                      {o.color && <span aria-hidden className="h-0.5 w-3 shrink-0" style={{ background: o.color }} />}
                      <span className={cx('flex-1 truncate text-[12px]', planned ? 'text-ink-500' : 'text-ink-200')} title={o.source}>
                        {o.label}
                      </span>
                      {planned ? (
                        <span className="text-[10px] font-semibold tracking-wide text-ink-500">PLANNED</span>
                      ) : (
                        counts[o.id] !== undefined && <span className="num text-[10.5px] text-ink-500">{counts[o.id]}</span>
                      )}
                      {o.origin !== 'LFT_ANALYSIS' && (
                        <span className={cx('text-[9.5px] font-semibold tracking-wide', o.origin === 'EXECUTED_TRADE' ? 'text-warn-400' : 'text-info-400')}>
                          {ORIGIN_LABELS[o.origin].toUpperCase()}
                        </span>
                      )}
                    </li>
                  );
                })}
              </ul>
            </fieldset>
          );
        })}
        <p className="mt-2 border-t border-ink-750 pt-2 text-[10.5px] text-ink-500">
          Visibility affects this chart only. LFT keeps calculating, detecting and storing every overlay; strategies and risk controls are unaffected.
          Preferences are saved in this browser.
        </p>
      </div>
    </section>
  );
}
