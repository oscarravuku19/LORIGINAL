/**
 * Frontend view-models for the operations endpoints in documents/INTEGRATION_CONTRACT.md (sections 4 and 5).
 * The Java response shapes are not final, so every service normalises the payload into these types
 * (see src/lib/tolerant.ts). A field the backend does not send is null, never a placeholder value.
 * Raw broker times are broker server wall-clock seconds (not UTC), exactly as in the Python contract.
 */

// ── Broker (GET /api/v1/broker/*) ───────────────────────────────────────────

export interface BrokerAccountView {
  login: number | null;
  server: string | null;
  company: string | null;
  currency: string | null;
  balance: number | null;
  equity: number | null;
  margin: number | null;
  marginFree: number | null;
  marginLevel: number | null;
  leverage: number | null;
  /** DEMO | CONTEST | REAL */
  tradeMode: string | null;
  tradeAllowed: boolean | null;
}

export interface BrokerPositionView {
  ticket: number;
  symbol: string;
  type: string;
  volume: number | null;
  priceOpen: number | null;
  sl: number | null;
  tp: number | null;
  priceCurrent: number | null;
  profit: number | null;
  swap: number | null;
  timeRaw: number | null;
  magic: number | null;
  comment: string | null;
}

export interface BrokerDealView {
  ticket: number;
  order: number | null;
  positionId: number | null;
  symbol: string;
  type: string;
  /** IN | OUT | INOUT | OUT_BY */
  entry: string;
  volume: number | null;
  price: number | null;
  profit: number;
  commission: number;
  swap: number;
  fee: number;
  timeRaw: number | null;
  magic: number | null;
  comment: string | null;
}

// ── Risk (GET/POST /api/v1/risk/*) ──────────────────────────────────────────

export interface RiskConfigView {
  /** Every key the backend reported, in order. Shown as-is so no limit is hidden by this UI. */
  entries: Array<{ key: string; value: unknown }>;
  get: (key: string) => unknown;
}

export interface ExposureLine {
  name: string;
  openRiskAmount: number | null;
  openRiskPercent: number | null;
  netExposure: number | null;
  positions: number | null;
}

export interface RiskExposureView {
  currency: string | null;
  openRiskAmount: number | null;
  openRiskPercent: number | null;
  maxAggregateOpenRiskPercent: number | null;
  openPositions: number | null;
  maxOpenPositions: number | null;
  dailyPnl: number | null;
  dailyLossLimitAmount: number | null;
  dailyLossLimitPercent: number | null;
  /** 0..1+ fraction of the daily loss limit consumed. */
  dailyLossUsed: number | null;
  drawdownPercent: number | null;
  maxDrawdownPercent: number | null;
  perCurrency: ExposureLine[];
  perSymbol: ExposureLine[];
  /** Unrecognised scalar fields, displayed verbatim. */
  other: Array<{ key: string; value: string }>;
}

export interface KillSwitchView {
  engaged: boolean | null;
  reason: string | null;
  actor: string | null;
  changedAt: string | null;
}

export interface RiskCheckView {
  name: string;
  passed: boolean;
  detail: string | null;
}

export interface RiskDecisionView {
  id: string;
  evaluatedAt: string | null;
  outcome: string; // APPROVED | REJECTED | other
  symbol: string | null;
  side: string | null;
  strategyId: string | null;
  candidateId: string | null;
  riskAmount: number | null;
  riskPercent: number | null;
  rewardRisk: number | null;
  reasons: string[];
  checks: RiskCheckView[];
}

// ── Candidates / lifecycle / execution ──────────────────────────────────────

export const CANDIDATE_STATES = [
  'CREATED',
  'RISK_APPROVED',
  'RISK_REJECTED',
  'EXECUTION_PENDING',
  'EXECUTED',
  'FAILED',
  'EXPIRED',
  'CANCELLED',
] as const;
export type CandidateState = (typeof CANDIDATE_STATES)[number];

export interface CandidateView {
  id: string;
  status: string;
  strategyId: string | null;
  symbol: string | null;
  timeframe: string | null;
  direction: string | null;
  entry: number | null;
  stopLoss: number | null;
  takeProfit: number | null;
  riskReward: number | null;
  signalBarOpenUtc: string | null;
  createdAt: string | null;
  expiresAt: string | null;
  positionTicket: number | null;
}

export interface CandidateEventView {
  id: string;
  at: string | null;
  fromStatus: string | null;
  toStatus: string | null;
  type: string | null;
  actor: string | null;
  message: string | null;
}

export interface ExecutionRecordView {
  id: string;
  at: string | null;
  status: string;
  retcode: number | null;
  retcodeName: string | null;
  brokerComment: string | null;
  positionTicket: number | null;
  volumeRequested: number | null;
  volumeFilled: number | null;
  price: number | null;
  protectionVerified: boolean | null;
  error: string | null;
  details: string[];
}

export interface CandidateDetailView extends CandidateView {
  events: CandidateEventView[];
  riskDecision: RiskDecisionView | null;
  executions: ExecutionRecordView[];
  reasons: string[];
  checks: RiskCheckView[];
}

export interface ExecutionStatusView {
  /** null when the backend did not say. Only an explicit true counts as enabled. */
  enabled: boolean | null;
  message: string | null;
  killSwitchEngaged: boolean | null;
  reasons: string[];
  accountMode: string | null;
}

export interface ScannerStatusView {
  enabled: boolean | null;
  running: boolean | null;
  intervalSeconds: number | null;
  lastRunAt: string | null;
  lastSuccessAt: string | null;
  lastError: string | null;
  nextRunAt: string | null;
}

export interface ScannerRunView {
  id: string;
  startedAt: string | null;
  completedAt: string | null;
  status: string | null;
  symbols: number | null;
  candidates: number | null;
  error: string | null;
  statusCounts: Record<string, number>;
}

// ── Backtests ───────────────────────────────────────────────────────────────

export interface BacktestMetrics {
  trades: number | null;
  winRate: number | null; // 0..1
  profitFactor: number | null;
  netProfit: number | null;
  maxDrawdown: number | null;
  expectancy: number | null;
  averageWin: number | null;
  averageLoss: number | null;
}

export interface BacktestSummary {
  id: string;
  strategyId: string | null;
  symbols: string[];
  timeframe: string | null;
  from: string | null;
  to: string | null;
  createdAt: string | null;
  status: string | null;
  metrics: BacktestMetrics;
}

export interface BacktestTradeView {
  symbol: string | null;
  direction: string | null;
  openedAt: string | null;
  closedAt: string | null;
  profit: number | null;
}

export interface BacktestDetail extends BacktestSummary {
  equityCurve: Array<{ time: string; equity: number }>;
  trades: BacktestTradeView[];
  assumptions: string[];
}

// ── Monitoring ──────────────────────────────────────────────────────────────

export interface MonitorComponent {
  name: string;
  status: string; // normalised: UP | DOWN | DEGRADED | STARTING | BLOCKED | UNKNOWN (§19 vocabulary)
  detail: string | null;
  checkedAt: string | null;
}

export interface SystemMonitorView {
  components: MonitorComponent[];
  scanner: ScannerStatusView | null;
  lastSuccessfulScanAt: string | null;
  errors: string[];
  warnings: string[];
  /** §19 aggregate: STARTING | HEALTHY | DEGRADED | UNAVAILABLE | BLOCKED (never assumed healthy). */
  systemState: string;
  /** True only when the backend reports execution fully unblocked; false/absent means never "trading ready". */
  tradingReady: boolean;
}

export interface DataHealthRow {
  symbol: string;
  timeframe: string | null;
  /** FRESH | STALE | UNAVAILABLE | ... as reported. */
  status: string;
  lastBarUtc: string | null;
  lastTickUtc: string | null;
  ageSeconds: number | null;
  message: string | null;
}

export interface JavaTickView {
  symbol: string;
  bid: number | null;
  ask: number | null;
  timeUtc: string | null;
  timeRaw: number | null;
  timeMsc: number | null;
  spreadPoints: number | null;
}
