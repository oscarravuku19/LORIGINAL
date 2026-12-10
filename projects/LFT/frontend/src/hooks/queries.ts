import { useQueries, useQuery } from '@tanstack/react-query';
import { refreshIntervals } from '../lib/env';
import { pythonEnabled } from '../lib/http';
import * as m from '../services/market';
import type { FairValueGapResponse, InstrumentResponse, LiquidityZoneResponse, StructureEventResponse } from '../types/api';

export const qk = {
  systemHealth: ['system', 'health'] as const,
  actuator: ['system', 'actuator'] as const,
  marketStatus: ['market', 'status'] as const,
  instruments: ['market', 'instruments'] as const,
  backfill: ['market', 'backfill'] as const,
  brokerMappings: (s: string) => ['market', 'broker-mappings', s] as const,
  candleSources: (s: string, tf: string) => ['market', 'candle-sources', s, tf] as const,
  candles: (s: string, tf: string, limit: number) => ['market', 'candles', s, tf, limit] as const,
  classifications: (s: string, tf: string, limit: number) => ['analysis', 'classifications', s, tf, limit] as const,
  indicator: (s: string, tf: string, name: string, period: number, from?: string) =>
    ['analysis', 'indicator', s, tf, name, period, from ?? null] as const,
  swings: (s: string, tf: string, from?: string) => ['analysis', 'swings', s, tf, from ?? null] as const,
  structureEvents: (s: string, tf: string, from?: string) => ['analysis', 'structure-events', s, tf, from ?? null] as const,
  fvg: (s: string, tf: string, from?: string) => ['analysis', 'fvg', s, tf, from ?? null] as const,
  liquidity: (s: string, tf: string, from?: string) => ['analysis', 'liquidity', s, tf, from ?? null] as const,
  sr: (s: string, tf: string) => ['analysis', 'sr', s, tf] as const,
  pyHealth: ['python', 'health'] as const,
  pyMt5: ['python', 'mt5'] as const,
  tick: (s: string) => ['python', 'tick', s] as const,
};

export function useSystemHealth() {
  return useQuery({ queryKey: qk.systemHealth, queryFn: m.getSystemHealth, refetchInterval: refreshIntervals.health });
}

export function useActuatorHealth() {
  return useQuery({ queryKey: qk.actuator, queryFn: m.getActuatorHealth, refetchInterval: refreshIntervals.health });
}

export function useMarketStatus() {
  return useQuery({ queryKey: qk.marketStatus, queryFn: m.getMarketStatus, refetchInterval: refreshIntervals.marketStatus });
}

export function useInstruments() {
  return useQuery({ queryKey: qk.instruments, queryFn: m.getInstruments, staleTime: refreshIntervals.instruments });
}

export function useCandleSources(symbol: string, timeframe: string) {
  return useQuery({
    queryKey: qk.candleSources(symbol, timeframe),
    queryFn: () => m.getCandleSources(symbol, timeframe),
    enabled: !!symbol && !!timeframe,
    staleTime: refreshIntervals.instruments,
  });
}

export function useBrokerMappings(symbol: string) {
  return useQuery({
    queryKey: qk.brokerMappings(symbol),
    queryFn: () => m.getBrokerMappings(symbol),
    enabled: !!symbol,
    staleTime: refreshIntervals.instruments,
  });
}

export function useBackfillJobs() {
  return useQuery({ queryKey: qk.backfill, queryFn: m.getBackfillJobs, refetchInterval: refreshIntervals.backfill });
}

export function useCandles(symbol: string, timeframe: string, limit = 300) {
  return useQuery({
    queryKey: qk.candles(symbol, timeframe, limit),
    queryFn: () => m.getCandles(symbol, timeframe, limit),
    enabled: !!symbol,
    refetchInterval: refreshIntervals.analysisSeries,
  });
}

export function useClassifications(symbol: string, timeframe: string, limit = 100) {
  return useQuery({
    queryKey: qk.classifications(symbol, timeframe, limit),
    queryFn: () => m.getClassifications(symbol, timeframe, limit),
    enabled: !!symbol,
    refetchInterval: refreshIntervals.classifications,
  });
}

/** Latest classification (limit=1) for each instrument. Backend returns the newest when no range is given. */
export function useLatestClassifications(instruments: InstrumentResponse[], timeframe: string) {
  return useQueries({
    queries: instruments.map((i) => ({
      queryKey: qk.classifications(i.symbol, timeframe, 1),
      queryFn: () => m.getClassifications(i.symbol, timeframe, 1),
      refetchInterval: refreshIntervals.classifications,
      select: (rows: Awaited<ReturnType<typeof m.getClassifications>>) => rows[rows.length - 1] ?? null,
    })),
  });
}

export function useIndicator(symbol: string, timeframe: string, name: string, period: number, from?: string) {
  return useQuery({
    queryKey: qk.indicator(symbol, timeframe, name, period, from),
    queryFn: () => m.getIndicators(symbol, timeframe, name, period, from),
    enabled: !!symbol && !!from,
    refetchInterval: refreshIntervals.analysisSeries,
  });
}

export function useSwings(symbol: string, timeframe: string, from?: string) {
  return useQuery({
    queryKey: qk.swings(symbol, timeframe, from),
    queryFn: () => m.getSwings(symbol, timeframe, from),
    enabled: !!symbol && !!from,
    refetchInterval: refreshIntervals.analysisSeries,
  });
}

export function useStructureEvents(symbol: string, timeframe: string, from?: string) {
  return useQuery<StructureEventResponse[]>({
    queryKey: qk.structureEvents(symbol, timeframe, from),
    queryFn: () => m.getStructureEvents(symbol, timeframe, from),
    enabled: !!symbol && !!from,
    refetchInterval: refreshIntervals.analysisSeries,
  });
}

export function useFairValueGaps(symbol: string, timeframe: string, from?: string) {
  return useQuery<FairValueGapResponse[]>({
    queryKey: qk.fvg(symbol, timeframe, from),
    queryFn: () => m.getFairValueGaps(symbol, timeframe, from),
    enabled: !!symbol && !!from,
    refetchInterval: refreshIntervals.analysisSeries,
  });
}

export function useLiquidityZones(symbol: string, timeframe: string, from?: string) {
  return useQuery<LiquidityZoneResponse[]>({
    queryKey: qk.liquidity(symbol, timeframe, from),
    queryFn: () => m.getLiquidityZones(symbol, timeframe, from),
    enabled: !!symbol && !!from,
    refetchInterval: refreshIntervals.analysisSeries,
  });
}

export function useSupportResistance(symbol: string, timeframe: string) {
  return useQuery({
    queryKey: qk.sr(symbol, timeframe),
    queryFn: () => m.getSupportResistance(symbol, timeframe),
    enabled: !!symbol,
    refetchInterval: refreshIntervals.analysisSeries,
  });
}

export function usePythonHealth() {
  return useQuery({
    queryKey: qk.pyHealth,
    queryFn: m.getPythonHealth,
    enabled: pythonEnabled,
    refetchInterval: refreshIntervals.health,
  });
}

export function usePythonMt5Status() {
  return useQuery({
    queryKey: qk.pyMt5,
    queryFn: m.getPythonMt5Status,
    enabled: pythonEnabled,
    refetchInterval: refreshIntervals.marketStatus,
  });
}

/** MT5 `digits` per symbol (Python /instruments/{symbol}). Static metadata, cached for the session. */
export function useSymbolDigits(symbols: string[]) {
  return useQueries({
    queries: symbols.map((s) => ({
      queryKey: ['python', 'instrument', s] as const,
      queryFn: () => m.getPythonInstrument(s),
      enabled: pythonEnabled && !!s,
      staleTime: Infinity,
      retry: false,
      select: (i: Awaited<ReturnType<typeof m.getPythonInstrument>>) => (Number.isInteger(i.digits) && i.digits >= 0 && i.digits <= 8 ? i.digits : null),
    })),
  });
}

export function useTicks(symbols: string[]) {
  return useQueries({
    queries: symbols.map((s) => ({
      queryKey: qk.tick(s),
      queryFn: () => m.getTick(s),
      enabled: pythonEnabled,
      refetchInterval: refreshIntervals.ticks,
      retry: false,
    })),
  });
}
