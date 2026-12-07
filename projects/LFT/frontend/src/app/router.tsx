import { lazy } from 'react';
import { createBrowserRouter, Navigate } from 'react-router';
import { AppShell } from '../components/layout/AppShell';
import { LoginPage } from '../features/auth/LoginPage';
import { RegisterPage } from '../features/auth/RegisterPage';
import { PublicOnly, RequireAuth } from '../features/auth/RequireAuth';

const OverviewPage = lazy(() => import('../features/overview/OverviewPage'));
const MarketIntelligencePage = lazy(() => import('../features/market-intelligence/MarketIntelligencePage'));
const StrategiesPage = lazy(() => import('../features/strategies/StrategiesPage'));
const TradeOperationsPage = lazy(() => import('../features/trade-operations/TradeOperationsPage'));
const RiskCentrePage = lazy(() => import('../features/risk/RiskCentrePage'));
const PerformancePage = lazy(() => import('../features/performance/PerformancePage'));
const SystemMonitorPage = lazy(() => import('../features/system-monitor/SystemMonitorPage'));
const AuditPage = lazy(() => import('../features/audit/AuditPage'));
const SettingsPage = lazy(() => import('../features/settings/SettingsPage'));

export const routes = [
  {
    element: <PublicOnly />,
    children: [
      { path: '/login', element: <LoginPage /> },
      { path: '/register', element: <RegisterPage /> },
    ],
  },
  {
    element: <RequireAuth />,
    children: [
      {
        element: <AppShell />,
        children: [
          { index: true, element: <OverviewPage /> },
          { path: 'market', element: <MarketIntelligencePage /> },
          { path: 'strategies', element: <StrategiesPage /> },
          { path: 'trades', element: <TradeOperationsPage /> },
          { path: 'risk', element: <RiskCentrePage /> },
          { path: 'performance', element: <PerformancePage /> },
          { path: 'system', element: <SystemMonitorPage /> },
          { path: 'audit', element: <AuditPage /> },
          { path: 'settings', element: <SettingsPage /> },
        ],
      },
    ],
  },
  { path: '*', element: <Navigate to="/" replace /> },
];

export function createRouter() {
  return createBrowserRouter(routes);
}
