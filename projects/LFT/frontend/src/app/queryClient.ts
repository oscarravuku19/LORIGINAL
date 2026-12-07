import { QueryClient } from '@tanstack/react-query';
import { shouldRetry } from '../lib/errors';

export function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: shouldRetry,
        retryDelay: (n) => Math.min(1000 * 2 ** n, 8000),
        staleTime: 10_000,
        refetchOnWindowFocus: true,
        // No global placeholderData: carrying the previous key's data across a key change showed the
        // previous instrument's analysis after switching symbol/timeframe. TanStack already keeps the
        // last good data for the SAME key when a refetch fails, and views flag that as STALE.
      },
      mutations: { retry: false },
    },
  });
}
