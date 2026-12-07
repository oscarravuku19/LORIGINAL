import {
  Bar,
  CartesianGrid,
  ComposedChart,
  Line,
  ReferenceArea,
  ResponsiveContainer,
  Scatter,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { formatPrice, formatUtcShort } from '../../utils/format';
import type { SupportResistanceLevelResponse } from '../../types/api';

/** One chart row. All overlay values are produced by the backend; the chart only draws them. */
export interface ChartRow {
  t: string;
  open: number;
  high: number;
  low: number;
  close: number;
  range: [number, number];
  ema20?: number;
  ema50?: number;
  ema200?: number;
  swingHigh?: number;
  swingLow?: number;
}

const UP = '#3fb27f';
const DOWN = '#e05561';
const GRID = '#1d2127';
const AXIS = '#6b7480';

interface CandleShapeProps {
  x?: number;
  y?: number;
  width?: number;
  height?: number;
  payload?: ChartRow;
}

function CandleShape({ x = 0, y = 0, width = 0, height = 0, payload }: CandleShapeProps) {
  if (!payload) return null;
  const { open, close, high, low } = payload;
  const span = high - low;
  const py = (p: number) => (span === 0 ? y + height / 2 : y + ((high - p) / span) * height);
  const color = close >= open ? UP : DOWN;
  const cx = x + width / 2;
  const bodyTop = py(Math.max(open, close));
  const bodyH = Math.max(1, Math.abs(py(open) - py(close)));
  const bw = Math.max(1, Math.min(width * 0.7, 10));
  return (
    <g>
      <line x1={cx} x2={cx} y1={py(high)} y2={py(low)} stroke={color} strokeWidth={1} />
      <rect x={cx - bw / 2} y={bodyTop} width={bw} height={bodyH} fill={color} />
    </g>
  );
}

function TooltipBody({ active, payload, digits }: { active?: boolean; payload?: Array<{ payload: ChartRow }>; digits: number }) {
  const row = active ? payload?.[0]?.payload : undefined;
  if (!row) return null;
  const f = (v?: number) => (v === undefined ? '—' : formatPrice(v, digits));
  return (
    <div className="rounded-sm border border-ink-600 bg-ink-900/95 px-2.5 py-2 text-[11px] shadow-lg">
      <p className="num mb-1 text-ink-300">{formatUtcShort(row.t)} (label)</p>
      <div className="num grid grid-cols-[auto_auto] gap-x-3 text-ink-100">
        <span className="text-ink-400">O</span>
        <span>{f(row.open)}</span>
        <span className="text-ink-400">H</span>
        <span>{f(row.high)}</span>
        <span className="text-ink-400">L</span>
        <span>{f(row.low)}</span>
        <span className="text-ink-400">C</span>
        <span>{f(row.close)}</span>
        {row.ema20 !== undefined && (
          <>
            <span className="text-ink-400">EMA20</span>
            <span>{f(row.ema20)}</span>
          </>
        )}
        {row.ema50 !== undefined && (
          <>
            <span className="text-ink-400">EMA50</span>
            <span>{f(row.ema50)}</span>
          </>
        )}
        {row.ema200 !== undefined && (
          <>
            <span className="text-ink-400">EMA200</span>
            <span>{f(row.ema200)}</span>
          </>
        )}
      </div>
    </div>
  );
}

export function CandleChart({
  rows,
  levels,
  digits,
  show,
}: {
  rows: ChartRow[];
  levels: SupportResistanceLevelResponse[];
  digits: number;
  show: { ema: boolean; sr: boolean; swings: boolean };
}) {
  const lows = rows.map((r) => r.low);
  const highs = rows.map((r) => r.high);
  const min = Math.min(...lows);
  const max = Math.max(...highs);
  const pad = (max - min) * 0.04 || max * 0.001;
  const domain: [number, number] = [min - pad, max + pad];
  const visibleLevels = levels.filter((l) => l.priceZoneHigh >= domain[0] && l.priceZoneLow <= domain[1]);

  return (
    <div className="h-[420px] w-full" role="img" aria-label="Read-only candlestick chart with LFT-generated overlays">
      <ResponsiveContainer width="100%" height="100%">
        <ComposedChart data={rows} margin={{ top: 8, right: 8, bottom: 0, left: 0 }}>
          <CartesianGrid stroke={GRID} vertical={false} />
          <XAxis dataKey="t" tickFormatter={(v: string) => formatUtcShort(v)} stroke={AXIS} tick={{ fontSize: 10 }} minTickGap={48} />
          <YAxis domain={domain} orientation="right" stroke={AXIS} tick={{ fontSize: 10 }} width={64} tickFormatter={(v: number) => v.toFixed(digits)} allowDataOverflow />
          {show.sr &&
            visibleLevels.map((l) => (
              <ReferenceArea
                key={l.id}
                y1={l.priceZoneLow}
                y2={l.priceZoneHigh}
                fill={l.levelType === 'SUPPORT' ? UP : DOWN}
                fillOpacity={0.1}
                stroke={l.levelType === 'SUPPORT' ? UP : DOWN}
                strokeOpacity={0.35}
                ifOverflow="hidden"
              />
            ))}
          <Bar dataKey="range" shape={<CandleShape />} isAnimationActive={false} />
          {show.ema && (
            <>
              <Line dataKey="ema20" stroke="#5b8def" dot={false} strokeWidth={1.2} isAnimationActive={false} connectNulls />
              <Line dataKey="ema50" stroke="#d9a440" dot={false} strokeWidth={1.2} isAnimationActive={false} connectNulls />
              <Line dataKey="ema200" stroke="#b07fe0" dot={false} strokeWidth={1.2} isAnimationActive={false} connectNulls />
            </>
          )}
          {show.swings && (
            <>
              <Scatter dataKey="swingHigh" fill={DOWN} shape="triangle" isAnimationActive={false} />
              <Scatter dataKey="swingLow" fill={UP} shape="triangle" isAnimationActive={false} />
            </>
          )}
          <Tooltip content={<TooltipBody digits={digits} />} cursor={{ stroke: '#4a525c', strokeDasharray: '3 3' }} isAnimationActive={false} />
        </ComposedChart>
      </ResponsiveContainer>
    </div>
  );
}
