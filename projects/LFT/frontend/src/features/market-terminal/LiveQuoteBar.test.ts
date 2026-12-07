import { describe, expect, it } from 'vitest';
import { streamStatusView } from './LiveQuoteBar';
import type { StreamState } from './ticks';

const base: StreamState = {
  symbol: 'EURUSD',
  status: 'live',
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

describe('price feed status', () => {
  it('maps stream states to visible statuses', () => {
    expect(streamStatusView({ ...base, status: 'live' }).op).toBe('RUNNING');
    expect(streamStatusView({ ...base, status: 'stale' })).toMatchObject({ op: 'WARNING', label: 'Stale' });
    expect(streamStatusView({ ...base, status: 'reconnecting', lastError: 'Python service is unreachable (dev proxy).', consecutiveFailures: 3 }).detail).toContain('Retry 3');
    expect(streamStatusView({ ...base, status: 'invalid', lastRejection: 'non-positive-price' }).detail).toMatch(/zero or negative/);
    expect(streamStatusView(null).op).toBe('DISABLED');
  });

  it('labels market-closed as an inference, not a fact', () => {
    expect(streamStatusView({ ...base, status: 'stale' }).detail).toMatch(/may be closed \(inferred/);
  });
});
