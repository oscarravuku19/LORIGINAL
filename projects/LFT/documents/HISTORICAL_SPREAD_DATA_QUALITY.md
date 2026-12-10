# Historical MT5 spread data quality

## Purpose

MT5 candle rates and the LFT candle API expose the broker's historical bar fields. A zero
spread value is not proof that the historical bid/ask spread was zero. It can be a broker
history-quality issue. A missing `spread` field is different: it must remain missing
(`null` at the API/model boundary), never be silently converted to numeric zero.

## Read-only raw diagnostic

The Python market-data service exposes:

```http
GET /mt5/diagnostics/rates?symbol=EURUSDm&timeframe=H1&server_from=<raw>&server_to=<raw>
```

- `server_from` is inclusive and `server_to` is exclusive.
- Values are raw MT5 broker-server seconds, not UTC timestamps.
- The query is limited to 366 days and summarizes the actual `copy_rates_range` result.
- It does not initialize/reconnect MT5, place orders, or modify positions.
- Compare its record count, raw time bounds, field list, zero-spread count, and zero-tick-volume
  count with the same raw-time window requested from `GET /candles/{symbol}`.

If the raw diagnostic and candle API both show zero spreads for the same records, the
zero values originate in the MT5 historical-rate response rather than a later LFT
candle mapping step. If they differ, investigate the mapping/filtering path before
using those bars.

## Backtesting policy

1. Preserve raw spread values exactly. Do not replace absent, negative, or otherwise
   invalid spread data with zero.
2. Treat a zero-spread bar as **unverified**, not as a free-trading observation. Track
   its count and percentage by symbol/timeframe/date range.
3. Do not use unverified bars to claim realistic transaction costs or strategy
   profitability. Prefer historical bid/ask ticks or independently validated broker
   spread history.
4. If a backtest must proceed before reliable costs are available, require an explicit,
   documented conservative spread assumption (plus commission, slippage and swap
   assumptions). Label the result as a sensitivity/diagnostic simulation, not validated
   broker-cost performance.
5. Keep the original raw values and data-quality flags in reports so that assumptions
   are auditable. Never silently fill historical spread gaps from the current live
   spread snapshot.

This diagnostic is observational only. It does not change backtest inputs or authorize
automated execution. LFT automated execution remains disabled until separately reviewed
and explicitly authorized.
