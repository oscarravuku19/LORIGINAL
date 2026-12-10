import { barOpenTime, isBarAligned, type BrokerWallSeconds, type TerminalTimeframe } from './brokerTime';

export type BarSource = 'stored' | 'mt5' | 'ticks';

/** One chart OHLC bar. Its time basis follows source: stored = UTC-normalized; mt5/ticks = raw broker time. In-memory only; never persisted by the frontend. */
export interface Bar {
  time: BrokerWallSeconds;
  open: number;
  high: number;
  low: number;
  close: number;
  /** MT5 tick volume where the source provides it. Ticks seen by the browser do not change it. */
  volume: number | null;
  final: boolean;
  source: BarSource;
}

export type EngineEvent =
  | { type: 'updated'; bar: Bar }
  | { type: 'rolled'; finalized: Bar | null; bar: Bar }
  | { type: 'corrected'; bar: Bar }
  | { type: 'ignored'; reason: 'duplicate' | 'late' | 'not-aligned' | 'disabled' };

export type AlignmentState =
  | { safe: true }
  | { safe: false; reason: string };

/**
 * Builds the forming (current) candle for one symbol and timeframe.
 *
 * Rules:
 *  - Ticks update only the forming bar. A tick for an earlier period is ignored: finalized
 *    bars are never overwritten by forming-candle data.
 *  - A tick in a later period finalizes the forming bar and starts a new one.
 *  - An identical tick (same time and price) is ignored.
 *  - MT5 bar snapshots are authoritative for OHLC and volume and may correct the most
 *    recent finalized bar (its sampled ticks can miss intra-second extremes).
 *  - Tick-driven candles are enabled only after an MT5 snapshot has confirmed that the
 *    engine's bar boundaries match MT5's bar for this timeframe ("alignment safe").
 */
export class FormingCandleEngine {
  readonly timeframe: TerminalTimeframe;
  private closed: Bar[] = [];
  private forming: Bar | null = null;
  private lastTickKey: string | null = null;
  private alignment: AlignmentState = { safe: false, reason: 'Waiting for an MT5 bar to confirm alignment.' };

  constructor(timeframe: TerminalTimeframe) {
    this.timeframe = timeframe;
  }

  getAlignment(): AlignmentState {
    return this.alignment;
  }

  /** Historical bars (stored or MT5). All are treated as final until a snapshot says otherwise. */
  seed(history: Bar[]): void {
    const byTime = new Map<number, Bar>();
    for (const b of history) byTime.set(b.time, { ...b, final: true });
    this.closed = [...byTime.values()].sort((a, b) => a.time - b.time);
    this.forming = null;
    this.lastTickKey = null;
  }

  bars(): Bar[] {
    return this.forming ? [...this.closed, this.forming] : [...this.closed];
  }

  getForming(): Bar | null {
    return this.forming;
  }

  /**
   * Apply MT5's latest bars (ascending; the last one is MT5's current, possibly forming bar).
   * Returns the events needed to update the chart.
   */
  applySnapshot(bars: Bar[]): EngineEvent[] {
    if (bars.length === 0) return [];
    const sorted = [...bars].sort((a, b) => a.time - b.time);
    const current = sorted[sorted.length - 1]!;
    const events: EngineEvent[] = [];

    // Alignment check: MT5's own bar time must equal our computed boundary.
    if (!isBarAligned(current.time, this.timeframe)) {
      this.alignment = {
        safe: false,
        reason: `MT5 ${this.timeframe} bar opens at a time the engine does not expect; forming candles disabled.`,
      };
      return [{ type: 'ignored', reason: 'not-aligned' }];
    }
    this.alignment = { safe: true };

    // Earlier snapshot bars are final: they may correct matching closed bars.
    for (const s of sorted.slice(0, -1)) {
      if (this.forming && s.time === this.forming.time) {
        // MT5 has moved on: our forming bar is now final with MT5's values.
        this.closed.push({ ...s, final: true, source: 'mt5' });
        this.forming = null;
        events.push({ type: 'corrected', bar: this.closed[this.closed.length - 1]! });
        continue;
      }
      const idx = this.closed.findIndex((c) => c.time === s.time);
      if (idx >= 0) {
        const c = this.closed[idx]!;
        if (c.open !== s.open || c.high !== s.high || c.low !== s.low || c.close !== s.close || c.volume !== s.volume) {
          this.closed[idx] = { ...s, final: true, source: 'mt5' };
          events.push({ type: 'corrected', bar: this.closed[idx]! });
        }
      } else if (!this.forming || s.time < this.forming.time) {
        const last = this.closed[this.closed.length - 1];
        if (!last || s.time > last.time) {
          this.closed.push({ ...s, final: true, source: 'mt5' });
          events.push({ type: 'corrected', bar: this.closed[this.closed.length - 1]! });
        }
      }
    }

    // A stored "final" bar with the same open time as MT5's current bar was ingested while
    // still forming (known defect D1): treat it as forming again.
    const lastClosed = this.closed[this.closed.length - 1];
    if (lastClosed && lastClosed.time === current.time) this.closed.pop();

    if (this.forming && current.time < this.forming.time) return [...events, { type: 'ignored', reason: 'late' }];

    if (this.forming && current.time === this.forming.time) {
      this.forming = { ...current, final: false, source: 'mt5' };
      events.push({ type: 'updated', bar: this.forming });
    } else {
      const finalized = this.forming ? { ...this.forming, final: true } : null;
      if (finalized) this.closed.push(finalized);
      this.forming = { ...current, final: false, source: 'mt5' };
      events.push({ type: 'rolled', finalized, bar: this.forming });
    }
    return events;
  }

  /** Apply one validated tick price (MT5 bars are bid-based, so pass the bid). */
  applyTick(t: BrokerWallSeconds, price: number): EngineEvent {
    if (!this.alignment.safe) return { type: 'ignored', reason: 'disabled' };
    const key = `${t}:${price}`;
    if (key === this.lastTickKey) return { type: 'ignored', reason: 'duplicate' };

    const open = barOpenTime(t, this.timeframe);
    const lastClosed = this.closed[this.closed.length - 1];

    if (!this.forming) {
      if (lastClosed && open <= lastClosed.time) return { type: 'ignored', reason: 'late' };
      this.lastTickKey = key;
      this.forming = { time: open, open: price, high: price, low: price, close: price, volume: null, final: false, source: 'ticks' };
      return { type: 'rolled', finalized: null, bar: this.forming };
    }
    if (open < this.forming.time) return { type: 'ignored', reason: 'late' };

    this.lastTickKey = key;
    if (open === this.forming.time) {
      const f = this.forming;
      this.forming = { ...f, high: Math.max(f.high, price), low: Math.min(f.low, price), close: price };
      return { type: 'updated', bar: this.forming };
    }
    const finalized: Bar = { ...this.forming, final: true };
    this.closed.push(finalized);
    this.forming = { time: open, open: price, high: price, low: price, close: price, volume: null, final: false, source: 'ticks' };
    return { type: 'rolled', finalized, bar: this.forming };
  }
}
