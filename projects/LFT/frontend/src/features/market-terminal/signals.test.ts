import { describe, expect, it } from 'vitest';
import { signalsToDrawings, visibleDrawings } from './drawings';
import { OVERLAYS, overlayVisibility } from './overlays';
import { decision, scanReport } from '../../test/ops-fixtures';
import { worstQuality } from '../strategies/StrategiesPage';
import { isNotAvailable } from '../../lib/tolerant';
import { ApiError } from '../../lib/errors';

describe('strategy signal markers', () => {
  it('draws a BUY candidate below the signal candle, labelled as strategy output', () => {
    const [m] = signalsToDrawings(scanReport(), 'EURUSD', 'H1', 5);
    expect(m).toMatchObject({ overlay: 'signals', origin: 'LFT_STRATEGY', position: 'below', time: 1_767_348_000 });
    expect(m?.details.some((d) => d.value.includes('not an order'))).toBe(true);
  });

  it('draws a SELL candidate above the candle', () => {
    const [m] = signalsToDrawings(scanReport([decision({ direction: 'SELL' })]), 'EURUSD', 'H1', 5);
    expect(m?.position).toBe('above');
  });

  it('draws nothing for NO_TRADE, other symbols, other timeframes, missing scan or an invalid bar time', () => {
    expect(signalsToDrawings(scanReport(), 'GBPUSD', 'H1', 5)).toEqual([]);
    expect(signalsToDrawings(scanReport(), 'EURUSD', 'M5', 5)).toEqual([]);
    expect(signalsToDrawings(null, 'EURUSD', 'H1', 5)).toEqual([]);
    const bad = decision({ candles: { H1: { openTimeUtc: '', closeTimeUtc: '', serverTimeRaw: 0, open: 0, high: 0, low: 0, close: 0 } } });
    expect(signalsToDrawings(scanReport([bad]), 'EURUSD', 'H1', 5)).toEqual([]);
  });

  it('is controlled by the signals overlay toggle without dropping the data', () => {
    const markers = signalsToDrawings(scanReport(), 'EURUSD', 'H1', 5);
    expect(OVERLAYS.find((o) => o.id === 'signals')?.availability).toBe('available');
    const on = { ...overlayVisibility.get(), signals: true };
    const off = { ...on, signals: false };
    expect(visibleDrawings(markers, on)).toHaveLength(1);
    expect(visibleDrawings(markers, off)).toHaveLength(0);
    expect(markers).toHaveLength(1);
  });
});

describe('scan data quality and availability helpers', () => {
  it('reports the first non-VALID timeframe as the worst data quality', () => {
    const d = decision({
      dataQuality: {
        H4: { status: 'VALID', completedBars: 1, excludedCurrent: 0, lastOpenUtc: null, lastCloseUtc: null, checkedAt: '', reasons: [] },
        H1: { status: 'STALE', completedBars: 1, excludedCurrent: 0, lastOpenUtc: null, lastCloseUtc: null, checkedAt: '', reasons: ['last bar 3 h old'] },
      },
    });
    expect(worstQuality(d)).toEqual({ status: 'STALE', detail: 'H1: last bar 3 h old' });
    expect(worstQuality(decision({ dataQuality: {} })).status).toBe('UNKNOWN');
  });

  it('treats 404, 501 and 503 as "not available yet" and other errors as failures', () => {
    for (const s of [404, 501, 503]) expect(isNotAvailable(new ApiError('server', 'x', s))).toBe(true);
    expect(isNotAvailable(new ApiError('server', 'x', 500))).toBe(false);
    expect(isNotAvailable(new ApiError('unauthorized', 'x', 401))).toBe(false);
  });
});
