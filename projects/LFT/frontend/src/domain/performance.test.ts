import { describe, expect, it } from 'vitest';
import { closedTradesFromDeals, computeStats, groupStats } from './performance';
import type { BrokerDealView } from '../types/ops';

let t = 1000;
const deal = (o: Partial<BrokerDealView>): BrokerDealView => ({
  ticket: t++,
  order: null,
  positionId: 1,
  symbol: 'EURUSD',
  type: 'BUY',
  entry: 'IN',
  volume: 0.1,
  price: 1.1,
  profit: 0,
  commission: 0,
  swap: 0,
  fee: 0,
  timeRaw: t,
  magic: null,
  comment: null,
  ...o,
});

describe('demo performance from broker deals', () => {
  it('returns nothing when there are no deals', () => {
    expect(closedTradesFromDeals([])).toEqual([]);
    const s = computeStats([]);
    expect(s).toMatchObject({ trades: 0, winRate: null, profitFactor: null, expectancy: null, netProfit: 0, maxDrawdown: 0, curve: [] });
  });

  it('ignores open positions and balance operations', () => {
    const deals = [deal({ positionId: 1, entry: 'IN' }), deal({ positionId: 0, type: 'BALANCE', entry: 'IN', profit: 1000 })];
    expect(closedTradesFromDeals(deals)).toEqual([]);
  });

  it('nets profit, commission, swap and fee across a position and uses the closing time', () => {
    const deals = [
      deal({ positionId: 7, entry: 'IN', commission: -2, timeRaw: 100 }),
      deal({ positionId: 7, entry: 'OUT', type: 'SELL', profit: 30, commission: -2, swap: -1, timeRaw: 500 }),
    ];
    expect(closedTradesFromDeals(deals)).toEqual([{ positionId: 7, symbol: 'EURUSD', closedRaw: 500, net: 25, strategyId: null }]);
  });

  it('computes win rate, profit factor, expectancy and drawdown from the sequence', () => {
    const mk = (id: number, net: number, at: number) => ({ positionId: id, symbol: id % 2 ? 'EURUSD' : 'GBPUSD', closedRaw: at, net, strategyId: id > 2 ? 'trend-pullback' : null });
    const trades = [mk(1, 100, 1), mk(2, -40, 2), mk(3, -30, 3), mk(4, 50, 4)];
    const s = computeStats(trades);
    expect(s).toMatchObject({ trades: 4, wins: 2, losses: 2, winRate: 0.5, netProfit: 80, grossProfit: 150, grossLoss: 70, maxDrawdown: 70 });
    expect(s.profitFactor).toBeCloseTo(150 / 70);
    expect(s.expectancy).toBe(20);
    expect(s.curve.map((p) => p.equity)).toEqual([100, 60, 30, 80]);
    expect(s.curve.at(-1)?.drawdown).toBe(-20);
  });

  it('reports profit factor as null (not infinity) with no losing trades', () => {
    expect(computeStats([{ positionId: 1, symbol: 'A', closedRaw: 1, net: 10, strategyId: null }]).profitFactor).toBeNull();
  });

  it('groups by instrument and skips unattributed strategies', () => {
    const trades = [
      { positionId: 1, symbol: 'EURUSD', closedRaw: 1, net: 10, strategyId: null },
      { positionId: 2, symbol: 'GBPUSD', closedRaw: 2, net: -5, strategyId: 's1' },
    ];
    expect(groupStats(trades, (x) => x.symbol).map((g) => g.key)).toEqual(['EURUSD', 'GBPUSD']);
    expect(groupStats(trades, (x) => x.strategyId).map((g) => g.key)).toEqual(['s1']);
  });
});
