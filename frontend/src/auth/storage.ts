
import type { AuthResponse, Role } from '../api/types';

export const AUTH_STORAGE_KEY = 'linkforge.auth.session';

export interface AuthSession {
  token: string;
  tokenType: string;
  email: string;
  role: Role;
  expiresAtMs: number | null;
}

let inMemoryFallbackSession: AuthSession | null = null;

function decodeBase64Url(segment: string): string | null {
  try {
    const base64 = segment.replace(/-/g, '+').replace(/_/g, '/');
    const padLength = (4 - (base64.length % 4)) % 4;
    const padded = base64 + '='.repeat(padLength);
    const binary = globalThis.atob(padded);
    const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0));
    return new TextDecoder().decode(bytes);
  } catch {
    return null;
  }
}

export function decodeJwtExpMs(token: string): number | null {
  const parts = token.split('.');
  if (parts.length !== 3 || !parts[1]) {
    return null;
  }
  const json = decodeBase64Url(parts[1]);
  if (!json) {
    return null;
  }
  try {
    const payload = JSON.parse(json) as { exp?: unknown };
    if (typeof payload.exp === 'number' && Number.isFinite(payload.exp)) {
      return payload.exp * 1000;
    }
  } catch {
    return null;
  }
  return null;
}

export function createSessionFromAuthResponse(response: AuthResponse): AuthSession {
  const role: Role = response.role === 'ADMIN' ? 'ADMIN' : 'CLIENT';
  return {
    token: response.token,
    tokenType: response.tokenType || 'Bearer',
    email: response.email,
    role,
    expiresAtMs: decodeJwtExpMs(response.token),
  };
}

export function isSessionExpired(session: AuthSession, nowMs: number = Date.now()): boolean {
  if (session.expiresAtMs === null) {
    return false;
  }
  return nowMs >= session.expiresAtMs;
}

function isValidSessionShape(value: unknown): value is AuthSession {
  if (!value || typeof value !== 'object') {
    return false;
  }
  const candidate = value as Record<string, unknown>;
  return (
    typeof candidate.token === 'string' &&
    candidate.token.length > 0 &&
    typeof candidate.tokenType === 'string' &&
    typeof candidate.email === 'string' &&
    (candidate.role === 'CLIENT' || candidate.role === 'ADMIN') &&
    (candidate.expiresAtMs === null || typeof candidate.expiresAtMs === 'number')
  );
}

export function loadStoredSession(): AuthSession | null {
  try {
    const raw = globalThis.localStorage.getItem(AUTH_STORAGE_KEY);
    if (!raw) {
      return inMemoryFallbackSession && !isSessionExpired(inMemoryFallbackSession)
        ? inMemoryFallbackSession
        : null;
    }
    const parsed: unknown = JSON.parse(raw);
    if (!isValidSessionShape(parsed)) {
      clearStoredSession();
      return null;
    }
    if (isSessionExpired(parsed)) {
      clearStoredSession();
      return null;
    }
    inMemoryFallbackSession = parsed;
    return parsed;
  } catch {
    if (inMemoryFallbackSession && isSessionExpired(inMemoryFallbackSession)) {
      inMemoryFallbackSession = null;
    }
    return inMemoryFallbackSession;
  }
}

export function saveStoredSession(session: AuthSession): void {
  inMemoryFallbackSession = session;
  try {
    globalThis.localStorage.setItem(AUTH_STORAGE_KEY, JSON.stringify(session));
  } catch {
    // Private browsing or disabled storage falls back to in-memory session.
  }
}

export function clearStoredSession(): void {
  inMemoryFallbackSession = null;
  try {
    globalThis.localStorage.removeItem(AUTH_STORAGE_KEY);
  } catch {
    // Ignore storage access errors.
  }
}
