import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../lib/http', async (orig) => {
  const actual = await orig<typeof import('../lib/http')>();
  return { ...actual, api: { get: vi.fn(), post: vi.fn() } };
});
import { api } from '../lib/http';
import { getBrokerAccount, getBrokerDeals, getBrokerPositions } from './broker';
import { getKillSwitch, getRiskConfig, getRiskDecisions, getRiskExposure, setKillSwitch } from './risk';
import { cancelCandidate, executeCandidate, getCandidate, getCandidates, getExecutionStatus, runScanner } from './candidates';
import { getBacktest, getBacktests } from './backtests';
import { getDataHealth, getJavaTick, getSystemMonitor } from './monitor';

const get = vi.mocked(api.get);
const post = vi.mocked(api.post);

const env = (data: unknown, message = 'ok') => ({ status: 200, data: { success: true, message, data, timestamp: '' } });

beforeEach(() => {
  get.mockReset();
  post.mockReset();
});

describe('broker service', () => {
  it('reads the Python snake_case account and coerces decimal strings', async () => {
    get.mockResolvedValue(env({ login: 1, server: 'MetaQuotes-Demo', currency: 'USD', balance: '10000.50', equity: 10010, margin_free: '9900', trade_mode: 'DEMO', trade_allowed: true }));
    const a = await getBrokerAccount();
    expect(get).toHaveBeenCalledWith('/api/v1/broker/account');
    expect(a).toMatchObject({ balance: 10000.5, equity: 10010, marginFree: 9900, tradeMode: 'DEMO', tradeAllowed: true });
    expect(a.margin).toBeNull(); // missing stays null, never 0
  });

  it('maps positions, drops malformed rows and accepts a wrapped list', async () => {
    get.mockResolvedValue(env({ positions: [{ ticket: 5, symbol: 'EURUSD', type: 'BUY', volume: '0.1', price_open: '1.1', sl: 1.09, tp: 0, profit: -2 }, { symbol: 'X' }] }));
    const rows = await getBrokerPositions();
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({ ticket: 5, priceOpen: 1.1, sl: 1.09, tp: 0, profit: -2 });
  });

  it('sends the UTC window to the deals endpoint', async () => {
    get.mockResolvedValue(env([{ ticket: 1, symbol: 'EURUSD', type: 'BUY', entry: 'OUT', position_id: 9, profit: 4, commission: -1, time_raw: 100 }]));
    const deals = await getBrokerDeals('2026-01-01T00:00:00Z', '2026-02-01T00:00:00Z');
    expect(get).toHaveBeenCalledWith('/api/v1/broker/deals', { params: { from: '2026-01-01T00:00:00Z', to: '2026-02-01T00:00:00Z' } });
    expect(deals[0]).toMatchObject({ positionId: 9, profit: 4, commission: -1, swap: 0 });
  });

  it('propagates 404 so the UI can show "not available yet"', async () => {
    get.mockRejectedValue(Object.assign(new Error('nf'), { status: 404 }));
    await expect(getBrokerPositions()).rejects.toBeDefined();
  });
});

describe('risk service', () => {
  it('keeps every configuration key the backend reports', async () => {
    get.mockResolvedValue(env({ riskPerTradePercent: 0.25, blockedSessionsUtc: ['21:00-23:00'] }));
    const cfg = await getRiskConfig();
    expect(cfg.entries.map((e) => e.key)).toEqual(['riskPerTradePercent', 'blockedSessionsUtc']);
    expect(cfg.get('riskPerTradePercent')).toBe(0.25);
  });

  it('derives daily loss used from P/L and the limit only when both are reported', async () => {
    get.mockResolvedValue(env({ dailyPnl: -50, dailyLossLimitAmount: 100, perCurrency: { EUR: { openRiskAmount: 10, openRiskPercent: 0.1 } } }));
    const e = await getRiskExposure();
    expect(e.dailyLossUsed).toBeCloseTo(0.5);
    expect(e.perCurrency[0]).toMatchObject({ name: 'EUR', openRiskAmount: 10 });
    get.mockResolvedValue(env({ dailyPnl: -50 }));
    expect((await getRiskExposure()).dailyLossUsed).toBeNull();
  });

  it('posts the kill switch change with the reason and returns the backend message', async () => {
    post.mockResolvedValue(env({ engaged: true, reason: 'manual halt', actor: 'sup' }, 'Kill switch engaged by sup.'));
    const r = await setKillSwitch(true, 'manual halt');
    expect(post).toHaveBeenCalledWith('/api/v1/risk/kill-switch', { engaged: true, reason: 'manual halt' });
    expect(r.message).toBe('Kill switch engaged by sup.');
    expect(r.state.engaged).toBe(true);
  });

  it('reads kill switch state and decision history with a limit', async () => {
    get.mockResolvedValueOnce(env({ engaged: false }));
    expect((await getKillSwitch()).engaged).toBe(false);
    get.mockResolvedValueOnce(env([{ outcome: 'REJECTED', symbol: 'EURUSD', reasons: ['spread too wide'], checks: [{ name: 'spread', passed: false, detail: 'x' }] }]));
    const d = await getRiskDecisions(10);
    expect(get).toHaveBeenLastCalledWith('/api/v1/risk/decisions', { params: { limit: 10 } });
    expect(d[0]).toMatchObject({ outcome: 'REJECTED', reasons: ['spread too wide'] });
    expect(d[0]?.checks[0]?.passed).toBe(false);
  });
});

describe('candidates, execution and scanner services', () => {
  it('filters candidates by status', async () => {
    get.mockResolvedValue(env([{ id: 'c1', status: 'RISK_APPROVED', symbol: 'EURUSD', direction: 'BUY', entryReference: 1.1 }]));
    const rows = await getCandidates('RISK_APPROVED', 25);
    expect(get).toHaveBeenCalledWith('/api/v1/candidates', { params: { status: 'RISK_APPROVED', limit: 25 } });
    expect(rows[0]).toMatchObject({ id: 'c1', entry: 1.1 });
  });

  it('parses a candidate detail with events, risk decision and execution records', async () => {
    get.mockResolvedValue(
      env({
        candidate: { id: 'c1', status: 'FAILED', symbol: 'EURUSD' },
        events: [{ id: 'e1', fromStatus: 'CREATED', toStatus: 'RISK_APPROVED', at: '2026-01-01T00:00:00Z' }],
        riskDecision: { outcome: 'APPROVED', checks: [] },
        executions: [{ id: 'x1', status: 'REJECTED', retcode: 10019, retcode_name: 'NO_MONEY', broker_comment: 'No money' }],
      }),
    );
    const d = await getCandidate('c1');
    expect(d.events).toHaveLength(1);
    expect(d.riskDecision?.outcome).toBe('APPROVED');
    expect(d.executions[0]).toMatchObject({ retcode: 10019, retcodeName: 'NO_MONEY', brokerComment: 'No money' });
  });

  it('returns the backend message for cancel, execute and scanner run', async () => {
    post.mockResolvedValue(env({}, 'Cancelled.'));
    expect((await cancelCandidate('c1', 'stale')).message).toBe('Cancelled.');
    expect(post).toHaveBeenCalledWith('/api/v1/candidates/c1/cancel', { reason: 'stale' });
    post.mockResolvedValue(env({}, 'Execution is disabled.'));
    expect((await executeCandidate('c1')).message).toBe('Execution is disabled.');
    expect(post).toHaveBeenLastCalledWith('/api/v1/execution/candidates/c1/execute', {});
    post.mockResolvedValue(env({}, 'Scan started.'));
    expect((await runScanner()).message).toBe('Scan started.');
  });

  it('only treats an explicit true as execution enabled', async () => {
    get.mockResolvedValue(env({ enabled: false, message: 'disabled by config' }));
    expect(await getExecutionStatus()).toMatchObject({ enabled: false, message: 'disabled by config' });
    get.mockResolvedValue(env({}));
    expect((await getExecutionStatus()).enabled).toBeNull();
  });
});

describe('backtest service', () => {
  it('normalises metrics from percentages and nested summaries', async () => {
    get.mockResolvedValue(env([{ id: 'b1', strategyId: 'trend-pullback', symbol: 'EURUSD', metrics: { winRate: 55, profitFactor: 1.4, totalTrades: 40 } }]));
    const [b] = await getBacktests();
    expect(b?.metrics).toMatchObject({ winRate: 0.55, profitFactor: 1.4, trades: 40 });
    expect(b?.symbols).toEqual(['EURUSD']);
  });

  it('parses an equity curve and ignores malformed points', async () => {
    get.mockResolvedValue(env({ id: 'b1', equityCurve: [{ time: '2026-01-01T00:00:00Z', equity: 100 }, { time: 'x' }], trades: [{ profit: 5 }] }));
    const d = await getBacktest('b1');
    expect(get).toHaveBeenCalledWith('/api/v1/backtests/b1');
    expect(d.equityCurve).toEqual([{ time: '2026-01-01T00:00:00Z', equity: 100 }]);
    expect(d.trades).toHaveLength(1);
  });
});

describe('monitor service', () => {
  it('normalises an object-shaped system monitor', async () => {
    get.mockResolvedValue(env({ java: { status: 'UP' }, python: 'DOWN', mt5: { connected: false, message: 'no terminal' }, errors: ['boom'], scanner: { lastSuccessAt: '2026-01-01T00:00:00Z' } }));
    const m = await getSystemMonitor();
    const by = Object.fromEntries(m.components.map((c) => [c.name, c]));
    expect(by.java?.status).toBe('UP');
    expect(by.python?.status).toBe('DOWN');
    expect(by.mt5).toMatchObject({ status: 'DOWN', detail: 'no terminal' });
    expect(m.errors).toEqual(['boom']);
    expect(m.lastSuccessfulScanAt).toBe('2026-01-01T00:00:00Z');
    expect(m.components.find((c) => c.name === 'scanner')).toBeUndefined();
  });

  it('reads data health rows from an array, a wrapper or a symbol map', async () => {
    get.mockResolvedValueOnce(env([{ symbol: 'EURUSD', timeframe: 'H1', status: 'stale', ageSeconds: 7200 }]));
    expect((await getDataHealth())[0]).toMatchObject({ status: 'STALE', ageSeconds: 7200 });
    get.mockResolvedValueOnce(env({ GBPUSD: { status: 'FRESH' } }));
    expect((await getDataHealth())[0]).toMatchObject({ symbol: 'GBPUSD', status: 'FRESH' });
  });

  it('keeps tick time with milliseconds and raw seconds', async () => {
    get.mockResolvedValue(env({ bid: '1.1', ask: '1.1002', timeUtc: '2026-01-01T00:00:00.123Z', timeMsc: 1767225600123, timeRaw: 1767236400 }));
    const t = await getJavaTick('EURUSD');
    expect(get).toHaveBeenCalledWith('/api/v1/market/ticks/EURUSD');
    expect(t).toMatchObject({ symbol: 'EURUSD', bid: 1.1, ask: 1.1002, timeMsc: 1767225600123, timeRaw: 1767236400 });
  });
});
