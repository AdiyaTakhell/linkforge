import { apiRequest } from './client';
import type { AuthResponse, CurrentUserResponse, LoginRequest, RegisterRequest } from './types';

export function loginUser(payload: LoginRequest, signal?: AbortSignal): Promise<AuthResponse> {
  return apiRequest<AuthResponse>('/api/v1/auth/login', {
    method: 'POST',
    body: {
      email: payload.email.trim(),
      password: payload.password,
    },
    signal,
  });
}

export function registerUser(payload: RegisterRequest, signal?: AbortSignal): Promise<AuthResponse> {
  return apiRequest<AuthResponse>('/api/v1/auth/register', {
    method: 'POST',
    body: {
      email: payload.email.trim(),
      password: payload.password,
    },
    signal,
  });
}

export function getCurrentUser(
  token: string,
  options: { signal?: AbortSignal; onUnauthorized?: () => void } = {},
): Promise<CurrentUserResponse> {
  return apiRequest<CurrentUserResponse>('/api/v1/auth/me', {
    method: 'GET',
    token,
    signal: options.signal,
    onUnauthorized: options.onUnauthorized,
  });
}
