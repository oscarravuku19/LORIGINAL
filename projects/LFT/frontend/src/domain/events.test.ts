import { describe, expect, it } from 'vitest';
import { deriveEvents } from './events';
import { filterEvents } from '../features/audit/AuditPage';
import { spreadPoints } from '../components/dashboard/Watchlist';
import type { BackfillJobResponse } from '../types/api';

const job = (over: Partial<BackfillJobResponse>): BackfillJobResponse => ({
  id: 'j1',
  brokerName: 'MyBroker',
  brokerSymbol: 'EURUSD',
  canonicalSymbol: 'EURUSD',
  timeframe: 'H1',
  requestedFrom: '2026-11-01T00:00:00Z',
  requestedTo: '2026-11-08T00:00:00Z',
  batchSize: 1000,
  status: 'COMPLETED',
  startedAt: '2026-12-01T10:00:00Z',
  completedAt: '2026-12-01T10:05:00Z',
  cursorTime: null,
  totalFetched: 120,
  totalPersisted: 100,
  batchesCompleted: 2,
  errorMessage: null,
  createdAt: '2026-12-01T09:59:00Z',
  ...over,
});

describe('deriveEvents', () => {
  it('derives only events backed by records, newest first', () => {
    const events = deriveEvents({
      backfillJobs: [job({}), job({ id: 'j2', status: 'FAILED', errorMessage: 'MT5 offline', completedAt: '2026-12-02T08:00:00Z', createdAt: '2026-12-02T07:00:00Z' })],
    });
    expect(events.map((e) => e.id)).toEqual(['bf-j2-end', 'bf-j2-created', 'bf-j1-end', 'bf-j1-created']);
    expect(events[0]?.severity).toBe('ERROR');
    expect(events[0]?.description).toContain('MT5 offline');
  });

  it('returns nothing when the backend returned nothing', () => {
    expect(deriveEvents({})).toEqual([]);
  });
});

describe('filterEvents', () => {
  const events = deriveEvents({ backfillJobs: [job({}), job({ id: 'j3', canonicalSymbol: 'XAUUSD', status: 'FAILED', completedAt: '2026-12-03T00:00:00Z', createdAt: '2026-12-02T23:00:00Z' })] });
  const none = { from: '', to: '', type: 'ANY' as const, severity: 'ANY' as const, instrument: 'ANY', q: '' };

  it('filters by severity, instrument, date and text', () => {
    expect(filterEvents(events, { ...none, severity: 'ERROR' })).toHaveLength(1);
    expect(filterEvents(events, { ...none, instrument: 'XAUUSD' })).toHaveLength(2);
    expect(filterEvents(events, { ...none, from: '2026-12-03', to: '2026-12-03' })).toHaveLength(1);
    expect(filterEvents(events, { ...none, q: 'gbpusd' })).toHaveLength(0);
    expect(filterEvents(events, { ...none, q: 'failed' })).toHaveLength(1);
  });
});

describe('spreadPoints', () => {
  it('derives points from decimal places', () => {
    expect(spreadPoints('1.08271', '1.08283')).toBe(12);
    expect(spreadPoints('156.120', '156.135')).toBe(15);
    expect(spreadPoints('x', '1')).toBeNull();
  });
});
