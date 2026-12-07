import { MousePointerClick, X } from 'lucide-react';
import { Tag } from '../../components/ui/StatusBadge';
import { ORIGIN_LABELS } from './overlays';
import type { Drawing } from './drawings';

export function DrawingInspector({
  selected,
  drawings,
  onSelect,
}: {
  selected: Drawing | null;
  drawings: Drawing[];
  onSelect: (d: Drawing | null) => void;
}) {
  return (
    <section aria-labelledby="insp-title" className="rounded-md border border-ink-700/80 bg-ink-850">
      <header className="flex items-center justify-between border-b border-ink-700/70 px-3 py-2">
        <h2 id="insp-title" className="text-[13px] font-semibold text-ink-100">Inspect drawing</h2>
        {selected && (
          <button type="button" onClick={() => onSelect(null)} aria-label="Clear selection" className="rounded-sm p-0.5 text-ink-400 hover:text-ink-100">
            <X className="size-3.5" />
          </button>
        )}
      </header>
      <div className="px-3 py-2">
        {selected ? (
          <>
            <div className="mb-1.5 flex items-center gap-2">
              <p className="num truncate text-[12.5px] font-semibold text-ink-50">{selected.title}</p>
              <Tag tone={selected.origin === 'EXECUTED_TRADE' ? 'warn' : 'accent'}>{ORIGIN_LABELS[selected.origin].toUpperCase()}</Tag>
            </div>
            <dl>
              {selected.details.map((d) => (
                <div key={d.label} className="flex items-baseline justify-between gap-3 border-b border-ink-750 py-1 last:border-0">
                  <dt className="shrink-0 text-[11.5px] text-ink-400">{d.label}</dt>
                  <dd className="min-w-0 text-right text-[11.5px] text-ink-100">{d.value}</dd>
                </div>
              ))}
            </dl>
          </>
        ) : (
          <p className="flex items-center gap-2 py-1 text-[11.5px] text-ink-400">
            <MousePointerClick aria-hidden className="size-3.5" /> Click a zone or swing marker on the chart, or choose one below.
          </p>
        )}
        {drawings.length > 0 && (
          <ul className="mt-2 max-h-40 space-y-px overflow-y-auto border-t border-ink-750 pt-2" aria-label="Visible LFT drawings">
            {drawings.map((d) => (
              <li key={d.id}>
                <button
                  type="button"
                  onClick={() => onSelect(d)}
                  aria-pressed={selected?.id === d.id}
                  className="num w-full truncate rounded-sm px-1.5 py-0.5 text-left text-[11.5px] text-ink-300 hover:bg-ink-800 aria-pressed:bg-ink-750 aria-pressed:text-ink-50"
                >
                  {d.title}
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </section>
  );
}
