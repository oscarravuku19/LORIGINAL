import { describe, expect, it } from 'vitest';
import { FormingCandleEngine, type Bar } from './candleEngine';
import { readBrokerWall, type BrokerWallSeconds } from './brokerTime';

// All bars and ticks below are SIMULATED test data.
const w = (iso: string) => readBrokerWall(iso) as BrokerWallSeconds;
const bar = (iso: string, o: number, h: number, l: number, c: number, final = true, volume: number | null = 10): Bar => ({
  time: w(iso), open: o, high: h, low: l, close: c, volume, final, source: 'mt5',
});

function m1Engine() {
  const e = new FormingCandleEngine('M1');
  e.seed([bar('2026-12-07T10:00:00Z', 1.1, 1.11, 1.09, 1.1)]);
  e.applySnapshot([bar('2026-12-07T10:00:00Z', 1.1, 1.11, 1.09, 1.1), bar('2026-12-07T10:01:00Z', 1.1, 1.1, 1.1, 1.1, false)]);
  return e;
}

describe('FormingCandleEngine', () => {
  it('stays disabled until an MT5 bar confirms alignment', () => {
    const e = new FormingCandleEngine('M1');
    expect(e.applyTick(w('2026-12-07T10:00:10Z'), 1.1)).toEqual({ type: 'ignored', reason: 'disabled' });
    expect(e.getAlignment().safe).toBe(false);
  });

  it('disables itself when MT5 bar boundaries do not match', () => {
    const e = new FormingCandleEngine('H4');
    expect(e.applySnapshot([bar('2026-12-07T21:00:00Z', 1, 1, 1, 1, false)])).toEqual([{ type: 'ignored', reason: 'not-aligned' }]);
    expect(e.getAlignment().safe).toBe(false);
    expect(e.applyTick(w('2026-12-07T21:30:00Z'), 1)).toMatchObject({ reason: 'disabled' });
  });

  it('updates the forming candle OHLC from ticks', () => {
    const e = m1Engine();
    e.applyTick(w('2026-12-07T10:01:05Z'), 1.105);
    e.applyTick(w('2026-12-07T10:01:10Z'), 1.095);
    const ev = e.applyTick(w('2026-12-07T10:01:20Z'), 1.102);
    expect(ev.type).toBe('updated');
    expect(e.getForming()).toMatchObject({ open: 1.1, high: 1.105, low: 1.095, close: 1.102, final: false });
  });

  it('finalizes the candle at the period boundary and starts a new one', () => {
    const e = m1Engine();
    e.applyTick(w('2026-12-07T10:01:30Z'), 1.104);
    const ev = e.applyTick(w('2026-12-07T10:02:00Z'), 1.106);
    expect(ev.type).toBe('rolled');
    if (ev.type === 'rolled') {
      expect(ev.finalized).toMatchObject({ time: w('2026-12-07T10:01:00Z'), close: 1.104, final: true });
      expect(ev.bar).toMatchObject({ time: w('2026-12-07T10:02:00Z'), open: 1.106, high: 1.106, low: 1.106, close: 1.106 });
    }
    expect(e.bars().map((b) => b.time)).toEqual([w('2026-12-07T10:00:00Z'), w('2026-12-07T10:01:00Z'), w('2026-12-07T10:02:00Z')]);
  });

  it('does not treat every tick as a new candle and creates no duplicates', () => {
    const e = m1Engine();
    for (let s = 1; s < 60; s++) e.applyTick(w(`2026-12-07T10:01:${String(s).padStart(2, '0')}Z`), 1.1 + s / 1e5);
    const times = e.bars().map((b) => b.time);
    expect(new Set(times).size).toBe(times.length);
    expect(times).toHaveLength(2);
  });

  it('ignores duplicate ticks', () => {
    const e = m1Engine();
    e.applyTick(w('2026-12-07T10:01:05Z'), 1.105);
    expect(e.applyTick(w('2026-12-07T10:01:05Z'), 1.105)).toEqual({ type: 'ignored', reason: 'duplicate' });
  });

  it('never overwrites a finalized candle with a late tick', () => {
    const e = m1Engine();
    e.applyTick(w('2026-12-07T10:02:00Z'), 1.2); // rolls 10:01 to final
    const before = e.bars().find((b) => b.time === w('2026-12-07T10:01:00Z'));
    expect(e.applyTick(w('2026-12-07T10:01:59Z'), 9.99)).toEqual({ type: 'ignored', reason: 'late' });
    expect(e.bars().find((b) => b.time === w('2026-12-07T10:01:00Z'))).toEqual(before);
  });

  it('treats a stored bar that MT5 still reports as current as forming (no duplicate)', () => {
    const e = new FormingCandleEngine('H1');
    e.seed([bar('2026-12-04T22:00:00Z', 1, 1, 1, 1), bar('2026-12-04T23:00:00Z', 1.0829, 1.083, 1.0826, 1.0827)]);
    e.applySnapshot([bar('2026-12-04T22:00:00Z', 1, 1, 1, 1), bar('2026-12-04T23:00:00Z', 1.0829, 1.0831, 1.0826, 1.0827, false)]);
    expect(e.bars()).toHaveLength(2);
    expect(e.getForming()).toMatchObject({ time: w('2026-12-04T23:00:00Z'), high: 1.0831, final: false });
  });

  it('lets an authoritative MT5 snapshot correct the last finalized candle', () => {
    const e = m1Engine();
    e.applyTick(w('2026-12-07T10:01:30Z'), 1.104);
    e.applyTick(w('2026-12-07T10:02:00Z'), 1.106);
    const evs = e.applySnapshot([bar('2026-12-07T10:01:00Z', 1.1, 1.108, 1.094, 1.104), bar('2026-12-07T10:02:00Z', 1.106, 1.107, 1.105, 1.106, false)]);
    expect(evs.some((x) => x.type === 'corrected')).toBe(true);
    expect(e.bars().find((b) => b.time === w('2026-12-07T10:01:00Z'))).toMatchObject({ high: 1.108, low: 1.094, final: true, source: 'mt5' });
  });

  it('rolls weekly candles on Sunday 00:00 server time', () => {
    const e = new FormingCandleEngine('W1');
    e.applySnapshot([bar('2026-11-29T00:00:00Z', 1.09, 1.09, 1.08, 1.083, false)]);
    expect(e.applyTick(w('2026-12-04T23:59:56Z'), 1.0827).type).toBe('updated');
    const ev = e.applyTick(w('2026-12-06T00:00:01Z'), 1.084);
    expect(ev.type).toBe('rolled');
    expect(e.getForming()?.time).toBe(w('2026-12-06T00:00:00Z'));
  });
});
