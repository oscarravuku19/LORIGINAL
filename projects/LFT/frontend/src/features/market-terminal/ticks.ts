import { readBrokerWall, type BrokerWallSeconds } from './brokerTime';
import { decimalsOf, toNumber } from '../../utils/format';
import { describeError } from '../../lib/errors';
import type { PythonTick } from '../../types/api';

/** A validated MT5 tick. serverTime is broker wall-clock (second resolution from the Python API). */
export interface LiveTick {
  symbol: string;
  serverTime: BrokerWallSeconds;
  bid: number;
  ask: number;
  last: number | null;
  digits: number;
  /** Client clock (ms) when this tick was first seen. Used for freshness; never mixed with serverTime. */
  receivedAt: number;
}

export type TickRejection = 'invalid-time' | 'non-positive-price' | 'crossed-quote' | 'malformed';

export type TickParse = { ok: true; tick: LiveTick } | { ok: false; reason: TickRejection };

export const REJECTION_TEXT: Record<TickRejection, string> = {
  'invalid-time': 'Tick has an invalid or epoch-zero timestamp (MT5 reports no data for this symbol).',
  'non-positive-price': 'Tick has a zero or negative bid/ask (no valid quote).',
  'crossed-quote': 'Tick ask is below bid.',
  malformed: 'Tick response is malformed.',
};

export function parseTick(symbol: string, raw: PythonTick | null | undefined, receivedAt: number): TickParse {
  if (!raw || typeof raw !== 'object') return { ok: false, reason: 'malformed' };
  const serverTime = readBrokerWall(raw.time);
  if (serverTime === null) return { ok: false, reason: 'invalid-time' };
  const bid = toNumber(raw.bid);
  const ask = toNumber(raw.ask);
  if (bid === null || ask === null) return { ok: false, reason: 'malformed' };
  if (bid <= 0 || ask <= 0) return { ok: false, reason: 'non-positive-price' };
  if (ask < bid) return { ok: false, reason: 'crossed-quote' };
  const last = toNumber(raw.last);
  return {
    ok: true,
    tick: {
      symbol,
      serverTime,
      bid,
      ask,
      last: last !== null && last > 0 ? last : null,
      digits: Math.max(decimalsOf(raw.bid), decimalsOf(raw.ask)),
      receivedAt,
    },
  };
}

export function sameQuote(a: LiveTick | null, b: LiveTick): boolean {
  return !!a && a.serverTime === b.serverTime && a.bid === b.bid && a.ask === b.ask;
}

// ── Stream ──────────────────────────────────────────────────────────────────

export type StreamStatus = 'idle' | 'connecting' | 'live' | 'stale' | 'reconnecting' | 'invalid';

export interface StreamState {
  symbol: string;
  status: StreamStatus;
  lastTick: LiveTick | null;
  /** Client ms of the last tick whose quote changed. */
  lastNewTickAt: number | null;
  /** Client ms of the last successful response (even if the quote was unchanged). */
  lastResponseAt: number | null;
  ticksReceived: number;
  duplicates: number;
  rejected: number;
  lastRejection: TickRejection | null;
  consecutiveFailures: number;
  lastError: string | null;
}

export interface TickStreamOptions {
  symbol: string;
  fetchTick: (symbol: string, signal: AbortSignal) => Promise<PythonTick>;
  intervalMs?: number;
  staleAfterMs?: number;
  maxBackoffMs?: number;
  now?: () => number;
}

/**
 * Polls the read-only Python tick endpoint for ONE symbol and emits only changed quotes.
 * Transport is isolated here so a Java SSE/WebSocket gateway can replace polling later
 * without touching the chart or the candle engine.
 */
export class TickStream {
  private readonly o: Required<TickStreamOptions>;
  private state: StreamState;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private abort: AbortController | null = null;
  private running = false;
  private readonly stateListeners = new Set<(s: StreamState) => void>();
  private readonly tickListeners = new Set<(t: LiveTick) => void>();

  constructor(opts: TickStreamOptions) {
    this.o = { intervalMs: 1000, staleAfterMs: 30_000, maxBackoffMs: 15_000, now: () => Date.now(), ...opts };
    this.state = {
      symbol: opts.symbol,
      status: 'idle',
      lastTick: null,
      lastNewTickAt: null,
      lastResponseAt: null,
      ticksReceived: 0,
      duplicates: 0,
      rejected: 0,
      lastRejection: null,
      consecutiveFailures: 0,
      lastError: null,
    };
  }

  getState(): StreamState {
    return this.state;
  }

  onState(l: (s: StreamState) => void): () => void {
    this.stateListeners.add(l);
    return () => this.stateListeners.delete(l);
  }

  onTick(l: (t: LiveTick) => void): () => void {
    this.tickListeners.add(l);
    return () => this.tickListeners.delete(l);
  }

  start(): void {
    if (this.running) return;
    this.running = true;
    this.set({ status: 'connecting' });
    void this.poll();
  }

  stop(): void {
    this.running = false;
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
    this.abort?.abort();
    this.abort = null;
    this.set({ status: 'idle' });
  }

  private set(patch: Partial<StreamState>) {
    this.state = { ...this.state, ...patch };
    this.stateListeners.forEach((l) => l(this.state));
  }

  private schedule(ms: number) {
    if (!this.running) return;
    this.timer = setTimeout(() => void this.poll(), ms);
  }

  private firstTickAt: number | null = null;

  private freshness(now: number): StreamStatus {
    if (this.state.lastNewTickAt === null) {
      if (!this.state.lastTick || this.firstTickAt === null) return 'connecting';
      return now - this.firstTickAt > this.o.staleAfterMs ? 'stale' : 'connecting';
    }
    return now - this.state.lastNewTickAt > this.o.staleAfterMs ? 'stale' : 'live';
  }

  private async poll(): Promise<void> {
    if (!this.running) return;
    this.abort = new AbortController();
    try {
      const raw = await this.o.fetchTick(this.o.symbol, this.abort.signal);
      if (!this.running) return;
      const now = this.o.now();
      const parsed = parseTick(this.o.symbol, raw, now);
      if (!parsed.ok) {
        this.set({
          rejected: this.state.rejected + 1,
          lastRejection: parsed.reason,
          lastResponseAt: now,
          consecutiveFailures: 0,
          lastError: null,
          status: this.state.lastTick ? this.freshness(now) : 'invalid',
        });
      } else if (sameQuote(this.state.lastTick, parsed.tick)) {
        this.set({ duplicates: this.state.duplicates + 1, lastResponseAt: now, consecutiveFailures: 0, lastError: null });
        this.set({ status: this.freshness(now) });
      } else if (this.state.lastTick && parsed.tick.serverTime < this.state.lastTick.serverTime) {
        // Out-of-order quote: never move the price backwards in time.
        this.set({ rejected: this.state.rejected + 1, lastResponseAt: now, consecutiveFailures: 0 });
      } else {
        // First tick of a session counts as "received" but not as a fresh arrival:
        // it may be hours old (e.g. market closed). Freshness starts with the next change.
        const isFirst = this.state.lastTick === null;
        if (isFirst) this.firstTickAt = now;
        this.set({
          lastTick: parsed.tick,
          lastNewTickAt: isFirst ? null : now,
          lastResponseAt: now,
          ticksReceived: this.state.ticksReceived + 1,
          consecutiveFailures: 0,
          lastError: null,
        });
        this.set({ status: this.freshness(now) });
        this.tickListeners.forEach((l) => l(parsed.tick));
      }
      this.schedule(this.o.intervalMs);
    } catch (err) {
      if (!this.running) return;
      const failures = this.state.consecutiveFailures + 1;
      this.set({ consecutiveFailures: failures, lastError: describeError(err), status: 'reconnecting' });
      this.schedule(Math.min(this.o.intervalMs * 2 ** failures, this.o.maxBackoffMs));
    }
  }
}
