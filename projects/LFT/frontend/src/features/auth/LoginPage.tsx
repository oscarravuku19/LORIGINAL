import { useState, type FormEvent } from 'react';
import { Link, useLocation, useNavigate } from 'react-router';
import { Loader2 } from 'lucide-react';
import { TextInput } from '../../components/ui/Controls';
import { Notice } from '../../components/ui/Notice';
import { toApiError } from '../../lib/errors';
import { AuthLayout } from './AuthLayout';
import { useAuth } from './AuthProvider';

export function LoginPage() {
  const { login, signedOutReason } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const state = (location.state ?? {}) as { from?: string; registered?: string };
  const [email, setEmail] = useState(state.registered ?? '');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setError(null);
    if (!email.trim() || !password) {
      setError('Enter your email and password.');
      return;
    }
    setBusy(true);
    try {
      await login(email.trim(), password);
      navigate(state.from && state.from !== '/login' ? state.from : '/', { replace: true });
    } catch (err) {
      const e2 = toApiError(err);
      setError(e2.kind === 'unauthorized' ? 'Invalid email or password.' : e2.message);
    } finally {
      setPassword('');
      setBusy(false);
    }
  }

  return (
    <AuthLayout title="Sign in" subtitle="Access the LFT supervision console.">
      <div className="space-y-3">
        {state.registered && (
          <Notice tone="info" title="Account created">
            Sign in with your new credentials.
          </Notice>
        )}
        {!state.registered && signedOutReason === 'expired' && (
          <Notice tone="warn" title="Session expired">
            Your session ended. Sign in again to continue.
          </Notice>
        )}
        {signedOutReason === 'restore-failed' && (
          <Notice tone="warn" title="Could not restore session">
            The backend could not be reached while restoring your session.
          </Notice>
        )}
      </div>
      <form onSubmit={onSubmit} noValidate className="mt-4 space-y-4" aria-describedby={error ? 'login-error' : undefined}>
        <TextInput label="Email" type="email" name="email" autoComplete="username" required maxLength={255} value={email} onChange={(e) => setEmail(e.target.value)} />
        <TextInput label="Password" type="password" name="password" autoComplete="current-password" required maxLength={72} value={password} onChange={(e) => setPassword(e.target.value)} />
        {error && (
          <p id="login-error" role="alert" className="text-[12.5px] text-down-400">
            {error}
          </p>
        )}
        <button
          type="submit"
          disabled={busy}
          className="flex w-full items-center justify-center gap-2 rounded-sm bg-accent-600 px-3 py-2 text-[13px] font-semibold text-ink-950 hover:bg-accent-500 disabled:opacity-60"
        >
          {busy && <Loader2 aria-hidden className="size-4 animate-spin" />}
          Sign in
        </button>
      </form>
      <p className="mt-6 text-[12.5px] text-ink-400">
        No account?{' '}
        <Link to="/register" className="font-medium text-accent-400 hover:text-accent-500">
          Register
        </Link>
      </p>
    </AuthLayout>
  );
}
