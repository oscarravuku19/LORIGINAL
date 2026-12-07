/**
 * Token storage — interim approach (see frontend/README.md "Authentication").
 *
 * The backend returns both tokens in the JSON body and does not set cookies
 * (CORS allowCredentials=false), so HttpOnly cookies are not available.
 *
 *  - Access token: memory only. Lost on reload; recovered via refresh.
 *  - Refresh token: sessionStorage. Survives reload in the same tab, cleared
 *    when the tab closes, and isolated per tab (avoids cross-tab rotation races
 *    that would trigger the backend's refresh-token reuse detection).
 *
 * Trade-off: any script running on this origin (XSS) can read sessionStorage.
 * This is NOT equivalent to an HttpOnly cookie. Mitigations: no third-party
 * scripts, no dangerouslySetInnerHTML, strict CSP recommended in production.
 */

const REFRESH_KEY = 'lft.session.rt';

export interface SessionTokens {
  accessToken: string;
  /** Epoch ms when the access token expires. */
  expiresAt: number;
  refreshToken: string;
}

type Listener = () => void;

let accessToken: string | null = null;
let expiresAt = 0;
const listeners = new Set<Listener>();

function storage(): Storage | null {
  try {
    return typeof window !== 'undefined' ? window.sessionStorage : null;
  } catch {
    return null;
  }
}

export const tokenStore = {
  getAccessToken(): string | null {
    return accessToken;
  },
  getExpiresAt(): number {
    return expiresAt;
  },
  getRefreshToken(): string | null {
    return storage()?.getItem(REFRESH_KEY) ?? null;
  },
  set(tokens: SessionTokens): void {
    accessToken = tokens.accessToken;
    expiresAt = tokens.expiresAt;
    storage()?.setItem(REFRESH_KEY, tokens.refreshToken);
    listeners.forEach((l) => l());
  },
  clear(): void {
    accessToken = null;
    expiresAt = 0;
    storage()?.removeItem(REFRESH_KEY);
    listeners.forEach((l) => l());
  },
  subscribe(listener: Listener): () => void {
    listeners.add(listener);
    return () => listeners.delete(listener);
  },
};
