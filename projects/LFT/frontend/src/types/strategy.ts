// Strategy Engine V1 API types (Java /api/v1/strategies). Analysis only: candidates are not orders.

export type DataStatus = 'VALID' | 'UNAVAILABLE' | 'STALE' | 'INSUFFICIENT' | 'INVALID';
export type DecisionStatus = 'CANDIDATE' | 'NO_TRADE' | 'DATA_NOT_VALID' | 'ERROR';
export type Direction = 'BUY' | 'SELL' | 'NONE';
export type Trend = 'BULLISH' | 'BEARISH' | 'NEUTRAL' | 'UNKNOWN';

export interface DataQuality {
  status: DataStatus;
  completedBars: number;
  excludedCurrent: number;
  lastOpenUtc: string | null;
  lastCloseUtc: string | null;
  checkedAt: string;
  reasons: string[];
}

export interface StrategyCheck {
  name: string;
  passed: boolean;
  detail: string;
}

export interface CandleRef {
  openTimeUtc: string;
  closeTimeUtc: string;
  serverTimeRaw: number;
  open: number;
  high: number;
  low: number;
  close: number;
}

export interface StrategyDecision {
  strategyId: string;
  strategyVersion: string;
  symbol: string;
  signalTimeframe: string;
  status: DecisionStatus;
  direction: Direction;
  trend: Trend;
  entryReference: number | null;
  stopLoss: number | null;
  takeProfit: number | null;
  riskReward: number | null;
  /** Keyed "H4.EMA_50", "H1.RSI_14", ... */
  indicators: Record<string, number>;
  candles: Record<string, CandleRef>;
  dataQuality: Record<string, DataQuality>;
  checks: StrategyCheck[];
  reasons: string[];
  evaluatedAt: string;
}

export interface ScanReport {
  strategyId: string;
  strategyVersion: string;
  startedAt: string;
  completedAt: string;
  symbols: string[];
  statusCounts: Record<DecisionStatus, number>;
  candidates: StrategyDecision[];
  results: StrategyDecision[];
}

export interface TimeframeRequirement {
  timeframe: string;
  barsToFetch: number;
  minBars: number;
  indicators: { emaPeriods: number[]; rsiPeriod: number | null; atrPeriod: number | null };
}

export interface StrategyInfo {
  id: string;
  name: string;
  version: string;
  description: string;
  signalTimeframe: string;
  requirements: TimeframeRequirement[];
  parameters: Record<string, unknown>;
  defaultSymbols: string[];
  lastAnalysisAt: string | null;
  lastStatusCounts: Partial<Record<DecisionStatus, number>>;
  /** Always false in V1: no order placement exists. */
  executionEnabled: false;
}
