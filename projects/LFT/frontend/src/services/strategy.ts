import { api, unwrap } from '../lib/http';
import type { ApiEnvelope } from '../types/api';
import type { ScanReport, StrategyDecision, StrategyInfo } from '../types/strategy';

// Strategy Engine V1 (analysis only). scanStrategy is a POST because it triggers computation;
// it writes nothing to the database and places no orders.

const enc = encodeURIComponent;

export async function getStrategies(): Promise<StrategyInfo[]> {
  return unwrap(await api.get<ApiEnvelope<StrategyInfo[]>>('/api/v1/strategies')) ?? [];
}

export async function scanStrategy(strategyId: string, symbols?: string[]): Promise<ScanReport | null> {
  return unwrap(
    await api.post<ApiEnvelope<ScanReport>>(`/api/v1/strategies/${enc(strategyId)}/scan`, symbols ? { symbols } : {}, {
      timeout: 120_000,
    }),
  );
}

/** Latest in-memory scan; rejects with a 404 error when no scan has run since the backend started. */
export async function getLatestScan(strategyId: string): Promise<ScanReport | null> {
  return unwrap(await api.get<ApiEnvelope<ScanReport>>(`/api/v1/strategies/${enc(strategyId)}/scan/latest`));
}

export async function evaluateSymbol(strategyId: string, symbol: string): Promise<StrategyDecision | null> {
  return unwrap(
    await api.get<ApiEnvelope<StrategyDecision>>(`/api/v1/strategies/${enc(strategyId)}/evaluate/${enc(symbol)}`, {
      timeout: 60_000,
    }),
  );
}
