import { api, unwrap } from '../lib/http';
import { asArr, asObj, isObj, listOf, num, pick, str, bool, strList } from '../lib/tolerant';
import { toRiskDecision } from './risk';
import type { MutationResult } from './risk';
import type { ApiEnvelope } from '../types/api';
import type {
  CandidateDetailView,
  CandidateEventView,
  CandidateView,
  ExecutionRecordView,
  ExecutionStatusView,
  ScannerRunView,
  ScannerStatusView,
} from '../types/ops';

const enc = encodeURIComponent;

export function toCandidate(raw: unknown, index = 0): CandidateView {
  const o = asObj(raw);
  const createdAt = str(pick(o, 'createdAt', 'evaluatedAt'));
  const sym = str(pick(o, 'symbol'));
  return {
    id: str(pick(o, 'id', 'candidateId')) ?? `${sym ?? 'candidate'}-${createdAt ?? index}`,
    status: str(pick(o, 'status', 'state')) ?? 'UNKNOWN',
    strategyId: str(pick(o, 'strategyId')),
    symbol: sym,
    timeframe: str(pick(o, 'signalTimeframe', 'timeframe')),
    direction: str(pick(o, 'direction', 'side')),
    entry: num(pick(o, 'entryReference', 'entry', 'entryPrice')),
    stopLoss: num(pick(o, 'stopLoss', 'sl')),
    takeProfit: num(pick(o, 'takeProfit', 'tp')),
    riskReward: num(pick(o, 'riskReward', 'rewardRisk')),
    signalBarOpenUtc: str(pick(o, 'signalBarOpenUtc', 'signalBarOpen')),
    createdAt,
    expiresAt: str(pick(o, 'expiresAt')),
    positionTicket: num(pick(o, 'positionTicket', 'position_ticket')),
  };
}

function toEvent(raw: unknown, i: number): CandidateEventView {
  const o = asObj(raw);
  const at = str(pick(o, 'at', 'createdAt', 'occurredAt', 'timestamp'));
  return {
    id: str(pick(o, 'id', 'eventId')) ?? `${at ?? 'event'}-${i}`,
    at,
    fromStatus: str(pick(o, 'fromStatus', 'from', 'fromState')),
    toStatus: str(pick(o, 'toStatus', 'to', 'toState', 'status')),
    type: str(pick(o, 'type', 'eventType')),
    actor: str(pick(o, 'actor', 'by')),
    message: str(pick(o, 'message', 'detail', 'reason')),
  };
}

export function toExecutionRecord(raw: unknown, i = 0): ExecutionRecordView {
  // Backend rows carry the broker result under `response`; row-level fields take precedence.
  const row = asObj(raw);
  const o = { ...asObj(row.response), ...row };
  const at = str(pick(o, 'at', 'receivedAt', 'requestedAt', 'createdAt', 'serverTimeRaw'));
  return {
    id: str(pick(o, 'id', 'clientOrderId', 'client_order_id')) ?? `${at ?? 'execution'}-${i}`,
    at,
    status: str(pick(o, 'status')) ?? 'UNKNOWN',
    retcode: num(pick(o, 'retcode')),
    retcodeName: str(pick(o, 'retcodeName', 'retcode_name')),
    brokerComment: str(pick(o, 'brokerComment', 'broker_comment', 'comment')),
    positionTicket: num(pick(o, 'positionTicket', 'position_ticket')),
    volumeRequested: num(pick(o, 'volumeRequested', 'volume_requested')),
    volumeFilled: num(pick(o, 'volumeFilled', 'volume_filled')),
    price: num(pick(o, 'price')),
    protectionVerified: bool(pick(o, 'protectionVerified', 'protection_verified')),
    error: str(pick(o, 'error', 'errorMessage')),
    details: strList(pick(o, 'details')),
  };
}

export function toCandidateDetail(raw: unknown): CandidateDetailView {
  const o = asObj(raw);
  // The detail may nest the candidate under `candidate`, or be flat.
  const base = toCandidate(isObj(o.candidate) ? o.candidate : o);
  const rd = pick(o, 'riskDecision', 'risk_decision');
  const decision = isObj(rd) ? toRiskDecision(rd) : null;
  return {
    ...base,
    events: asArr(pick(o, 'events', 'history')).map(toEvent),
    riskDecision: decision,
    executions: asArr(pick(o, 'executions', 'executionRecords', 'execution')).map(toExecutionRecord),
    reasons: strList(pick(o, 'reasons')),
    checks: decision?.checks ?? [],
  };
}

export async function getCandidates(status?: string, limit = 100): Promise<CandidateView[]> {
  const data = unwrap(
    await api.get<ApiEnvelope<unknown>>('/api/v1/candidates', { params: { ...(status ? { status } : {}), limit } }),
  );
  return listOf(data, 'candidates').map(toCandidate);
}

export async function getCandidate(id: string): Promise<CandidateDetailView> {
  return toCandidateDetail(unwrap(await api.get<ApiEnvelope<unknown>>(`/api/v1/candidates/${enc(id)}`)));
}

export async function cancelCandidate(id: string, reason: string): Promise<MutationResult> {
  const res = await api.post<ApiEnvelope<unknown>>(`/api/v1/candidates/${enc(id)}/cancel`, { reason });
  unwrap(res);
  return { message: res.data.message || 'Candidate cancelled.' };
}

// ── Execution (disabled throughout development) ─────────────────────────────

export function toExecutionStatus(raw: unknown): ExecutionStatusView {
  const o = asObj(raw);
  return {
    // Only the backend's combined verdict counts as enabled: Java permission AND kill switch AND account checks.
    enabled: bool(pick(o, 'executionPossible', 'enabled', 'executionEnabled')),
    message: str(pick(o, 'message', 'detail')),
    killSwitchEngaged: bool(pick(o, 'killSwitchEngaged', 'kill_switch_engaged')),
    reasons: [
      ...strList(pick(o, 'reasons', 'blockers')),
      ...(bool(pick(o, 'demoOrdersEnabled')) === false ? ['Java demo execution permission is off (lft.execution.demo-orders-enabled=false).'] : []),
      ...strList(pick(asObj(pick(o, 'python')), 'reasons')),
    ],
    accountMode: str(pick(o, 'accountMode', 'accountTradeMode', 'tradeMode', 'trade_mode')),
  };
}

export async function getExecutionStatus(): Promise<ExecutionStatusView> {
  return toExecutionStatus(unwrap(await api.get<ApiEnvelope<unknown>>('/api/v1/execution/status')));
}

export interface ExecutionPreviewView {
  confirmationToken: string;
  expiresAt: string;
  account: string;
  accountMode: string;
  accountCurrency: string;
  symbol: string;
  side: string;
  volume: number;
  approvedEntry: number;
  liveEntry: number;
  stopLoss: number;
  takeProfit: number;
  riskAmount: number;
  riskPercent: number;
  rewardRisk: number;
  riskDecisionId: string;
}

export async function prepareCandidate(id: string): Promise<ExecutionPreviewView> {
  return unwrap(await api.post<ApiEnvelope<ExecutionPreviewView>>(
    `/api/v1/execution/candidates/${enc(id)}/prepare`, {},
  ));
}

export async function confirmCandidate(id: string, confirmationToken: string): Promise<MutationResult> {
  const res = await api.post<ApiEnvelope<unknown>>(
    `/api/v1/execution/candidates/${enc(id)}/confirm`, { confirmationToken },
  );
  unwrap(res);
  return { message: res.data.message || 'Execution request processed.' };
}

export async function executeCandidate(id: string): Promise<MutationResult> {
  const res = await api.post<ApiEnvelope<unknown>>(`/api/v1/execution/candidates/${enc(id)}/execute`, {});
  unwrap(res);
  return { message: res.data.message || 'Execution request accepted.' };
}

// ── Scanner ─────────────────────────────────────────────────────────────────

export function toScannerStatus(raw: unknown): ScannerStatusView {
  const o = asObj(raw);
  const last = asObj(pick(o, 'lastRun'));
  return {
    enabled: bool(pick(o, 'autoEnabled', 'enabled')),
    running: bool(pick(o, 'running', 'inProgress')),
    intervalSeconds: num(pick(o, 'intervalSeconds', 'interval_seconds')),
    lastRunAt: str(pick(o, 'lastRunAt', 'lastStartedAt')) ?? str(pick(last, 'startedAt')),
    lastSuccessAt: str(pick(o, 'lastSuccessAt', 'lastSuccessfulRunAt', 'lastSuccessfulScanAt'))
      ?? (str(pick(last, 'status')) === 'COMPLETED' ? str(pick(last, 'completedAt')) : null),
    lastError: str(pick(o, 'lastError', 'error')) ?? (str(pick(last, 'status')) === 'FAILED' ? str(pick(last, 'message')) : null),
    nextRunAt: str(pick(o, 'nextRunAt', 'nextRun')),
  };
}

export function toScannerRun(raw: unknown, i = 0): ScannerRunView {
  const o = asObj(raw);
  const startedAt = str(pick(o, 'startedAt'));
  const counts: Record<string, number> = {};
  for (const [k, v] of Object.entries(asObj(pick(o, 'statusCounts')))) {
    const n = num(v);
    if (n !== null) counts[k] = n;
  }
  const symbols = pick(o, 'symbols');
  return {
    id: str(pick(o, 'id', 'runId')) ?? `${startedAt ?? 'run'}-${i}`,
    startedAt,
    completedAt: str(pick(o, 'completedAt', 'finishedAt')),
    status: str(pick(o, 'status')),
    symbols: Array.isArray(symbols) ? symbols.length : num(symbols),
    candidates: num(pick(o, 'candidates', 'candidatesCreated', 'candidateCount')),
    error: str(pick(o, 'error', 'errorMessage')) ?? (str(pick(o, 'status')) === 'COMPLETED' ? null : str(pick(o, 'message'))),
    statusCounts: counts,
  };
}

export async function getScannerStatus(): Promise<ScannerStatusView> {
  return toScannerStatus(unwrap(await api.get<ApiEnvelope<unknown>>('/api/v1/scanner/status')));
}

export async function getScannerRuns(limit = 20): Promise<ScannerRunView[]> {
  const data = unwrap(await api.get<ApiEnvelope<unknown>>('/api/v1/scanner/runs', { params: { limit } }));
  return listOf(data, 'runs').map(toScannerRun);
}

/** Triggers a scan that persists candidates. Always confirmed in the UI. */
export async function runScanner(): Promise<MutationResult> {
  const res = await api.post<ApiEnvelope<unknown>>('/api/v1/scanner/run', {}, { timeout: 120_000 });
  unwrap(res);
  return { message: res.data.message || 'Scanner run requested.' };
}
