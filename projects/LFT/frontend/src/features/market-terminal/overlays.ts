import { useSyncExternalStore } from 'react';

/**
 * LFT overlay registry. Visibility here is PRESENTATION ONLY: hiding an overlay never
 * stops its calculation, detection, persistence or any strategy/risk use. The terminal
 * always fetches and keeps the underlying analysis data; it only decides what to draw.
 */

export type OverlayGroup = 'movingAverages' | 'structure' | 'levels' | 'patterns' | 'trading' | 'panels';

export type OverlayId =
  | 'ema20'
  | 'ema50'
  | 'ema200'
  | 'swings'
  | 'bos'
  | 'choch'
  | 'support'
  | 'resistance'
  | 'liquidity'
  | 'fvg'
  | 'orderBlocks'
  | 'trendlines'
  | 'fibonacci'
  | 'signals'
  | 'entry'
  | 'stopLoss'
  | 'takeProfit'
  | 'trailingStop'
  | 'rsi'
  | 'adx'
  | 'di'
  | 'atr';

/** Who produced the object. Executed-trade annotations must never look like analysis. */
export type OverlayOrigin = 'LFT_ANALYSIS' | 'LFT_STRATEGY' | 'EXECUTED_TRADE';

export interface OverlayDef {
  id: OverlayId;
  label: string;
  group: OverlayGroup;
  origin: OverlayOrigin;
  /** 'available' = produced by the current backend. 'planned' = not implemented; cannot be shown. */
  availability: 'available' | 'planned';
  source?: string;
  color?: string;
}

export const GROUP_LABELS: Record<OverlayGroup, string> = {
  movingAverages: 'Moving averages',
  structure: 'Market structure',
  levels: 'Key levels',
  patterns: 'Patterns',
  trading: 'Trading annotations',
  panels: 'Indicator panels',
};

export const OVERLAYS: OverlayDef[] = [
  { id: 'ema20', label: 'EMA 20', group: 'movingAverages', origin: 'LFT_ANALYSIS', availability: 'available', source: 'Analysis indicators · EMA(20)', color: '#5b8def' },
  { id: 'ema50', label: 'EMA 50', group: 'movingAverages', origin: 'LFT_ANALYSIS', availability: 'available', source: 'Analysis indicators · EMA(50)', color: '#d9a440' },
  { id: 'ema200', label: 'EMA 200', group: 'movingAverages', origin: 'LFT_ANALYSIS', availability: 'available', source: 'Analysis indicators · EMA(200)', color: '#b07fe0' },
  { id: 'swings', label: 'Swing highs / lows', group: 'structure', origin: 'LFT_ANALYSIS', availability: 'available', source: 'Swing detection (lookback 5)' },
  { id: 'bos', label: 'Break of Structure', group: 'structure', origin: 'LFT_ANALYSIS', availability: 'available', source: 'Confirmed close through a swing level' },
  { id: 'choch', label: 'Change of Character', group: 'structure', origin: 'LFT_ANALYSIS', availability: 'available', source: 'Confirmed break against the established market bias' },
  { id: 'support', label: 'Support zones', group: 'levels', origin: 'LFT_ANALYSIS', availability: 'available', source: 'S/R clustering of swing lows', color: '#3fb27f' },
  { id: 'resistance', label: 'Resistance zones', group: 'levels', origin: 'LFT_ANALYSIS', availability: 'available', source: 'S/R clustering of swing highs', color: '#e05561' },
  { id: 'liquidity', label: 'Liquidity zones', group: 'levels', origin: 'LFT_ANALYSIS', availability: 'available', source: 'Equal highs / equal lows from confirmed swing pivots', color: '#d9a440' },
  { id: 'fvg', label: 'Fair Value Gaps', group: 'patterns', origin: 'LFT_ANALYSIS', availability: 'available', source: 'Three-candle imbalance zones · persisted analysis' },
  { id: 'orderBlocks', label: 'Order blocks', group: 'patterns', origin: 'LFT_ANALYSIS', availability: 'planned' },
  { id: 'trendlines', label: 'Trendlines', group: 'patterns', origin: 'LFT_ANALYSIS', availability: 'planned' },
  { id: 'fibonacci', label: 'Fibonacci levels', group: 'patterns', origin: 'LFT_ANALYSIS', availability: 'planned' },
  { id: 'signals', label: 'BUY / SELL signals', group: 'trading', origin: 'LFT_STRATEGY', availability: 'available', source: 'Latest strategy scan · GET /api/v1/strategies/{id}/scan/latest' },
  { id: 'entry', label: 'Entry', group: 'trading', origin: 'EXECUTED_TRADE', availability: 'planned' },
  { id: 'stopLoss', label: 'Stop-loss', group: 'trading', origin: 'EXECUTED_TRADE', availability: 'planned' },
  { id: 'takeProfit', label: 'Take-profit', group: 'trading', origin: 'EXECUTED_TRADE', availability: 'planned' },
  { id: 'trailingStop', label: 'Trailing stop', group: 'trading', origin: 'EXECUTED_TRADE', availability: 'planned' },
  { id: 'rsi', label: 'RSI 14', group: 'panels', origin: 'LFT_ANALYSIS', availability: 'available', source: 'Analysis indicators · RSI(14)' },
  { id: 'adx', label: 'ADX 14', group: 'panels', origin: 'LFT_ANALYSIS', availability: 'available', source: 'Analysis indicators · ADX(14)' },
  { id: 'di', label: 'DI+ / DI−', group: 'panels', origin: 'LFT_ANALYSIS', availability: 'available', source: 'Analysis indicators · DI_PLUS / DI_MINUS(14)' },
  { id: 'atr', label: 'ATR 14', group: 'panels', origin: 'LFT_ANALYSIS', availability: 'available', source: 'Analysis indicators · ATR(14)' },
];

export const ORIGIN_LABELS: Record<OverlayOrigin, string> = {
  LFT_ANALYSIS: 'LFT analysis',
  LFT_STRATEGY: 'LFT strategy',
  EXECUTED_TRADE: 'Executed trade',
};

const AVAILABLE = OVERLAYS.filter((o) => o.availability === 'available').map((o) => o.id);
export const STORAGE_KEY = 'lft.ui.overlay-visibility.v1';

export type Visibility = Record<OverlayId, boolean>;

function defaults(): Visibility {
  return Object.fromEntries(OVERLAYS.map((o) => [o.id, o.availability === 'available'])) as Visibility;
}

function load(): Visibility {
  const base = defaults();
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (!raw) return base;
    const parsed = JSON.parse(raw) as Partial<Record<string, unknown>>;
    for (const id of AVAILABLE) if (typeof parsed[id] === 'boolean') base[id] = parsed[id] as boolean;
  } catch {
    /* corrupt or unavailable storage: use defaults */
  }
  // Planned overlays can never be "on": there is nothing to draw.
  for (const o of OVERLAYS) if (o.availability === 'planned') base[o.id] = false;
  return base;
}

let current: Visibility | null = null;
const listeners = new Set<() => void>();

function get(): Visibility {
  if (!current) current = load();
  return current;
}

function commit(next: Visibility) {
  current = next;
  try {
    const persisted = Object.fromEntries(AVAILABLE.map((id) => [id, next[id]]));
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify(persisted));
  } catch {
    /* storage full or blocked: preference lasts for this session only */
  }
  listeners.forEach((l) => l());
}

function patch(ids: OverlayId[], value: boolean) {
  const next = { ...get() };
  for (const id of ids) if (AVAILABLE.includes(id)) next[id] = value;
  commit(next);
}

export const overlayVisibility = {
  get,
  isVisible: (id: OverlayId) => get()[id],
  set: (id: OverlayId, value: boolean) => patch([id], value),
  setGroup: (group: OverlayGroup, value: boolean) =>
    patch(OVERLAYS.filter((o) => o.group === group).map((o) => o.id), value),
  setAll: (value: boolean) => patch(AVAILABLE, value),
  subscribe: (l: () => void) => {
    listeners.add(l);
    return () => listeners.delete(l);
  },
  /** Test helper: forget the in-memory copy so the next read reloads from storage. */
  reset: () => {
    current = null;
  },
};

export function useOverlayVisibility(): Visibility {
  return useSyncExternalStore(overlayVisibility.subscribe, overlayVisibility.get, overlayVisibility.get);
}
