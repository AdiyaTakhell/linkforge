import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import App from '../App';
import type { Role } from '../api/types';
import { createSessionFromAuthResponse, saveStoredSession } from '../auth/storage';

function jsonResponse(body: unknown, status = 200, contentType = 'application/json') {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': contentType },
  });
}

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

function renderApp(initialEntries: string[] = ['/']) {
  return render(
    <MemoryRouter initialEntries={initialEntries}>
      <App />
    </MemoryRouter>,
  );
}

describe('LandingPage anonymous shortener and auth links', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('renders anonymous URL form with Login and Register buttons and navigates to /login and /register', async () => {
    const user = userEvent.setup();
    renderApp(['/']);

    expect(
      screen.getByRole('heading', { name: /shorten a url without signing in/i }),
    ).toBeInTheDocument();

    const loginLinks = screen.getAllByRole('link', { name: /^login$/i });
    const registerLinks = screen.getAllByRole('link', { name: /^register$/i });
    expect(loginLinks.length).toBeGreaterThanOrEqual(1);
    expect(registerLinks.length).toBeGreaterThanOrEqual(1);
    expect(loginLinks[0]).toHaveAttribute('href', '/login');
    expect(registerLinks[0]).toHaveAttribute('href', '/register');

    await user.click(loginLinks[0]);
    expect(screen.getByRole('heading', { name: /sign in to linkforge/i })).toBeInTheDocument();

    await user.click(screen.getByRole('link', { name: /shorten a public url without signing in/i }));
    expect(
      screen.getByRole('heading', { name: /shorten a url without signing in/i }),
    ).toBeInTheDocument();

    await user.click(screen.getAllByRole('link', { name: /^register$/i })[0]);
    expect(screen.getByRole('heading', { name: /create a linkforge account/i })).toBeInTheDocument();
  });

  it('validates public short URL inputs client-side before sending a request', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch');
    const user = userEvent.setup();
    renderApp(['/']);

    await user.click(screen.getByRole('button', { name: /create short url/i }));
    expect(screen.getByText('Original URL must not be blank')).toBeInTheDocument();
    expect(fetchSpy).not.toHaveBeenCalled();

    await user.type(screen.getByLabelText(/destination url/i), 'ftp://invalid.example.com');
    await user.click(screen.getByRole('button', { name: /create short url/i }));
    expect(screen.getByText('Original URL must use http or https protocol')).toBeInTheDocument();
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('creates an anonymous short URL via /api/v1/public/urls, handles 400 errors, and omits public click lookup', async () => {
    let postCalls = 0;
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input);
      const method = init?.method ?? 'GET';

      if (url === '/api/v1/public/urls' && method === 'POST') {
        postCalls += 1;
        if (postCalls === 1) {
          return jsonResponse(
            {
              status: 400,
              title: 'Bad Request',
              detail: 'Anonymous short URLs cannot exceed 24 hours validity',
            },
            400,
            'application/problem+json',
          );
        }
        return jsonResponse(
          {
            shortCode: 'pub123',
            originalUrl: 'https://example.com/public-doc',
            createdAt: '2026-12-07T12:00:00Z',
            expiresAt: '2026-12-08T12:00:00Z',
            clickCount: 0,
          },
          201,
        );
      }

      throw new Error(`Unexpected fetch: ${method} ${url}`);
    });

    const user = userEvent.setup();
    renderApp(['/']);

    expect(screen.queryByRole('heading', { name: /check public link clicks/i })).not.toBeInTheDocument();

    await user.type(screen.getByLabelText(/destination url/i), 'https://example.com/public-doc');
    await user.click(screen.getByRole('button', { name: /create short url/i }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Anonymous short URLs cannot exceed 24 hours validity',
    );

    await user.type(screen.getByLabelText(/destination url/i), 'https://example.com/public-doc');
    await user.click(screen.getByRole('button', { name: /create short url/i }));

    await waitFor(() => {
      expect(screen.getByText(/short link ready:/i)).toBeInTheDocument();
    });
    expect(screen.getAllByText('pub123').length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText(/created in this browser session/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /check clicks/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^clicks$/i })).not.toBeInTheDocument();
    expect(fetchSpy).toHaveBeenCalledTimes(2);
  });

  it('opens a login popup when anonymous users click custom code or expiration', async () => {
    const user = userEvent.setup();
    renderApp(['/']);

    const customCodeTrigger = screen.getByRole('button', { name: /custom code/i });
    await user.click(customCodeTrigger);

    const dialog = screen.getByRole('dialog', { name: /sign in to use custom short codes/i });
    expect(dialog).toBeInTheDocument();
    expect(dialog).toHaveTextContent(/log in to your linkforge account/i);

    await user.keyboard('{Escape}');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(customCodeTrigger).toHaveFocus();

    const expirationTrigger = screen.getByRole('button', { name: /expiration/i });
    await user.click(expirationTrigger);

    const expDialog = screen.getByRole('dialog', { name: /sign in to configure expiration/i });
    expect(expDialog).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /^close$/i }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(expirationTrigger).toHaveFocus();

    await user.click(customCodeTrigger);
    await user.click(screen.getByRole('dialog').querySelector('a[href="/login"]')!);
    expect(screen.getByRole('heading', { name: /sign in to linkforge/i })).toBeInTheDocument();
  });

  it('allows signed-in users to use custom code and expiration directly on the landing page', async () => {
    saveStoredSession(
      createSessionFromAuthResponse({
        token: buildFutureJwt('user@example.com', 'CLIENT'),
        tokenType: 'Bearer',
        email: 'user@example.com',
        role: 'CLIENT',
      }),
    );

    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      if (url === '/api/v1/auth/me') {
        return jsonResponse({ email: 'user@example.com', role: 'CLIENT' });
      }
      if (url === '/api/v1/urls' && method === 'POST') {
        return jsonResponse(
          {
            shortCode: 'my-link',
            originalUrl: 'https://example.com/member-doc',
            createdAt: '2026-12-07T12:00:00Z',
            expiresAt: '2026-12-20T12:00:00Z',
            clickCount: 0,
          },
          201,
        );
      }
      throw new Error(`Unexpected fetch: ${method} ${url}`);
    });

    const user = userEvent.setup();
    renderApp(['/']);

    expect(await screen.findByRole('link', { name: /go to dashboard/i })).toHaveAttribute(
      'href',
      '/dashboard',
    );
    expect(screen.getByRole('button', { name: /sign out/i })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /^login$/i })).not.toBeInTheDocument();

    await user.type(screen.getByLabelText(/destination url/i), 'https://example.com/member-doc');
    await user.type(screen.getByLabelText(/custom code/i), 'my-link');
    await user.type(screen.getByLabelText(/expiration/i), '2026-12-20T12:00');
    await user.click(screen.getByRole('button', { name: /create short url/i }));

    await waitFor(() => {
      expect(screen.getByText(/short link ready:/i)).toBeInTheDocument();
    });
    expect(screen.getAllByText('my-link').length).toBeGreaterThanOrEqual(1);
    expect(fetchSpy).toHaveBeenCalledWith(
      '/api/v1/urls',
      expect.objectContaining({
        method: 'POST',
        body: expect.stringContaining('"customCode":"my-link"'),
      }),
    );
  });

  it('redirects unknown routes to the landing page as home', () => {
    renderApp(['/nonexistent-route']);
    expect(
      screen.getByRole('heading', { name: /shorten a url without signing in/i }),
    ).toBeInTheDocument();
  });
});
