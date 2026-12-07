import type { ReactNode } from 'react';
import { toApiError } from '../../lib/errors';
import { isNotAvailable } from '../../lib/tolerant';
import { ErrorState, Loading, Unavailable } from './States';

/** Structural subset of a TanStack query result (the error type is `unknown` in this app). */
export interface QueryLike<T> {
  data: T | undefined;
  isPending: boolean;
  isError: boolean;
  error: unknown;
  refetch: () => unknown;
}

/**
 * Standard rendering of a query: loading, "not available yet" (404/501/503), error with retry, or data.
 * A failed refresh keeps the last good data on screen with a visible STALE warning.
 */
export function QueryView<T>({
  query,
  what,
  endpoint,
  children,
  compact,
}: {
  query: QueryLike<T>;
  /** Human name of the data, e.g. "Open positions". */
  what: string;
  /** Endpoint shown as the integration boundary when unavailable. */
  endpoint?: string;
  children: (data: T) => ReactNode;
  compact?: boolean;
}) {
  const { data, isPending, isError, error } = query;
  if (data !== undefined) {
    return (
      <>
        {isError && (
          <p role="alert" className="mb-2 text-[11.5px] text-warn-400">
            STALE: the last refresh of {what.toLowerCase()} failed ({toApiError(error).message}). Showing the last data received.
          </p>
        )}
        {children(data)}
      </>
    );
  }
  if (isPending) return <Loading label={`Loading ${what.toLowerCase()}…`} />;
  if (isError && isNotAvailable(error)) {
    const status = toApiError(error).status;
    return (
      <Unavailable
        compact={compact}
        title={`${what}: not available yet`}
        reason={`The backend answered ${status ?? 'with an error'} for this endpoint, so nothing is shown in its place.`}
        {...(endpoint ? { planned: endpoint } : {})}
      />
    );
  }
  return <ErrorState error={error} onRetry={() => void query.refetch()} />;
}

/** True when a query failed because the backend does not provide the endpoint (yet). */
export function isUnavailableQuery(q: { isError: boolean; error: unknown }): boolean {
  return q.isError && isNotAvailable(q.error);
}
