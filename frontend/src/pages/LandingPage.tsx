import { useEffect, useRef, useState, type CSSProperties, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { ApiError } from '../api/client';
import {
  buildShortRedirectUrl,
  createPublicShortUrl,
  createShortUrl,
} from '../api/dashboard';
import type { ShortUrlResponse } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { copyToClipboard, formatDateTime, getErrorMessage } from '../components/formatUtils';
import {
  validateCreateShortUrlForm,
  type CreateUrlFieldErrors,
} from '../components/urlValidation';
import { useHeaderScrollVisibility } from '../components/useHeaderScrollVisibility';

const HERO_WORDS = ['Shorten', 'a', 'URL', 'without', 'signing', 'in.'] as const;

type GatedFeature = 'customCode' | 'expiration';

const AUTH_PROMPT_COPY: Record<GatedFeature, { heading: string; description: string }> = {
  customCode: {
    heading: 'Sign in to use custom short codes',
    description:
      'Anonymous links use a generated short code. Log in to your LinkForge account to choose a custom short code.',
  },
  expiration: {
    heading: 'Sign in to configure expiration',
    description:
      'Anonymous links automatically expire after 24 hours. Log in to your LinkForge account to set a custom expiration date and time.',
  },
};

export function LandingPage() {
  const { isAuthenticated, user, logout, authorizedRequest } = useAuth();
  const isHeaderHidden = useHeaderScrollVisibility();

  const [originalUrl, setOriginalUrl] = useState('');
  const [customCode, setCustomCode] = useState('');
  const [expiresAtLocal, setExpiresAtLocal] = useState('');
  const [fieldErrors, setFieldErrors] = useState<CreateUrlFieldErrors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [isCreating, setIsCreating] = useState(false);
  const [loginPromptFeature, setLoginPromptFeature] = useState<GatedFeature | null>(null);

  const [createdLinks, setCreatedLinks] = useState<ShortUrlResponse[]>([]);
  const [latestCreated, setLatestCreated] = useState<ShortUrlResponse | null>(null);
  const [copiedCode, setCopiedCode] = useState<string | null>(null);

  const createAbortRef = useRef<AbortController | null>(null);
  const customCodeTriggerRef = useRef<HTMLButtonElement | null>(null);
  const expirationTriggerRef = useRef<HTMLButtonElement | null>(null);
  const modalLoginLinkRef = useRef<HTMLAnchorElement | null>(null);
  const activePromptFeatureRef = useRef<GatedFeature | null>(null);

  useEffect(() => {
    return () => {
      createAbortRef.current?.abort();
    };
  }, []);

  useEffect(() => {
    if (isAuthenticated) {
      setLoginPromptFeature(null);
      return;
    }
    setCustomCode('');
    setExpiresAtLocal('');
  }, [isAuthenticated]);

  function closeAuthPrompt() {
    const triggerFeature = activePromptFeatureRef.current;
    activePromptFeatureRef.current = null;
    setLoginPromptFeature(null);
    queueMicrotask(() => {
      if (triggerFeature === 'customCode') {
        customCodeTriggerRef.current?.focus();
      } else if (triggerFeature === 'expiration') {
        expirationTriggerRef.current?.focus();
      }
    });
  }

  useEffect(() => {
    if (!loginPromptFeature) {
      return;
    }
    activePromptFeatureRef.current = loginPromptFeature;
    modalLoginLinkRef.current?.focus();

    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        event.preventDefault();
        closeAuthPrompt();
      }
    }

    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [loginPromptFeature]);

  async function handleCopy(shortCode: string) {
    const ok = await copyToClipboard(buildShortRedirectUrl(shortCode));
    if (ok) {
      setCopiedCode(shortCode);
      globalThis.setTimeout(() => {
        setCopiedCode((current) => (current === shortCode ? null : current));
      }, 2000);
    }
  }

  async function handleShortenSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (isCreating) {
      return;
    }

    const errors = validateCreateShortUrlForm({
      originalUrl,
      customCode: isAuthenticated ? customCode : '',
      expiresAtLocal: isAuthenticated ? expiresAtLocal : '',
    });
    if (Object.keys(errors).length > 0) {
      setFieldErrors(errors);
      setFormError(null);
      return;
    }

    setFieldErrors({});
    setFormError(null);
    setIsCreating(true);

    createAbortRef.current?.abort();
    const controller = new AbortController();
    createAbortRef.current = controller;

    try {
      const created = isAuthenticated
        ? await createShortUrl(
            authorizedRequest,
            {
              originalUrl,
              customCode: customCode.trim() || undefined,
              expiresAt: expiresAtLocal ? new Date(expiresAtLocal).toISOString() : undefined,
            },
            controller.signal,
          )
        : await createPublicShortUrl({ originalUrl }, controller.signal);
      setLatestCreated(created);
      setCreatedLinks((prev) => [created, ...prev.filter((item) => item.shortCode !== created.shortCode)]);
      setOriginalUrl('');
      setCustomCode('');
      setExpiresAtLocal('');
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') {
        return;
      }
      if (error instanceof ApiError) {
        const nextFieldErrors: CreateUrlFieldErrors = {};
        if (error.validationErrors.originalUrl) {
          nextFieldErrors.originalUrl = error.validationErrors.originalUrl;
        }
        if (isAuthenticated && error.validationErrors.customCode) {
          nextFieldErrors.customCode = error.validationErrors.customCode;
        }
        if (isAuthenticated && error.validationErrors.expiresAt) {
          nextFieldErrors.expiresAt = error.validationErrors.expiresAt;
        }
        setFieldErrors(nextFieldErrors);
        setFormError(
          Object.keys(nextFieldErrors).length > 0 && error.status === 400
            ? 'Please correct the highlighted fields.'
            : getErrorMessage(error, 'Unable to shorten URL.'),
        );
      } else {
        setFormError(getErrorMessage(error, 'Unable to shorten URL.'));
      }
    } finally {
      if (createAbortRef.current === controller) {
        createAbortRef.current = null;
      }
      setIsCreating(false);
    }
  }

  const dashboardPath = user?.role === 'ADMIN' ? '/admin' : '/dashboard';

  return (
    <div className="workbench-layout">
      <header
        className={
          isHeaderHidden ? 'workbench-header workbench-header-hidden' : 'workbench-header'
        }
      >
        <div className="workbench-header-inner">
          <div className="workbench-brand-row">
            <Link to="/" className="brand-wordmark brand-link">
              LinkForge
            </Link>
          </div>

          <nav className="workbench-nav" aria-label="Account navigation">
            {isAuthenticated ? (
              <>
                <Link to={dashboardPath} className="nav-link nav-link-active">
                  Go to Dashboard
                </Link>
                <button type="button" className="nav-link nav-btn" onClick={logout}>
                  Sign out
                </button>
              </>
            ) : (
              <>
                <Link to="/login" className="nav-link">
                  Login
                </Link>
                <Link to="/register" className="nav-link nav-link-active">
                  Register
                </Link>
              </>
            )}
          </nav>
        </div>
      </header>

      <main className="workbench-main">
        <section className="landing-hero-band" aria-labelledby="landing-heading">
          <h1 id="landing-heading" aria-label="Shorten a URL without signing in.">
            {HERO_WORDS.map((word, index) => (
              <span
                key={`${word}-${index}`}
                className="hero-word"
                style={{ '--word-index': index } as CSSProperties}
                aria-hidden="true"
              >
                {word}
                {index < HERO_WORDS.length - 1 ? '\u00A0' : ''}
              </span>
            ))}
          </h1>
          <p className="landing-hero-lead">
            Paste any HTTP or HTTPS address to create a shareable short link. Anonymous links
            expire after 24 hours.
          </p>
        </section>

        <section className="landing-grid" aria-label="Public URL shortener">
          <article
            className="workbench-card card-focal reveal-card"
            style={{ '--reveal-delay': '80ms' } as CSSProperties}
            aria-labelledby="shorten-form-heading"
          >
            <div>
              <h2 id="shorten-form-heading">Create public short link</h2>
            </div>

            {formError && (
              <div className="alert-error" role="alert" aria-live="assertive">
                {formError}
              </div>
            )}

            {latestCreated && (
              <div className="alert-success alert-with-action" role="status" aria-live="polite">
                <div className="created-summary">
                  <div>
                    <strong>Short link ready:</strong>{' '}
                    <span className="mono-code">{latestCreated.shortCode}</span>
                  </div>
                  <div className="muted-inline">
                    {buildShortRedirectUrl(latestCreated.shortCode)} •{' '}
                    {latestCreated.expiresAt
                      ? `Expires ${formatDateTime(latestCreated.expiresAt)}`
                      : 'No expiration'}
                  </div>
                </div>
                <div className="inline-actions">
                  <button
                    type="button"
                    className="btn-secondary btn-sm"
                    onClick={() => {
                      void handleCopy(latestCreated.shortCode);
                    }}
                  >
                    {copiedCode === latestCreated.shortCode ? 'Copied' : 'Copy link'}
                  </button>
                </div>
              </div>
            )}

            <form onSubmit={handleShortenSubmit} noValidate className="create-link-form">
              <div className="field-group field-span-wide">
                <label htmlFor="public-original-url">Destination URL</label>
                <input
                  id="public-original-url"
                  name="originalUrl"
                  type="url"
                  placeholder="https://example.com/your-long-url"
                  value={originalUrl}
                  onChange={(e) => {
                    setOriginalUrl(e.target.value);
                    if (fieldErrors.originalUrl) {
                      setFieldErrors((prev) => ({ ...prev, originalUrl: undefined }));
                    }
                  }}
                  aria-invalid={Boolean(fieldErrors.originalUrl)}
                  aria-describedby={fieldErrors.originalUrl ? 'public-url-error' : undefined}
                  disabled={isCreating}
                  required
                />
                {fieldErrors.originalUrl && (
                  <p id="public-url-error" className="field-error" role="alert">
                    {fieldErrors.originalUrl}
                  </p>
                )}
              </div>

              <div className="field-group">
                <label htmlFor="public-custom-code">Custom code (optional)</label>
                {isAuthenticated ? (
                  <>
                    <input
                      id="public-custom-code"
                      name="customCode"
                      type="text"
                      maxLength={16}
                      placeholder="launch-2026"
                      value={customCode}
                      onChange={(e) => {
                        setCustomCode(e.target.value);
                        if (fieldErrors.customCode) {
                          setFieldErrors((prev) => ({ ...prev, customCode: undefined }));
                        }
                      }}
                      aria-invalid={Boolean(fieldErrors.customCode)}
                      aria-describedby={fieldErrors.customCode ? 'public-code-error' : 'public-code-hint'}
                      disabled={isCreating}
                    />
                    <p id="public-code-hint" className="field-hint">
                      Up to 16 letters, numbers, dashes, or underscores.
                    </p>
                    {fieldErrors.customCode && (
                      <p id="public-code-error" className="field-error" role="alert">
                        {fieldErrors.customCode}
                      </p>
                    )}
                  </>
                ) : (
                  <>
                    <button
                      ref={customCodeTriggerRef}
                      id="public-custom-code"
                      type="button"
                      className="gated-field-trigger"
                      onClick={() => setLoginPromptFeature('customCode')}
                      aria-describedby="public-code-hint"
                      disabled={isCreating}
                    >
                      <span className="gated-field-placeholder">launch-2026</span>
                      <span className="gated-field-badge">Login required</span>
                    </button>
                    <p id="public-code-hint" className="field-hint">
                      Sign in to choose a custom short code.
                    </p>
                  </>
                )}
              </div>

              <div className="field-group">
                <label htmlFor="public-expires-at">Expiration (optional)</label>
                {isAuthenticated ? (
                  <>
                    <input
                      id="public-expires-at"
                      name="expiresAt"
                      type="datetime-local"
                      value={expiresAtLocal}
                      onChange={(e) => {
                        setExpiresAtLocal(e.target.value);
                        if (fieldErrors.expiresAt) {
                          setFieldErrors((prev) => ({ ...prev, expiresAt: undefined }));
                        }
                      }}
                      aria-invalid={Boolean(fieldErrors.expiresAt)}
                      aria-describedby={fieldErrors.expiresAt ? 'public-expires-error' : undefined}
                      disabled={isCreating}
                    />
                    {fieldErrors.expiresAt && (
                      <p id="public-expires-error" className="field-error" role="alert">
                        {fieldErrors.expiresAt}
                      </p>
                    )}
                  </>
                ) : (
                  <>
                    <button
                      ref={expirationTriggerRef}
                      id="public-expires-at"
                      type="button"
                      className="gated-field-trigger"
                      onClick={() => setLoginPromptFeature('expiration')}
                      aria-describedby="public-expires-hint"
                      disabled={isCreating}
                    >
                      <span className="gated-field-placeholder">Set custom expiration</span>
                      <span className="gated-field-badge">Login required</span>
                    </button>
                    <p id="public-expires-hint" className="field-hint">
                      Anonymous links expire after 24 hours. Sign in to configure expiration.
                    </p>
                  </>
                )}
              </div>

              <div className="form-submit-cell field-span-wide">
                <button type="submit" className="btn-primary" disabled={isCreating}>
                  {isCreating ? 'Shortening...' : 'Create short URL'}
                </button>
              </div>
            </form>

            {createdLinks.length > 0 && (
              <div className="session-links-block">
                <h2>Created in this browser session</h2>
                <ul className="compact-list">
                  {createdLinks.map((item) => (
                    <li key={item.shortCode} className="compact-list-item">
                      <div className="compact-item-main">
                        <span className="mono-code">{item.shortCode}</span>
                        <span className="url-truncate" title={item.originalUrl}>
                          {item.originalUrl}
                        </span>
                        <span className="muted-inline">
                          {item.expiresAt
                            ? `Expires ${formatDateTime(item.expiresAt)}`
                            : 'No expiration'}
                        </span>
                      </div>
                      <div className="inline-actions">
                        <button
                          type="button"
                          className="btn-secondary btn-xs"
                          onClick={() => {
                            void handleCopy(item.shortCode);
                          }}
                        >
                          {copiedCode === item.shortCode ? 'Copied' : 'Copy'}
                        </button>
                      </div>
                    </li>
                  ))}
                </ul>
              </div>
            )}
          </article>

          <aside
            className="landing-side reveal-card"
            style={{ '--reveal-delay': '160ms' } as CSSProperties}
            aria-label="Account options"
          >
            <section className="workbench-card" aria-labelledby="account-options-heading">
              <h2 id="account-options-heading">
                {isAuthenticated ? 'Signed-in workspace' : 'Keep links past 24 hours'}
              </h2>
              <p className="section-description">
                {isAuthenticated
                  ? `Signed in as ${user?.email} (${user?.role}). You can set custom codes and expiration here, or open your dashboard to manage saved links.`
                  : 'Anonymous links use generated short codes and expire after 24 hours. Sign in or register for custom short codes, custom expiration, and link management.'}
              </p>
              <div className="inline-actions">
                {isAuthenticated ? (
                  <Link to={dashboardPath} className="btn-primary btn-link">
                    Open Dashboard
                  </Link>
                ) : (
                  <>
                    <Link to="/login" className="btn-secondary btn-link">
                      Login
                    </Link>
                    <Link to="/register" className="btn-primary btn-link">
                      Register
                    </Link>
                  </>
                )}
              </div>
            </section>
          </aside>
        </section>
      </main>

      {loginPromptFeature && (
        <div
          className="modal-scrim"
          onClick={(event) => {
            if (event.target === event.currentTarget) {
              closeAuthPrompt();
            }
          }}
        >
          <div
            className="modal-card"
            role="dialog"
            aria-modal="true"
            aria-labelledby="auth-prompt-heading"
            aria-describedby="auth-prompt-description"
          >
            <div className="modal-header">
              <h2 id="auth-prompt-heading">{AUTH_PROMPT_COPY[loginPromptFeature].heading}</h2>
              <p id="auth-prompt-description" className="section-description">
                {AUTH_PROMPT_COPY[loginPromptFeature].description}
              </p>
            </div>
            <div className="inline-actions modal-actions">
              <Link
                ref={modalLoginLinkRef}
                to="/login"
                state={{ from: { pathname: '/' } }}
                className="btn-primary btn-link"
              >
                Login
              </Link>
              <Link to="/register" className="btn-secondary btn-link">
                Register
              </Link>
              <button type="button" className="btn-secondary" onClick={closeAuthPrompt}>
                Close
              </button>
            </div>
          </div>
        </div>
      )}

      <footer className="site-footer">
        <div className="site-footer-inner">
          <span>LinkForge URL Shortener</span>
          <nav className="site-footer-links" aria-label="Footer">
            <Link to="/">Home</Link>
            {isAuthenticated ? (
              <Link to={dashboardPath}>Dashboard</Link>
            ) : (
              <>
                <Link to="/login">Login</Link>
                <Link to="/register">Register</Link>
              </>
            )}
          </nav>
        </div>
      </footer>
    </div>
  );
}
