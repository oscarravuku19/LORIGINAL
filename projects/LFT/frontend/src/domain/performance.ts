import type { BrokerDealView } from '../types/ops';

/**
 * DEMO performance derived ONLY from real broker deals (GET /api/v1/broker/deals).
 * Nothing here is estimated or simulated: with no closed positions every function returns an empty result.
 * Amounts are in the account currency. The equity curve is realised P/L (profit + commission + swap + fee)
 * accumulated from zero at the start of the window; it is not the account's equity history.
 */

export interface ClosedTrade {
  positionId: number;
  symbol: string;
  /** Raw broker server wall-clock seconds of the last closing deal. */
  closedRaw: number;
  net: number;
  strategyId: string | null;
}

export interface PerfStats {
  trades: number;
  wins: number;
  losses: number;
  winRate: number | null;
  grossProfit: number;
  grossLoss: number;
  /** null when there are no losing trades (undefined, not infinite). */
  profitFactor: number | null;
  netProfit: number;
  averageWin: number | null;
  averageLoss: number | null;
  expectancy: number | null;
  maxDrawdown: number;
  curve: Array<{ time: number; equity: number; drawdown: number }>;
}

const CLOSING = new Set(['OUT', 'INOUT', 'OUT_BY']);
const TRADE_TYPES = new Set(['BUY', 'SELL']);

export function closedTradesFromDeals(deals: BrokerDealView[], strategyByPosition?: ReadonlyMap<number, string>): ClosedTrade[] {
  const byPos = new Map<number, BrokerDealView[]>();
  for (const d of deals) {
    if (d.positionId === null || d.positionId === 0 || !TRADE_TYPES.has(d.type.toUpperCase())) continue;
    const list = byPos.get(d.positionId) ?? [];
    list.push(d);
    byPos.set(d.positionId, list);
  }
  const out: ClosedTrade[] = [];
  for (const [positionId, list] of byPos) {
    const closing = list.filter((d) => CLOSING.has(d.entry.toUpperCase()));
    if (closing.length === 0) continue;
    const closedRaw = Math.max(...closing.map((d) => d.timeRaw ?? 0));
    out.push({
      positionId,
      symbol: list[0]!.symbol,
      closedRaw,
      net: list.reduce((s, d) => s + d.profit + d.commission + d.swap + d.fee, 0),
      strategyId: strategyByPosition?.get(positionId) ?? null,
    });
  }
  return out.sort((a, b) => a.closedRaw - b.closedRaw);
}

export function computeStats(trades: ClosedTrade[]): PerfStats {
  const sorted = [...trades].sort((a, b) => a.closedRaw - b.closedRaw);
  let cum = 0;
  let peak = 0;
  let maxDd = 0;
  const curve: PerfStats['curve'] = [];
  for (const t of sorted) {
    cum += t.net;
    peak = Math.max(peak, cum);
    const dd = peak - cum;
    maxDd = Math.max(maxDd, dd);
    curve.push({ time: t.closedRaw, equity: cum, drawdown: -dd });
  }
  const wins = sorted.filter((t) => t.net > 0);
  const losses = sorted.filter((t) => t.net < 0);
  const grossProfit = wins.reduce((s, t) => s + t.net, 0);
  const grossLoss = Math.abs(losses.reduce((s, t) => s + t.net, 0));
  const n = sorted.length;
  return {
    trades: n,
    wins: wins.length,
    losses: losses.length,
    winRate: n ? wins.length / n : null,
    grossProfit,
    grossLoss,
    profitFactor: grossLoss > 0 ? grossProfit / grossLoss : null,
    netProfit: cum,
    averageWin: wins.length ? grossProfit / wins.length : null,
    averageLoss: losses.length ? -grossLoss / losses.length : null,
    expectancy: n ? cum / n : null,
    maxDrawdown: maxDd,
    curve,
  };
}

export function groupStats(trades: ClosedTrade[], key: (t: ClosedTrade) => string | null): Array<{ key: string; stats: PerfStats }> {
  const groups = new Map<string, ClosedTrade[]>();
  for (const t of trades) {
    const k = key(t);
    if (k === null) continue;
    groups.set(k, [...(groups.get(k) ?? []), t]);
  }
  return [...groups.entries()].map(([k, list]) => ({ key: k, stats: computeStats(list) })).sort((a, b) => b.stats.netProfit - a.stats.netProfit);
}
