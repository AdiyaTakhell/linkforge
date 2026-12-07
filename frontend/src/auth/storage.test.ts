import { describe, expect, it } from 'vitest';
import {
  clearStoredSession,
  createSessionFromAuthResponse,
  decodeJwtExpMs,
  isSessionExpired,
  loadStoredSession,
  saveStoredSession,
} from './storage';

function buildUnsignedJwt(payload: Record<string, unknown>): string {
  const header = btoa(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
  const body = btoa(JSON.stringify(payload))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
  return `${header}.${body}.sig`;
}

describe('auth storage', () => {
  it('decodes JWT exp claim into milliseconds', () => {
    const expSeconds = 1_900_000_000;
    const token = buildUnsignedJwt({ sub: 'user@example.com', exp: expSeconds });
    expect(decodeJwtExpMs(token)).toBe(expSeconds * 1000);
  });

  it('drops expired sessions when loading from storage', () => {
    const expiredToken = buildUnsignedJwt({
      sub: 'user@example.com',
      exp: Math.floor(Date.now() / 1000) - 60,
    });
    const session = createSessionFromAuthResponse({
      token: expiredToken,
      tokenType: 'Bearer',
      email: 'user@example.com',
      role: 'CLIENT',
    });

    expect(isSessionExpired(session)).toBe(true);
    saveStoredSession(session);
    expect(loadStoredSession()).toBeNull();
  });

  it('persists and clears valid sessions', () => {
    const validToken = buildUnsignedJwt({
      sub: 'admin@example.com',
      exp: Math.floor(Date.now() / 1000) + 3600,
    });
    const session = createSessionFromAuthResponse({
      token: validToken,
      tokenType: 'Bearer',
      email: 'admin@example.com',
      role: 'ADMIN',
    });

    saveStoredSession(session);
    expect(loadStoredSession()).toEqual(session);

    clearStoredSession();
    expect(loadStoredSession()).toBeNull();
  });
});
