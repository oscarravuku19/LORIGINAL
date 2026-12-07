import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router';
import { Loader2 } from 'lucide-react';
import { TextInput } from '../../components/ui/Controls';
import { describeError } from '../../lib/errors';
import { register } from '../../services/auth';
import { AuthLayout } from './AuthLayout';

/** Mirrors backend RegisterRequest validation so users see errors before submitting. */
export function validateRegistration(v: { email: string; password: string; confirm: string; firstName: string; lastName: string }): string | null {
  if (!v.firstName.trim()) return 'First name is required.';
  if (v.firstName.length > 100) return 'First name is too long.';
  if (!v.lastName.trim()) return 'Last name is required.';
  if (v.lastName.length > 100) return 'Last name is too long.';
  if (!v.email.trim()) return 'Email is required.';
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(v.email.trim())) return 'Enter a valid email address.';
  if (v.email.length > 255) return 'Email is too long.';
  if (v.password.length < 12 || v.password.length > 72) return 'Password must contain between 12 and 72 characters.';
  if (v.password !== v.confirm) return 'Passwords do not match.';
  return null;
}

export function RegisterPage() {
  const navigate = useNavigate();
  const [form, setForm] = useState({ firstName: '', lastName: '', email: '', password: '', confirm: '' });
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const set = (k: keyof typeof form) => (e: React.ChangeEvent<HTMLInputElement>) => setForm((f) => ({ ...f, [k]: e.target.value }));

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    const invalid = validateRegistration(form);
    if (invalid) {
      setError(invalid);
      return;
    }
    setError(null);
    setBusy(true);
    try {
      const user = await register({
        email: form.email.trim(),
        password: form.password,
        firstName: form.firstName.trim(),
        lastName: form.lastName.trim(),
      });
      navigate('/login', { replace: true, state: { registered: user.email } });
    } catch (err) {
      setError(describeError(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <AuthLayout title="Create account" subtitle="Register a supervisor account for this LFT instance.">
      <form onSubmit={onSubmit} noValidate className="space-y-4">
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <TextInput label="First name" autoComplete="given-name" maxLength={100} value={form.firstName} onChange={set('firstName')} />
          <TextInput label="Last name" autoComplete="family-name" maxLength={100} value={form.lastName} onChange={set('lastName')} />
        </div>
        <TextInput label="Email" type="email" autoComplete="email" maxLength={255} value={form.email} onChange={set('email')} />
        <TextInput label="Password (12–72 characters)" type="password" autoComplete="new-password" maxLength={72} value={form.password} onChange={set('password')} />
        <TextInput label="Confirm password" type="password" autoComplete="new-password" maxLength={72} value={form.confirm} onChange={set('confirm')} />
        {error && (
          <p role="alert" className="text-[12.5px] text-down-400">
            {error}
          </p>
        )}
        <button
          type="submit"
          disabled={busy}
          className="flex w-full items-center justify-center gap-2 rounded-sm bg-accent-600 px-3 py-2 text-[13px] font-semibold text-ink-950 hover:bg-accent-500 disabled:opacity-60"
        >
          {busy && <Loader2 aria-hidden className="size-4 animate-spin" />}
          Create account
        </button>
      </form>
      <p className="mt-6 text-[12.5px] text-ink-400">
        Already registered?{' '}
        <Link to="/login" className="font-medium text-accent-400 hover:text-accent-500">
          Sign in
        </Link>
      </p>
    </AuthLayout>
  );
}
