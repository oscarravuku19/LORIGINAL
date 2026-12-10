import { beforeEach, describe, expect, it, vi } from 'vitest';
import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

// ── lightweight-charts mock (jsdom has no canvas) ───────────────────────────
type Rec = { kind: string; pane: number; setData: ReturnType<typeof vi.fn>; update: ReturnType<typeof vi.fn>; applyOptions: ReturnType<typeof vi.fn> };
const h = vi.hoisted(() => ({ series: [] as Rec[], removed: [] as Rec[], markers: vi.fn(), chartRemove: vi.fn(), panes: 1, priceLines: [] as Array<{ applyOptions: ReturnType<typeof vi.fn>; price: number }> }));

vi.mock('lightweight-charts', () => {
  const mkSeries = (kind: string, pane: number) => {
    const s = {
      kind,
      pane,
      setData: vi.fn(),
      update: vi.fn(),
      applyOptions: vi.fn(),
      attachPrimitive: vi.fn(),
      priceToCoordinate: vi.fn(() => 0),
      coordinateToPrice: vi.fn(() => 0),
      createPriceLine: vi.fn((o: { price: number }) => {
        const pl = { price: o.price, applyOptions: vi.fn() };
        h.priceLines.push(pl);
        return pl;
      }),
      removePriceLine: vi.fn(),
    };
    h.series.push(s as unknown as Rec);
    return s;
  };
  return {
    CandlestickSeries: 'Candlestick',
    LineSeries: 'Line',
    HistogramSeries: 'Histogram',
    ColorType: { Solid: 'solid' },
    CrosshairMode: { Normal: 0 },
    LineStyle: { Solid: 0, Dotted: 1, Dashed: 2 },
    createSeriesMarkers: vi.fn(() => ({ setMarkers: h.markers })),
    createChart: vi.fn(() => ({
      addSeries: vi.fn((kind: string, _o: unknown, pane = 0) => {
        if (pane + 1 > h.panes) h.panes = pane + 1;
        return mkSeries(kind, pane);
      }),
      removeSeries: vi.fn((s: Rec) => h.removed.push(s)),
      panes: vi.fn(() => Array.from({ length: h.panes }, () => ({ setHeight: vi.fn() }))),
      removePane: vi.fn(() => {
        h.panes--;
      }),
      priceScale: vi.fn(() => ({ applyOptions: vi.fn() })),
      timeScale: vi.fn(() => ({ fitContent: vi.fn(), scrollToRealTime: vi.fn(), timeToCoordinate: vi.fn(() => 0) })),
      subscribeClick: vi.fn(),
      unsubscribeClick: vi.fn(),
      remove: h.chartRemove,
    })),
  };
});

import { TerminalChart, type TerminalChartProps } from './TerminalChart';
import { OverlayPanel } from './OverlayPanel';
import { overlayVisibility, useOverlayVisibility } from './overlays';
import { TickStream } from './ticks';
import { readBrokerWall, type BrokerWallSeconds } from './brokerTime';
import type { Bar } from './candleEngine';
import type { MarkerDrawing, ZoneDrawing } from './drawings';

const w = (iso: string) => readBrokerWall(iso) as BrokerWallSeconds;
// SIMULATED bars for tests.
const bar = (iso: string, c: number, final = true): Bar => ({ time: w(iso), open: c, high: c, low: c, close: c, volume: 5, final, source: 'mt5' });
const zone: ZoneDrawing = { id: 'z1', kind: 'zone', overlay: 'support', origin: 'LFT_ANALYSIS', title: 'S', low: 1.0, high: 1.01, from: null, details: [] };

const candles = () => h.series.find((s) => s.kind === 'Candlestick')!;
const lines = () => h.series.filter((s) => s.kind === 'Line' && s.pane === 0);

// Stable references, like the memoised props the page passes; a new array would re-seed the chart.
const HISTORY = [bar('2026-12-07T10:00:00Z', 1.1)];
const LINES = { ema20: [{ time: w('2026-12-07T10:00:00Z'), value: 1.1 }], ema50: [], ema200: [] };
const PANELS = { rsi: [], adx: [], diPlus: [], diMinus: [], atr: [] };
const ZONES = [zone];
const MARKERS: never[] = [];

function Harness(props: Partial<TerminalChartProps>) {
  const visibility = useOverlayVisibility();
  const base: TerminalChartProps = {
    seriesKey: 'stored|EURUSD|M1',
    timeframe: 'M1',
    history: HISTORY,
    digits: 5,
    lines: LINES,
    panels: PANELS,
    zones: ZONES,
    markers: MARKERS,
    visibility,
    selectedId: null,
    stream: null,
    snapshot: undefined,
    onPick: () => {},
    onEngineStatus: () => {},
  };
  return (
    <>
      <OverlayPanel counts={{}} />
      <TerminalChart {...base} {...props} />
    </>
  );
}

beforeEach(() => {
  h.series.length = 0;
  h.removed.length = 0;
  h.priceLines.length = 0;
  h.panes = 1;
  h.markers.mockClear();
  h.chartRemove.mockClear();
  window.localStorage.clear();
  overlayVisibility.reset();
});

describe('TerminalChart', () => {
  it('loads history once and builds live candles incrementally from snapshot + ticks', async () => {
    const fetchTick = vi.fn().mockResolvedValue({ time: '2026-12-07T10:01:20Z', bid: '1.10200', ask: '1.10210', last: null, spread_points: null });
    const stream = new TickStream({ symbol: 'EURUSD', fetchTick, intervalMs: 60_000 });
    const snap = [bar('2026-12-07T10:00:00Z', 1.1), bar('2026-12-07T10:01:00Z', 1.101, false)];
    const { rerender } = render(<Harness stream={stream} />);
    expect(candles().setData).toHaveBeenCalledTimes(1);

    rerender(<Harness stream={stream} snapshot={snap} />);
    expect(candles().update).toHaveBeenLastCalledWith(expect.objectContaining({ time: w('2026-12-07T10:01:00Z'), close: 1.101 }), false);

    await act(async () => {
      stream.start();
      await new Promise((r) => setTimeout(r, 0));
    });
    // Tick updates the forming candle and the live bid/ask price lines; history is not reloaded.
    expect(candles().update).toHaveBeenLastCalledWith(expect.objectContaining({ time: w('2026-12-07T10:01:00Z'), close: 1.102, high: 1.102 }), false);
    expect(candles().setData).toHaveBeenCalledTimes(1);
    // Price lines also include the RSI 70/30 guides; the live quote adds bid then ask.
    expect(h.priceLines.map((p) => p.price).slice(-2)).toEqual([1.102, 1.1021]);
    stream.stop();
  });

  it('resets data when switching instrument or timeframe', () => {
    const { rerender } = render(<Harness />);
    rerender(<Harness seriesKey="stored|GBPUSD|H1" timeframe="H1" history={[bar('2026-12-07T10:00:00Z', 1.27)]} />);
    expect(candles().setData).toHaveBeenCalledTimes(2);
    expect(candles().setData).toHaveBeenLastCalledWith([expect.objectContaining({ close: 1.27 })]);
  });

  it('renders BOS / CHOCH labels on the chart marker plugin', () => {
    const eventMarker: MarkerDrawing = { id: 'structure-e1', kind: 'marker', overlay: 'bos', origin: 'LFT_ANALYSIS', title: 'BOS BULLISH 1.08730', time: w('2026-12-07T10:00:00Z'), price: 1.0881, position: 'below', details: [] };
    render(<Harness markers={[eventMarker]} />);
    expect(h.markers).toHaveBeenLastCalledWith([expect.objectContaining({ text: 'BOS', time: eventMarker.time, position: 'belowBar' })]);
  });

  it('toggling overlays changes the chart only, not the analysis data', async () => {
    const props = { lines: LINES, zones: ZONES };
    const frozen = structuredClone(props);
    render(<Harness {...props} />);
    const ema20 = lines()[0]!;
    await userEvent.click(screen.getByRole('switch', { name: 'EMA 20' }));
    expect(ema20.applyOptions).toHaveBeenLastCalledWith({ visible: false });
    expect(screen.getByRole('switch', { name: 'EMA 20' })).toHaveAttribute('aria-checked', 'false');

    await userEvent.click(screen.getByRole('button', { name: 'Hide Indicator panels' }));
    expect(h.panes).toBe(1); // panes removed, data kept

    await userEvent.click(screen.getByRole('button', { name: 'Show all' }));
    expect(ema20.applyOptions).toHaveBeenLastCalledWith({ visible: true });
    expect(props).toEqual(frozen); // analysis inputs untouched
  });

  it('enables FVG and liquidity visibility while keeping unrelated planned overlays disabled', async () => {
    render(<Harness />);
    const fvg = screen.getByRole('switch', { name: 'Fair Value Gaps' });
    expect(fvg).toBeEnabled();
    expect(fvg).toHaveAttribute('aria-checked', 'true');
    await userEvent.click(fvg);
    expect(fvg).toHaveAttribute('aria-checked', 'false');
    await userEvent.click(screen.getByRole('button', { name: 'Show all' }));
    expect(fvg).toHaveAttribute('aria-checked', 'true');
    const liquidity = screen.getByRole('switch', { name: 'Liquidity zones' });
    expect(liquidity).toBeEnabled();
    expect(liquidity).toHaveAttribute('aria-checked', 'true');
    await userEvent.click(liquidity);
    expect(liquidity).toHaveAttribute('aria-checked', 'false');
    expect(screen.getAllByText('EXECUTED TRADE').length).toBeGreaterThan(0);
  });

  it('cleans up the chart and tick subscription on unmount', () => {
    const stream = new TickStream({ symbol: 'EURUSD', fetchTick: vi.fn(), intervalMs: 60_000 });
    const { unmount } = render(<Harness stream={stream} />);
    unmount();
    expect(h.chartRemove).toHaveBeenCalledTimes(1);
  });
});
