import { Suspense, useState } from 'react';
import { Outlet, useLocation } from 'react-router';
import { useMarketStatus, useSystemHealth } from '../../hooks/queries';
import { useServiceTransitionWatcher } from '../../hooks/useActivity';
import { ErrorBoundary } from '../ui/ErrorBoundary';
import { Loading } from '../ui/States';
import { Sidebar } from './Sidebar';
import { TopBar } from './TopBar';

export function AppShell() {
  const [open, setOpen] = useState(false);
  const { pathname } = useLocation();
  const health = useSystemHealth();
  const market = useMarketStatus();
  useServiceTransitionWatcher(market.data, health.isError ? false : health.data ? true : undefined);

  return (
    <div className="flex h-full">
      <a href="#lft-main" className="sr-only focus:not-sr-only focus:absolute focus:left-2 focus:top-2 focus:z-50 focus:rounded-sm focus:bg-ink-800 focus:px-3 focus:py-1.5">
        Skip to content
      </a>
      <Sidebar open={open} onClose={() => setOpen(false)} />
      <div className="flex min-w-0 flex-1 flex-col">
        <TopBar onMenu={() => setOpen(true)} />
        <main id="lft-main" className="min-w-0 flex-1 overflow-y-auto px-4 py-5 sm:px-6 lg:px-8">
          <div className="mx-auto max-w-[1600px]">
            <ErrorBoundary resetKey={pathname}>
              <Suspense fallback={<Loading label="Loading view…" />}>
                <Outlet />
              </Suspense>
            </ErrorBoundary>
          </div>
        </main>
      </div>
    </div>
  );
}
