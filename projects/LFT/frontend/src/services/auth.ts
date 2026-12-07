import { api, AUTH_PATHS, unwrap } from '../lib/http';
import type { ApiEnvelope, LoginRequest, LoginResponse, RegisterRequest, UserProfile } from '../types/api';

export async function login(req: LoginRequest): Promise<LoginResponse> {
  return unwrap(await api.post<ApiEnvelope<LoginResponse>>(AUTH_PATHS.login, req));
}

export async function register(req: RegisterRequest): Promise<UserProfile> {
  return unwrap(await api.post<ApiEnvelope<UserProfile>>(AUTH_PATHS.register, req));
}

export async function logout(refreshToken: string): Promise<void> {
  await api.post<ApiEnvelope<null>>(AUTH_PATHS.logout, { refreshToken });
}

export async function fetchMe(): Promise<UserProfile> {
  return unwrap(await api.get<ApiEnvelope<UserProfile>>(AUTH_PATHS.me));
}
