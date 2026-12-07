import { CartesianGrid, Line, LineChart, ReferenceLine, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { formatUtcShort } from '../../utils/format';

export interface SeriesSpec {
  key: string;
  label: string;
  color: string;
}

/** Read-only line panel for backend-computed indicator values. */
export function IndicatorChart({
  data,
  series,
  domain,
  refLines = [],
  height = 140,
  digits = 2,
  ariaLabel,
}: {
  data: Array<Record<string, number | string | undefined>>;
  series: SeriesSpec[];
  domain?: [number | 'auto', number | 'auto'];
  refLines?: number[];
  height?: number;
  digits?: number;
  ariaLabel: string;
}) {
  return (
    <div style={{ height }} className="w-full" role="img" aria-label={ariaLabel}>
      <ResponsiveContainer width="100%" height="100%">
        <LineChart data={data} margin={{ top: 4, right: 8, bottom: 0, left: 0 }}>
          <CartesianGrid stroke="#1d2127" vertical={false} />
          <XAxis dataKey="t" tickFormatter={(v: string) => formatUtcShort(v)} stroke="#6b7480" tick={{ fontSize: 10 }} minTickGap={48} />
          <YAxis domain={domain ?? ['auto', 'auto']} orientation="right" stroke="#6b7480" tick={{ fontSize: 10 }} width={64} tickFormatter={(v: number) => v.toFixed(digits)} />
          {refLines.map((y) => (
            <ReferenceLine key={y} y={y} stroke="#4a525c" strokeDasharray="3 3" />
          ))}
          {series.map((s) => (
            <Line key={s.key} dataKey={s.key} name={s.label} stroke={s.color} dot={false} strokeWidth={1.3} isAnimationActive={false} connectNulls />
          ))}
          <Tooltip
            contentStyle={{ background: '#0f1114', border: '1px solid #323840', fontSize: 11, borderRadius: 2 }}
            labelFormatter={(v) => formatUtcShort(String(v))}
            formatter={(v) => (typeof v === 'number' ? v.toFixed(digits) : String(v))}
            isAnimationActive={false}
          />
        </LineChart>
      </ResponsiveContainer>
    </div>
  );
}
