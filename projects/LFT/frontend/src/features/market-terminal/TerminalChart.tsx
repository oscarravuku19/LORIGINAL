import { useEffect, useRef } from 'react';
import { LftChart, type LinePoint, type PanelSeriesId } from './chart/LftChart';
import { FormingCandleEngine, type AlignmentState, type Bar, type EngineEvent } from './candleEngine';
import { pickDrawing, visibleDrawings, type Drawing, type MarkerDrawing, type ZoneDrawing } from './drawings';
import type { TerminalTimeframe } from './brokerTime';
import type { TickStream } from './ticks';
import type { Visibility } from './overlays';

export interface EngineStatus {
  alignment: AlignmentState;
  forming: Bar | null;
  ticksApplied: number;
}

export interface TerminalChartProps {
  /** Changes whenever symbol, timeframe or history source changes; resets the engine. */
  seriesKey: string;
  timeframe: TerminalTimeframe;
  history: Bar[];
  digits: number;
  lines: Record<'ema20' | 'ema50' | 'ema200', LinePoint[]>;
  panels: Record<PanelSeriesId, LinePoint[]>;
  zones: ZoneDrawing[];
  markers: MarkerDrawing[];
  visibility: Visibility;
  selectedId: string | null;
  stream: TickStream | null;
  snapshot: Bar[] | undefined;
  onPick: (d: Drawing | null) => void;
  onEngineStatus: (s: EngineStatus) => void;
}

export function TerminalChart(p: TerminalChartProps) {
  const host = useRef<HTMLDivElement>(null);
  const chart = useRef<LftChart | null>(null);
  const engine = useRef<FormingCandleEngine | null>(null);
  const ticksApplied = useRef(0);
  const latest = useRef(p);
  latest.current = p;

  const report = () => {
    const e = engine.current;
    if (e) latest.current.onEngineStatus({ alignment: e.getAlignment(), forming: e.getForming(), ticksApplied: ticksApplied.current });
  };

  const apply = (ev: EngineEvent) => {
    const c = chart.current;
    const e = engine.current;
    if (!c || !e) return;
    if (ev.type === 'updated') c.updateBar(ev.bar);
    else if (ev.type === 'rolled') {
      if (ev.finalized) c.updateBar(ev.finalized);
      c.updateBar(ev.bar);
    } else if (ev.type === 'corrected') c.setBars(e.bars());
  };

  // Create / destroy the chart once.
  useEffect(() => {
    if (!host.current) return;
    const c = new LftChart(host.current);
    chart.current = c;
    const off = c.onClick((click) => {
      const s = latest.current;
      const zones = visibleDrawings(s.zones, s.visibility);
      const markers = visibleDrawings(s.markers, s.visibility);
      s.onPick(pickDrawing(click, zones, markers));
    });
    return () => {
      off();
      c.destroy();
      chart.current = null;
    };
  }, []);

  // New series: seed the engine with history and set the full data once.
  useEffect(() => {
    const c = chart.current;
    if (!c) return;
    const e = new FormingCandleEngine(p.timeframe);
    e.seed(p.history);
    engine.current = e;
    ticksApplied.current = 0;
    c.setBars(e.bars());
    c.fit();
    c.setQuote(null);
    report();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [p.seriesKey, p.history]);

  useEffect(() => chart.current?.setPrecision(p.digits), [p.digits]);

  // EMA lines: data and visibility are separate; hiding keeps the data.
  useEffect(() => {
    const c = chart.current;
    if (!c) return;
    c.setLine('ema20', p.lines.ema20);
    c.setLine('ema50', p.lines.ema50);
    c.setLine('ema200', p.lines.ema200);
  }, [p.lines]);
  useEffect(() => {
    const c = chart.current;
    if (!c) return;
    c.setLineVisible('ema20', p.visibility.ema20);
    c.setLineVisible('ema50', p.visibility.ema50);
    c.setLineVisible('ema200', p.visibility.ema200);
  }, [p.visibility.ema20, p.visibility.ema50, p.visibility.ema200]);

  useEffect(() => chart.current?.setPanelData(p.panels), [p.panels]);
  useEffect(() => {
    chart.current?.setPanelVisibility({ rsi: p.visibility.rsi, adx: p.visibility.adx, di: p.visibility.di, atr: p.visibility.atr });
  }, [p.visibility.rsi, p.visibility.adx, p.visibility.di, p.visibility.atr]);

  useEffect(() => {
    const c = chart.current;
    if (!c) return;
    c.setZones(visibleDrawings(p.zones, p.visibility), p.selectedId);
    c.setMarkers(visibleDrawings(p.markers, p.visibility), p.selectedId);
  }, [p.zones, p.markers, p.visibility, p.selectedId]);

  // Authoritative MT5 bar snapshot (OHLC + volume of the current and previous bar).
  useEffect(() => {
    const e = engine.current;
    if (!e || !p.snapshot?.length) return;
    for (const ev of e.applySnapshot(p.snapshot)) apply(ev);
    report();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [p.snapshot]);

  // Live ticks: imperative path, no React state per tick.
  useEffect(() => {
    const s = p.stream;
    if (!s) return;
    const off = s.onTick((t) => {
      chart.current?.setQuote({ bid: t.bid, ask: t.ask });
      const e = engine.current;
      if (!e) return;
      const ev = e.applyTick(t.serverTime, t.bid);
      if (ev.type !== 'ignored') {
        ticksApplied.current++;
        apply(ev);
      }
      report();
    });
    const last = s.getState().lastTick;
    if (last) chart.current?.setQuote({ bid: last.bid, ask: last.ask });
    return () => {
      off();
      chart.current?.setQuote(null);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [p.stream, p.seriesKey]);

  return <div ref={host} data-testid="lft-chart" className="h-[620px] w-full" />;
}
