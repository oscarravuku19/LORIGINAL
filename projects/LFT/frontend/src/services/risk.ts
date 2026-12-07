import { api, unwrap } from '../lib/http';
import { asArr, asObj, isObj, listOf, num, pick, str, bool, strList, type Obj } from '../lib/tolerant';
import type { ApiEnvelope } from '../types/api';
import type {
  ExposureLine,
  KillSwitchView,
  RiskCheckView,
  RiskConfigView,
  RiskDecisionView,
  RiskExposureView,
} from '../types/ops';

export function toRiskConfig(raw: unknown): RiskConfigView {
  const o = asObj(isObj(raw) && isObj(raw.parameters) ? raw.parameters : raw);
  const entries = Object.entries(o).map(([key, value]) => ({ key, value }));
  return { entries, get: (k) => o[k] ?? null };
}

function toLines(v: unknown): ExposureLine[] {
  const rows: ExposureLine[] = [];
  const push = (name: string, o: Obj) =>
    rows.push({
      name,
      openRiskAmount: num(pick(o, 'openRiskAmount', 'riskAmount', 'openRisk', 'risk')),
      openRiskPercent: num(pick(o, 'openRiskPercent', 'riskPercent', 'percent')),
      netExposure: num(pick(o, 'netExposure', 'net', 'exposure', 'netVolume')),
      positions: num(pick(o, 'positions', 'count', 'openPositions')),
    });
  if (Array.isArray(v)) {
    for (const x of v) {
      const o = asObj(x);
      const name = str(pick(o, 'currency', 'symbol', 'name', 'key'));
      if (name) push(name, o);
    }
  } else if (isObj(v)) {
    for (const [name, x] of Object.entries(v)) push(name, isObj(x) ? x : { openRiskAmount: x });
  }
  return rows;
}

const KNOWN_EXPOSURE_KEYS = new Set([
  'currency', 'accountCurrency', 'openRiskAmount', 'openRisk', 'openRiskPercent', 'maxAggregateOpenRiskPercent',
  'openPositions', 'positionCount', 'maxOpenPositions', 'dailyPnl', 'dailyPnL', 'realizedPnlToday', 'dailyLossLimitAmount',
  'dailyLossLimitPercent', 'dailyLossUsed', 'dailyLossUsedPercent', 'drawdownPercent', 'currentDrawdownPercent',
  'maxDrawdownPercent', 'maxPeakDrawdownPercent', 'perCurrency', 'currencyExposure', 'exposureByCurrency', 'perSymbol',
  'symbolExposure', 'exposureBySymbol', 'limits',
]);

export function toExposure(raw: unknown): RiskExposureView {
  const o = asObj(raw);
  const limits = asObj(o.limits);
  const dailyPnl = num(pick(o, 'dailyPnl', 'dailyPnL', 'realizedPnlToday'));
  const limitAmount = num(pick(o, 'dailyLossLimitAmount')) ?? num(pick(limits, 'dailyLossLimitAmount'));
  const usedRaw = num(pick(o, 'dailyLossUsed'));
  const usedPct = num(pick(o, 'dailyLossUsedPercent'));
  const dailyLossUsed =
    usedRaw ?? (usedPct !== null ? usedPct / 100 : dailyPnl !== null && limitAmount ? Math.max(0, -dailyPnl) / limitAmount : null);
  const other: Array<{ key: string; value: string }> = [];
  for (const [k, v] of Object.entries(o)) {
    if (KNOWN_EXPOSURE_KEYS.has(k)) continue;
    if (typeof v === 'number' || typeof v === 'string' || typeof v === 'boolean') other.push({ key: k, value: String(v) });
  }
  return {
    currency: str(pick(o, 'currency', 'accountCurrency')),
    openRiskAmount: num(pick(o, 'openRiskAmount', 'openRisk')),
    openRiskPercent: num(pick(o, 'openRiskPercent')),
    maxAggregateOpenRiskPercent: num(pick(o, 'maxAggregateOpenRiskPercent')) ?? num(pick(limits, 'maxAggregateOpenRiskPercent')),
    openPositions: num(pick(o, 'openPositions', 'positionCount')),
    maxOpenPositions: num(pick(o, 'maxOpenPositions')) ?? num(pick(limits, 'maxOpenPositions')),
    dailyPnl,
    dailyLossLimitAmount: limitAmount,
    dailyLossLimitPercent: num(pick(o, 'dailyLossLimitPercent')) ?? num(pick(limits, 'dailyLossLimitPercent')),
    dailyLossUsed,
    drawdownPercent: num(pick(o, 'drawdownPercent', 'currentDrawdownPercent')),
    maxDrawdownPercent: num(pick(o, 'maxDrawdownPercent', 'maxPeakDrawdownPercent')) ?? num(pick(limits, 'maxPeakDrawdownPercent')),
    perCurrency: toLines(pick(o, 'perCurrency', 'currencyExposure', 'exposureByCurrency')),
    perSymbol: toLines(pick(o, 'perSymbol', 'symbolExposure', 'exposureBySymbol')),
    other,
  };
}

export function toKillSwitch(raw: unknown): KillSwitchView {
  const o = asObj(raw);
  return {
    engaged: bool(pick(o, 'engaged', 'active', 'enabled')),
    reason: str(pick(o, 'reason')),
    actor: str(pick(o, 'actor', 'changedBy')),
    changedAt: str(pick(o, 'changedAt', 'at', 'updatedAt')),
  };
}

function toChecks(v: unknown): RiskCheckView[] {
  return asArr(v)
    .map((c) => {
      const o = asObj(c);
      const name = str(pick(o, 'name', 'check'));
      return name ? { name, passed: bool(pick(o, 'passed', 'ok')) === true, detail: str(pick(o, 'detail', 'message')) } : null;
    })
    .filter((c): c is RiskCheckView => c !== null);
}

export function toRiskDecision(raw: unknown, index = 0): RiskDecisionView {
  const o = asObj(raw);
  const evaluatedAt = str(pick(o, 'evaluatedAt', 'createdAt', 'at'));
  return {
    id: str(pick(o, 'id', 'decisionId')) ?? `${evaluatedAt ?? 'decision'}-${index}`,
    evaluatedAt,
    outcome: str(pick(o, 'outcome', 'decision', 'status')) ?? 'UNKNOWN',
    symbol: str(pick(o, 'symbol')),
    side: str(pick(o, 'side', 'direction')),
    strategyId: str(pick(o, 'strategyId')),
    candidateId: str(pick(o, 'candidateId', 'candidateRef')),
    riskAmount: num(pick(o, 'riskAmount')),
    riskPercent: num(pick(o, 'riskPercent')),
    rewardRisk: num(pick(o, 'rewardRisk', 'riskReward')),
    reasons: strList(pick(o, 'reasons')),
    checks: toChecks(pick(o, 'checks')),
  };
}

export async function getRiskConfig(): Promise<RiskConfigView> {
  return toRiskConfig(unwrap(await api.get<ApiEnvelope<unknown>>('/api/v1/risk/config')));
}

export async function getRiskExposure(): Promise<RiskExposureView> {
  return toExposure(unwrap(await api.get<ApiEnvelope<unknown>>('/api/v1/risk/exposure')));
}

export async function getKillSwitch(): Promise<KillSwitchView> {
  return toKillSwitch(unwrap(await api.get<ApiEnvelope<unknown>>('/api/v1/risk/kill-switch')));
}

export interface MutationResult {
  /** The backend's own ApiResponse.message, shown to the user verbatim. */
  message: string;
}

/** Engage or release the kill switch. Always called from a confirm dialog with a non-empty reason. */
export async function setKillSwitch(engaged: boolean, reason: string): Promise<MutationResult & { state: KillSwitchView }> {
  const res = await api.post<ApiEnvelope<unknown>>('/api/v1/risk/kill-switch', { engaged, reason });
  const state = toKillSwitch(unwrap(res));
  return { message: res.data.message || (engaged ? 'Kill switch engaged.' : 'Kill switch released.'), state };
}

export async function getRiskDecisions(limit = 50): Promise<RiskDecisionView[]> {
  const data = unwrap(await api.get<ApiEnvelope<unknown>>('/api/v1/risk/decisions', { params: { limit } }));
  return listOf(data, 'decisions').map(toRiskDecision);
}
