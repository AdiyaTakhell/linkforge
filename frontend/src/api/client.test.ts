import { describe, expect, it, vi, afterEach } from 'vitest';
import { ApiError, apiRequest } from './client';

describe('apiRequest', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('parses RFC 9457 ProblemDetail with validationErrors and X-Request-Id', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(
        JSON.stringify({
          title: 'Bad Request',
          status: 400,
          detail: 'Validation failed for one or more fields',
          validationErrors: {
            email: 'Email must be a valid email address',
            password: 'Password must be between 8 and 72 characters',
          },
        }),
        {
          status: 400,
          headers: {
            'Content-Type': 'application/problem+json',
            'X-Request-Id': 'req-123',
          },
        },
      ),
    );

    await expect(
      apiRequest('/api/v1/auth/register', { method: 'POST', body: {} }),
    ).rejects.toMatchObject({
      name: 'ApiError',
      status: 400,
      detail: 'Validation failed for one or more fields',
      requestId: 'req-123',
      validationErrors: {
        email: 'Email must be a valid email address',
        password: 'Password must be between 8 and 72 characters',
      },
    });
  });

  it('extracts Retry-After on 429 rate-limit responses', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(
        JSON.stringify({
          status: 429,
          detail: 'Rate limit exceeded. Please try again later.',
        }),
        {
          status: 429,
          headers: {
            'Content-Type': 'application/problem+json',
            'Retry-After': '12',
          },
        },
      ),
    );

    try {
      await apiRequest('/api/v1/auth/login', { method: 'POST', body: {} });
      expect.unreachable('Expected ApiError');
    } catch (error) {
      expect(error).toBeInstanceOf(ApiError);
      const apiErr = error as ApiError;
      expect(apiErr.status).toBe(429);
      expect(apiErr.retryAfterSeconds).toBe(12);
    }
  });

  it('invokes onUnauthorized when an authenticated request gets 401', async () => {
    const onUnauthorized = vi.fn();
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(JSON.stringify({ status: 401, detail: 'Unauthorized' }), {
        status: 401,
        headers: { 'Content-Type': 'application/problem+json' },
      }),
    );

    await expect(
      apiRequest('/api/v1/client/stats', { token: 'jwt-token', onUnauthorized }),
    ).rejects.toBeInstanceOf(ApiError);
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
  });

  it('wraps network failures in ApiError', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'));

    await expect(apiRequest('/api/v1/auth/login', { method: 'POST' })).rejects.toMatchObject({
      status: 0,
      isNetworkError: true,
    });
  });
});
