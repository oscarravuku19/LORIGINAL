import { formatPrice } from '../../utils/format';
import { formatServerTime, readBrokerWall, type BrokerWallSeconds } from './brokerTime';
import type { OverlayId, OverlayOrigin, Visibility } from './overlays';
import type { FairValueGapResponse, LiquidityZoneResponse, StructureEventResponse, SupportResistanceLevelResponse, SwingPointResponse } from '../../types/api';
import type { ScanReport } from '../../types/strategy';

export interface DrawingDetail {
  label: string;
  value: string;
}

interface Base {
  id: string;
  overlay: OverlayId;
  origin: OverlayOrigin;
  title: string;
  /** Explanation shown in the inspector: why and how LFT drew this object. */
  details: DrawingDetail[];
}

/** Price band that starts at `from` and extends to the right edge. */
export interface ZoneDrawing extends Base {
  kind: 'zone';
  low: number;
  high: number;
  from: BrokerWallSeconds | null;
  direction?: 'BULLISH' | 'BEARISH';
  status?: 'ACTIVE' | 'PARTIALLY_FILLED' | 'FILLED';
}

export interface MarkerDrawing extends Base {
  kind: 'marker';
  time: BrokerWallSeconds;
  price: number;
  position: 'above' | 'below';
}

/**
 * Future kinds (trendline segments, horizontal levels for SL/TP, boxes for FVG/order blocks)
 * extend this union. Each new analysis object only needs an adapter from its backend DTO.
 */
export type Drawing = ZoneDrawing | MarkerDrawing;

export function srToDrawings(levels: SupportResistanceLevelResponse[], symbol: string, timeframe: string, digits: number): ZoneDrawing[] {
  return levels.map((l) => {
    const type = l.levelType === 'SUPPORT' ? 'SUPPORT' : 'RESISTANCE';
    return {
      id: `sr-${l.id}`,
      kind: 'zone',
      overlay: type === 'SUPPORT' ? 'support' : 'resistance',
      origin: 'LFT_ANALYSIS',
      title: `${type} ${formatPrice(l.priceZoneLow, digits)} – ${formatPrice(l.priceZoneHigh, digits)}`,
      low: l.priceZoneLow,
      high: l.priceZoneHigh,
      from: readBrokerWall(l.firstSeenAt),
      details: [
        { label: 'Type', value: type },
        { label: 'Price range', value: `${formatPrice(l.priceZoneLow, digits)} – ${formatPrice(l.priceZoneHigh, digits)}` },
        { label: 'Touches', value: String(l.touchCount) },
        { label: 'First detected', value: formatServerTime(readBrokerWall(l.firstSeenAt), false) },
        { label: 'Last detected', value: formatServerTime(readBrokerWall(l.lastSeenAt), false) },
        { label: 'Detection timeframe', value: timeframe },
        { label: 'Status', value: l.active ? 'Active' : 'Inactive' },
        { label: 'Source analysis', value: `Swing points clustered within 0.3 % · GET /api/v1/analysis/${symbol}/support-resistance` },
        { label: 'Origin', value: 'LFT analysis (not a trade)' },
      ],
    };
  });
}

export function fvgToDrawings(gaps: FairValueGapResponse[], symbol: string, timeframe: string, digits: number): ZoneDrawing[] {
  const out: ZoneDrawing[] = [];
  for (const gap of gaps) {
    if (gap.direction !== 'BULLISH' && gap.direction !== 'BEARISH') continue;
    if (gap.status !== 'ACTIVE' && gap.status !== 'PARTIALLY_FILLED' && gap.status !== 'FILLED') continue;
    if (!Number.isFinite(gap.lowerPrice) || !Number.isFinite(gap.upperPrice) || !Number.isFinite(gap.gapSize) || gap.upperPrice <= gap.lowerPrice) continue;
    const from = readBrokerWall(gap.formationTime);
    if (from === null) continue;
    const range = `${formatPrice(gap.lowerPrice, digits)} – ${formatPrice(gap.upperPrice, digits)}`;
    out.push({
      id: `fvg-${gap.id}`,
      kind: 'zone',
      overlay: 'fvg',
      origin: 'LFT_ANALYSIS',
      title: `${gap.direction} FVG ${range}`,
      low: gap.lowerPrice,
      high: gap.upperPrice,
      from,
      direction: gap.direction,
      status: gap.status,
      details: [
        { label: 'Pattern', value: 'Three-candle Fair Value Gap' },
        { label: 'Direction', value: gap.direction },
        { label: 'Price range', value: range },
        { label: 'Gap size', value: formatPrice(gap.gapSize, digits) },
        { label: 'First candle', value: formatServerTime(readBrokerWall(gap.firstCandleTime), false) },
        { label: 'Formation candle', value: formatServerTime(from, false) },
        { label: 'Mitigated', value: gap.mitigationTime ? formatServerTime(readBrokerWall(gap.mitigationTime), false) : 'Not yet mitigated' },
        { label: 'Status', value: gap.status.replaceAll('_', ' ') },
        { label: 'Detection timeframe', value: timeframe },
        { label: 'Source analysis', value: `Persisted FVG analysis · GET /api/v1/analysis/${symbol}/fvg-zones` },
        { label: 'Origin', value: 'LFT analysis (not a trade)' },
      ],
    });
  }
  return out;
}


export function liquidityToDrawings(zones: LiquidityZoneResponse[], symbol: string, timeframe: string, digits: number): ZoneDrawing[] {
  const out: ZoneDrawing[] = [];
  for (const zone of zones) {
    if (zone.zoneType !== 'EQUAL_HIGHS' && zone.zoneType !== 'EQUAL_LOWS') continue;
    if (![zone.levelPrice, zone.zoneLow, zone.zoneHigh, zone.tolerance].every(Number.isFinite) || zone.zoneHigh <= zone.zoneLow || zone.touchCount < 2) continue;
    const from = readBrokerWall(zone.firstSeenAt);
    if (from === null) continue;
    const highPool = zone.zoneType === 'EQUAL_HIGHS';
    out.push({
      id: `liq-${zone.id}`, kind: 'zone', overlay: 'liquidity', origin: 'LFT_ANALYSIS',
      title: `${highPool ? 'Equal highs' : 'Equal lows'} ${formatPrice(zone.levelPrice, digits)}`,
      low: zone.zoneLow, high: zone.zoneHigh, from,
      details: [
        { label: 'Pattern', value: highPool ? 'Equal highs (buy-side liquidity)' : 'Equal lows (sell-side liquidity)' },
        { label: 'Liquidity level', value: formatPrice(zone.levelPrice, digits) },
        { label: 'Price range', value: `${formatPrice(zone.zoneLow, digits)} – ${formatPrice(zone.zoneHigh, digits)}` },
        { label: 'Matching pivots', value: String(zone.touchCount) },
        { label: 'Matching tolerance', value: formatPrice(zone.tolerance, digits) },
        { label: 'First pivot', value: formatServerTime(from, false) },
        { label: 'Last pivot', value: formatServerTime(readBrokerWall(zone.lastSeenAt), false) },
        { label: 'Detection timeframe', value: timeframe },
        { label: 'Source analysis', value: `Confirmed swing clustering · GET /api/v1/analysis/${symbol}/liquidity-zones` },
        { label: 'Origin', value: 'LFT analysis (not a trade or sweep prediction)' },
      ],
    });
  }
  return out;
}

export function structureEventsToDrawings(events: StructureEventResponse[], symbol: string, timeframe: string, digits: number): MarkerDrawing[] {
  const out: MarkerDrawing[] = [];
  for (const event of events) {
    if (event.eventType !== 'BOS' && event.eventType !== 'CHOCH') continue;
    if (event.direction !== 'BULLISH' && event.direction !== 'BEARISH') continue;
    const time = readBrokerWall(event.breakTime);
    if (time === null || !Number.isFinite(event.closePrice) || !Number.isFinite(event.levelPrice)) continue;
    const bullish = event.direction === 'BULLISH';
    const type = event.eventType;
    out.push({
      id: `structure-${event.id}`,
      kind: 'marker',
      overlay: type === 'BOS' ? 'bos' : 'choch',
      origin: 'LFT_ANALYSIS',
      title: `${type} ${event.direction} ${formatPrice(event.levelPrice, digits)}`,
      time,
      price: event.closePrice,
      position: bullish ? 'below' : 'above',
      details: [
        { label: 'Event', value: type },
        { label: 'Direction', value: event.direction },
        { label: 'Broken swing level', value: formatPrice(event.levelPrice, digits) },
        { label: 'Break candle close', value: formatPrice(event.closePrice, digits) },
        { label: 'Pivot time', value: formatServerTime(readBrokerWall(event.pivotTime), false) },
        { label: 'Swing confirmed', value: formatServerTime(readBrokerWall(event.confirmationTime), false) },
        { label: 'Break time', value: formatServerTime(time, false) },
        { label: 'Detection timeframe', value: timeframe },
        { label: 'Description', value: event.description },
        { label: 'Source analysis', value: `Confirmed market structure · GET /api/v1/analysis/${symbol}/structure-events` },
        { label: 'Origin', value: 'LFT analysis (not a trade)' },
      ],
    });
  }
  return out;
}

export function swingsToDrawings(swings: SwingPointResponse[], symbol: string, timeframe: string, digits: number): MarkerDrawing[] {
  const out: MarkerDrawing[] = [];
  for (const s of swings) {
    const time = readBrokerWall(s.candleTime);
    if (time === null) continue;
    const high = s.swingType === 'HIGH';
    out.push({
      id: `sw-${s.id}`,
      kind: 'marker',
      overlay: 'swings',
      origin: 'LFT_ANALYSIS',
      title: `Swing ${high ? 'high' : 'low'} ${formatPrice(s.price, digits)}`,
      time,
      price: s.price,
      position: high ? 'above' : 'below',
      details: [
        { label: 'Type', value: high ? 'SWING HIGH' : 'SWING LOW' },
        { label: 'Price', value: formatPrice(s.price, digits) },
        { label: 'Candle', value: formatServerTime(time, false) },
        { label: 'Lookback', value: `${s.lookback} candles each side` },
        { label: 'Confirmed', value: s.confirmed ? 'Yes' : 'No' },
        { label: 'Detection timeframe', value: timeframe },
        { label: 'Source analysis', value: `Swing detection · GET /api/v1/analysis/${symbol}/swings` },
        { label: 'Origin', value: 'LFT analysis (not a trade)' },
      ],
    });
  }
  return out;
}

/**
 * BUY / SELL candidates from the latest strategy scan, drawn on the signal bar they were computed from.
 * Only decisions with status CANDIDATE for this symbol and signal timeframe are drawn. These are analysis
 * output of the strategy engine, never executed trades.
 */
export function signalsToDrawings(report: ScanReport | null | undefined, symbol: string, timeframe: string, digits: number): MarkerDrawing[] {
  const out: MarkerDrawing[] = [];
  for (const d of report?.results ?? []) {
    if (d.symbol !== symbol || d.signalTimeframe !== timeframe || d.status !== 'CANDIDATE' || d.direction === 'NONE') continue;
    const bar = d.candles?.[d.signalTimeframe];
    const raw = bar?.serverTimeRaw;
    if (typeof raw !== 'number' || !Number.isFinite(raw) || raw < Date.UTC(2000, 0, 1) / 1000) continue;
    const time = raw as BrokerWallSeconds;
    const buy = d.direction === 'BUY';
    out.push({
      id: `sig-${d.strategyId}-${d.symbol}-${raw}`,
      kind: 'marker',
      overlay: 'signals',
      origin: 'LFT_STRATEGY',
      title: `${d.direction} candidate ${formatPrice(d.entryReference, digits)}`,
      time,
      price: bar?.close ?? d.entryReference ?? 0,
      position: buy ? 'below' : 'above',
      details: [
        { label: 'Signal', value: `${d.direction} CANDIDATE (not an order)` },
        { label: 'Strategy', value: `${d.strategyId} v${d.strategyVersion}` },
        { label: 'Signal candle', value: formatServerTime(time, false) },
        { label: 'Entry reference', value: formatPrice(d.entryReference, digits) },
        { label: 'Stop-loss', value: formatPrice(d.stopLoss, digits) },
        { label: 'Take-profit', value: formatPrice(d.takeProfit, digits) },
        { label: 'Reward:risk', value: d.riskReward === null ? '—' : d.riskReward.toFixed(2) },
        { label: 'Checks passed', value: `${d.checks.filter((c) => c.passed).length} / ${d.checks.length}` },
        { label: 'Evaluated', value: d.evaluatedAt },
        { label: 'Source', value: `Latest scan · GET /api/v1/strategies/${d.strategyId}/scan/latest` },
        { label: 'Origin', value: 'LFT strategy (analysis, not a trade)' },
      ],
    });
  }
  return out;
}

/**
 * Resolve a chart click to the drawing under it: a marker on the clicked candle wins
 * (closest price), otherwise the narrowest zone containing the clicked price.
 */
export function pickDrawing(
  click: { time: number | null; price: number | null },
  zones: readonly ZoneDrawing[],
  markers: readonly MarkerDrawing[],
): Drawing | null {
  if (click.time !== null) {
    const onBar = markers.filter((m) => m.time === click.time);
    if (onBar.length) {
      const p = click.price;
      return p === null ? onBar[0]! : [...onBar].sort((a, b) => Math.abs(a.price - p) - Math.abs(b.price - p))[0]!;
    }
  }
  if (click.price !== null) {
    const p = click.price;
    const hits = zones.filter((z) => p >= z.low && p <= z.high && (z.from === null || click.time === null || click.time >= z.from));
    if (hits.length) return [...hits].sort((a, b) => a.high - a.low - (b.high - b.low))[0]!;
  }
  return null;
}

/** Presentation filter. The input array is never modified. */
export function visibleDrawings<T extends Drawing>(drawings: readonly T[], visibility: Visibility): T[] {
  return drawings.filter((d) => visibility[d.overlay]);
}
