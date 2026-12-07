import { useEffect, useState } from 'react';
import { LogOut, Menu, ShieldOff, UserCircle2 } from 'lucide-react';
import { useLocation } from 'react-router';
import { useAuth } from '../../features/auth/AuthProvider';
import { useMarketStatus, useSystemHealth } from '../../hooks/queries';
import { javaStatus, mt5Status, pythonStatus, type StatusItem } from '../../domain/status';
import { StatusBadge } from '../ui/StatusBadge';
import { navItemFor } from './nav';

function UtcClock() {
  const [now, setNow] = useState(() => new Date());
  useEffect(() => {
    const t = window.setInterval(() => setNow(new Date()), 1000);
    return () => window.clearInterval(t);
  }, []);
  return (
    <time dateTime={now.toISOString()} className="num hidden text-[12px] text-ink-300 md:block" aria-label="Current UTC time">
      {now.toISOString().slice(11, 19)} <span className="text-ink-500">UTC</span>
    </time>
  );
}

function Indicator({ label, item }: { label: string; item: StatusItem }) {
  return (
    <div className="hidden items-center gap-1.5 xl:flex" title={item.detail}>
      <span className="text-[11px] text-ink-400">{label}</span>
      <StatusBadge status={item.status} label={label} />
    </div>
  );
}

export function TopBar({ onMenu }: { onMenu: () => void }) {
  const { user, logout } = useAuth();
  const { pathname } = useLocation();
  const nav = navItemFor(pathname);
  const health = useSystemHealth();
  const market = useMarketStatus();
  const [busy, setBusy] = useState(false);

  return (
    <header className="sticky top-0 z-20 flex h-14 items-center gap-3 border-b border-ink-800 bg-ink-950/95 px-4 backdrop-blur">
      <button type="button" onClick={onMenu} className="rounded-sm p-1.5 text-ink-300 hover:bg-ink-800 lg:hidden" aria-label="Open navigation" aria-controls="lft-sidebar">
        <Menu className="size-5" />
      </button>
      <p className="min-w-0 truncate text-[13px] font-medium text-ink-200">{nav?.label ?? 'LFT'}</p>

      <div className="ml-auto flex items-center gap-4">
        <Indicator label="Java" item={javaStatus(health)} />
        <Indicator label="Python" item={pythonStatus(market)} />
        <Indicator label="MT5" item={mt5Status(market)} />
        <span
          className="inline-flex items-center gap-1.5 rounded-sm border border-ink-600 bg-ink-850 px-2 py-1 text-[11px] font-semibold tracking-wide text-ink-200"
          title="No execution path exists in the backend. LFT cannot place orders."
        >
          <ShieldOff aria-hidden className="size-3.5 text-ink-400" />
          EXECUTION DISABLED
        </span>
        <UtcClock />
        <div className="flex items-center gap-2 border-l border-ink-800 pl-3">
          <UserCircle2 aria-hidden className="hidden size-5 text-ink-400 sm:block" />
          <div className="hidden min-w-0 leading-tight sm:block">
            <p className="truncate text-[12px] text-ink-100">{user ? `${user.firstName} ${user.lastName}` : '—'}</p>
            <p className="truncate text-[10.5px] text-ink-500">{user?.role}</p>
          </div>
          <button
            type="button"
            disabled={busy}
            onClick={() => {
              setBusy(true);
              void logout().finally(() => setBusy(false));
            }}
            className="rounded-sm p-1.5 text-ink-400 hover:bg-ink-800 hover:text-ink-100 disabled:opacity-50"
            aria-label="Sign out"
            title="Sign out"
          >
            <LogOut className="size-4" />
          </button>
        </div>
      </div>
    </header>
  );
}
