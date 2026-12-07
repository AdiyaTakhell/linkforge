import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { extractAuthError } from '../auth/errorUtils';
import { validateRegisterForm, type FieldErrors } from '../auth/validation';

type RegisterField = 'email' | 'password' | 'confirmPassword';
const REGISTER_FIELDS: readonly RegisterField[] = ['email', 'password', 'confirmPassword'];

export function RegisterPage() {
  const { register } = useAuth();
  const navigate = useNavigate();

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [fieldErrors, setFieldErrors] = useState<FieldErrors<RegisterField>>({});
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

    const errors = validateRegisterForm(email, password, confirmPassword);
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
      await register(email.trim(), password, controller.signal);
      navigate('/dashboard', { replace: true });
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') {
        return;
      }
      const parsed = extractAuthError(error, REGISTER_FIELDS);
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
      <section className="auth-card" aria-labelledby="register-heading">
        <header className="auth-header">
          <h1 id="register-heading">Create a LinkForge account</h1>
          <p>Register with your email and an 8+ character password.</p>
        </header>

        {formError && (
          <div className="alert-error" role="alert" aria-live="assertive">
            {formError}
          </div>
        )}

        <form onSubmit={handleSubmit} noValidate className="auth-form">
          <div className="field-group">
            <label htmlFor="register-email">Email</label>
            <input
              id="register-email"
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
              aria-describedby={fieldErrors.email ? 'register-email-error' : undefined}
              disabled={isSubmitting}
              required
            />
            {fieldErrors.email && (
              <p id="register-email-error" className="field-error" role="alert">
                {fieldErrors.email}
              </p>
            )}
          </div>

          <div className="field-group">
            <label htmlFor="register-password">Password</label>
            <div className="password-row">
              <input
                id="register-password"
                name="password"
                type={showPassword ? 'text' : 'password'}
                autoComplete="new-password"
                value={password}
                onChange={(e) => {
                  setPassword(e.target.value);
                  if (fieldErrors.password || fieldErrors.confirmPassword) {
                    setFieldErrors((prev) => ({
                      ...prev,
                      password: undefined,
                      confirmPassword: prev.confirmPassword === 'Passwords do not match' ? undefined : prev.confirmPassword,
                    }));
                  }
                }}
                aria-invalid={Boolean(fieldErrors.password)}
                aria-describedby={
                  fieldErrors.password ? 'register-password-error' : 'register-password-hint'
                }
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
            <p id="register-password-hint" className="field-hint">
              8 to 72 characters (max 72 UTF-8 bytes).
            </p>
            {fieldErrors.password && (
              <p id="register-password-error" className="field-error" role="alert">
                {fieldErrors.password}
              </p>
            )}
          </div>

          <div className="field-group">
            <label htmlFor="register-confirm-password">Confirm password</label>
            <input
              id="register-confirm-password"
              name="confirmPassword"
              type={showPassword ? 'text' : 'password'}
              autoComplete="new-password"
              value={confirmPassword}
              onChange={(e) => {
                setConfirmPassword(e.target.value);
                if (fieldErrors.confirmPassword) {
                  setFieldErrors((prev) => ({ ...prev, confirmPassword: undefined }));
                }
              }}
              aria-invalid={Boolean(fieldErrors.confirmPassword)}
              aria-describedby={
                fieldErrors.confirmPassword ? 'register-confirm-password-error' : undefined
              }
              disabled={isSubmitting}
              required
            />
            {fieldErrors.confirmPassword && (
              <p id="register-confirm-password-error" className="field-error" role="alert">
                {fieldErrors.confirmPassword}
              </p>
            )}
          </div>

          <button type="submit" className="btn-primary" disabled={isSubmitting}>
            {isSubmitting ? 'Creating account...' : 'Create account'}
          </button>
        </form>

        <footer className="auth-footer">
          Already have an account? <Link to="/login">Sign in</Link>
          <div className="auth-footer-sub">
            <Link to="/">Shorten a public URL without signing in</Link>
          </div>
        </footer>
      </section>
    </main>
  );
}
