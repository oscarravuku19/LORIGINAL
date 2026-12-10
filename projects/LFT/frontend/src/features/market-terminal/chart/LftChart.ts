import {
  CandlestickSeries,
  ColorType,
  CrosshairMode,
  HistogramSeries,
  LineSeries,
  LineStyle,
  createChart,
  createSeriesMarkers,
  type IChartApi,
  type IPriceLine,
  type IPrimitivePaneRenderer,
  type IPrimitivePaneView,
  type ISeriesApi,
  type ISeriesMarkersPluginApi,
  type ISeriesPrimitive,
  type SeriesAttachedParameter,
  type SeriesMarker,
  type Time,
  type UTCTimestamp,
} from 'lightweight-charts';
import type { Bar } from '../candleEngine';
import type { BrokerWallSeconds } from '../brokerTime';
import type { MarkerDrawing, ZoneDrawing } from '../drawings';

/**
 * Thin imperative wrapper around TradingView Lightweight Charts (v5).
 * Chart time values are epoch seconds and Lightweight Charts renders them on a UTC axis.
 * Stored candles are UTC-normalized by the backend; MT5-direct candles retain raw broker
 * wall-clock values, so the UI labels that mode as unconverted server time.
 */

export interface LinePoint {
  time: BrokerWallSeconds;
  value: number;
}

export type LineId = 'ema20' | 'ema50' | 'ema200';
export type PanelSeriesId = 'rsi' | 'adx' | 'diPlus' | 'diMinus' | 'atr';
export interface PanelVisibility {
  rsi: boolean;
  adx: boolean;
  di: boolean;
  atr: boolean;
}

const C = {
  bg: '#13161a',
  text: '#8f98a3',
  grid: '#1b1f25',
  border: '#252a31',
  up: '#3fb27f',
  down: '#e05561',
  bid: '#6cc4b6',
  ask: '#e6b960',
} as const;

const LINE_COLORS: Record<LineId, string> = { ema20: '#5b8def', ema50: '#d9a440', ema200: '#b07fe0' };
const PANEL_COLORS: Record<PanelSeriesId, string> = { rsi: '#6cc4b6', adx: '#dde2e7', diPlus: '#3fb27f', diMinus: '#e05561', atr: '#d9a440' };

const ts = (t: number) => t as UTCTimestamp;

type CanvasTarget = Parameters<IPrimitivePaneRenderer['draw']>[0];

/** Draws support/resistance bands behind the candles. */
class ZonePrimitive implements ISeriesPrimitive<Time> {
  private zones: ZoneDrawing[] = [];
  private selected: string | null = null;
  private chart: IChartApi | null = null;
  private series: ISeriesApi<'Candlestick'> | null = null;
  private requestUpdate: (() => void) | null = null;

  private readonly renderer: IPrimitivePaneRenderer = {
    draw: (target: CanvasTarget) => {
      const chart = this.chart;
      const series = this.series;
      if (!chart || !series) return;
      target.useBitmapCoordinateSpace((scope) => {
        const ctx = scope.context;
        const hr = scope.horizontalPixelRatio;
        const vr = scope.verticalPixelRatio;
        for (const z of this.zones) {
          const yTop = series.priceToCoordinate(z.high);
          const yBottom = series.priceToCoordinate(z.low);
          if (yTop === null || yBottom === null) continue;
          const x0 = z.from !== null ? (chart.timeScale().timeToCoordinate(ts(z.from)) ?? 0) : 0;
          const support = z.overlay === 'support';
          const liquidity = z.overlay === 'liquidity';
          const sel = z.id === this.selected;
          const bullishFvg = z.overlay === 'fvg' && z.direction === 'BULLISH';
          const rgb = liquidity ? '217,164,64' : z.overlay === 'fvg'
            ? bullishFvg ? '63,178,127' : '224,85,97'
            : support ? '63,178,127' : '224,85,97';
          const fillAlpha = sel ? 0.26 : liquidity ? 0.14 : z.overlay !== 'fvg' ? 0.11 : z.status === 'FILLED' ? 0.035 : z.status === 'PARTIALLY_FILLED' ? 0.075 : 0.13;
          const strokeAlpha = sel ? 0.9 : liquidity ? 0.65 : z.overlay !== 'fvg' ? 0.45 : z.status === 'FILLED' ? 0.2 : 0.55;
          const top = Math.min(yTop, yBottom) * vr;
          const height = Math.max(1, Math.abs(yBottom - yTop) * vr);
          ctx.fillStyle = `rgba(${rgb},${fillAlpha})`;
          ctx.fillRect(x0 * hr, top, scope.bitmapSize.width - x0 * hr, height);
          ctx.strokeStyle = `rgba(${rgb},${strokeAlpha})`;
          ctx.lineWidth = Math.max(1, hr);
          ctx.strokeRect(x0 * hr, top, scope.bitmapSize.width - x0 * hr, height);
        }
      });
    },
  };

  private readonly view: IPrimitivePaneView = { zOrder: () => 'bottom', renderer: () => this.renderer };

  attached(p: SeriesAttachedParameter<Time>): void {
    this.chart = p.chart;
    this.series = p.series as ISeriesApi<'Candlestick'>;
    this.requestUpdate = p.requestUpdate;
  }

  detached(): void {
    this.chart = null;
    this.series = null;
    this.requestUpdate = null;
  }

  paneViews(): readonly IPrimitivePaneView[] {
    return [this.view];
  }

  set(zones: ZoneDrawing[], selected: string | null): void {
    this.zones = zones;
    this.selected = selected;
    this.requestUpdate?.();
  }
}

export interface ChartClick {
  time: number | null;
  price: number | null;
}

export class LftChart {
  private readonly chart: IChartApi;
  private readonly candles: ISeriesApi<'Candlestick'>;
  private readonly volume: ISeriesApi<'Histogram'>;
  private readonly lines: Record<LineId, ISeriesApi<'Line'>>;
  private readonly markers: ISeriesMarkersPluginApi<Time>;
  private readonly zones = new ZonePrimitive();
  private panelSeries: Partial<Record<PanelSeriesId, ISeriesApi<'Line'>>> = {};
  private panelData: Record<PanelSeriesId, LinePoint[]> = { rsi: [], adx: [], diPlus: [], diMinus: [], atr: [] };
  private panelVisibility: PanelVisibility = { rsi: true, adx: true, di: true, atr: true };
  private bidLine: IPriceLine | null = null;
  private askLine: IPriceLine | null = null;

  constructor(container: HTMLElement) {
    this.chart = createChart(container, {
      autoSize: true,
      layout: { background: { type: ColorType.Solid, color: C.bg }, textColor: C.text, fontSize: 11, attributionLogo: true },
      grid: { vertLines: { color: C.grid }, horzLines: { color: C.grid } },
      crosshair: { mode: CrosshairMode.Normal },
      rightPriceScale: { borderColor: C.border },
      timeScale: { borderColor: C.border, timeVisible: true, secondsVisible: false, rightOffset: 6 },
    });
    this.candles = this.chart.addSeries(CandlestickSeries, {
      upColor: C.up,
      downColor: C.down,
      wickUpColor: C.up,
      wickDownColor: C.down,
      borderVisible: false,
      priceLineVisible: false,
    });
    this.volume = this.chart.addSeries(HistogramSeries, {
      priceScaleId: 'volume',
      priceFormat: { type: 'volume' },
      color: 'rgba(143,152,163,0.25)',
      lastValueVisible: false,
      priceLineVisible: false,
    });
    this.chart.priceScale('volume').applyOptions({ scaleMargins: { top: 0.86, bottom: 0 } });
    const line = (id: LineId) =>
      this.chart.addSeries(LineSeries, { color: LINE_COLORS[id], lineWidth: 1, priceLineVisible: false, lastValueVisible: false, crosshairMarkerVisible: false });
    this.lines = { ema20: line('ema20'), ema50: line('ema50'), ema200: line('ema200') };
    this.markers = createSeriesMarkers(this.candles, []);
    this.candles.attachPrimitive(this.zones);
  }

  setPrecision(digits: number): void {
    const d = Math.min(Math.max(digits, 0), 8);
    this.candles.applyOptions({ priceFormat: { type: 'price', precision: d, minMove: 1 / 10 ** d } });
  }

  setBars(bars: Bar[]): void {
    this.candles.setData(bars.map((b) => ({ time: ts(b.time), open: b.open, high: b.high, low: b.low, close: b.close })));
    this.volume.setData(bars.map((b) => ({ time: ts(b.time), value: b.volume ?? 0, color: b.close >= b.open ? 'rgba(63,178,127,0.28)' : 'rgba(224,85,97,0.28)' })));
  }

  /** Incremental update of the latest bar (or a correction of an earlier one). */
  updateBar(b: Bar, historical = false): void {
    this.candles.update({ time: ts(b.time), open: b.open, high: b.high, low: b.low, close: b.close }, historical);
    if (b.volume !== null) {
      this.volume.update({ time: ts(b.time), value: b.volume, color: b.close >= b.open ? 'rgba(63,178,127,0.28)' : 'rgba(224,85,97,0.28)' }, historical);
    }
  }

  setLine(id: LineId, points: LinePoint[]): void {
    this.lines[id].setData(points.map((p) => ({ time: ts(p.time), value: p.value })));
  }

  setLineVisible(id: LineId, visible: boolean): void {
    this.lines[id].applyOptions({ visible });
  }

  setPanelData(data: Record<PanelSeriesId, LinePoint[]>): void {
    this.panelData = data;
    for (const [id, s] of Object.entries(this.panelSeries) as [PanelSeriesId, ISeriesApi<'Line'>][]) {
      s.setData(data[id].map((p) => ({ time: ts(p.time), value: p.value })));
    }
  }

  /** Rebuild indicator panes so hidden panels do not leave empty space. Data is kept. */
  setPanelVisibility(v: PanelVisibility): void {
    this.panelVisibility = v;
    for (const s of Object.values(this.panelSeries)) if (s) this.chart.removeSeries(s);
    this.panelSeries = {};
    while (this.chart.panes().length > 1) this.chart.removePane(this.chart.panes().length - 1);

    let pane = 1;
    const add = (id: PanelSeriesId, idx: number) => {
      const s = this.chart.addSeries(
        LineSeries,
        { color: PANEL_COLORS[id], lineWidth: 1, priceLineVisible: false, lastValueVisible: true, title: id === 'diPlus' ? 'DI+' : id === 'diMinus' ? 'DI−' : id.toUpperCase() },
        idx,
      );
      s.setData(this.panelData[id].map((p) => ({ time: ts(p.time), value: p.value })));
      this.panelSeries[id] = s;
      return s;
    };
    if (v.rsi) {
      const s = add('rsi', pane);
      s.createPriceLine({ price: 70, color: '#4a525c', lineWidth: 1, lineStyle: LineStyle.Dashed, axisLabelVisible: false, title: '' });
      s.createPriceLine({ price: 30, color: '#4a525c', lineWidth: 1, lineStyle: LineStyle.Dashed, axisLabelVisible: false, title: '' });
      pane++;
    }
    if (v.adx || v.di) {
      if (v.adx) add('adx', pane);
      if (v.di) {
        add('diPlus', pane);
        add('diMinus', pane);
      }
      pane++;
    }
    if (v.atr) {
      add('atr', pane);
      pane++;
    }
    const panes = this.chart.panes();
    for (let i = 1; i < panes.length; i++) panes[i]?.setHeight(96);
  }

  getPanelVisibility(): PanelVisibility {
    return this.panelVisibility;
  }

  setZones(zones: ZoneDrawing[], selected: string | null): void {
    this.zones.set(zones, selected);
  }

  setMarkers(markers: MarkerDrawing[], selected: string | null): void {
    const m: SeriesMarker<Time>[] = [...markers]
      .sort((a, b) => a.time - b.time)
      .map((d) => ({
        time: ts(d.time),
        position: d.position === 'above' ? 'aboveBar' : 'belowBar',
        shape: d.position === 'above' ? 'arrowDown' : 'arrowUp',
        color: d.id === selected ? '#f1f3f5' : d.position === 'above' ? C.down : C.up,
        size: d.id === selected ? 1.4 : d.overlay === 'bos' || d.overlay === 'choch' ? 1.1 : 0.8,
        ...(d.overlay === 'bos' ? { text: 'BOS' } : d.overlay === 'choch' ? { text: 'CHoCH' } : {}),
      }));
    this.markers.setMarkers(m);
  }

  /** Live bid/ask lines. Pass null to remove them (no valid live quote). */
  setQuote(q: { bid: number; ask: number } | null): void {
    if (!q) {
      if (this.bidLine) this.candles.removePriceLine(this.bidLine);
      if (this.askLine) this.candles.removePriceLine(this.askLine);
      this.bidLine = this.askLine = null;
      return;
    }
    if (!this.bidLine) {
      this.bidLine = this.candles.createPriceLine({ price: q.bid, color: C.bid, lineWidth: 1, lineStyle: LineStyle.Solid, axisLabelVisible: true, title: 'BID' });
      this.askLine = this.candles.createPriceLine({ price: q.ask, color: C.ask, lineWidth: 1, lineStyle: LineStyle.Dotted, axisLabelVisible: true, title: 'ASK' });
    } else {
      this.bidLine.applyOptions({ price: q.bid });
      this.askLine?.applyOptions({ price: q.ask });
    }
  }

  onClick(cb: (c: ChartClick) => void): () => void {
    const handler = (p: { time?: Time; point?: { x: number; y: number } }) => {
      const price = p.point ? this.candles.coordinateToPrice(p.point.y) : null;
      cb({ time: typeof p.time === 'number' ? p.time : null, price: price ?? null });
    };
    this.chart.subscribeClick(handler);
    return () => this.chart.unsubscribeClick(handler);
  }

  fit(): void {
    this.chart.timeScale().fitContent();
  }

  scrollToLatest(): void {
    this.chart.timeScale().scrollToRealTime();
  }

  destroy(): void {
    this.chart.remove();
  }
}
