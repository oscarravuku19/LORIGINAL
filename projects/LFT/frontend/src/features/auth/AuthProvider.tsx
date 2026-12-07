import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { apiClient, onSessionExpired, tokensFromLogin } from '../../lib/http';
import { tokenStore } from '../../lib/tokenStore';
import * as authApi from '../../services/auth';
import type { UserProfile } from '../../types/api';

export type AuthStatus = 'initialising' | 'authenticated' | 'unauthenticated';
export type SignedOutReason = 'expired' | 'logout' | 'restore-failed' | null;

interface AuthContextValue {
  status: AuthStatus;
  user: UserProfile | null;
  signedOutReason: SignedOutReason;
  login: (email: string, password: string) => Promise<void>;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

/** Refresh this long before the access token expires. */
const REFRESH_LEAD_MS = 60_000;

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [status, setStatus] = useState<AuthStatus>('initialising');
  const [user, setUser] = useState<UserProfile | null>(null);
  const [reason, setReason] = useState<SignedOutReason>(null);
  const [expiresAt, setExpiresAt] = useState(tokenStore.getExpiresAt());
  const started = useRef(false);

  const endSession = useCallback(
    (why: SignedOutReason) => {
      tokenStore.clear();
      queryClient.clear();
      setUser(null);
      setReason(why);
      setStatus('unauthenticated');
    },
    [queryClient],
  );

  // Restore a session from the per-tab refresh token on first load.
  useEffect(() => {
    if (started.current) return;
    started.current = true;
    if (!tokenStore.getRefreshToken()) {
      setStatus('unauthenticated');
      return;
    }
    void (async () => {
      const outcome = await apiClient.refresh();
      if (outcome !== 'refreshed') {
        setReason(outcome === 'invalid' ? 'expired' : 'restore-failed');
        setStatus('unauthenticated');
        return;
      }
      try {
        setUser(await authApi.fetchMe());
        setStatus('authenticated');
      } catch {
        endSession('restore-failed');
      }
    })();
  }, [endSession]);

  // React to definitive refresh failures detected by the HTTP layer.
  useEffect(() => onSessionExpired(() => endSession('expired')), [endSession]);

  // Track expiry changes from any source (login, refresh, clear).
  useEffect(() => tokenStore.subscribe(() => setExpiresAt(tokenStore.getExpiresAt())), []);

  // Proactive refresh before the 15-minute access token lapses.
  useEffect(() => {
    if (status !== 'authenticated' || !expiresAt) return;
    const delay = Math.max(5_000, expiresAt - Date.now() - REFRESH_LEAD_MS);
    const t = window.setTimeout(() => {
      void apiClient.refresh().then((o) => {
        if (o === 'invalid') endSession('expired');
      });
    }, delay);
    return () => window.clearTimeout(t);
  }, [status, expiresAt, endSession]);

  const login = useCallback(async (email: string, password: string) => {
    const res = await authApi.login({ email, password });
    tokenStore.set(tokensFromLogin(res));
    setUser(res.user);
    setReason(null);
    setStatus('authenticated');
  }, []);

  const logout = useCallback(async () => {
    const rt = tokenStore.getRefreshToken();
    try {
      if (rt) await authApi.logout(rt);
    } catch {
      // Revocation failed (e.g. backend down). Local session is still cleared;
      // the refresh token expires server-side after its 7-day lifetime.
    } finally {
      endSession('logout');
    }
  }, [endSession]);

  const value = useMemo<AuthContextValue>(
    () => ({ status, user, signedOutReason: reason, login, logout }),
    [status, user, reason, login, logout],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used inside <AuthProvider>.');
  return ctx;
}
