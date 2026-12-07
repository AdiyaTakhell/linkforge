import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import App from '../App';
import { createSessionFromAuthResponse, saveStoredSession } from '../auth/storage';
import type { Role } from '../api/types';

function buildFutureJwt(email: string, role: Role): string {
  const header = btoa(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
  const payload = btoa(
    JSON.stringify({
      sub: email,
      role,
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

function seedSession(email: string, role: Role) {
  saveStoredSession(
    createSessionFromAuthResponse({
      token: buildFutureJwt(email, role),
      tokenType: 'Bearer',
      email,
      role,
    }),
  );
}

function renderApp(initialEntries: string[]) {
  return render(
    <MemoryRouter initialEntries={initialEntries}>
      <App />
    </MemoryRouter>,
  );
}

describe('Client and Admin Dashboards', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('redirects CLIENT users away from /admin to /dashboard and hides Admin Console link', async () => {
    seedSession('client@example.com', 'CLIENT');

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url === '/api/v1/auth/me') {
        return jsonResponse({ email: 'client@example.com', role: 'CLIENT' });
      }
      if (url === '/api/v1/client/stats') {
        return jsonResponse({
          totalLinks: 1,
          totalClicks: 14,
          activeLinks: 1,
          expiredLinks: 0,
          topLinks: [
            {
              shortCode: 'docs1',
              originalUrl: 'https://example.com/docs',
              createdAt: '2026-12-01T10:00:00Z',
              expiresAt: null,
              clickCount: 14,
            },
          ],
          recentLinks: [
            {
              shortCode: 'docs1',
              originalUrl: 'https://example.com/docs',
              createdAt: '2026-12-01T10:00:00Z',
              expiresAt: null,
              clickCount: 14,
            },
          ],
        });
      }
      if (url.startsWith('/api/v1/client/urls')) {
        return jsonResponse({
          content: [
            {
              shortCode: 'docs1',
              originalUrl: 'https://example.com/docs',
              createdAt: '2026-12-01T10:00:00Z',
              expiresAt: null,
              clickCount: 14,
            },
          ],
          page: 0,
          size: 10,
          totalElements: 1,
          totalPages: 1,
          numberOfElements: 1,
          first: true,
          last: true,
          hasNext: false,
          hasPrevious: false,
          empty: false,
        });
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderApp(['/admin']);

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /client dashboard/i })).toBeInTheDocument();
    });

    expect(screen.queryByRole('link', { name: /admin console/i })).not.toBeInTheDocument();
    expect((await screen.findAllByText('docs1')).length).toBeGreaterThanOrEqual(1);
    expect((await screen.findAllByText('14')).length).toBeGreaterThanOrEqual(1);
  });

  it('creates a short link, handles 409 conflict, and deletes a client link', async () => {
    seedSession('client@example.com', 'CLIENT');

    let links = [
      {
        shortCode: 'alpha',
        originalUrl: 'https://example.com/alpha',
        createdAt: '2026-12-01T10:00:00Z',
        expiresAt: null,
        clickCount: 5,
      },
    ];
    let createCalls = 0;

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input);
      const method = init?.method ?? 'GET';

      if (url === '/api/v1/auth/me') {
        return jsonResponse({ email: 'client@example.com', role: 'CLIENT' });
      }
      if (url === '/api/v1/client/stats') {
        return jsonResponse({
          totalLinks: links.length,
          totalClicks: links.reduce((sum, item) => sum + item.clickCount, 0),
          activeLinks: links.length,
          expiredLinks: 0,
          topLinks: links,
          recentLinks: links,
        });
      }
      if (url.startsWith('/api/v1/client/urls?')) {
        return jsonResponse({
          content: links,
          page: 0,
          size: 10,
          totalElements: links.length,
          totalPages: links.length > 0 ? 1 : 0,
          numberOfElements: links.length,
          first: true,
          last: true,
          hasNext: false,
          hasPrevious: false,
          empty: links.length === 0,
        });
      }
      if (url === '/api/v1/urls' && method === 'POST') {
        createCalls += 1;
        if (createCalls === 1) {
          return jsonResponse(
            {
              status: 409,
              title: 'Conflict',
              detail: "Short code 'taken' is already in use",
            },
            409,
            'application/problem+json',
          );
        }
        const created = {
          shortCode: 'beta2026',
          originalUrl: 'https://example.com/beta',
          createdAt: '2026-12-02T10:00:00Z',
          expiresAt: null,
          clickCount: 0,
        };
        links = [created, ...links];
        return jsonResponse(created, 201);
      }
      if (url === '/api/v1/client/urls/alpha' && method === 'DELETE') {
        links = links.filter((item) => item.shortCode !== 'alpha');
        return jsonResponse({ message: "Short URL 'alpha' successfully deleted" });
      }
      throw new Error(`Unexpected fetch: ${method} ${url}`);
    });

    const user = userEvent.setup();
    renderApp(['/dashboard']);

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /client dashboard/i })).toBeInTheDocument();
    });

    // Client-side validation check
    await user.click(screen.getByRole('button', { name: /create short link/i }));
    expect(screen.getByText('Original URL must not be blank')).toBeInTheDocument();

    // 409 conflict on custom code
    await user.type(screen.getByLabelText(/destination url/i), 'https://example.com/beta');
    await user.type(screen.getByLabelText(/custom code/i), 'taken');
    await user.click(screen.getByRole('button', { name: /create short link/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(
      "Short code 'taken' is already in use",
    );

    // Retry with available code
    const codeInput = screen.getByLabelText(/custom code/i);
    await user.clear(codeInput);
    await user.type(codeInput, 'beta2026');
    await user.click(screen.getByRole('button', { name: /create short link/i }));

    await waitFor(() => {
      expect(screen.getByText(/created:/i)).toBeInTheDocument();
    });
    expect(screen.getAllByText('beta2026').length).toBeGreaterThanOrEqual(1);

    // Two-step inline delete confirmation
    await user.click(screen.getByRole('button', { name: 'Delete alpha' }));
    await user.click(screen.getByRole('button', { name: 'Confirm delete' }));

    await waitFor(() => {
      expect(screen.queryByRole('button', { name: 'Delete alpha' })).not.toBeInTheDocument();
    });
  });

  it('loads admin stats, filters URLs by user, updates user roles, and deletes users', async () => {
    seedSession('admin@example.com', 'ADMIN');

    let users = [
      {
        id: 1,
        email: 'admin@example.com',
        role: 'ADMIN' as Role,
        createdAt: '2026-12-01T08:00:00Z',
        totalLinks: 1,
        totalClicks: 2,
      },
      {
        id: 2,
        email: 'member@example.com',
        role: 'CLIENT' as Role,
        createdAt: '2026-12-01T09:00:00Z',
        totalLinks: 1,
        totalClicks: 19,
      },
    ];

    let allUrls = [
      {
        id: 10,
        shortCode: 'adm1',
        originalUrl: 'https://example.com/admin-link',
        createdAt: '2026-12-01T08:30:00Z',
        expiresAt: null,
        clickCount: 2,
        isExpired: false,
        userId: 1,
        userEmail: 'admin@example.com',
      },
      {
        id: 11,
        shortCode: 'mem1',
        originalUrl: 'https://example.com/member-link',
        createdAt: '2026-12-01T09:30:00Z',
        expiresAt: null,
        clickCount: 19,
        isExpired: false,
        userId: 2,
        userEmail: 'member@example.com',
      },
    ];

    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input);
      const method = init?.method ?? 'GET';

      if (url === '/api/v1/auth/me') {
        return jsonResponse({ email: 'admin@example.com', role: 'ADMIN' });
      }
      if (url === '/api/v1/admin/stats') {
        return jsonResponse({
          totalUsers: users.length,
          clientUsers: users.filter((u) => u.role === 'CLIENT').length,
          adminUsers: users.filter((u) => u.role === 'ADMIN').length,
          totalLinks: allUrls.length,
          userLinks: allUrls.filter((u) => u.userId !== null).length,
          anonymousLinks: allUrls.filter((u) => u.userId === null).length,
          totalClicks: allUrls.reduce((sum, u) => sum + u.clickCount, 0),
          activeLinks: allUrls.length,
          expiredLinks: 0,
          topLinks: allUrls,
          recentUsers: users,
        });
      }
      if (url.startsWith('/api/v1/admin/urls?')) {
        const parsed = new URL(url, 'http://localhost');
        const userIdParam = parsed.searchParams.get('userId');
        const filtered = userIdParam
          ? allUrls.filter((item) => item.userId === Number(userIdParam))
          : allUrls;
        return jsonResponse({
          content: filtered,
          page: 0,
          size: 10,
          totalElements: filtered.length,
          totalPages: filtered.length > 0 ? 1 : 0,
          numberOfElements: filtered.length,
          first: true,
          last: true,
          hasNext: false,
          hasPrevious: false,
          empty: filtered.length === 0,
        });
      }
      if (url.startsWith('/api/v1/admin/users?')) {
        return jsonResponse({
          content: users,
          page: 0,
          size: 10,
          totalElements: users.length,
          totalPages: 1,
          numberOfElements: users.length,
          first: true,
          last: true,
          hasNext: false,
          hasPrevious: false,
          empty: false,
        });
      }
      if (url === '/api/v1/admin/users/2/role' && method === 'PATCH') {
        users = users.map((u) => (u.id === 2 ? { ...u, role: 'ADMIN' } : u));
        return jsonResponse(users.find((u) => u.id === 2));
      }
      if (url === '/api/v1/admin/users/2' && method === 'DELETE') {
        users = users.filter((u) => u.id !== 2);
        return jsonResponse({ message: 'User with id 2 successfully deleted' });
      }
      if (url === '/api/v1/admin/urls/mem1' && method === 'DELETE') {
        allUrls = allUrls.filter((item) => item.shortCode !== 'mem1');
        return jsonResponse({ message: "Short URL 'mem1' successfully deleted by admin" });
      }
      throw new Error(`Unexpected fetch: ${method} ${url}`);
    });

    const user = userEvent.setup();
    renderApp(['/admin']);

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /admin console/i })).toBeInTheDocument();
    });

    expect(await screen.findByText('adm1')).toBeInTheDocument();
    expect(screen.getByText('mem1')).toBeInTheDocument();
    expect(
      fetchSpy.mock.calls.filter(([u]) => String(u).startsWith('/api/v1/admin/users')),
    ).toHaveLength(0);

    // Switch to Users tab
    await user.click(screen.getByRole('tab', { name: /^users$/i }));
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /user accounts/i })).toBeInTheDocument();
    });
    expect(
      fetchSpy.mock.calls.filter(([u]) => String(u).startsWith('/api/v1/admin/users')),
    ).toHaveLength(1);

    // Self-protection: admin's own role select and delete button are disabled
    expect(screen.getByLabelText('Role for admin@example.com')).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Delete admin@example.com' })).toBeDisabled();

    // Promote member@example.com to ADMIN
    await user.selectOptions(screen.getByLabelText('Role for member@example.com'), 'ADMIN');
    expect(await screen.findByText(/updated member@example\.com role to ADMIN/i)).toBeInTheDocument();

    // Jump to member's URLs via View links
    const viewLinksButtons = screen.getAllByRole('button', { name: /view links/i });
    await user.click(viewLinksButtons[1]);

    await waitFor(() => {
      expect(screen.getByText('Showing URLs owned by user ID #2')).toBeInTheDocument();
    });
    expect(screen.getByText('mem1')).toBeInTheDocument();
    expect(screen.queryByText('adm1')).not.toBeInTheDocument();

    // Delete mem1 as admin
    await user.click(screen.getByRole('button', { name: 'Delete mem1' }));
    await user.click(screen.getByRole('button', { name: 'Confirm delete' }));
    expect(await screen.findByText(/successfully deleted by admin/i)).toBeInTheDocument();

    // Switch back to Users tab and delete member@example.com
    await user.click(screen.getByRole('tab', { name: /^users$/i }));
    await user.click(screen.getByRole('button', { name: 'Delete member@example.com' }));
    await user.click(screen.getByRole('button', { name: 'Confirm delete' }));
    expect(await screen.findByText('User with id 2 successfully deleted')).toBeInTheDocument();

    // Switch to System highlights tab
    await user.click(screen.getByRole('tab', { name: /system highlights/i }));
    expect(screen.getByRole('heading', { name: /top links system-wide/i })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: /recent users/i })).toBeInTheDocument();
  });

  it('does not render unsafe javascript: URLs as clickable links', async () => {
    seedSession('client@example.com', 'CLIENT');

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url === '/api/v1/auth/me') {
        return jsonResponse({ email: 'client@example.com', role: 'CLIENT' });
      }
      if (url === '/api/v1/client/stats') {
        return jsonResponse({
          totalLinks: 1,
          totalClicks: 0,
          activeLinks: 1,
          expiredLinks: 0,
          topLinks: [],
          recentLinks: [],
        });
      }
      if (url.startsWith('/api/v1/client/urls')) {
        return jsonResponse({
          content: [
            {
              shortCode: 'xss1',
              originalUrl: 'javascript:alert(1)',
              createdAt: '2026-12-01T10:00:00Z',
              expiresAt: null,
              clickCount: 0,
            },
          ],
          page: 0,
          size: 10,
          totalElements: 1,
          totalPages: 1,
          numberOfElements: 1,
          first: true,
          last: true,
          hasNext: false,
          hasPrevious: false,
          empty: false,
        });
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderApp(['/dashboard']);

    expect(await screen.findByText('javascript:alert(1)')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'javascript:alert(1)' })).not.toBeInTheDocument();
  });
});
