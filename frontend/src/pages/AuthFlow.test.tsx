import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import App from '../App';
import { createSessionFromAuthResponse, loadStoredSession, saveStoredSession } from '../auth/storage';

function buildFutureJwt(): string {
  const header = btoa(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
  const payload = btoa(
    JSON.stringify({
      sub: 'alice@example.com',
      role: 'CLIENT',
      exp: Math.floor(Date.now() / 1000) + 3600,
    }),
  )
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
  return `${header}.${payload}.sig`;
}

function jsonResponse(body: unknown, status = 200, contentType = 'application/json') {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': contentType },
  });
}

function emptyClientStatsResponse() {
  return jsonResponse({
    totalLinks: 0,
    totalClicks: 0,
    activeLinks: 0,
    expiredLinks: 0,
    topLinks: [],
    recentLinks: [],
  });
}

function emptyPagedResponse() {
  return jsonResponse({
    content: [],
    page: 0,
    size: 10,
    totalElements: 0,
    totalPages: 0,
    numberOfElements: 0,
    first: true,
    last: true,
    hasNext: false,
    hasPrevious: false,
    empty: true,
  });
}

function renderApp(initialEntries: string[]) {
  return render(
    <MemoryRouter initialEntries={initialEntries}>
      <App />
    </MemoryRouter>,
  );
}

describe('Login and Register flows', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('redirects unauthenticated users from /dashboard to /login', () => {
    renderApp(['/dashboard']);
    expect(screen.getByRole('heading', { name: /sign in to linkforge/i })).toBeInTheDocument();
  });

  it('validates login fields client-side before sending a request', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch');
    const user = userEvent.setup();
    renderApp(['/login']);

    await user.click(screen.getByRole('button', { name: /sign in/i }));

    expect(screen.getByText('Email must not be blank')).toBeInTheDocument();
    expect(screen.getByText('Password must not be blank')).toBeInTheDocument();
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('submits login credentials, persists session, and navigates to /dashboard', async () => {
    const token = buildFutureJwt();
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url === '/api/v1/auth/login') {
        return jsonResponse({
          token,
          tokenType: 'Bearer',
          email: 'alice@example.com',
          role: 'CLIENT',
        });
      }
      if (url.startsWith('/api/v1/client/stats')) {
        return emptyClientStatsResponse();
      }
      if (url.startsWith('/api/v1/client/urls')) {
        return emptyPagedResponse();
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    const user = userEvent.setup();
    renderApp(['/login']);

    await user.type(screen.getByLabelText(/email/i), '  alice@example.com  ');
    await user.type(screen.getByLabelText(/^password$/i), 'supersecret123');
    await user.click(screen.getByRole('button', { name: /sign in/i }));

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /client dashboard/i })).toBeInTheDocument();
    });

    expect(screen.getByText('alice@example.com')).toBeInTheDocument();
    expect(loadStoredSession()?.token).toBe(token);

    await user.click(screen.getByRole('button', { name: /sign out/i }));
    expect(screen.getByRole('heading', { name: /sign in to linkforge/i })).toBeInTheDocument();
    expect(loadStoredSession()).toBeNull();
  });

  it('shows server 401 error message on invalid login credentials', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      jsonResponse(
        {
          status: 401,
          title: 'Unauthorized',
          detail: 'Invalid email or password',
        },
        401,
        'application/problem+json',
      ),
    );

    const user = userEvent.setup();
    renderApp(['/login']);

    await user.type(screen.getByLabelText(/email/i), 'alice@example.com');
    await user.type(screen.getByLabelText(/^password$/i), 'wrongpassword');
    await user.click(screen.getByRole('button', { name: /sign in/i }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid email or password');
  });

  it('validates register password length and confirmation match', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch');
    const user = userEvent.setup();
    renderApp(['/register']);

    await user.type(screen.getByLabelText(/email/i), 'alice@example.com');
    await user.type(screen.getByLabelText(/^password$/i), 'short');
    await user.type(screen.getByLabelText(/confirm password/i), 'different');
    await user.click(screen.getByRole('button', { name: /create account/i }));

    expect(screen.getByText('Password must be between 8 and 72 characters')).toBeInTheDocument();
    expect(screen.getByText('Passwords do not match')).toBeInTheDocument();
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('registers a new user and handles 409 conflict responses', async () => {
    let registerCalls = 0;
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url === '/api/v1/auth/register') {
        registerCalls += 1;
        if (registerCalls === 1) {
          return jsonResponse(
            {
              status: 409,
              title: 'Conflict',
              detail: "User with email 'alice@example.com' already exists",
            },
            409,
            'application/problem+json',
          );
        }
        return jsonResponse(
          {
            token: buildFutureJwt(),
            tokenType: 'Bearer',
            email: 'alice@example.com',
            role: 'CLIENT',
          },
          201,
        );
      }
      if (url.startsWith('/api/v1/client/stats')) {
        return emptyClientStatsResponse();
      }
      if (url.startsWith('/api/v1/client/urls')) {
        return emptyPagedResponse();
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    const user = userEvent.setup();
    renderApp(['/register']);

    await user.type(screen.getByLabelText(/email/i), 'alice@example.com');
    await user.type(screen.getByLabelText(/^password$/i), 'password123');
    await user.type(screen.getByLabelText(/confirm password/i), 'password123');
    await user.click(screen.getByRole('button', { name: /create account/i }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      "User with email 'alice@example.com' already exists",
    );

    await user.click(screen.getByRole('button', { name: /create account/i }));

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /client dashboard/i })).toBeInTheDocument();
    });
  });

  it('verifies a stored session against /api/v1/auth/me and syncs updated role', async () => {
    const token = buildFutureJwt();
    saveStoredSession(
      createSessionFromAuthResponse({
        token,
        tokenType: 'Bearer',
        email: 'alice@example.com',
        role: 'CLIENT',
      }),
    );

    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url === '/api/v1/auth/me') {
        return jsonResponse({ email: 'alice@example.com', role: 'ADMIN' });
      }
      if (url.startsWith('/api/v1/client/stats')) {
        return emptyClientStatsResponse();
      }
      if (url.startsWith('/api/v1/client/urls')) {
        return emptyPagedResponse();
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderApp(['/dashboard']);

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /client dashboard/i })).toBeInTheDocument();
    });

    expect(fetchSpy).toHaveBeenCalledWith(
      '/api/v1/auth/me',
      expect.objectContaining({ method: 'GET' }),
    );
    expect(screen.getByText('ADMIN')).toBeInTheDocument();
    expect(loadStoredSession()?.role).toBe('ADMIN');
    expect(screen.getByText(/session:\s*verified/i)).toBeInTheDocument();
  });

  it('clears stored session and redirects to /login when /api/v1/auth/me returns 401', async () => {
    const token = buildFutureJwt();
    saveStoredSession(
      createSessionFromAuthResponse({
        token,
        tokenType: 'Bearer',
        email: 'alice@example.com',
        role: 'CLIENT',
      }),
    );

    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      jsonResponse({ status: 401, detail: 'Unauthorized' }, 401, 'application/problem+json'),
    );

    renderApp(['/dashboard']);

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /sign in to linkforge/i })).toBeInTheDocument();
    });
    expect(loadStoredSession()).toBeNull();
  });

  it('re-checks session when clicking Verify session and logs out on 401', async () => {
    const token = buildFutureJwt();
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url === '/api/v1/auth/login') {
        return jsonResponse({
          token,
          tokenType: 'Bearer',
          email: 'alice@example.com',
          role: 'CLIENT',
        });
      }
      if (url === '/api/v1/auth/me') {
        return jsonResponse({ status: 401, detail: 'Unauthorized' }, 401, 'application/problem+json');
      }
      if (url.startsWith('/api/v1/client/stats')) {
        return emptyClientStatsResponse();
      }
      if (url.startsWith('/api/v1/client/urls')) {
        return emptyPagedResponse();
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    const user = userEvent.setup();
    renderApp(['/login']);

    await user.type(screen.getByLabelText(/email/i), 'alice@example.com');
    await user.type(screen.getByLabelText(/^password$/i), 'supersecret123');
    await user.click(screen.getByRole('button', { name: /sign in/i }));

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /client dashboard/i })).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: /verify session/i }));

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /sign in to linkforge/i })).toBeInTheDocument();
    });
    expect(loadStoredSession()).toBeNull();
  });

  it('keeps stored session and shows error alert on transient network failure during /me check', async () => {
    const token = buildFutureJwt();
    saveStoredSession(
      createSessionFromAuthResponse({
        token,
        tokenType: 'Bearer',
        email: 'alice@example.com',
        role: 'CLIENT',
      }),
    );

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url === '/api/v1/auth/me') {
        throw new TypeError('Failed to fetch');
      }
      if (url.startsWith('/api/v1/client/stats')) {
        return emptyClientStatsResponse();
      }
      if (url.startsWith('/api/v1/client/urls')) {
        return emptyPagedResponse();
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderApp(['/dashboard']);

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /client dashboard/i })).toBeInTheDocument();
    });
    expect(screen.getByRole('alert')).toHaveTextContent(/unable to reach the server/i);
    expect(loadStoredSession()?.token).toBe(token);
  });

  it('does not refetch dashboard data when Verify session succeeds', async () => {
    const token = buildFutureJwt();
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url === '/api/v1/auth/login') {
        return jsonResponse({
          token,
          tokenType: 'Bearer',
          email: 'alice@example.com',
          role: 'CLIENT',
        });
      }
      if (url === '/api/v1/auth/me') {
        return jsonResponse({ email: 'alice@example.com', role: 'CLIENT' });
      }
      if (url.startsWith('/api/v1/client/stats')) {
        return emptyClientStatsResponse();
      }
      if (url.startsWith('/api/v1/client/urls')) {
        return emptyPagedResponse();
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    const user = userEvent.setup();
    renderApp(['/login']);

    await user.type(screen.getByLabelText(/email/i), 'alice@example.com');
    await user.type(screen.getByLabelText(/^password$/i), 'supersecret123');
    await user.click(screen.getByRole('button', { name: /sign in/i }));

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /client dashboard/i })).toBeInTheDocument();
    });

    const statsCallsBefore = fetchSpy.mock.calls.filter(([u]) =>
      String(u).startsWith('/api/v1/client/stats'),
    ).length;
    const urlsCallsBefore = fetchSpy.mock.calls.filter(([u]) =>
      String(u).startsWith('/api/v1/client/urls'),
    ).length;
    expect(statsCallsBefore).toBe(1);
    expect(urlsCallsBefore).toBe(1);

    await user.click(screen.getByRole('button', { name: /verify session/i }));

    await waitFor(() => {
      expect(screen.getByText(/session:\s*verified/i)).toBeInTheDocument();
    });

    expect(
      fetchSpy.mock.calls.filter(([u]) => String(u) === '/api/v1/auth/me'),
    ).toHaveLength(1);
    expect(
      fetchSpy.mock.calls.filter(([u]) => String(u).startsWith('/api/v1/client/stats')),
    ).toHaveLength(1);
    expect(
      fetchSpy.mock.calls.filter(([u]) => String(u).startsWith('/api/v1/client/urls')),
    ).toHaveLength(1);
  });
});
