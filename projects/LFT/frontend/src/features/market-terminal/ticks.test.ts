import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { parseTick, TickStream, type LiveTick } from './ticks';
import type { PythonTick } from '../../types/api';

// Response shapes captured from the real Python service (market closed, 2026-12-06).
const REAL_EURUSD: PythonTick = { time: '2026-12-04T23:59:56Z', bid: '1.08271', ask: '1.08275', last: null, spread_points: null };
const REAL_XAUUSD: PythonTick = { time: '1970-01-01T00:00:00Z', bid: '0.0', ask: '0.0', last: null, spread_points: null };

// SIMULATED ticks for automated tests only. Never used as market data.
const sim = (time: string, bid: string, ask: string): PythonTick => ({ time, bid, ask, last: null, spread_points: null });

describe('parseTick', () => {
  it('accepts the real EURUSD response', () => {
    const r = parseTick('EURUSD', REAL_EURUSD, 1000);
    expect(r.ok).toBe(true);
    if (r.ok) expect(r.tick).toMatchObject({ bid: 1.08271, ask: 1.08275, last: null, digits: 5, receivedAt: 1000 });
  });

  it('rejects the real zero-price / epoch-zero XAUUSD response', () => {
    expect(parseTick('XAUUSD', REAL_XAUUSD, 0)).toEqual({ ok: false, reason: 'invalid-time' });
    expect(parseTick('X', { ...REAL_EURUSD, bid: '0.0' }, 0)).toEqual({ ok: false, reason: 'non-positive-price' });
  });

  it('rejects crossed and malformed quotes', () => {
    expect(parseTick('X', sim('2026-12-07T10:00:00Z', '1.2', '1.1'), 0)).toEqual({ ok: false, reason: 'crossed-quote' });
    expect(parseTick('X', sim('2026-12-07T10:00:00Z', 'abc', '1.1'), 0)).toEqual({ ok: false, reason: 'malformed' });
    expect(parseTick('X', null, 0)).toEqual({ ok: false, reason: 'malformed' });
  });
});

describe('TickStream (simulated feed)', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  function setup(responses: Array<PythonTick | Error>) {
    let i = 0;
    const fetchTick = vi.fn(async () => {
      const r = responses[Math.min(i++, responses.length - 1)]!;
      if (r instanceof Error) throw r;
      return r;
    });
    const stream = new TickStream({ symbol: 'EURUSD', fetchTick, intervalMs: 1000, staleAfterMs: 5000, maxBackoffMs: 8000 });
    const ticks: LiveTick[] = [];
    stream.onTick((t) => ticks.push(t));
    return { stream, fetchTick, ticks };
  }

  it('emits only changed quotes and reports live after a change', async () => {
    const { stream, ticks } = setup([
      sim('2026-12-07T10:00:00Z', '1.08000', '1.08010'),
      sim('2026-12-07T10:00:00Z', '1.08000', '1.08010'), // duplicate
      sim('2026-12-07T10:00:01Z', '1.08004', '1.08013'),
    ]);
    stream.start();
    await vi.advanceTimersByTimeAsync(0);
    expect(stream.getState().status).toBe('connecting');
    await vi.advanceTimersByTimeAsync(2000);
    expect(ticks.map((t) => t.bid)).toEqual([1.08, 1.08004]);
    expect(stream.getState().duplicates).toBe(1);
    expect(stream.getState().status).toBe('live');
    stream.stop();
  });

  it('becomes stale when the quote stops changing', async () => {
    const { stream } = setup([sim('2026-12-07T10:00:00Z', '1.1', '1.2'), sim('2026-12-07T10:00:01Z', '1.1', '1.3'), sim('2026-12-07T10:00:01Z', '1.1', '1.3')]);
    stream.start();
    await vi.advanceTimersByTimeAsync(1500);
    expect(stream.getState().status).toBe('live');
    await vi.advanceTimersByTimeAsync(6000);
    expect(stream.getState().status).toBe('stale');
    stream.stop();
  });

  it('reports invalid when the only quotes are rejected, and never emits them', async () => {
    const { stream, ticks } = setup([REAL_XAUUSD]);
    stream.start();
    await vi.advanceTimersByTimeAsync(2500);
    expect(stream.getState().status).toBe('invalid');
    expect(stream.getState().lastRejection).toBe('invalid-time');
    expect(ticks).toHaveLength(0);
    stream.stop();
  });

  it('ignores out-of-order quotes', async () => {
    const { stream, ticks } = setup([sim('2026-12-07T10:00:05Z', '1.1', '1.2'), sim('2026-12-07T10:00:04Z', '1.0', '1.3')]);
    stream.start();
    await vi.advanceTimersByTimeAsync(1500);
    expect(ticks).toHaveLength(1);
    expect(stream.getState().rejected).toBe(1);
    stream.stop();
  });

  it('backs off while disconnected and recovers', async () => {
    const { stream, fetchTick, ticks } = setup([new Error('down'), new Error('down'), sim('2026-12-07T10:00:00Z', '1.1', '1.2')]);
    stream.start();
    await vi.advanceTimersByTimeAsync(0);
    expect(stream.getState().status).toBe('reconnecting');
    expect(stream.getState().consecutiveFailures).toBe(1);
    await vi.advanceTimersByTimeAsync(2000); // backoff 2 s
    expect(fetchTick).toHaveBeenCalledTimes(2);
    await vi.advanceTimersByTimeAsync(4000); // backoff 4 s
    expect(ticks).toHaveLength(1);
    expect(stream.getState().consecutiveFailures).toBe(0);
    stream.stop();
  });

  it('stops polling after stop() (no leaked subscriptions)', async () => {
    const { stream, fetchTick } = setup([sim('2026-12-07T10:00:00Z', '1.1', '1.2')]);
    stream.start();
    await vi.advanceTimersByTimeAsync(0);
    stream.stop();
    const calls = fetchTick.mock.calls.length;
    await vi.advanceTimersByTimeAsync(10_000);
    expect(fetchTick).toHaveBeenCalledTimes(calls);
    expect(stream.getState().status).toBe('idle');
  });
});
