import { beforeEach, describe, expect, it } from 'vitest';
import { OVERLAYS, STORAGE_KEY, overlayVisibility } from './overlays';
import { srToDrawings, swingsToDrawings, visibleDrawings, pickDrawing } from './drawings';
import type { SupportResistanceLevelResponse, SwingPointResponse } from '../../types/api';

beforeEach(() => {
  window.localStorage.clear();
  overlayVisibility.reset();
});

describe('overlay visibility preferences', () => {
  it('shows available overlays and never planned ones by default', () => {
    const v = overlayVisibility.get();
    for (const o of OVERLAYS) expect(v[o.id]).toBe(o.availability === 'available');
  });

  it('toggles individually, by group and globally, and persists across sessions', () => {
    overlayVisibility.set('ema50', false);
    overlayVisibility.setGroup('levels', false);
    expect(overlayVisibility.get()).toMatchObject({ ema50: false, support: false, resistance: false, ema20: true });
    overlayVisibility.reset(); // simulate a new session
    expect(overlayVisibility.get()).toMatchObject({ ema50: false, support: false, resistance: false, ema20: true });
    overlayVisibility.setAll(false);
    expect(OVERLAYS.every((o) => !overlayVisibility.get()[o.id])).toBe(true);
    overlayVisibility.setAll(true);
    expect(overlayVisibility.get()).toMatchObject({ ema20: true, rsi: true, swings: true });
  });

  it('cannot enable planned overlays, even via storage', () => {
    overlayVisibility.set('fvg', true);
    overlayVisibility.setAll(true);
    expect(overlayVisibility.get().fvg).toBe(false);
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify({ bos: true, entry: true }));
    overlayVisibility.reset();
    expect(overlayVisibility.get()).toMatchObject({ bos: false, entry: false });
  });

  it('falls back to defaults on corrupt storage', () => {
    window.localStorage.setItem(STORAGE_KEY, '{not json');
    overlayVisibility.reset();
    expect(overlayVisibility.get().ema20).toBe(true);
  });
});

const levels: SupportResistanceLevelResponse[] = [
  { id: 'a', symbol: 'EURUSD', timeframe: 'H1', levelType: 'SUPPORT', priceZoneLow: 1.08, priceZoneHigh: 1.081, touchCount: 3, firstSeenAt: '2026-11-20T10:00:00Z', lastSeenAt: '2026-12-01T14:00:00Z', active: true },
  { id: 'b', symbol: 'EURUSD', timeframe: 'H1', levelType: 'RESISTANCE', priceZoneLow: 1.09, priceZoneHigh: 1.092, touchCount: 2, firstSeenAt: '2026-11-25T10:00:00Z', lastSeenAt: '2026-12-02T14:00:00Z', active: true },
];
const swings: SwingPointResponse[] = [{ id: 's', symbol: 'EURUSD', timeframe: 'H1', candleTime: '2026-12-02T14:00:00Z', swingType: 'HIGH', price: 1.0873, lookback: 5, confirmed: true }];

describe('LFT drawings', () => {
  it('explains a support zone with every required field', () => {
    const [z] = srToDrawings(levels, 'EURUSD', 'H1', 5);
    const d = Object.fromEntries(z!.details.map((x) => [x.label, x.value]));
    expect(d).toMatchObject({
      Type: 'SUPPORT',
      'Price range': '1.08000 – 1.08100',
      Touches: '3',
      'First detected': '2026-11-20 10:00 server',
      'Last detected': '2026-12-01 14:00 server',
      'Detection timeframe': 'H1',
    });
    expect(d['Source analysis']).toContain('/api/v1/analysis/EURUSD/support-resistance');
    expect(z!.origin).toBe('LFT_ANALYSIS');
  });

  it('hiding an overlay filters presentation without changing analysis data', () => {
    const zones = srToDrawings(levels, 'EURUSD', 'H1', 5);
    const snapshot = structuredClone(zones);
    overlayVisibility.set('support', false);
    const shown = visibleDrawings(zones, overlayVisibility.get());
    expect(shown.map((z) => z.overlay)).toEqual(['resistance']);
    expect(zones).toEqual(snapshot);
    expect(levels).toHaveLength(2);
  });

  it('picks the marker on the clicked candle, otherwise the zone at the clicked price', () => {
    const zones = srToDrawings(levels, 'EURUSD', 'H1', 5);
    const markers = swingsToDrawings(swings, 'EURUSD', 'H1', 5);
    const t = markers[0]!.time;
    expect(pickDrawing({ time: t, price: 1.0 }, zones, markers)?.id).toBe('sw-s');
    expect(pickDrawing({ time: null, price: 1.0805 }, zones, markers)?.id).toBe('sr-a');
    expect(pickDrawing({ time: null, price: 1.5 }, zones, markers)).toBeNull();
  });
});
