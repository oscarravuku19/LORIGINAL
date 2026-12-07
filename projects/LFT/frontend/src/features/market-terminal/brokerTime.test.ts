import { describe, expect, it } from 'vitest';
import { barOpenTime, formatServerTime, isBarAligned, readBrokerWall, type BrokerWallSeconds } from './brokerTime';

const w = (iso: string) => readBrokerWall(iso) as BrokerWallSeconds;

describe('timestamp validation (broker wall-clock domain)', () => {
  it('reads the encoding used by MT5/Python/Java without shifting it', () => {
    expect(readBrokerWall('2026-12-04T23:59:56Z')).toBe(1796428796);
    expect(readBrokerWall('2026-12-04T23:00:00.000Z')).toBe(1796425200);
    expect(readBrokerWall('2026-12-04T23:00:00+00:00')).toBe(1796425200);
  });

  it('rejects epoch-zero, offset-shifted, local and malformed timestamps', () => {
    expect(readBrokerWall('1970-01-01T00:00:00Z')).toBeNull(); // real MT5 response for an unavailable symbol
    expect(readBrokerWall('2026-12-04T23:59:56+02:00')).toBeNull();
    expect(readBrokerWall('2026-12-04T23:59:56')).toBeNull();
    expect(readBrokerWall('not a time')).toBeNull();
    expect(readBrokerWall(null)).toBeNull();
  });

  it('labels values as server time', () => {
    expect(formatServerTime(w('2026-12-04T23:59:56Z'))).toBe('2026-12-04 23:59:56 server');
  });
});

describe('bar boundaries match MT5 (verified against live MT5 bars)', () => {
  const t = w('2026-12-04T23:59:56Z'); // Friday
  it.each([
    ['M1', '2026-12-04T23:59:00Z'],
    ['M5', '2026-12-04T23:55:00Z'],
    ['M15', '2026-12-04T23:45:00Z'],
    ['M30', '2026-12-04T23:30:00Z'],
    ['H1', '2026-12-04T23:00:00Z'],
    ['H4', '2026-12-04T20:00:00Z'],
    ['D1', '2026-12-04T00:00:00Z'],
    ['W1', '2026-11-29T00:00:00Z'], // MT5 W1 opens Sunday
    ['MN1', '2026-12-01T00:00:00Z'],
  ] as const)('%s bar for a Friday 23:59:56 tick opens at %s', (tf, open) => {
    expect(barOpenTime(t, tf)).toBe(w(open));
  });

  it('detects misaligned bar times', () => {
    expect(isBarAligned(w('2026-12-04T20:00:00Z'), 'H4')).toBe(true);
    expect(isBarAligned(w('2026-12-04T21:00:00Z'), 'H4')).toBe(false);
    expect(isBarAligned(w('2026-11-30T00:00:00Z'), 'W1')).toBe(false); // Monday
  });
});
