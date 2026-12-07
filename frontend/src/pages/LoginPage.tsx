import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { extractAuthError } from '../auth/errorUtils';
import { validateLoginForm, type FieldErrors } from '../auth/validation';

import type { Role } from '../api/types';

type LoginField = 'email' | 'password';
const LOGIN_FIELDS: readonly LoginField[] = ['email', 'password'];

interface RedirectState {
  from?: { pathname?: string };
}

function resolvePostLoginPath(state: unknown, role: Role): string {
  const pathname = (state as RedirectState | null)?.from?.pathname;
  if (
    typeof pathname === 'string' &&
    pathname.startsWith('/') &&
    !pathname.startsWith('//') &&
    !pathname.startsWith('/\\')
  ) {
    try {
      const resolved = new URL(pathname, 'http://localhost');
      if (resolved.origin === 'http://localhost') {
        return `${resolved.pathname}${resolved.search}${resolved.hash}`;
      }
    } catch {
      return role === 'ADMIN' ? '/admin' : '/dashboard';
    }
  }
  return role === 'ADMIN' ? '/admin' : '/dashboard';
}

export function LoginPage() {
  const { login } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [fieldErrors, setFieldErrors] = useState<FieldErrors<LoginField>>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [isSubmitting, setIsSubmitting] = useState(false);

  const activeRequestRef = useRef<AbortController | null>(null);

  useEffect(() => {
    return () => {
      activeRequestRef.current?.abort();
    };
  }, []);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (isSubmitting) {
      return;
    }

    const errors = validateLoginForm(email, password);
    if (Object.keys(errors).length > 0) {
      setFieldErrors(errors);
      setFormError(null);
      return;
    }

    setFieldErrors({});
    setFormError(null);
    setIsSubmitting(true);

    activeRequestRef.current?.abort();
    const controller = new AbortController();
    activeRequestRef.current = controller;

    try {
      const nextSession = await login(email.trim(), password, controller.signal);
      navigate(resolvePostLoginPath(location.state, nextSession.role), { replace: true });
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') {
        return;
      }
      const parsed = extractAuthError(error, LOGIN_FIELDS);
      setFieldErrors(parsed.fieldErrors);
      setFormError(parsed.banner);
    } finally {
      if (activeRequestRef.current === controller) {
        activeRequestRef.current = null;
      }
      setIsSubmitting(false);
    }
  }

  return (
    <main className="auth-shell">
      <section className="auth-card" aria-labelledby="login-heading">
        <header className="auth-header">
          <h1 id="login-heading">Sign in to LinkForge</h1>
          <p>Sign in with your email and password.</p>
        </header>

        {formError && (
          <div className="alert-error" role="alert" aria-live="assertive">
            {formError}
          </div>
        )}

        <form onSubmit={handleSubmit} noValidate className="auth-form">
          <div className="field-group">
            <label htmlFor="login-email">Email</label>
            <input
              id="login-email"
              name="email"
              type="email"
              autoComplete="email"
              value={email}
              onChange={(e) => {
                setEmail(e.target.value);
                if (fieldErrors.email) {
                  setFieldErrors((prev) => ({ ...prev, email: undefined }));
                }
              }}
              aria-invalid={Boolean(fieldErrors.email)}
              aria-describedby={fieldErrors.email ? 'login-email-error' : undefined}
              disabled={isSubmitting}
              required
            />
            {fieldErrors.email && (
              <p id="login-email-error" className="field-error" role="alert">
                {fieldErrors.email}
              </p>
            )}
          </div>

          <div className="field-group">
            <label htmlFor="login-password">Password</label>
            <div className="password-row">
              <input
                id="login-password"
                name="password"
                type={showPassword ? 'text' : 'password'}
                autoComplete="current-password"
                value={password}
                onChange={(e) => {
                  setPassword(e.target.value);
                  if (fieldErrors.password) {
                    setFieldErrors((prev) => ({ ...prev, password: undefined }));
                  }
                }}
                aria-invalid={Boolean(fieldErrors.password)}
                aria-describedby={fieldErrors.password ? 'login-password-error' : undefined}
                disabled={isSubmitting}
                required
              />
              <button
                type="button"
                className="btn-secondary"
                onClick={() => setShowPassword((prev) => !prev)}
                aria-pressed={showPassword}
                aria-label={showPassword ? 'Hide password' : 'Show password'}
                disabled={isSubmitting}
              >
                {showPassword ? 'Hide' : 'Show'}
              </button>
            </div>
            {fieldErrors.password && (
              <p id="login-password-error" className="field-error" role="alert">
                {fieldErrors.password}
              </p>
            )}
          </div>

          <button type="submit" className="btn-primary" disabled={isSubmitting}>
            {isSubmitting ? 'Signing in...' : 'Sign in'}
          </button>
        </form>

        <footer className="auth-footer">
          Don&apos;t have an account? <Link to="/register">Create one</Link>
          <div className="auth-footer-sub">
            <Link to="/">Shorten a public URL without signing in</Link>
          </div>
        </footer>
      </section>
    </main>
  );
}
