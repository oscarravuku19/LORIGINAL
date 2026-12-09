import { useEffect, useMemo, useState, useSyncExternalStore } from 'react';
import { useQuery } from '@tanstack/react-query';
import { getCandles, getMt5Candles, getTick } from '../../services/market';
import { pythonEnabled } from '../../lib/http';
import { useFairValueGaps, useIndicator, useLiquidityZones, useStructureEvents, useSupportResistance, useSwings } from '../../hooks/queries';
import { fromMt5, fromStored, type BarConversion } from './bars';
import { readBrokerWall, type TerminalTimeframe } from './brokerTime';
import { TickStream, type StreamState } from './ticks';
import type { LinePoint, PanelSeriesId } from './chart/LftChart';
import type { IndicatorResultResponse } from '../../types/api';

export type HistorySource = 'stored' | 'mt5';

/** Stored history uses the API's 5,000-row maximum so backfilled candles are visible. */
const STORED_HISTORY_LIMIT = 5_000;
const MT5_HISTORY_LIMIT = 500;

/**
 * Historical candles for the chart. Loaded once per symbol/timeframe/source and NOT polled:
 * the chart advances incrementally from MT5 snapshots and ticks, never by reloading history.
 */
export function useHistory(symbol: string, tf: TerminalTimeframe, source: HistorySource) {
  return useQuery<BarConversion>({
    queryKey: ['terminal', 'history', source, symbol, tf],
    queryFn: async () =>
      source === 'stored'
        ? fromStored(await getCandles(symbol, tf, STORED_HISTORY_LIMIT), tf)
        : fromMt5(await getMt5Candles(symbol, tf, MT5_HISTORY_LIMIT), tf),
    enabled: !!symbol && (source === 'stored' || pythonEnabled),
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    placeholderData: undefined,
  });
}

/** MT5's latest bars (incl. the forming one) every 5 s: small, authoritative OHLC/volume. */
export function useMt5Snapshot(symbol: string, tf: TerminalTimeframe, enabled: boolean) {
  return useQuery({
    queryKey: ['terminal', 'snapshot', symbol, tf],
    queryFn: async () => fromMt5(await getMt5Candles(symbol, tf, 3), tf).bars,
    enabled: enabled && pythonEnabled && !!symbol,
    refetchInterval: 5_000,
    retry: false,
    placeholderData: undefined,
  });
}

/** One TickStream per selected symbol; stopped on symbol change, unmount and hidden tab. */
export function useTickStream(symbol: string): TickStream | null {
  const [stream, setStream] = useState<TickStream | null>(null);
  useEffect(() => {
    if (!pythonEnabled || !symbol) {
      setStream(null);
      return;
    }
    const s = new TickStream({ symbol, fetchTick: (sym, signal) => getTick(sym, signal) });
    const onVis = () => (document.hidden ? s.stop() : s.start());
    setStream(s);
    if (!document.hidden) s.start();
    document.addEventListener('visibilitychange', onVis);
    return () => {
      document.removeEventListener('visibilitychange', onVis);
      s.stop();
    };
  }, [symbol]);
  return stream;
}

const NOOP = () => () => {};
export function useStreamState(stream: TickStream | null): StreamState | null {
  return useSyncExternalStore(
    stream ? (l) => stream.onState(l) : NOOP,
    () => stream?.getState() ?? null,
    () => stream?.getState() ?? null,
  );
}

/** One TickStream per selected symbol; stopped on symbol change, unmount and hidden tab. */
export function useTickStream(symbol: string): TickStream | null {
  const [stream, setStream] = useState<TickStream | null>(null);
  useEffect(() => {
    if (!pythonEnabled || !symbol) {
      setStream(null);
      return;
    }
    const s = new TickStream({ symbol, fetchTick: (sym, signal) => getTick(sym, signal) });
    const onVis = () => (document.hidden ? s.stop() : s.start());
    setStream(s);
    if (!document.hidden) s.start();
    document.addEventListener('visibilitychange', onVis);
    return () => {
      document.removeEventListener('visibilitychange', onVis);
      s.stop();
    };
  }, [symbol]);
  return stream;
}

const NOOP = () => () => {};
export function useStreamState(stream: TickStream | null): StreamState | null {
  return useSyncExternalStore(
    stream ? (l) => stream.onState(l) : NOOP,
    () => stream?.getState() ?? null,
    () => stream?.getState() ?? null,
  );
}

function toPoints(rows: IndicatorResultResponse[] | undefined): LinePoint[] {
  const out: LinePoint[] = [];
  for (const r of rows ?? []) {
    const t = readBrokerWall(r.candleTime);
    if (t !== null && Number.isFinite(r.value)) out.push({ time: t, value: r.value });
  }
  return out.sort((a, b) => a.time - b.time);
}

/** LFT analysis for the charted window. Always fetched, regardless of overlay visibility. */
export function useTerminalAnalysis(symbol: string, tf: TerminalTimeframe, fromIso: string | undefined) {
  const ema20 = useIndicator(symbol, tf, 'EMA', 20, fromIso);
  const ema50 = useIndicator(symbol, tf, 'EMA', 50, fromIso);
  const ema200 = useIndicator(symbol, tf, 'EMA', 200, fromIso);
  const rsi = useIndicator(symbol, tf, 'RSI', 14, fromIso);
  const adx = useIndicator(symbol, tf, 'ADX', 14, fromIso);
  const diPlus = useIndicator(symbol, tf, 'DI_PLUS', 14, fromIso);
  const diMinus = useIndicator(symbol, tf, 'DI_MINUS', 14, fromIso);
  const atr = useIndicator(symbol, tf, 'ATR', 14, fromIso);
  const swings = useSwings(symbol, tf, fromIso);
  const structureEvents = useStructureEvents(symbol, tf, fromIso);
  const fairValueGaps = useFairValueGaps(symbol, tf, fromIso);
  const liquidity = useLiquidityZones(symbol, tf, fromIso);
  const sr = useSupportResistance(symbol, tf);

  const lines = useMemo(
    () => ({ ema20: toPoints(ema20.data), ema50: toPoints(ema50.data), ema200: toPoints(ema200.data) }),
    [ema20.data, ema50.data, ema200.data],
  );
  const panels = useMemo<Record<PanelSeriesId, LinePoint[]>>(
    () => ({ rsi: toPoints(rsi.data), adx: toPoints(adx.data), diPlus: toPoints(diPlus.data), diMinus: toPoints(diMinus.data), atr: toPoints(atr.data) }),
    [rsi.data, adx.data, diPlus.data, diMinus.data, atr.data],
  );
  const pending = [ema20, ema50, ema200, rsi, adx, diPlus, diMinus, atr, swings, structureEvents, fairValueGaps, liquidity, sr].some((q) => q.isPending && q.fetchStatus !== 'idle');
  const failed = [ema20, ema50, ema200, rsi, adx, diPlus, diMinus, atr, swings, structureEvents, fairValueGaps, liquidity, sr].some((q) => q.isError);
  return { lines, panels, swings: swings.data ?? [], structureEvents: structureEvents.data ?? [], fairValueGaps: fairValueGaps.data ?? [], liquidity: liquidity.data ?? [], sr: sr.data ?? [], pending, failed };
}
