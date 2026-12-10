import { useCallback, useMemo, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Card } from '../../components/ui/Card';
import { PageHeader } from '../../components/ui/PageHeader';
import { Segmented } from '../../components/ui/Controls';
import { Notice } from '../../components/ui/Notice';
import { Empty, ErrorState, Loading } from '../../components/ui/States';
import { Tag, trendTone, volatilityTone } from '../../components/ui/StatusBadge';
import { DataTable } from '../../components/tables/DataTable';
import { Watchlist } from '../../components/dashboard/Watchlist';
import { useBrokerMappings, useCandleSources, useClassifications, useInstruments, useMarketStatus, useSymbolDigits } from '../../hooks/queries';
import { computeAnalysis } from '../../services/market';
import { pythonEnabled } from '../../lib/http';
import { formatNumber, formatPrice, formatUtc } from '../../utils/format';
import { TERMINAL_TIMEFRAMES, type TerminalTimeframe } from '../market-terminal/brokerTime';
import { TerminalChart, type EngineStatus } from '../market-terminal/TerminalChart';
import { LiveQuoteBar } from '../market-terminal/LiveQuoteBar';
import { OverlayPanel } from '../market-terminal/OverlayPanel';
import { DrawingInspector } from '../market-terminal/DrawingInspector';
import { fvgToDrawings, liquidityToDrawings, signalsToDrawings, srToDrawings, structureEventsToDrawings, swingsToDrawings, visibleDrawings, type Drawing } from '../market-terminal/drawings';
import { DataHealthStrip } from '../market-terminal/DataHealthStrip';
import { useLatestScan, useStrategies } from '../../hooks/ops';
import { useOverlayVisibility } from '../market-terminal/overlays';
import { useHistory, useMt5Snapshot, useTerminalAnalysis, useTickStream, type HistorySource } from '../market-terminal/useTerminalData';
import type { InstrumentCategory, MarketClassificationResponse, SwingPointResponse } from '../../types/api';

const CATEGORY_ORDER: InstrumentCategory[] = ['MAJOR', 'MINOR', 'EXOTIC', 'METAL', 'OTHER'];

export default function MarketIntelligencePage() {
  const instruments = useInstruments();
  const market = useMarketStatus();
  const [picked, setPicked] = useState<string | null>(null);
  const [tf, setTf] = useState<TerminalTimeframe>('H1');
  const [source, setSource] = useState<HistorySource>('stored');
  const [selectedBrokerKey, setSelectedBrokerKey] = useState('');
  const [selected, setSelected] = useState<Drawing | null>(null);
  const [engine, setEngine] = useState<EngineStatus | null>(null);
  const visibility = useOverlayVisibility();
  const queryClient = useQueryClient();
  const symbol = picked ?? instruments.data?.find((i) => i.symbol === 'EURUSD')?.symbol ?? instruments.data?.[0]?.symbol ?? '';
  const computeMutation = useMutation({
    mutationFn: () => computeAnalysis(symbol, tf),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['analysis'] });
    },
  });

  const brokerMappings = useBrokerMappings(symbol);
  const candleSources = useCandleSources(symbol, tf);
  const selectedBroker = brokerMappings.data?.find(
    (m) => `${m.brokerName}::${m.brokerSymbol}` === selectedBrokerKey,
  ) ?? null;
  const soleStoredSource = candleSources.data?.length === 1 ? candleSources.data[0] : null;
  const selectedSourceMatches = !selectedBrokerKey || (
    !!soleStoredSource
    && soleStoredSource.brokerName === selectedBroker?.brokerName
    && soleStoredSource.brokerSymbol === selectedBroker?.brokerSymbol
  );
  // Persisted analytics are instrument-wide. They are safe only when the selected
  // timeframe has exactly one populated broker series and the chart uses that series.
  const analysisSourceSafe = source === 'stored'
    && !candleSources.isPending
    && !candleSources.isError
    && !!soleStoredSource
    && soleStoredSource.active
    && selectedSourceMatches;
  const history = useHistory(symbol, tf, source, selectedBroker);
  const bars = useMemo(() => history.data?.bars ?? [], [history.data]);
  const [symbolDigits] = useSymbolDigits(symbol ? [symbol] : []);
  const mt5Digits = symbolDigits?.data ?? null;
  const digits = mt5Digits ?? history.data?.digits ?? 5;
  const fromIso = bars[0] ? new Date(bars[0].time * 1000).toISOString() : undefined;

  const analysis = useTerminalAnalysis(symbol, tf, fromIso);
  const zones = useMemo(() => srToDrawings(analysis.sr, symbol, tf, digits), [analysis.sr, symbol, tf, digits]);
  const fvgZones = useMemo(() => fvgToDrawings(analysis.fairValueGaps, symbol, tf, digits), [analysis.fairValueGaps, symbol, tf, digits]);
  const liquidityZones = useMemo(() => liquidityToDrawings(analysis.liquidity, symbol, tf, digits), [analysis.liquidity, symbol, tf, digits]);
  const allZones = useMemo(() => [...zones, ...fvgZones, ...liquidityZones], [zones, fvgZones, liquidityZones]);
  const markers = useMemo(() => swingsToDrawings(analysis.swings, symbol, tf, digits), [analysis.swings, symbol, tf, digits]);
  const structureMarkers = useMemo(() => structureEventsToDrawings(analysis.structureEvents, symbol, tf, digits), [analysis.structureEvents, symbol, tf, digits]);
  // Strategy signals from the latest scan (in-memory on the backend; 404 = no scan yet, which simply draws nothing).
  const strategies = useStrategies();
  const strategyId = strategies.data?.find((s) => s.signalTimeframe === tf)?.id ?? strategies.data?.[0]?.id ?? null;
  const latestScan = useLatestScan(strategyId);
  const signals = useMemo(() => signalsToDrawings(latestScan.data, symbol, tf, digits), [latestScan.data, symbol, tf, digits]);
  const allMarkers = useMemo(() => [...markers, ...structureMarkers, ...signals], [markers, structureMarkers, signals]);
  // Never expose drawings in the inspector when the chart suppresses them for source-safety reasons.
  const visible = useMemo(
    () => analysisSourceSafe
      ? [...visibleDrawings(allZones, visibility), ...visibleDrawings(allMarkers, visibility)]
      : [],
    [analysisSourceSafe, allZones, allMarkers, visibility],
  );

  const stream = useTickStream(symbol);
  const snapshot = useMt5Snapshot(symbol, tf, bars.length > 0);
  const cls = useClassifications(symbol, tf, 50);
  const latestCls = analysisSourceSafe ? cls.data?.[cls.data.length - 1] : undefined;

  const seriesKey = `${source}|${symbol}|${tf}|${selectedBrokerKey}`;
  const onEngineStatus = useCallback((s: EngineStatus) => setEngine({ ...s }), []);

  const select = (sym: string) => {
    setPicked(sym);
    setSelected(null);
    setSelectedBrokerKey('');
  };

  const grouped = CATEGORY_ORDER.map((c) => ({ c, items: (instruments.data ?? []).filter((i) => i.category === c).sort((a, b) => a.symbol.localeCompare(b.symbol)) })).filter((g) => g.items.length);

  const counts = {
    signals: analysisSourceSafe ? signals.length : 0,
    ema20: analysisSourceSafe ? analysis.lines.ema20.length : 0,
    ema50: analysisSourceSafe ? analysis.lines.ema50.length : 0,
    ema200: analysisSourceSafe ? analysis.lines.ema200.length : 0,
    swings: analysisSourceSafe ? markers.length : 0,
    bos: analysisSourceSafe ? structureMarkers.filter((d) => d.overlay === 'bos').length : 0,
    choch: analysisSourceSafe ? structureMarkers.filter((d) => d.overlay === 'choch').length : 0,
    fvg: analysisSourceSafe ? fvgZones.length : 0,
    liquidity: analysisSourceSafe ? liquidityZones.length : 0,
    support: analysisSourceSafe ? zones.filter((z) => z.overlay === 'support').length : 0,
    resistance: analysisSourceSafe ? zones.filter((z) => z.overlay === 'resistance').length : 0,
    rsi: analysisSourceSafe ? analysis.panels.rsi.length : 0,
    adx: analysisSourceSafe ? analysis.panels.adx.length : 0,
    di: analysisSourceSafe ? analysis.panels.diPlus.length : 0,
    atr: analysisSourceSafe ? analysis.panels.atr.length : 0,
  };
  const hasAnalysis = Object.values(counts).some((n) => n > 0);

  return (
    <>
      <PageHeader
        title="Market Terminal"
        description="Live MT5 prices with LFT's analysis and the latest strategy signals drawn over the chart. Read-only: nothing here places trades."
      />

      <div className="mb-3 flex flex-wrap items-center gap-3">
        <label className="flex items-center gap-2 text-[12px] text-ink-400">
          <span>Instrument</span>
          <select
            value={symbol}
            onChange={(e) => select(e.target.value)}
            className="rounded-sm border border-ink-600 bg-ink-900 px-2 py-1 text-[12.5px] text-ink-100 focus:border-accent-500"
          >
            {grouped.map((g) => (
              <optgroup key={g.c} label={g.c}>
                {g.items.map((i) => (
                  <option key={i.id} value={i.symbol}>
                    {i.symbol} · {i.displayName}
                  </option>
                ))}
              </optgroup>
            ))}
          </select>
        </label>
        <Segmented
          label="Timeframe"
          value={tf}
          onChange={(v) => {
            setTf(v);
            setSelected(null);
          }}
          options={TERMINAL_TIMEFRAMES.map((t) => ({ value: t, label: t }))}
        />
        {source === 'stored' && (brokerMappings.data?.length ?? 0) > 1 && (
          <label className="flex items-center gap-2 text-[12px] text-ink-400">
            <span>Broker history</span>
            <select
              value={selectedBrokerKey}
              onChange={(e) => {
                setSelectedBrokerKey(e.target.value);
                setSelected(null);
              }}
              className="rounded-sm border border-ink-600 bg-ink-900 px-2 py-1 text-[12.5px] text-ink-100 focus:border-accent-500"
            >
              <option value="">Choose broker source…</option>
              {(brokerMappings.data ?? []).filter((m) => m.active).map((m) => (
                <option key={m.id} value={`${m.brokerName}::${m.brokerSymbol}`}>
                  {m.brokerName} · {m.brokerSymbol}
                </option>
              ))}
            </select>
          </label>
        )}
        <Segmented
          label="History source"
          value={source}
          onChange={(v) => {
            setSource(v);
            setSelected(null);
          }}
          options={[
            { value: 'stored' as const, label: 'Stored (LFT DB)' },
            { value: 'mt5' as const, label: 'MT5 terminal' },
          ]}
        />
      </div>

      {symbol && <DataHealthStrip symbol={symbol} timeframe={tf} />}

      {!analysisSourceSafe && (
        <Notice tone="warn" title="Analysis overlays hidden" className="mt-3">
          {source === 'mt5'
            ? 'MT5-direct history is not the stored analysis source. Switch to Stored (LFT DB) to view compatible analysis.'
            : candleSources.isPending
              ? 'Checking which broker supplied the stored candles…'
              : candleSources.isError
                ? 'Stored candle source could not be verified, so analysis is hidden.'
                : !soleStoredSource
                  ? 'No single populated broker candle source is available for this timeframe.'
                  : 'The selected broker history does not match the only stored analysis source. Select the matching source.'}
          {' '}Analysis remains hidden unless its candle source is unambiguous.
        </Notice>
      )}

      <LiveQuoteBar symbol={symbol} timeframe={tf} stream={stream} engine={engine} mt5Connected={market.data?.mt5Connected} digits={mt5Digits} />

      <div className="mt-3 grid grid-cols-1 gap-3 2xl:grid-cols-[minmax(0,1fr)_300px]">
        <div className="min-w-0 rounded-md border border-ink-700/80 bg-ink-850">
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-ink-700/70 px-3 py-1.5 text-[11px] text-ink-400">
            <span>
              <span className="num font-semibold text-ink-100">{symbol}</span> · {tf} · history:{' '}
              {source === 'stored' ? 'LFT database (UTC-normalized)' : 'MT5 terminal (display only, not stored)'} · {bars.length} bars
              {history.data && history.data.rejected > 0 && <span className="text-warn-400"> · {history.data.rejected} rows rejected by validation</span>}
            </span>
            <span>Time axis: {source === 'stored' ? 'UTC (normalized on ingestion)' : 'MT5 server wall-clock (unconverted)'}</span>
          </div>
          {history.isPending && history.fetchStatus !== 'idle' ? (
            <Loading label="Loading historical candles…" className="px-4" />
          ) : history.isError ? (
            <div className="px-4">
              <ErrorState error={history.error} onRetry={() => void history.refetch()} />
            </div>
          ) : bars.length === 0 ? (
            <div className="px-4">
              <Empty title={`No ${source === 'stored' ? 'stored' : 'MT5'} ${tf} candles for ${symbol || 'this instrument'}`}>
                {source === 'stored' ? (
                  <>
                    LFT has not ingested this instrument and timeframe.{' '}
                    {pythonEnabled && (
                      <button type="button" className="text-accent-400 hover:text-accent-500" onClick={() => setSource('mt5')}>
                        Show MT5 terminal history instead (display only, not stored).
                      </button>
                    )}
                  </>
                ) : (
                  'The MT5 terminal returned no bars for this symbol and timeframe.'
                )}
              </Empty>
            </div>
          ) : null}
          <div className={bars.length === 0 ? 'hidden' : ''}>
            <TerminalChart
              seriesKey={seriesKey}
              timeframe={tf}
              history={bars}
              digits={digits}
              lines={analysisSourceSafe ? analysis.lines : { ema20: [], ema50: [], ema200: [] }}
              panels={analysisSourceSafe ? analysis.panels : { rsi: [], adx: [], diPlus: [], diMinus: [], atr: [] }}
              zones={analysisSourceSafe ? allZones : []}
              markers={analysisSourceSafe ? allMarkers : []}
              visibility={visibility}
              selectedId={selected?.id ?? null}
              stream={stream}
              snapshot={snapshot.data}
              onPick={setSelected}
              onEngineStatus={onEngineStatus}
            />
          </div>
          {analysisSourceSafe && bars.length > 0 && (
            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-ink-700/70 px-3 py-2">
              <div className="text-[11px] text-ink-500">
                {computeMutation.isSuccess
                  ? `Analysis saved: ${computeMutation.data.barsAnalysed} bars analysed.`
                  : !hasAnalysis
                    ? `No LFT analysis is stored for ${symbol} ${tf} yet.`
                    : 'Analysis is based on the unique stored broker candle series.'}
                {computeMutation.isError && ' Analysis failed; check the backend response and retry.'}
                {computeMutation.data?.warnings?.length ? ` ${computeMutation.data.warnings.length} data warning(s).` : ''}
              </div>
              <button
                type="button"
                disabled={computeMutation.isPending || candleSources.isPending || !analysisSourceSafe}
                onClick={() => computeMutation.mutate()}
                className="rounded-sm border border-accent-500/60 px-3 py-1 text-[11px] font-medium text-accent-300 hover:bg-accent-500/10 disabled:cursor-not-allowed disabled:opacity-50"
              >
                {computeMutation.isPending ? 'Analysing stored candles…' : hasAnalysis ? 'Recompute analysis' : 'Compute analysis'}
              </button>
            </div>
          )}
        </div>

        <aside className="flex flex-col gap-3">
          <OverlayPanel counts={counts} />
          <DrawingInspector selected={selected} drawings={visible} onSelect={setSelected} />
          <section aria-labelledby="sum-title" className="rounded-md border border-ink-700/80 bg-ink-850 px-3 py-2">
            <h2 id="sum-title" className="mb-1 text-[13px] font-semibold text-ink-100">LFT analysis</h2>
            {latestCls ? (
              <dl className="text-[11.5px]">
                <Row k="Trend" v={<Tag tone={trendTone(latestCls.trendDirection)}>{latestCls.trendDirection}</Tag>} />
                <Row k="Strength" v={latestCls.trendStrength} />
                <Row k="Volatility" v={<Tag tone={volatilityTone(latestCls.volatilityRegime)}>{latestCls.volatilityRegime}</Tag>} />
                <Row k="RSI 14" v={formatNumber(analysis.panels.rsi.at(-1)?.value, 1)} />
                <Row k="ADX 14" v={formatNumber(analysis.panels.adx.at(-1)?.value, 1)} />
                <Row k="DI+ / DI−" v={`${formatNumber(analysis.panels.diPlus.at(-1)?.value, 1)} / ${formatNumber(analysis.panels.diMinus.at(-1)?.value, 1)}`} />
                <Row k="ATR 14" v={formatPrice(analysis.panels.atr.at(-1)?.value, digits)} />
                <Row k="Analysed candle" v={`${formatUtc(latestCls.candleTime).replace(' UTC', '')} UTC`} />
              </dl>
            ) : (
              <p className="text-[11.5px] text-ink-500">No classification stored for {symbol} {tf}.</p>
            )}
          </section>
        </aside>
      </div>

      <Notice tone="warn" title="Timestamp sign-off pending (Phase 0)" className="mt-3">
        Stored candles use UTC timestamps after broker-specific ingestion conversion. MT5-direct history and live ticks retain the
        terminal's raw server wall-clock values and are not converted in this view. Forming candles are built in memory from MT5
        bars and valid ticks, are never stored, and are disabled if MT5's bar boundaries do not match. No candles are ingested
        or persisted from this screen.
      </Notice>

      <div className="mt-4 grid grid-cols-1 gap-4 xl:grid-cols-2">
        <ClassificationTable rows={analysisSourceSafe ? cls.data : undefined} isPending={analysisSourceSafe && cls.isPending} error={analysisSourceSafe ? cls.error : undefined} />
        <SwingTable swings={analysisSourceSafe ? analysis.swings : []} digits={digits} />
      </div>

      <Card id="mi-watch" title="Instruments" subtitle="Select an instrument to open it in the terminal" className="mt-4">
        <Watchlist timeframe={tf} onSelect={select} />
      </Card>
    </>
  );
}

function Row({ k, v }: { k: string; v: React.ReactNode }) {
  return (
    <div className="flex items-baseline justify-between gap-3 border-b border-ink-750 py-1 last:border-0">
      <dt className="text-ink-400">{k}</dt>
      <dd className="num text-right text-ink-100">{v}</dd>
    </div>
  );
}

function ClassificationTable({ rows, isPending, error }: { rows?: MarketClassificationResponse[]; isPending: boolean; error: unknown }) {
  const data = [...(rows ?? [])].reverse().slice(0, 15);
  return (
    <Card id="cls" title="Trend classifications" subtitle="Most recent first · candle times are UTC">
      {isPending ? (
        <Loading />
      ) : error ? (
        <ErrorState error={error} />
      ) : (
        <DataTable<MarketClassificationResponse>
          dense
          caption="Trend classifications"
          rows={data}
          rowKey={(r) => r.id}
          empty={<Empty title="No classifications for this selection" />}
          columns={[
            { key: 't', header: 'Candle', cell: (r) => <span className="num text-[11.5px] text-ink-300">{formatUtc(r.candleTime).replace(' UTC', '')}</span> },
            { key: 'd', header: 'Direction', cell: (r) => <Tag tone={trendTone(r.trendDirection)}>{r.trendDirection}</Tag> },
            { key: 's', header: 'Strength', cell: (r) => r.trendStrength },
            { key: 'v', header: 'Volatility', cell: (r) => <Tag tone={volatilityTone(r.volatilityRegime)}>{r.volatilityRegime}</Tag>, hideBelow: 'sm' },
            { key: 'a', header: 'ADX', align: 'right', cell: (r) => <span className="num">{formatNumber(r.adxValue, 1)}</span>, hideBelow: 'md' },
            { key: 'p', header: 'ATR %', align: 'right', cell: (r) => <span className="num">{formatNumber(r.atrPercent, 3)}</span>, hideBelow: 'md' },
          ]}
        />
      )}
    </Card>
  );
}

function SwingTable({ swings, digits }: { swings: SwingPointResponse[]; digits: number }) {
  const data = [...swings].reverse().slice(0, 15);
  return (
    <Card id="swings" title="Swing highs & lows" subtitle="Within the charted window, most recent first">
      <DataTable<SwingPointResponse>
        dense
        caption="Swing points"
        rows={data}
        rowKey={(r) => r.id}
        empty={<Empty title="No swing points in this window" />}
        columns={[
          { key: 't', header: 'Candle', cell: (r) => <span className="num text-[11.5px] text-ink-300">{formatUtc(r.candleTime).replace(' UTC', '')}</span> },
          { key: 'k', header: 'Type', cell: (r) => <Tag tone={r.swingType === 'HIGH' ? 'down' : 'up'}>{r.swingType}</Tag> },
          { key: 'p', header: 'Price', align: 'right', cell: (r) => <span className="num">{formatPrice(r.price, digits)}</span> },
          { key: 'c', header: 'Confirmed', align: 'center', cell: (r) => (r.confirmed ? 'Yes' : 'No') },
        ]}
      />
    </Card>
  );
}
