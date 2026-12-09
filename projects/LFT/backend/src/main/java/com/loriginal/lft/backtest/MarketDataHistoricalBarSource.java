package com.loriginal.lft.backtest;

import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.dto.PythonHistoricalSpreadDto;
import com.loriginal.lft.market.dto.PythonMt5StatusDto;
import com.loriginal.lft.market.service.MarketDataClient;
import com.loriginal.lft.market.service.MarketDataException;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import com.loriginal.lft.market.time.BrokerTimeConverter.BrokerTimeException;
import com.loriginal.lft.strategies.data.LiveMarketSnapshotProvider;
import com.loriginal.lft.strategies.engine.Bar;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

/**
 * Reads MT5 history through the existing S2 Python contract ({@link MarketDataClient#getCandlesByServerTime}),
 * paging forward with integer raw broker-server bounds (no datetimes are sent, so no time zone can be applied by
 * accident). Read-only; nothing is stored.
 *
 * <p>Every bar is validated with {@link LiveMarketSnapshotProvider#contractProblem} (time basis, legacy open_time
 * agreement, alignment, strictly ascending across pages, OHLC consistency) and converted with the strict
 * {@link BrokerTimeConverter}. Any problem aborts the load with the exact reason; nothing is repaired or invented.
 * Weekend and holiday gaps are normal and not an error here (the engine reports them as coverage).</p>
 *
 * <p>A bar that is MT5's current bar or whose close is after {@code min(toUtc, now)} is dropped, so only completed
 * bars are returned.</p>
 */
@Service
public class MarketDataHistoricalBarSource implements HistoricalBarSource {

    static final int PAGE_SIZE = 5000;
    static final int MAX_PAGES = 400;

    private final MarketDataClient client;
    private final BrokerTimeConverter converter;
    private final Clock clock;

    @Autowired
    public MarketDataHistoricalBarSource(MarketDataClient client, BrokerTimeConverter converter) {
        this(client, converter, Clock.systemUTC());
    }

    MarketDataHistoricalBarSource(MarketDataClient client, BrokerTimeConverter converter, Clock clock) {
        this.client = client;
        this.converter = converter;
        this.clock = clock;
    }

    @Override
    public HistoricalSeries load(String symbol, String timeframe, Instant fromUtc, Instant toUtc) {
        // Resolve timestamp semantics from the connected terminal identity. A user-defined
        // broker mapping is not proof of the MT5 server's clock. Fail closed when unavailable.
        BrokerTimeConverter activeConverter;
        try {
            PythonMt5StatusDto status = client.getMt5Status()
                    .filter(PythonMt5StatusDto::connected)
                    .orElseThrow(() -> new BacktestDataException(
                            "MT5 status is unavailable or disconnected; refusing historical timestamp conversion."));
            activeConverter = BrokerTimeConverter.forServer(status.server());
        } catch (BacktestDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BacktestDataException("Unable to resolve MT5 broker time rule: " + e.getMessage(), e);
        }
        Long tfSeconds = LiveMarketSnapshotProvider.TF_SECONDS.get(timeframe);
        if (tfSeconds == null) {
            throw new BacktestDataException("timeframe " + timeframe + " is not supported (" + LiveMarketSnapshotProvider.TF_SECONDS.keySet() + ")");
        }
        if (!fromUtc.isBefore(toUtc)) {
            throw new BacktestDataException("empty window for " + symbol + " " + timeframe + ": " + fromUtc + " .. " + toUtc);
        }
        long serverFrom = activeConverter.toServerWallSeconds(fromUtc);
        long serverTo = activeConverter.toServerWallSeconds(toUtc);
        Instant now = clock.instant();
        Instant effectiveEnd = toUtc.isBefore(now) ? toUtc : now;

        List<Bar> bars = new ArrayList<>();
        List<Integer> spreads = new ArrayList<>();
        Long prevRaw = null;
        long cursor = serverFrom;
        int pages = 0;
        int dropped = 0;

        while (cursor < serverTo) {
            if (++pages > MAX_PAGES) {
                throw new BacktestDataException("more than " + MAX_PAGES + " pages of " + PAGE_SIZE + " bars for " + symbol + " " + timeframe
                        + "; narrow the window");
            }
            List<PythonCandleDto> page;
            try {
                page = client.getCandlesByServerTime(symbol, timeframe, cursor, serverTo, PAGE_SIZE);
            } catch (MarketDataException e) {
                throw new BacktestDataException("market-data service error for " + symbol + " " + timeframe
                        + " (server_from=" + cursor + ", server_to=" + serverTo + "): " + e.getMessage(), e);
            }
            if (page.isEmpty()) {
                break;
            }
            for (PythonCandleDto d : page) {
                String problem = LiveMarketSnapshotProvider.contractProblem(d, tfSeconds, prevRaw);
                if (problem != null) {
                    throw new BacktestDataException("invalid bar for " + symbol + " " + timeframe + ": " + problem);
                }
                long raw = d.serverTimeRaw();
                prevRaw = raw;
                if (raw >= serverTo) {
                    continue; // outside the requested half-open window (defensive; the service already filters)
                }
                Instant open;
                try {
                    open = activeConverter.toUtc(raw);
                } catch (BrokerTimeException e) {
                    throw new BacktestDataException("DST conversion refused for " + symbol + " " + timeframe + " bar raw " + raw
                            + ": " + e.getMessage(), e);
                }
                Instant close = open.plusSeconds(tfSeconds);
                if (Boolean.TRUE.equals(d.isCurrentBar()) || close.isAfter(effectiveEnd)) {
                    dropped++;
                    continue;
                }
                bars.add(new Bar(open, close, raw, d.open(), d.high(), d.low(), d.close(), d.tickVolume()));
                spreads.add(d.spread());
            }
            long lastRaw = page.getLast().serverTimeRaw();
            if (page.size() < PAGE_SIZE) {
                break;
            }
            cursor = lastRaw + 1;
        }
        List<PythonHistoricalSpreadDto> spreadRows;
        try {
            spreadRows = client.getHistoricalSpreads(symbol, timeframe, serverFrom, serverTo);
        } catch (MarketDataException e) {
            throw new BacktestDataException("historical tick-spread service error for " + symbol + " " + timeframe
                    + " (server_from=" + serverFrom + ", server_to=" + serverTo + "): " + e.getMessage(), e);
        }
        Map<Long, PythonHistoricalSpreadDto> byBarOpen = new HashMap<>();
        for (PythonHistoricalSpreadDto row : spreadRows) {
            if (row.barOpenRaw() == null || row.firstTickTimeMsc() == null || row.firstTickSpreadPoints() == null) {
                throw new BacktestDataException("incomplete first-tick spread row for " + symbol + " " + timeframe);
            }
            if (row.firstTickSpreadPoints() < 0) {
                throw new BacktestDataException("negative first-tick spread for " + symbol + " " + timeframe
                        + " bar raw " + row.barOpenRaw());
            }
            long firstTickSeconds = Math.floorDiv(row.firstTickTimeMsc(), 1000L);
            if (firstTickSeconds < row.barOpenRaw()) {
                throw new BacktestDataException("first tick precedes its bar for " + symbol + " " + timeframe
                        + " bar raw " + row.barOpenRaw());
            }
            if (byBarOpen.putIfAbsent(row.barOpenRaw(), row) != null) {
                throw new BacktestDataException("duplicate historical tick-spread row for " + symbol + " " + timeframe
                        + " bar raw " + row.barOpenRaw());
            }
        }

        List<Instant> firstTickTimes = new ArrayList<>(bars.size());
        List<Integer> firstTickSpreads = new ArrayList<>(bars.size());
        for (Bar bar : bars) {
            PythonHistoricalSpreadDto row = byBarOpen.get(bar.serverTimeRaw());
            if (row == null) {
                firstTickTimes.add(null);
                firstTickSpreads.add(null);
                continue;
            }
            long millis = row.firstTickTimeMsc();
            long seconds = Math.floorDiv(millis, 1000L);
            long remainderMillis = Math.floorMod(millis, 1000L);
            try {
                firstTickTimes.add(activeConverter.toUtc(seconds).plusMillis(remainderMillis));
            } catch (BrokerTimeException e) {
                throw new BacktestDataException("DST conversion refused for first tick of " + symbol + " " + timeframe
                        + " bar raw " + row.barOpenRaw() + ": " + e.getMessage(), e);
            }
            firstTickSpreads.add(row.firstTickSpreadPoints());
        }
        return new HistoricalSeries(symbol, timeframe, bars, spreads, firstTickTimes, firstTickSpreads, dropped, pages);
    }
}
