import { describe, expect, it } from 'vitest';
import {
  executionStatus,
  marketDataStatus,
  MARKET_DATA_STALE_MS,
  mt5Status,
  operatingMode,
  pythonStatus,
  tradingEngineStatus,
} from './status';
import type { MarketStatusResponse } from '../types/api';

const ms = (over: Partial<MarketStatusResponse>): MarketStatusResponse => ({
  pythonServiceAvailable: true,
  mt5Connected: true,
  mt5StatusMessage: 'Connected',
  availableInstruments: 41,
  lastSyncedAt: '2026-12-06T10:00:00Z',
  checkedAt: '2026-12-06T10:00:05Z',
  ...over,
});

const q = <T,>(data: T | undefined, isError = false) => ({ data, isError, isPending: false });

describe('execution safety', () => {
  it('reports execution DISABLED when the backend does not report it', () => {
    expect(executionStatus(undefined).status).toBe('DISABLED');
    expect(executionStatus({}).status).toBe('DISABLED');
    expect(executionStatus({ executionEnabled: false }).status).toBe('DISABLED');
  });

  it('only leaves DISABLED when the backend explicitly reports execution enabled', () => {
    expect(executionStatus({ executionEnabled: true }).status).toBe('WARNING');
  });

  it('never labels the operating mode as trading when execution is not reported', () => {
    expect(operatingMode(undefined).label).toBe('SUPERVISION ONLY');
    expect(tradingEngineStatus().status).toBe('DISABLED');
  });
});

describe('service independence', () => {
  it('does not assume Python or MT5 are healthy when market status fails', () => {
    expect(pythonStatus(q(undefined, true)).status).toBe('UNKNOWN');
    expect(mt5Status(q(undefined, true)).status).toBe('UNKNOWN');
  });

  it('marks MT5 UNKNOWN (not connected or disconnected) when Python is down', () => {
    expect(mt5Status(q(ms({ pythonServiceAvailable: false, mt5Connected: false }))).status).toBe('UNKNOWN');
    expect(pythonStatus(q(ms({ pythonServiceAvailable: false }))).status).toBe('ERROR');
  });

  it('reports MT5 RUNNING / ERROR from the backend flag', () => {
    expect(mt5Status(q(ms({}))).status).toBe('RUNNING');
    expect(mt5Status(q(ms({ mt5Connected: false, mt5StatusMessage: 'Terminal not found' }))).detail).toBe('Terminal not found');
  });
});

describe('market data freshness', () => {
  const now = Date.parse('2026-12-06T10:00:00Z');
  it('is RUNNING for a recent sync and WARNING when stale', () => {
    expect(marketDataStatus(q(ms({ lastSyncedAt: '2026-12-06T09:00:00Z' })), now).status).toBe('RUNNING');
    const old = new Date(now - MARKET_DATA_STALE_MS - 1000).toISOString();
    expect(marketDataStatus(q(ms({ lastSyncedAt: old })), now).status).toBe('WARNING');
  });
  it('is STOPPED when no sync has ever been recorded', () => {
    expect(marketDataStatus(q(ms({ lastSyncedAt: null })), now).status).toBe('STOPPED');
  });
});
