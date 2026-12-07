import { isBarAligned, readBrokerWall, type TerminalTimeframe } from './brokerTime';
import type { Bar, BarSource } from './candleEngine';
import { decimalsOf, toNumber } from '../../utils/format';
import type { CandleResponse, PythonCandle } from '../../types/api';

export interface BarConversion {
  bars: Bar[];
  /** Rows dropped because of invalid timestamps, misalignment or impossible OHLC. Never repaired. */
  rejected: number;
  digits: number;
}

interface RawBar {
  time: string;
  open: string | number;
  high: string | number;
  low: string | number;
  close: string | number;
  volume: number | null;
}

function convert(rows: RawBar[], tf: TerminalTimeframe, source: BarSource): BarConversion {
  const bars: Bar[] = [];
  let rejected = 0;
  let digits = 0;
  for (const r of rows) {
    const time = readBrokerWall(r.time);
    const o = toNumber(r.open);
    const h = toNumber(r.high);
    const l = toNumber(r.low);
    const c = toNumber(r.close);
    if (time === null || !isBarAligned(time, tf) || o === null || h === null || l === null || c === null || o <= 0 || l <= 0 || h < Math.max(o, c, l) || l > Math.min(o, c, h)) {
      rejected++;
      continue;
    }
    digits = Math.max(digits, decimalsOf(r.open), decimalsOf(r.high), decimalsOf(r.low), decimalsOf(r.close));
    bars.push({ time, open: o, high: h, low: l, close: c, volume: r.volume, final: true, source });
  }
  bars.sort((a, b) => a.time - b.time);
  return { bars, rejected, digits: Math.min(Math.max(digits, 2), 6) };
}

export function fromStored(rows: CandleResponse[], tf: TerminalTimeframe): BarConversion {
  return convert(
    rows.map((r) => ({ time: r.openTime, open: r.open, high: r.high, low: r.low, close: r.close, volume: r.tickVolume })),
    tf,
    'stored',
  );
}

export function fromMt5(rows: PythonCandle[], tf: TerminalTimeframe): BarConversion {
  return convert(
    rows.map((r) => ({ time: r.open_time, open: r.open, high: r.high, low: r.low, close: r.close, volume: r.tick_volume })),
    tf,
    'mt5',
  );
}
