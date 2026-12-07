import { QueryClient } from '@tanstack/react-query';
import type { ScanReport, StrategyDecision, StrategyInfo } from '../types/strategy';
import type { CandidateDetailView, CandidateView } from '../types/ops';

export function testQueryClient(): QueryClient {
  return new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: 0 }, mutations: { retry: false } } });
}

export const candidate = (o: Partial<CandidateView> = {}): CandidateView => ({
  id: 'cand-1',
  status: 'RISK_APPROVED',
  strategyId: 'trend-pullback',
  symbol: 'EURUSD',
  timeframe: 'H1',
  direction: 'BUY',
  entry: 1.1,
  stopLoss: 1.09,
  takeProfit: 1.12,
  riskReward: 2,
  signalBarOpenUtc: '2026-01-02T10:00:00Z',
  createdAt: '2026-01-02T11:00:01Z',
  expiresAt: '2026-01-02T12:00:00Z',
  positionTicket: null,
  ...o,
});

export const candidateDetail = (o: Partial<CandidateDetailView> = {}): CandidateDetailView => ({
  ...candidate(),
  events: [{ id: 'e1', at: '2026-01-02T11:00:01Z', fromStatus: 'CREATED', toStatus: 'RISK_APPROVED', type: null, actor: 'risk-gateway', message: 'All checks passed' }],
  riskDecision: { id: 'd1', evaluatedAt: '2026-01-02T11:00:01Z', outcome: 'APPROVED', symbol: 'EURUSD', side: 'BUY', strategyId: null, candidateId: 'cand-1', riskAmount: 25, riskPercent: 0.25, rewardRisk: 2, reasons: [], checks: [{ name: 'daily-loss', passed: true, detail: 'within limit' }] },
  executions: [],
  reasons: [],
  checks: [],
  ...o,
});

export const strategyInfo: StrategyInfo = {
  id: 'trend-pullback',
  name: 'Trend Pullback',
  version: '1.0',
  description: 'Trades pullbacks in the H4 trend.',
  signalTimeframe: 'H1',
  requirements: [{ timeframe: 'H1', barsToFetch: 300, minBars: 210, indicators: { emaPeriods: [50], rsiPeriod: 14, atrPeriod: 14 } }],
  parameters: { rsiPeriod: 14, minRewardRisk: 2 },
  defaultSymbols: ['EURUSD', 'GBPUSD'],
  lastAnalysisAt: '2026-01-02T11:00:00Z',
  lastStatusCounts: { CANDIDATE: 1, NO_TRADE: 1 },
  executionEnabled: false,
};

export function decision(o: Partial<StrategyDecision> = {}): StrategyDecision {
  return {
    strategyId: 'trend-pullback',
    strategyVersion: '1.0',
    symbol: 'EURUSD',
    signalTimeframe: 'H1',
    status: 'CANDIDATE',
    direction: 'BUY',
    trend: 'BULLISH',
    entryReference: 1.1,
    stopLoss: 1.09,
    takeProfit: 1.12,
    riskReward: 2,
    indicators: {},
    candles: { H1: { openTimeUtc: '2026-01-02T09:00:00Z', closeTimeUtc: '2026-01-02T10:00:00Z', serverTimeRaw: 1_767_348_000, open: 1.1, high: 1.11, low: 1.09, close: 1.1 } },
    dataQuality: { H1: { status: 'VALID', completedBars: 300, excludedCurrent: 1, lastOpenUtc: null, lastCloseUtc: null, checkedAt: '', reasons: [] } },
    checks: [
      { name: 'trend-aligned', passed: true, detail: 'EMA50 above EMA200' },
      { name: 'rsi-reset', passed: false, detail: 'RSI 61 above 45' },
    ],
    reasons: ['rsi-reset failed'],
    evaluatedAt: '2026-01-02T11:00:00Z',
    ...o,
  };
}

export function scanReport(results: StrategyDecision[] = [decision(), decision({ symbol: 'GBPUSD', status: 'NO_TRADE', direction: 'NONE' })]): ScanReport {
  return {
    strategyId: 'trend-pullback',
    strategyVersion: '1.0',
    startedAt: '2026-01-02T11:00:00Z',
    completedAt: '2026-01-02T11:00:05Z',
    symbols: results.map((r) => r.symbol),
    statusCounts: { CANDIDATE: 1, NO_TRADE: 1, DATA_NOT_VALID: 0, ERROR: 0 },
    candidates: results.filter((r) => r.status === 'CANDIDATE'),
    results,
  };
}
