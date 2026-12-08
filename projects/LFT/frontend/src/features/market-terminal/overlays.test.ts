import { beforeEach, describe, expect, it } from 'vitest';
import { OVERLAYS, STORAGE_KEY, overlayVisibility } from './overlays';
import { fvgToDrawings, liquidityToDrawings, srToDrawings, structureEventsToDrawings, swingsToDrawings, visibleDrawings, pickDrawing } from './drawings';
import type { FairValueGapResponse, LiquidityZoneResponse, StructureEventResponse, SupportResistanceLevelResponse, SwingPointResponse } from '../../types/api';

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

  it('enables BOS and CHOCH while keeping them presentation-only preferences', () => {
    expect(overlayVisibility.get()).toMatchObject({ bos: true, choch: true });
    overlayVisibility.set('bos', false);
    overlayVisibility.reset();
    expect(overlayVisibility.get().bos).toBe(false);
    expect(overlayVisibility.get().choch).toBe(true);
  });

  it('cannot enable overlays that are still planned, even via storage', () => {
    overlayVisibility.set('orderBlocks', true);
    overlayVisibility.setAll(true);
    expect(overlayVisibility.get().orderBlocks).toBe(false);
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify({ orderBlocks: true, entry: true }));
    overlayVisibility.reset();
    expect(overlayVisibility.get()).toMatchObject({ orderBlocks: false, entry: false });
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
const fairValueGaps: FairValueGapResponse[] = [
  { id: 'g1', symbol: 'EURUSD', timeframe: 'H1', direction: 'BULLISH', lowerPrice: 1.08, upperPrice: 1.081, gapSize: 0.001, firstCandleTime: '2026-12-02T08:00:00Z', formationTime: '2026-12-02T10:00:00Z', mitigationTime: null, status: 'ACTIVE' },
  { id: 'g2', symbol: 'EURUSD', timeframe: 'H1', direction: 'BEARISH', lowerPrice: 1.09, upperPrice: 1.091, gapSize: 0.001, firstCandleTime: '2026-12-02T11:00:00Z', formationTime: '2026-12-02T13:00:00Z', mitigationTime: '2026-12-02T14:00:00Z', status: 'PARTIALLY_FILLED' },
];

const structureEvents: StructureEventResponse[] = [
  { id: 'e1', symbol: 'EURUSD', timeframe: 'H1', eventType: 'BOS', direction: 'BULLISH', levelPrice: 1.0873, pivotTime: '2026-12-02T08:00:00Z', confirmationTime: '2026-12-02T13:00:00Z', breakTime: '2026-12-02T14:00:00Z', closePrice: 1.0881, description: 'Bullish close broke confirmed swing high' },
  { id: 'e2', symbol: 'EURUSD', timeframe: 'H1', eventType: 'CHOCH', direction: 'BEARISH', levelPrice: 1.09, pivotTime: '2026-12-02T15:00:00Z', confirmationTime: '2026-12-02T20:00:00Z', breakTime: '2026-12-03T02:00:00Z', closePrice: 1.089, description: 'Bearish close broke confirmed swing low' },
];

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

  it('converts bullish and bearish FVGs into inspectable chart zones', () => {
    const drawings = fvgToDrawings(fairValueGaps, 'EURUSD', 'H1', 5);
    expect(drawings).toHaveLength(2);
    expect(drawings.map((d) => d.overlay)).toEqual(['fvg', 'fvg']);
    expect(drawings.map((d) => d.direction)).toEqual(['BULLISH', 'BEARISH']);
    expect(drawings[0]).toMatchObject({ low: 1.08, high: 1.081, status: 'ACTIVE' });
    const details = Object.fromEntries(drawings[1]!.details.map((x) => [x.label, x.value]));
    expect(details).toMatchObject({ Direction: 'BEARISH', Status: 'PARTIALLY FILLED', 'Detection timeframe': 'H1' });
    expect(details.Mitigated).toContain('2026-12-02 14:00 server');
    overlayVisibility.set('fvg', false);
    expect(visibleDrawings(drawings, overlayVisibility.get())).toEqual([]);
  });

  it('converts BOS and CHOCH into broker-time chart markers with inspectable details', () => {
    const drawings = structureEventsToDrawings(structureEvents, 'EURUSD', 'H1', 5);
    expect(drawings).toHaveLength(2);
    expect(drawings.map((d) => d.overlay)).toEqual(['bos', 'choch']);
    expect(drawings[0]).toMatchObject({ time: expect.any(Number), price: 1.0881, position: 'below' });
    expect(drawings[1]).toMatchObject({ price: 1.089, position: 'above' });
    const details = Object.fromEntries(drawings[0]!.details.map((x) => [x.label, x.value]));
    expect(details).toMatchObject({ Event: 'BOS', Direction: 'BULLISH', 'Broken swing level': '1.08730', 'Break candle close': '1.08810', 'Detection timeframe': 'H1' });
    overlayVisibility.set('bos', false);
    expect(visibleDrawings(drawings, overlayVisibility.get()).map((d) => d.overlay)).toEqual(['choch']);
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

const liquidityZones: LiquidityZoneResponse[] = [
  { id: 'l1', symbol: 'EURUSD', timeframe: 'H1', zoneType: 'EQUAL_HIGHS', levelPrice: 1.0873, zoneLow: 1.0871, zoneHigh: 1.0875, tolerance: 0.0002, touchCount: 3, firstSeenAt: '2026-12-01T08:00:00Z', lastSeenAt: '2026-12-03T14:00:00Z' },
  { id: 'l2', symbol: 'EURUSD', timeframe: 'H1', zoneType: 'EQUAL_LOWS', levelPrice: 1.0800, zoneLow: 1.0798, zoneHigh: 1.0802, tolerance: 0.0002, touchCount: 2, firstSeenAt: '2026-12-02T08:00:00Z', lastSeenAt: '2026-12-04T14:00:00Z' },
];

describe('liquidity drawings', () => {
  it('converts equal highs and equal lows into selectable chart zones', () => {
    const drawings = liquidityToDrawings(liquidityZones, 'EURUSD', 'H1', 5);
    expect(drawings).toHaveLength(2);
    expect(drawings.map(d => d.overlay)).toEqual(['liquidity', 'liquidity']);
    expect(drawings[0]).toMatchObject({ low: 1.0871, high: 1.0875, from: expect.any(Number) });
    const details = Object.fromEntries(drawings[0]!.details.map(d => [d.label, d.value]));
    expect(details).toMatchObject({ Pattern: 'Equal highs (buy-side liquidity)', 'Matching pivots': '3', 'Detection timeframe': 'H1' });
    overlayVisibility.set('liquidity', false);
    expect(visibleDrawings(drawings, overlayVisibility.get())).toEqual([]);
  });
});
