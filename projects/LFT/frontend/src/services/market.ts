import { api, py, unwrap } from '../lib/http';
import type {
  ActuatorHealth,
  ApiEnvelope,
  BackfillJobResponse,
  BrokerInstrumentResponse,
  CandleResponse,
  IndicatorResultResponse,
  InstrumentResponse,
  MarketClassificationResponse,
  MarketStatusResponse,
  PythonHealth,
  PythonMt5Status,
  PythonCandle,
  PythonTick,
  SupportResistanceLevelResponse,
  StructureEventResponse,
  FairValueGapResponse,
  LiquidityZoneResponse,
  SwingPointResponse,
  SystemHealth,
} from '../types/api';

// Market data reads are GET-only. Analysis computation is an explicit user action;
// candle ingestion, instrument sync and backfill controls remain unwired.

const enc = encodeURIComponent;

// ── Java: system ────────────────────────────────────────────────────────────
export async function getSystemHealth(): Promise<SystemHealth> {
  return unwrap(await api.get<ApiEnvelope<SystemHealth>>('/api/v1/system/health'));
}

export async function getActuatorHealth(): Promise<ActuatorHealth> {
  // Actuator returns 503 with a body when DOWN; treat the body as data.
  const res = await api.get<ActuatorHealth>('/actuator/health', { validateStatus: (s) => s === 200 || s === 503 });
  return res.data;
}

// ── Java: market ────────────────────────────────────────────────────────────
export async function getMarketStatus(): Promise<MarketStatusResponse> {
  return unwrap(await api.get<ApiEnvelope<MarketStatusResponse>>('/api/v1/market/status'));
}

export async function getInstruments(): Promise<InstrumentResponse[]> {
  return unwrap(await api.get<ApiEnvelope<InstrumentResponse[]>>('/api/v1/market/instruments')) ?? [];
}

export async function getBrokerMappings(symbol: string): Promise<BrokerInstrumentResponse[]> {
  return unwrap(await api.get<ApiEnvelope<BrokerInstrumentResponse[]>>(
    `/api/v1/market/instruments/${enc(symbol)}/mappings`,
  )) ?? [];
}

export async function getCandleSources(symbol: string, timeframe: string): Promise<import('../types/api').CandleSourceResponse[]> {
  return unwrap(await api.get<ApiEnvelope<import('../types/api').CandleSourceResponse[]>>(
    `/api/v1/market/candles/${enc(symbol)}/sources`,
    { params: { timeframe } },
  )) ?? [];
}

export async function getCandles(
  symbol: string,
  timeframe: string,
  limit = 300,
  broker?: { brokerName: string; brokerSymbol: string } | null,
): Promise<CandleResponse[]> {
  return (
    unwrap(
      await api.get<ApiEnvelope<CandleResponse[]>>(`/api/v1/market/candles/${enc(symbol)}`, {
        params: { timeframe, limit, ...(broker ?? {}) },
      }),
    ) ?? []
  );
}

export async function getBackfillJobs(): Promise<BackfillJobResponse[]> {
  return unwrap(await api.get<ApiEnvelope<BackfillJobResponse[]>>('/api/v1/market/backfill')) ?? [];
}

// ── Java: analysis ──────────────────────────────────────────────────────────
export async function computeAnalysis(symbol: string, timeframe: string): Promise<import('../types/api').AnalysisComputeResponse> {
  return unwrap(await api.post<ApiEnvelope<import('../types/api').AnalysisComputeResponse>>(
    '/api/v1/analysis/compute',
    { symbol, timeframe, limit: 5000 },
  ));
}
export async function getClassifications(symbol: string, timeframe: string, limit = 100): Promise<MarketClassificationResponse[]> {
  return (
    unwrap(
      await api.get<ApiEnvelope<MarketClassificationResponse[]>>(`/api/v1/analysis/${enc(symbol)}/classifications`, {
        params: { timeframe, limit },
      }),
    ) ?? []
  );
}

export async function getIndicators(
  symbol: string,
  timeframe: string,
  indicator: string,
  period: number,
  from?: string,
): Promise<IndicatorResultResponse[]> {
  return (
    unwrap(
      await api.get<ApiEnvelope<IndicatorResultResponse[]>>(`/api/v1/analysis/${enc(symbol)}/indicators`, {
        params: { timeframe, indicator, period, ...(from ? { from } : {}) },
      }),
    ) ?? []
  );
}

export async function getSwings(symbol: string, timeframe: string, from?: string): Promise<SwingPointResponse[]> {
  return (
    unwrap(
      await api.get<ApiEnvelope<SwingPointResponse[]>>(`/api/v1/analysis/${enc(symbol)}/swings`, {
        params: { timeframe, ...(from ? { from } : {}) },
      }),
    ) ?? []
  );
}

export async function getStructureEvents(symbol: string, timeframe: string, from?: string): Promise<StructureEventResponse[]> {
  return (
    unwrap(
      await api.get<ApiEnvelope<StructureEventResponse[]>>(`/api/v1/analysis/${enc(symbol)}/structure-events`, {
        params: { timeframe, ...(from ? { from } : {}) },
      }),
    ) ?? []
  );
}

export async function getFairValueGaps(
  symbol: string,
  timeframe: string,
  from?: string,
): Promise<FairValueGapResponse[]> {
  return (
    unwrap(
      await api.get<ApiEnvelope<FairValueGapResponse[]>>(
        `/api/v1/analysis/${enc(symbol)}/fvg-zones`,
        { params: { timeframe, ...(from ? { from } : {}) } },
      ),
    ) ?? []
  );
}

export async function getLiquidityZones(symbol: string, timeframe: string, from?: string): Promise<LiquidityZoneResponse[]> {
  return unwrap(await api.get<ApiEnvelope<LiquidityZoneResponse[]>>(
    `/api/v1/analysis/${enc(symbol)}/liquidity-zones`,
    { params: { timeframe, ...(from ? { from } : {}) } },
  )) ?? [];
}

export async function getSupportResistance(symbol: string, timeframe: string): Promise<SupportResistanceLevelResponse[]> {
  return (
    unwrap(
      await api.get<ApiEnvelope<SupportResistanceLevelResponse[]>>(`/api/v1/analysis/${enc(symbol)}/support-resistance`, {
        params: { timeframe },
      }),
    ) ?? []
  );
}

// ── Python (read-only, via dev proxy) ───────────────────────────────────────
export async function getPythonHealth(): Promise<PythonHealth> {
  return (await py.get<PythonHealth>('/health')).data;
}

export async function getPythonMt5Status(): Promise<PythonMt5Status> {
  const data = (await py.get<PythonMt5Status>('/mt5/status')).data;
  // Strip the account login: it is never displayed or cached.
  return { connected: data.connected, message: data.message, server: data.server ?? null };
}

export async function getTick(symbol: string, signal?: AbortSignal): Promise<PythonTick> {
  return (await py.get<PythonTick>(`/ticks/${enc(symbol)}`, signal ? { signal } : undefined)).data;
}

/** MT5 symbol metadata (read-only). Only `digits` is used by the UI. */
export async function getPythonInstrument(symbol: string): Promise<{ symbol: string; digits: number }> {
  return (await py.get<{ symbol: string; digits: number }>(`/instruments/${enc(symbol)}`)).data;
}

/** Latest MT5 bars straight from the terminal (read-only, not stored). Includes the forming bar. */
export async function getMt5Candles(symbol: string, timeframe: string, limit: number): Promise<PythonCandle[]> {
  // History requests can wait on MT5 history synchronisation (observed > 8 s for GBPUSD/XAUUSD MN1),
  // so they get 30 s. The 3-bar live snapshot keeps the default 8 s.
  const timeout = limit > 3 ? 30_000 : undefined;
  return (await py.get<PythonCandle[]>(`/candles/${enc(symbol)}`, { params: { timeframe, limit }, ...(timeout ? { timeout } : {}) })).data ?? [];
}
