import { Suspense } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router';
import { ApiError } from '../lib/errors';
import { candidate, candidateDetail, decision, scanReport, strategyInfo, testQueryClient } from '../test/ops-fixtures';

vi.mock('../services/broker');
vi.mock('../services/risk');
vi.mock('../services/candidates');
vi.mock('../services/backtests');
vi.mock('../services/monitor');
vi.mock('../services/strategy');

import * as broker from '../services/broker';
import * as risk from '../services/risk';
import * as cand from '../services/candidates';
import * as bt from '../services/backtests';
import * as mon from '../services/monitor';
import * as strat from '../services/strategy';
import TradeOperationsPage from './trade-operations/TradeOperationsPage';
import RiskCentrePage from './risk/RiskCentrePage';
import PerformancePage from './performance/PerformancePage';
import StrategiesPage from './strategies/StrategiesPage';
import { OpsMonitor } from './system-monitor/OpsMonitor';
import { DataHealthStrip } from './market-terminal/DataHealthStrip';
import { routes } from '../app/router';
import { NAV_ITEMS } from '../components/layout/nav';

const notFound = () => new ApiError('notFound', 'Not found', 404);

function renderUi(ui: React.ReactNode, path = '/') {
  render(
    <QueryClientProvider client={testQueryClient()}>
      <MemoryRouter initialEntries={[path]}>
        <Suspense fallback={<p>loading route</p>}>{ui}</Suspense>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  vi.resetAllMocks();
  // Safe defaults: every endpoint "not implemented yet" unless a test overrides it.
  for (const mod of [broker, risk, cand, bt, mon, strat] as unknown as Array<Record<string, unknown>>) {
    for (const fn of Object.values(mod)) if (vi.isMockFunction(fn)) fn.mockRejectedValue(notFound());
  }
});

describe('Trade Operations', () => {
  it('shows EXECUTION DISABLED prominently and hides the execute action', async () => {
    vi.mocked(cand.getExecutionStatus).mockResolvedValue({ enabled: false, message: 'Disabled by configuration', killSwitchEngaged: null, reasons: [], accountMode: null });
    vi.mocked(cand.getCandidates).mockResolvedValue([candidate()]);
    vi.mocked(cand.getCandidate).mockResolvedValue(candidateDetail());
    vi.mocked(broker.getBrokerPositions).mockResolvedValue([]);
    vi.mocked(broker.getBrokerDeals).mockResolvedValue([]);
    renderUi(<TradeOperationsPage />);

    const banner = await screen.findByRole('status', { name: 'EXECUTION DISABLED' });
    await waitFor(() => expect(banner).toHaveTextContent('Disabled by configuration'));
    await userEvent.click(await screen.findByRole('button', { name: 'Open candidate EURUSD' }));
    expect(await screen.findByText('Event history')).toBeInTheDocument();
    expect(screen.getByText(/Append-only/)).toBeInTheDocument();
    expect(screen.getByText('daily-loss')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Cancel candidate' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Execute/ })).not.toBeInTheDocument();
  });

  it('treats an unavailable execution status as disabled and states that other data is not available yet', async () => {
    renderUi(<TradeOperationsPage />);
    const banner = await screen.findByRole('status', { name: 'EXECUTION DISABLED' });
    await waitFor(() => expect(banner).toHaveTextContent(/not available/i));
    expect(await screen.findByText('Open positions: not available yet')).toBeInTheDocument();
    expect(screen.getByText('Candidates: not available yet')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Execute/ })).not.toBeInTheDocument();
  });

  it('renders the execute action only when enabled and requires a confirm dialog', async () => {
    vi.mocked(cand.getExecutionStatus).mockResolvedValue({ enabled: true, message: null, killSwitchEngaged: false, reasons: [], accountMode: 'DEMO' });
    vi.mocked(cand.getCandidates).mockResolvedValue([candidate()]);
    vi.mocked(cand.getCandidate).mockResolvedValue(candidateDetail());
    vi.mocked(cand.prepareCandidate).mockResolvedValue({
      confirmationToken: 'single-use-preview-token',
      expiresAt: '2026-12-10T10:00:00Z',
      account: '486411365@Exness-MT5Trial10',
      accountMode: 'DEMO',
      accountCurrency: 'USD',
      symbol: 'EURUSD',
      side: 'BUY',
      volume: 0.1,
      approvedEntry: 1.1025,
      liveEntry: 1.10251,
      stopLoss: 1.1,
      takeProfit: 1.1075,
      riskAmount: 25,
      riskPercent: 0.1,
      rewardRisk: 2,
      riskDecisionId: 'risk-1',
    });
    vi.mocked(cand.confirmCandidate).mockResolvedValue({ message: 'Order filled on demo.' });
    renderUi(<TradeOperationsPage />);

    await userEvent.click(await screen.findByRole('button', { name: 'Open candidate EURUSD' }));
    await userEvent.click(await screen.findByRole('button', { name: /Execute on demo account/ }));
    const dialog = await screen.findByRole('dialog');
    expect(cand.executeCandidate).not.toHaveBeenCalled();
    expect(cand.prepareCandidate).toHaveBeenCalledWith('cand-1');
    expect(await within(dialog).findByText('486411365@Exness-MT5Trial10')).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Confirm DEMO order' }));
    expect(cand.confirmCandidate).toHaveBeenCalledWith('cand-1', 'single-use-preview-token');
    expect(cand.executeCandidate).not.toHaveBeenCalled();
    expect(await within(dialog).findByText(/Order filled on demo\./)).toBeInTheDocument();
  });

  it('requires a reason to cancel a candidate and surfaces the backend refusal', async () => {
    vi.mocked(cand.getExecutionStatus).mockResolvedValue({ enabled: false, message: null, killSwitchEngaged: null, reasons: [], accountMode: null });
    vi.mocked(cand.getCandidates).mockResolvedValue([candidate()]);
    vi.mocked(cand.getCandidate).mockResolvedValue(candidateDetail());
    vi.mocked(cand.cancelCandidate).mockRejectedValue(new ApiError('conflict', 'Candidate already executed.', 409));
    renderUi(<TradeOperationsPage />);

    await userEvent.click(await screen.findByRole('button', { name: 'Open candidate EURUSD' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Cancel candidate' }));
    const dialog = await screen.findByRole('dialog');
    const confirm = within(dialog).getByRole('button', { name: 'Cancel candidate' });
    expect(confirm).toBeDisabled();
    await userEvent.type(within(dialog).getByLabelText('Reason'), 'stale');
    await userEvent.click(confirm);
    expect(cand.cancelCandidate).toHaveBeenCalledWith('cand-1', 'stale');
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('Candidate already executed.');
  });

  it('shows broker errors from execution records', async () => {
    vi.mocked(cand.getExecutionStatus).mockResolvedValue({ enabled: false, message: null, killSwitchEngaged: null, reasons: [], accountMode: null });
    vi.mocked(cand.getCandidates).mockResolvedValue([candidate({ status: 'FAILED' })]);
    vi.mocked(cand.getCandidate).mockResolvedValue(
      candidateDetail({
        status: 'FAILED',
        executions: [{ id: 'x1', at: null, status: 'REJECTED', retcode: 10019, retcodeName: 'NO_MONEY', brokerComment: 'No money', positionTicket: null, volumeRequested: 0.1, volumeFilled: null, price: null, protectionVerified: false, error: null, details: [] }],
      }),
    );
    renderUi(<TradeOperationsPage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Open candidate EURUSD' }));
    expect(await screen.findByText(/Broker: No money/)).toBeInTheDocument();
    expect(screen.getByText(/protection was NOT verified/)).toBeInTheDocument();
  });
});

describe('Risk Centre', () => {
  it('engages the kill switch only after a reason and a confirmation, then shows the backend message', async () => {
    vi.mocked(risk.getKillSwitch).mockResolvedValue({ engaged: false, reason: null, actor: null, changedAt: null });
    vi.mocked(risk.setKillSwitch).mockResolvedValue({ message: 'Kill switch engaged by supervisor.', state: { engaged: true, reason: 'halt', actor: 'sup', changedAt: null } });
    renderUi(<RiskCentrePage />);

    expect(await screen.findByText('RELEASED')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Engage kill switch…' }));
    const dialog = await screen.findByRole('dialog');
    const confirm = within(dialog).getByRole('button', { name: 'Engage' });
    expect(confirm).toBeDisabled();
    expect(risk.setKillSwitch).not.toHaveBeenCalled();
    await userEvent.type(within(dialog).getByLabelText('Reason'), 'halt');
    await userEvent.click(confirm);
    expect(risk.setKillSwitch).toHaveBeenCalledWith(true, 'halt');
    expect(await within(dialog).findByText(/Kill switch engaged by supervisor\./)).toBeInTheDocument();
  });

  it('offers release when engaged, and Escape cancels without sending anything', async () => {
    vi.mocked(risk.getKillSwitch).mockResolvedValue({ engaged: true, reason: 'manual', actor: 'sup', changedAt: '2026-01-02T00:00:00Z' });
    renderUi(<RiskCentrePage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Release kill switch…' }));
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
    await userEvent.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(risk.setKillSwitch).not.toHaveBeenCalled();
  });

  it('marks unavailable endpoints explicitly and never shows placeholder numbers', async () => {
    renderUi(<RiskCentrePage />);
    expect(await screen.findByText('Kill switch: not available yet')).toBeInTheDocument();
    expect(await screen.findByText('Risk configuration: not available yet')).toBeInTheDocument();
    expect(await screen.findByText('Risk exposure: not available yet')).toBeInTheDocument();
    expect(await screen.findByText('Risk decisions: not available yet')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /kill switch/i })).not.toBeInTheDocument();
  });

  it('shows config, limits used and rejection reasons from the backend', async () => {
    vi.mocked(risk.getRiskConfig).mockResolvedValue({ entries: [{ key: 'riskPerTradePercent', value: 0.25 }], get: () => null });
    vi.mocked(risk.getRiskExposure).mockResolvedValue({
      currency: 'USD', openRiskAmount: 40, openRiskPercent: 0.4, maxAggregateOpenRiskPercent: 0.75, openPositions: 1, maxOpenPositions: 3, dailyPnl: -80,
      dailyLossLimitAmount: 100, dailyLossLimitPercent: 1, dailyLossUsed: 0.8, drawdownPercent: null, maxDrawdownPercent: null,
      perCurrency: [{ name: 'EUR', openRiskAmount: 40, openRiskPercent: 0.4, netExposure: null, positions: null }], perSymbol: [], other: [],
    });
    vi.mocked(risk.getRiskDecisions).mockResolvedValue([
      { id: 'd1', evaluatedAt: '2026-01-02T00:00:00Z', outcome: 'REJECTED', symbol: 'EURUSD', side: 'BUY', strategyId: null, candidateId: null, riskAmount: null, riskPercent: null, rewardRisk: null, reasons: ['daily loss limit reached'], checks: [] },
    ]);
    renderUi(<RiskCentrePage />);
    expect(await screen.findByText('Risk per trade (%)')).toBeInTheDocument();
    expect(await screen.findByRole('progressbar', { name: 'Daily loss used' })).toHaveAttribute('aria-valuenow', '80');
    expect(await screen.findByText('daily loss limit reached')).toBeInTheDocument();
    expect(screen.getByText('EUR')).toBeInTheDocument();
  });
});

describe('Performance keeps BACKTEST and DEMO apart', () => {
  it('shows explicit empty states and labelled sections when there is no data', async () => {
    vi.mocked(bt.getBacktests).mockResolvedValue([]);
    vi.mocked(broker.getBrokerDeals).mockResolvedValue([]);
    vi.mocked(cand.getCandidates).mockResolvedValue([]);
    renderUi(<PerformancePage />);

    const backtest = await screen.findByRole('region', { name: 'Backtest results' });
    const demo = screen.getByRole('region', { name: 'Demo account performance' });
    expect(within(backtest).getByText('BACKTEST')).toBeInTheDocument();
    expect(within(demo).getByText('DEMO')).toBeInTheDocument();
    expect(await within(demo).findByText('No demo trades in this window')).toBeInTheDocument();
    expect(await within(backtest).findByText('No backtests have been run')).toBeInTheDocument();
    expect(within(demo).queryByText(/Win rate/)).not.toBeInTheDocument();
  });

  it('derives demo figures only from deals and backtest figures only from the backtest endpoint', async () => {
    vi.mocked(bt.getBacktests).mockResolvedValue([{ id: 'bt-1', strategyId: 'trend-pullback', symbols: ['EURUSD'], timeframe: 'H1', from: null, to: null, createdAt: null, status: 'DONE', metrics: { trades: 40, winRate: 0.55, profitFactor: 1.4, netProfit: 1234, maxDrawdown: 300, expectancy: 30.85, averageWin: 60, averageLoss: -40 } }]);
    vi.mocked(bt.getBacktest).mockResolvedValue({
      id: 'bt-1', strategyId: 'trend-pullback', symbols: ['EURUSD'], timeframe: 'H1', from: null, to: null, createdAt: null, status: 'DONE',
      metrics: { trades: 40, winRate: 0.55, profitFactor: 1.4, netProfit: 1234, maxDrawdown: 300, expectancy: 30.85, averageWin: 60, averageLoss: -40 },
      equityCurve: [], trades: [], assumptions: [],
    });
    const d = (o: object) => ({ ticket: Math.random(), order: null, positionId: 1, symbol: 'EURUSD', type: 'BUY', entry: 'IN', volume: 0.1, price: 1.1, profit: 0, commission: 0, swap: 0, fee: 0, timeRaw: 100, magic: null, comment: null, ...o });
    vi.mocked(broker.getBrokerDeals).mockResolvedValue([d({ entry: 'IN' }), d({ entry: 'OUT', type: 'SELL', profit: 20, timeRaw: 200 })]);
    vi.mocked(cand.getCandidates).mockResolvedValue([]);
    renderUi(<PerformancePage />);

    const demo = await screen.findByRole('region', { name: 'Demo account performance' });
    expect(await within(demo).findByText('Closed trades')).toBeInTheDocument();
    expect(within(demo).getAllByText('20.00').length).toBeGreaterThan(0);
    expect(within(demo).queryByText('1 234.00')).not.toBeInTheDocument();
    expect(within(demo).queryByText('1,234.00')).not.toBeInTheDocument();

    const backtest = screen.getByRole('region', { name: 'Backtest results' });
    expect(await within(backtest).findByText(/1,234\.00|1 234\.00/)).toBeInTheDocument();
    expect(within(backtest).queryByText('Closed trades')).not.toBeInTheDocument();
  });
});

describe('Strategy Intelligence', () => {
  it('lists strategies, per-instrument checks with pass/fail detail, and candidates', async () => {
    vi.mocked(strat.getStrategies).mockResolvedValue([strategyInfo]);
    vi.mocked(strat.getLatestScan).mockResolvedValue(scanReport());
    vi.mocked(bt.getBacktests).mockResolvedValue([]);
    renderUi(<StrategiesPage />);

    expect(await screen.findByText('Trades pullbacks in the H4 trend.')).toBeInTheDocument();
    await userEvent.click(await screen.findByRole('button', { name: 'Details for EURUSD' }));
    const detail = await screen.findByRole('region', { name: 'EURUSD decision detail' });
    expect(within(detail).getByText('trend-aligned')).toBeInTheDocument();
    expect(within(detail).getByText('PASS')).toBeInTheDocument();
    expect(within(detail).getByText('FAIL')).toBeInTheDocument();
    expect(within(detail).getByText('RSI 61 above 45')).toBeInTheDocument();
  });

  it('says so when no scan has run since the backend started', async () => {
    vi.mocked(strat.getStrategies).mockResolvedValue([strategyInfo]);
    vi.mocked(strat.getLatestScan).mockRejectedValue(notFound());
    vi.mocked(bt.getBacktests).mockResolvedValue([]);
    renderUi(<StrategiesPage />);
    expect(await screen.findByText('No scan since the backend started')).toBeInTheDocument();
  });

  it('runs a manual scan only after confirmation and shows the result message', async () => {
    vi.mocked(strat.getStrategies).mockResolvedValue([strategyInfo]);
    vi.mocked(strat.getLatestScan).mockRejectedValue(notFound());
    vi.mocked(strat.scanStrategy).mockResolvedValue(scanReport([decision()]));
    vi.mocked(bt.getBacktests).mockResolvedValue([]);
    renderUi(<StrategiesPage />);

    const open = await screen.findByRole('button', { name: 'Run analysis scan…' });
    await waitFor(() => expect(open).toBeEnabled());
    await userEvent.click(open);
    const dialog = await screen.findByRole('dialog');
    expect(strat.scanStrategy).not.toHaveBeenCalled();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Run scan' }));
    expect(strat.scanStrategy).toHaveBeenCalledWith('trend-pullback');
    expect(await within(dialog).findByText(/Scan finished: 1 instruments evaluated, 1 candidates\./)).toBeInTheDocument();
  });

  it('runs the persisting scanner only after confirmation and shows a backend failure', async () => {
    vi.mocked(strat.getStrategies).mockResolvedValue([strategyInfo]);
    vi.mocked(strat.getLatestScan).mockRejectedValue(notFound());
    vi.mocked(bt.getBacktests).mockResolvedValue([]);
    vi.mocked(cand.runScanner).mockRejectedValue(new ApiError('conflict', 'A scan is already running.', 409));
    renderUi(<StrategiesPage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Run scanner…' }));
    const dialog = await screen.findByRole('dialog');
    expect(cand.runScanner).not.toHaveBeenCalled();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Run scanner' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('A scan is already running.');
  });
});

describe('System Monitor and data health', () => {
  it('shows components, errors and per-instrument freshness', async () => {
    vi.mocked(mon.getSystemMonitor).mockResolvedValue({
      components: [{ name: 'python', status: 'DOWN', detail: 'connection refused', checkedAt: null }],
      scanner: null, lastSuccessfulScanAt: null, errors: ['scan failed'], warnings: [],
      systemState: 'DEGRADED', tradingReady: false,
    });
    vi.mocked(mon.getDataHealth).mockResolvedValue([{ symbol: 'EURUSD', timeframe: 'H1', status: 'STALE', lastBarUtc: null, lastTickUtc: null, ageSeconds: 7200, message: 'no new bars' }]);
    renderUi(<OpsMonitor />);
    expect(await screen.findByText('Python service')).toBeInTheDocument();
    expect(screen.getByText('connection refused')).toBeInTheDocument();
    expect(screen.getByText('scan failed')).toBeInTheDocument();
    expect(await screen.findByText('STALE')).toBeInTheDocument();
    expect(screen.getByText('7200 s')).toBeInTheDocument();
  });

  it('flags stale data on the terminal and says freshness is unknown when the endpoint is missing', async () => {
    vi.mocked(mon.getDataHealth).mockResolvedValue([{ symbol: 'EURUSD', timeframe: 'H1', status: 'STALE', lastBarUtc: null, lastTickUtc: null, ageSeconds: 9000, message: null }]);
    renderUi(<DataHealthStrip symbol="EURUSD" timeframe="H1" />);
    expect(await screen.findByRole('alert')).toHaveTextContent(/may be out of date: data status is STALE/);
  });

  it('does not imply fresh data when data-health is unavailable', async () => {
    renderUi(<DataHealthStrip symbol="EURUSD" timeframe="H1" />);
    expect(await screen.findByText(/Freshness is unknown/)).toBeInTheDocument();
    expect(screen.queryByText('FRESH')).not.toBeInTheDocument();
  });
});

describe('routing', () => {
  const children = (routes as Array<{ children?: Array<{ children?: Array<{ path?: string; index?: boolean; element: React.ReactNode }> }> }>)[1]!.children![0]!.children!;

  it('has a protected route for every navigation entry', () => {
    const paths = new Set(children.map((c) => (c.index ? '/' : `/${c.path}`)));
    for (const n of NAV_ITEMS) expect(paths.has(n.path)).toBe(true);
    for (const p of ['/market', '/strategies', '/trades', '/risk', '/performance', '/system']) expect(paths.has(p)).toBe(true);
  });

  it('names the pages as specified', () => {
    const labels = NAV_ITEMS.map((n) => n.label);
    expect(labels).toEqual(expect.arrayContaining(['Overview', 'Market Terminal', 'Strategy Intelligence', 'Trade Operations', 'Risk Centre', 'Performance', 'System Monitor']));
  });

  it('lazy-loads the Risk Centre route element', async () => {
    const risk = children.find((c) => c.path === 'risk')!;
    renderUi(<>{risk.element}</>, '/risk');
    expect(await screen.findByRole('heading', { level: 1, name: 'Risk Centre' })).toBeInTheDocument();
  });

  it('lazy-loads the Trade Operations route element with execution disabled', async () => {
    const trades = children.find((c) => c.path === 'trades')!;
    renderUi(<>{trades.element}</>, '/trades');
    expect(await screen.findByRole('heading', { level: 1, name: 'Trade Operations' })).toBeInTheDocument();
    expect(await screen.findByRole('status', { name: 'EXECUTION DISABLED' })).toBeInTheDocument();
  });
});
