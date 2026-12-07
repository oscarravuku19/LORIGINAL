import { describe, expect, it } from 'vitest';
import type { ReactNode } from 'react';
import { renderHook, waitFor } from '@testing-library/react';
import { QueryClientProvider, useQuery } from '@tanstack/react-query';
import { createQueryClient } from '../../app/queryClient';
import { decimalsOf, formatPrice } from '../../utils/format';
import { spreadPoints } from '../../components/dashboard/Watchlist';
import { parseTick } from './ticks';

// Responses captured from the REAL Python service via the dev proxy, 2026-12-07 07:08–07:10 UTC (market open).
const LIVE_EURUSD = { time: '2026-12-07T09:08:36Z', bid: '1.0830899999999999', ask: '1.08312', last: null, spread_points: null };
const LIVE_USDJPY = { time: '2026-12-07T09:10:05Z', bid: '160.724', ask: '160.729', last: null, spread_points: null };
const LIVE_XAUUSD = { time: '2026-12-07T09:10:05Z', bid: '3766.2', ask: '3766.35', last: null, spread_points: null };

describe('live MT5 quote formatting (regression, 2026-12-07)', () => {
  it('ignores binary float noise in MT5 prices', () => {
    expect(decimalsOf('1.0830899999999999')).toBe(5);
    expect(formatPrice('1.0830899999999999')).toBe('1.08309');
    const r = parseTick('EURUSD', LIVE_EURUSD, 0);
    expect(r.ok && r.tick.digits).toBe(5);
  });

  it('computes spread points from MT5 digits, matching MT5 symbol_info.spread', () => {
    // MT5 reported spread: EURUSD 2–4, USDJPY 5, XAUUSD 15 points during the same window.
    expect(spreadPoints(LIVE_EURUSD.bid, LIVE_EURUSD.ask, 5)).toBe(3);
    expect(spreadPoints(LIVE_USDJPY.bid, LIVE_USDJPY.ask, 3)).toBe(5);
    expect(spreadPoints(LIVE_XAUUSD.bid, LIVE_XAUUSD.ask, 2)).toBe(15);
    // Trailing zeros hide decimals: without digits 160.75/160.76 would read as 1 point.
    expect(spreadPoints('160.75', '160.76', 3)).toBe(10);
    expect(spreadPoints('160.75', '160.76')).toBe(1);
  });
});

describe('switching instrument never shows the previous instrument data', () => {
  function wrapper({ children }: { children: ReactNode }) {
    return <QueryClientProvider client={createQueryClient()}>{children}</QueryClientProvider>;
  }

  it('returns no data for a new key that is loading or disabled', async () => {
    const { result, rerender } = renderHook(
      ({ symbol, enabled }: { symbol: string; enabled: boolean }) =>
        useQuery({ queryKey: ['swings', symbol], queryFn: async () => [`${symbol}-swing`], enabled }),
      { wrapper, initialProps: { symbol: 'EURUSD', enabled: true } },
    );
    await waitFor(() => expect(result.current.data).toEqual(['EURUSD-swing']));
    rerender({ symbol: 'GBPUSD', enabled: false }); // e.g. no stored candles -> query disabled
    expect(result.current.data).toBeUndefined();
  });
});
