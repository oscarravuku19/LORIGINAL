/** Runtime configuration. Only non-secret values belong here: VITE_* vars ship in the bundle. */
function read(name: string, fallback: string): string {
  const v = (import.meta.env as Record<string, string | undefined>)[name];
  return v === undefined ? fallback : v.trim();
}

export const env = {
  /** Java API base URL. Empty string means same origin (dev proxy). */
  apiBaseUrl: read('VITE_API_BASE_URL', ''),
  /** Python service base. Empty string disables direct Python checks. */
  pythonBaseUrl: read('VITE_PYTHON_BASE_URL', '/py'),
} as const;

export const refreshIntervals = {
  health: 15_000,
  marketStatus: 30_000,
  instruments: 5 * 60_000,
  classifications: 60_000,
  ticks: 15_000,
  backfill: 30_000,
  analysisSeries: 120_000,
} as const;
