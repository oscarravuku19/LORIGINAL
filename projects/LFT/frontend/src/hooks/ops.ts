import { useQuery } from '@tanstack/react-query';
import { retryUnlessUnavailable } from '../lib/tolerant';
import * as broker from '../services/broker';
import * as risk from '../services/risk';
import * as cand from '../services/candidates';
import * as bt from '../services/backtests';
import * as mon from '../services/monitor';
import { getLatestScan, getStrategies } from '../services/strategy';

/**
 * Hooks for the operations endpoints. Each one retries only transient failures and never retries
 * 404/501/503, which the UI renders as "not available yet" (see components/ui/QueryView.tsx).
 */
const base = { retry: retryUnlessUnavailable, staleTime: 5_000 } as const;

export const opsKeys = {
  account: ['broker', 'account'] as const,
  positions: ['broker', 'positions'] as const,
  deals: (from: string, to: string) => ['broker', 'deals', from, to] as const,
  riskConfig: ['risk', 'config'] as const,
  exposure: ['risk', 'exposure'] as const,
  killSwitch: ['risk', 'kill-switch'] as const,
  decisions: (limit: number) => ['risk', 'decisions', limit] as const,
  candidates: (status: string, limit: number) => ['candidates', status, limit] as const,
  candidate: (id: string) => ['candidates', 'detail', id] as const,
  execStatus: ['execution', 'status'] as const,
  scannerStatus: ['scanner', 'status'] as const,
  scannerRuns: (limit: number) => ['scanner', 'runs', limit] as const,
  backtests: ['backtests'] as const,
  backtest: (id: string) => ['backtests', id] as const,
  monitor: ['system', 'monitor'] as const,
  dataHealth: ['market', 'data-health'] as const,
  javaTick: (s: string) => ['market', 'java-tick', s] as const,
  strategies: ['strategies'] as const,
  latestScan: (id: string) => ['strategies', id, 'scan', 'latest'] as const,
};

export const useBrokerAccount = () =>
  useQuery({ ...base, queryKey: opsKeys.account, queryFn: broker.getBrokerAccount, refetchInterval: 15_000 });

export const useBrokerPositions = () =>
  useQuery({ ...base, queryKey: opsKeys.positions, queryFn: broker.getBrokerPositions, refetchInterval: 15_000 });

/** `from`/`to` are ISO strings supplied by the caller so the query key stays stable between renders. */
export const useBrokerDeals = (from: string, to: string) =>
  useQuery({ ...base, queryKey: opsKeys.deals(from, to), queryFn: () => broker.getBrokerDeals(from, to), refetchInterval: 60_000 });

export const useRiskConfig = () => useQuery({ ...base, queryKey: opsKeys.riskConfig, queryFn: risk.getRiskConfig, staleTime: 60_000 });

export const useRiskExposure = () =>
  useQuery({ ...base, queryKey: opsKeys.exposure, queryFn: risk.getRiskExposure, refetchInterval: 15_000 });

export const useKillSwitch = () =>
  useQuery({ ...base, queryKey: opsKeys.killSwitch, queryFn: risk.getKillSwitch, refetchInterval: 10_000 });

export const useRiskDecisions = (limit = 50) =>
  useQuery({ ...base, queryKey: opsKeys.decisions(limit), queryFn: () => risk.getRiskDecisions(limit), refetchInterval: 30_000 });

export const useCandidates = (status = '', limit = 100) =>
  useQuery({ ...base, queryKey: opsKeys.candidates(status, limit), queryFn: () => cand.getCandidates(status || undefined, limit), refetchInterval: 15_000 });

export const useCandidate = (id: string | null) =>
  useQuery({ ...base, queryKey: opsKeys.candidate(id ?? ''), queryFn: () => cand.getCandidate(id as string), enabled: !!id });

export const useExecutionStatus = () =>
  useQuery({ ...base, queryKey: opsKeys.execStatus, queryFn: cand.getExecutionStatus, refetchInterval: 15_000 });

export const useScannerStatus = () =>
  useQuery({ ...base, queryKey: opsKeys.scannerStatus, queryFn: cand.getScannerStatus, refetchInterval: 15_000 });

export const useScannerRuns = (limit = 10) =>
  useQuery({ ...base, queryKey: opsKeys.scannerRuns(limit), queryFn: () => cand.getScannerRuns(limit), refetchInterval: 30_000 });

export const useBacktests = () => useQuery({ ...base, queryKey: opsKeys.backtests, queryFn: bt.getBacktests, staleTime: 60_000 });

export const useBacktest = (id: string | null) =>
  useQuery({ ...base, queryKey: opsKeys.backtest(id ?? ''), queryFn: () => bt.getBacktest(id as string), enabled: !!id, staleTime: 60_000 });

export const useSystemMonitor = () =>
  useQuery({ ...base, queryKey: opsKeys.monitor, queryFn: mon.getSystemMonitor, refetchInterval: 15_000 });

export const useDataHealth = () =>
  useQuery({ ...base, queryKey: opsKeys.dataHealth, queryFn: mon.getDataHealth, refetchInterval: 30_000 });

export const useJavaTick = (symbol: string) =>
  useQuery({ ...base, queryKey: opsKeys.javaTick(symbol), queryFn: () => mon.getJavaTick(symbol), enabled: !!symbol, refetchInterval: 10_000 });

export const useStrategies = () => useQuery({ ...base, queryKey: opsKeys.strategies, queryFn: getStrategies, staleTime: 60_000 });

/** Latest in-memory scan. 404 means "no scan since backend start" and is rendered as such. */
export const useLatestScan = (strategyId: string | null) =>
  useQuery({
    ...base,
    queryKey: opsKeys.latestScan(strategyId ?? ''),
    queryFn: () => getLatestScan(strategyId as string),
    enabled: !!strategyId,
    refetchInterval: 30_000,
  });
