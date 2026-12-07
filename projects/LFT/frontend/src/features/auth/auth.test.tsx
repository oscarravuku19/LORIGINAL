import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { AuthProvider } from './AuthProvider';
import { LoginPage } from './LoginPage';
import { PublicOnly, RequireAuth } from './RequireAuth';
import { validateRegistration } from './RegisterPage';
import { ApiError } from '../../lib/errors';
import { tokenStore } from '../../lib/tokenStore';

vi.mock('../../services/auth', () => ({
  login: vi.fn(),
  logout: vi.fn(),
  register: vi.fn(),
  fetchMe: vi.fn(),
}));
import * as authApi from '../../services/auth';

const user = { id: 'u1', email: 'sup@lft.test', firstName: 'Ada', lastName: 'Supervisor', role: 'USER', createdAt: '2026-01-01T00:00:00Z' };

function LocationProbe() {
  const loc = useLocation();
  return <output data-testid="path">{loc.pathname}</output>;
}

// Declarative MemoryRouter: the data router's fetch Request/AbortSignal is incompatible with jsdom on Node 26.
function renderApp(initial = '/') {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={qc}>
      <AuthProvider>
        <MemoryRouter initialEntries={[initial]}>
          <Routes>
            <Route element={<PublicOnly />}>
              <Route path="/login" element={<LoginPage />} />
            </Route>
            <Route element={<RequireAuth />}>
              <Route path="/" element={<p>Protected overview</p>} />
            </Route>
          </Routes>
          <LocationProbe />
        </MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  vi.mocked(authApi.login).mockReset();
  tokenStore.clear();
});

describe('route protection', () => {
  it('redirects unauthenticated users to the login page', async () => {
    renderApp('/');
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
    expect(screen.getByTestId('path')).toHaveTextContent('/login');
    expect(screen.queryByText('Protected overview')).not.toBeInTheDocument();
  });
});

describe('login', () => {
  it('stores tokens, then shows the protected route', async () => {
    vi.mocked(authApi.login).mockResolvedValue({ tokenType: 'Bearer', accessToken: 'AT', expiresInSeconds: 900, refreshToken: 'RT', user });
    renderApp('/');
    await userEvent.type(await screen.findByLabelText('Email'), 'sup@lft.test');
    await userEvent.type(screen.getByLabelText('Password'), 'correct horse battery');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByText('Protected overview')).toBeInTheDocument();
    expect(authApi.login).toHaveBeenCalledWith({ email: 'sup@lft.test', password: 'correct horse battery' });
    expect(tokenStore.getAccessToken()).toBe('AT');
    expect(window.sessionStorage.getItem('lft.session.rt')).toBe('RT');
  });

  it('shows a clear message on invalid credentials and stores nothing', async () => {
    vi.mocked(authApi.login).mockRejectedValue(new ApiError('unauthorized', 'Invalid email or password.', 401));
    renderApp('/login');
    await userEvent.type(await screen.findByLabelText('Email'), 'sup@lft.test');
    await userEvent.type(screen.getByLabelText('Password'), 'wrong-password');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid email or password.');
    expect(tokenStore.getAccessToken()).toBeNull();
    await waitFor(() => expect(screen.getByLabelText('Password')).toHaveValue(''));
  });
});

describe('registration validation (mirrors backend RegisterRequest)', () => {
  const base = { firstName: 'A', lastName: 'B', email: 'a@b.co', password: 'twelve-chars', confirm: 'twelve-chars' };
  it('accepts a valid form', () => expect(validateRegistration(base)).toBeNull());
  it('enforces 12–72 character passwords', () => {
    expect(validateRegistration({ ...base, password: 'short', confirm: 'short' })).toMatch(/12 and 72/);
    const long = 'x'.repeat(73);
    expect(validateRegistration({ ...base, password: long, confirm: long })).toMatch(/12 and 72/);
  });
  it('requires matching confirmation and a valid email', () => {
    expect(validateRegistration({ ...base, confirm: 'different-12' })).toMatch(/do not match/);
    expect(validateRegistration({ ...base, email: 'not-an-email' })).toMatch(/valid email/);
  });
});
