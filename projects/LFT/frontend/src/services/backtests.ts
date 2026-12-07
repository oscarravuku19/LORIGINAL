import { api, unwrap } from '../lib/http';
import { asArr, asObj, isObj, listOf, num, pick, str, strList } from '../lib/tolerant';
import type { ApiEnvelope } from '../types/api';
import type { BacktestDetail, BacktestMetrics, BacktestSummary, BacktestTradeView } from '../types/ops';

const enc = encodeURIComponent;

function toMetrics(raw: unknown): BacktestMetrics {
  const o = asObj(raw);
  const wr = num(pick(o, 'winRate', 'win_rate'));
  return {
    trades: num(pick(o, 'trades', 'totalTrades', 'tradeCount')),
    // Accept 0..1 or 0..100 percentages: >1 is treated as a percentage.
    winRate: wr === null ? null : wr > 1 ? wr / 100 : wr,
    profitFactor: num(pick(o, 'profitFactor', 'profit_factor')),
    netProfit: num(pick(o, 'netProfit', 'net_profit', 'totalProfit')),
    maxDrawdown: num(pick(o, 'maxDrawdown', 'max_drawdown', 'maxDrawdownAmount')),
    expectancy: num(pick(o, 'expectancy')),
    averageWin: num(pick(o, 'averageWin', 'avgWin')),
    averageLoss: num(pick(o, 'averageLoss', 'avgLoss')),
  };
}

export function toBacktestSummary(raw: unknown, index = 0): BacktestSummary {
  const o = asObj(raw);
  const symbols = pick(o, 'symbols');
  const sym = str(pick(o, 'symbol'));
  const createdAt = str(pick(o, 'createdAt', 'startedAt'));
  return {
    id: str(pick(o, 'id', 'backtestId')) ?? `backtest-${createdAt ?? index}`,
    strategyId: str(pick(o, 'strategyId')),
    symbols: Array.isArray(symbols) ? strList(symbols) : sym ? [sym] : [],
    timeframe: str(pick(o, 'timeframe', 'signalTimeframe')),
    from: str(pick(o, 'from', 'fromUtc', 'startTime')),
    to: str(pick(o, 'to', 'toUtc', 'endTime')),
    createdAt,
    status: str(pick(o, 'status')),
    // Metrics may be nested under metrics/summary/result or flat.
    metrics: toMetrics(isObj(o.metrics) ? o.metrics : isObj(o.summary) ? o.summary : isObj(o.result) ? o.result : o),
  };
}

function toTrade(raw: unknown): BacktestTradeView {
  const o = asObj(raw);
  return {
    symbol: str(pick(o, 'symbol')),
    direction: str(pick(o, 'direction', 'side')),
    openedAt: str(pick(o, 'openedAt', 'entryTime', 'openTime')),
    closedAt: str(pick(o, 'closedAt', 'exitTime', 'closeTime')),
    profit: num(pick(o, 'profit', 'pnl', 'netProfit')),
  };
}

export function toBacktestDetail(raw: unknown): BacktestDetail {
  const o = asObj(raw);
  const summary = toBacktestSummary(o);
  const curve = asArr(pick(o, 'equityCurve', 'equity_curve'))
    .map((p) => {
      const po = asObj(p);
      const time = str(pick(po, 'time', 'at', 'timestamp'));
      const equity = num(pick(po, 'equity', 'value', 'balance'));
      return time && equity !== null ? { time, equity } : null;
    })
    .filter((p): p is { time: string; equity: number } => p !== null);
  return {
    ...summary,
    equityCurve: curve,
    trades: asArr(pick(o, 'trades', 'tradeList')).map(toTrade),
    assumptions: strList(pick(o, 'assumptions', 'notes', 'warnings')),
  };
}

export async function getBacktests(): Promise<BacktestSummary[]> {
  const data = unwrap(await api.get<ApiEnvelope<unknown>>('/api/v1/backtests'));
  return listOf(data, 'backtests').map(toBacktestSummary);
}

export async function getBacktest(id: string): Promise<BacktestDetail> {
  return toBacktestDetail(unwrap(await api.get<ApiEnvelope<unknown>>(`/api/v1/backtests/${enc(id)}`)));
}
