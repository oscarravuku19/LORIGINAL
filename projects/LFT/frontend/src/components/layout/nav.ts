import {
  Activity,
  BarChart3,
  BrainCircuit,
  ClipboardList,
  LayoutDashboard,
  LineChart,
  ServerCog,
  Settings,
  ShieldAlert,
  type LucideIcon,
} from 'lucide-react';

/**
 * Navigation registry. Add a module by appending an entry here and a route in
 * app/router.tsx; the sidebar, top bar title and mobile drawer pick it up.
 */
export interface NavItem {
  path: string;
  label: string;
  icon: LucideIcon;
  /** Short description used for the page subtitle and tooltips. */
  summary: string;
  /** Data availability in this release: shown as a small marker in the sidebar. */
  availability: 'live' | 'partial' | 'pending';
  group: 'Monitor' | 'Operations' | 'System';
}

export const NAV_ITEMS: NavItem[] = [
  { path: '/', label: 'Overview', icon: LayoutDashboard, summary: 'Snapshot of everything LFT is doing.', availability: 'partial', group: 'Monitor' },
  { path: '/market', label: 'Market Terminal', icon: LineChart, summary: 'Live prices, indicators and strategy signals.', availability: 'live', group: 'Monitor' },
  { path: '/strategies', label: 'Strategy Intelligence', icon: BrainCircuit, summary: 'Strategies, scan results, checks and backtests.', availability: 'partial', group: 'Monitor' },
  { path: '/trades', label: 'Trade Operations', icon: Activity, summary: 'Candidates, positions, fills and execution status.', availability: 'partial', group: 'Operations' },
  { path: '/risk', label: 'Risk Centre', icon: ShieldAlert, summary: 'Limits, exposure, kill switch and risk decisions.', availability: 'partial', group: 'Operations' },
  { path: '/performance', label: 'Performance', icon: BarChart3, summary: 'Backtest and demo performance, kept separate.', availability: 'partial', group: 'Operations' },
  { path: '/system', label: 'System Monitor', icon: ServerCog, summary: 'Service health and pipelines.', availability: 'live', group: 'System' },
  { path: '/audit', label: 'Audit & Logs', icon: ClipboardList, summary: 'Searchable activity record.', availability: 'partial', group: 'System' },
  { path: '/settings', label: 'Settings', icon: Settings, summary: 'Session and read-only configuration.', availability: 'live', group: 'System' },
];

export function navItemFor(pathname: string): NavItem | undefined {
  if (pathname === '/') return NAV_ITEMS[0];
  return NAV_ITEMS.find((n) => n.path !== '/' && pathname.startsWith(n.path));
}
