import type { BackfillJobResponse, MarketClassificationResponse, MarketStatusResponse } from '../types/api';

export type Severity = 'INFO' | 'SUCCESS' | 'WARNING' | 'ERROR';

export type EventType =
  | 'INSTRUMENT_SYNC'
  | 'MARKET_DATA_INGESTION'
  | 'ANALYSIS_COMPLETED'
  | 'SERVICE_DISCONNECTED'
  | 'SERVICE_RECOVERED';

export interface ActivityEvent {
  id: string;
  at: string; // ISO
  type: EventType;
  component: string;
  severity: Severity;
  title: string;
  description: string;
  instrument?: string;
  result?: string;
  /** Where the event came from. Every event is derived from real backend records. */
  source: string;
}

export const EVENT_TYPE_LABELS: Record<EventType, string> = {
  INSTRUMENT_SYNC: 'Instrument synchronisation',
  MARKET_DATA_INGESTION: 'Market data ingestion',
  ANALYSIS_COMPLETED: 'Analysis result',
  SERVICE_DISCONNECTED: 'Service disconnected',
  SERVICE_RECOVERED: 'Service recovered',
};

function backfillEvents(job: BackfillJobResponse): ActivityEvent[] {
  const label = `${job.canonicalSymbol} ${job.timeframe}`;
  const out: ActivityEvent[] = [];
  const base = { component: 'Backfill', type: 'MARKET_DATA_INGESTION' as const, instrument: job.canonicalSymbol, source: 'GET /api/v1/market/backfill' };
  out.push({
    ...base,
    id: `bf-${job.id}-created`,
    at: job.createdAt,
    severity: 'INFO',
    title: `Backfill job created · ${label}`,
    description: `Requested ${job.requestedFrom} → ${job.requestedTo}, batch size ${job.batchSize}.`,
    result: 'CREATED',
  });
  if (job.completedAt) {
    const sev: Severity = job.status === 'COMPLETED' ? 'SUCCESS' : job.status === 'FAILED' ? 'ERROR' : 'WARNING';
    out.push({
      ...base,
      id: `bf-${job.id}-end`,
      at: job.completedAt,
      severity: sev,
      title: `Backfill ${job.status.toLowerCase()} · ${label}`,
      description:
        job.status === 'FAILED' && job.errorMessage
          ? `Failed after ${job.batchesCompleted} batches: ${job.errorMessage}`
          : `${job.totalPersisted} candles persisted of ${job.totalFetched} fetched in ${job.batchesCompleted} batches.`,
      result: job.status,
    });
  } else if (job.status === 'RUNNING' && job.startedAt) {
    out.push({
      ...base,
      id: `bf-${job.id}-run`,
      at: job.startedAt,
      severity: 'INFO',
      title: `Backfill running · ${label}`,
      description: `${job.batchesCompleted} batches completed so far.`,
      result: 'RUNNING',
    });
  }
  return out;
}

export interface DeriveInput {
  backfillJobs?: BackfillJobResponse[];
  marketStatus?: MarketStatusResponse;
  latestClassifications?: MarketClassificationResponse[];
  serviceTransitions?: ActivityEvent[];
}

/** Build a newest-first activity list from real backend records. No synthetic events. */
export function deriveEvents(input: DeriveInput): ActivityEvent[] {
  const events: ActivityEvent[] = [];
  for (const j of input.backfillJobs ?? []) events.push(...backfillEvents(j));
  if (input.marketStatus?.lastSyncedAt) {
    events.push({
      id: `sync-${input.marketStatus.lastSyncedAt}`,
      at: input.marketStatus.lastSyncedAt,
      type: 'MARKET_DATA_INGESTION',
      component: 'Market data',
      severity: 'SUCCESS',
      title: 'Market data synchronised',
      description: 'Most recent candle synchronisation recorded in market_data_sync.',
      result: 'OK',
      source: 'GET /api/v1/market/status',
    });
  }
  for (const c of input.latestClassifications ?? []) {
    events.push({
      id: `cls-${c.id}`,
      at: c.candleTime,
      type: 'ANALYSIS_COMPLETED',
      component: 'Analysis engine',
      severity: 'INFO',
      title: `${c.symbol} ${c.timeframe}: ${c.trendDirection} · ${c.trendStrength}`,
      description: `Volatility ${c.volatilityRegime}. Timestamp is the analysed candle, not the computation time.`,
      instrument: c.symbol,
      result: c.trendDirection,
      source: `GET /api/v1/analysis/${c.symbol}/classifications`,
    });
  }
  events.push(...(input.serviceTransitions ?? []));
  return events.sort((a, b) => new Date(b.at).getTime() - new Date(a.at).getTime());
}
