import { NavLink } from 'react-router';
import { X } from 'lucide-react';
import { Brand } from '../../features/auth/AuthLayout';
import { cx } from '../ui/cx';
import { NAV_ITEMS, type NavItem } from './nav';

const GROUPS: NavItem['group'][] = ['Monitor', 'Operations', 'System'];

const AVAIL: Record<NavItem['availability'], { cls: string; title: string }> = {
  live: { cls: 'bg-up-500', title: 'Backed by live backend data' },
  partial: { cls: 'bg-warn-500', title: 'Partially backed by backend data' },
  pending: { cls: 'bg-ink-500', title: 'Backend endpoints not implemented yet' },
};

export function Sidebar({ open, onClose }: { open: boolean; onClose: () => void }) {
  return (
    <>
      {/* Mobile overlay */}
      <div
        aria-hidden
        onClick={onClose}
        className={cx('fixed inset-0 z-30 bg-black/60 lg:hidden', open ? 'block' : 'hidden')}
      />
      <aside
        id="lft-sidebar"
        aria-label="Primary"
        className={cx(
          'fixed inset-y-0 left-0 z-40 flex w-60 flex-col border-r border-ink-800 bg-ink-900 transition-transform lg:static lg:translate-x-0',
          open ? 'translate-x-0' : '-translate-x-full',
        )}
      >
        <div className="flex h-14 items-center justify-between border-b border-ink-800 px-4">
          <Brand />
          <button type="button" onClick={onClose} className="rounded-sm p-1 text-ink-400 hover:text-ink-100 lg:hidden" aria-label="Close navigation">
            <X className="size-4" />
          </button>
        </div>
        <nav className="flex-1 overflow-y-auto px-2 py-3">
          {GROUPS.map((g) => (
            <div key={g} className="mb-4">
              <p className="label-caps px-2.5 pb-1.5 text-[10px] text-ink-500">{g}</p>
              <ul className="space-y-px">
                {NAV_ITEMS.filter((n) => n.group === g).map((n) => (
                  <li key={n.path}>
                    <NavLink
                      to={n.path}
                      end={n.path === '/'}
                      onClick={onClose}
                      title={n.summary}
                      className={({ isActive }) =>
                        cx(
                          'group flex items-center gap-2.5 rounded-sm px-2.5 py-1.5 text-[13px]',
                          isActive ? 'bg-ink-750 text-ink-50 shadow-[inset_2px_0_0_var(--color-accent-500)]' : 'text-ink-300 hover:bg-ink-800 hover:text-ink-100',
                        )
                      }
                    >
                      <n.icon aria-hidden className="size-4 shrink-0 opacity-80" />
                      <span className="flex-1 truncate">{n.label}</span>
                      <span aria-label={AVAIL[n.availability].title} title={AVAIL[n.availability].title} className={cx('size-1.5 rounded-full', AVAIL[n.availability].cls)} />
                    </NavLink>
                  </li>
                ))}
              </ul>
            </div>
          ))}
        </nav>
        <div className="border-t border-ink-800 px-4 py-3 text-[11px] text-ink-500">
          <p>Phase 1 · read-only supervision</p>
          <p className="mt-0.5">No order execution controls.</p>
        </div>
      </aside>
    </>
  );
}
