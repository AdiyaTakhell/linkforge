import type { ReactNode } from 'react';
import { Link, NavLink } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { useHeaderScrollVisibility } from './useHeaderScrollVisibility';

interface AppShellProps {
  title: string;
  subtitle: string;
  children: ReactNode;
}

export function AppShell({ title, subtitle, children }: AppShellProps) {
  const {
    user,
    session,
    isCheckingSession,
    sessionCheckError,
    lastCheckedAtMs,
    checkSession,
    logout,
  } = useAuth();
  const isHeaderHidden = useHeaderScrollVisibility();

  const verificationText = isCheckingSession
    ? 'Checking...'
    : sessionCheckError
      ? 'Verification failed'
      : lastCheckedAtMs
        ? `Verified (${new Date(lastCheckedAtMs).toLocaleTimeString()})`
        : 'Pending';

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
            <nav className="workbench-nav" aria-label="Primary">
              <NavLink
                to="/"
                end
                className={({ isActive }) =>
                  isActive ? 'nav-link nav-link-active' : 'nav-link'
                }
              >
                Home
              </NavLink>
              <NavLink
                to="/dashboard"
                className={({ isActive }) =>
                  isActive ? 'nav-link nav-link-active' : 'nav-link'
                }
              >
                My Links
              </NavLink>
              {user?.role === 'ADMIN' && (
                <NavLink
                  to="/admin"
                  className={({ isActive }) =>
                    isActive ? 'nav-link nav-link-active' : 'nav-link'
                  }
                >
                  Admin Console
                </NavLink>
              )}
            </nav>
          </div>

          <div className="workbench-account">
            <div className="account-identity">
              <span className="account-email">{user?.email}</span>
              <span className={user?.role === 'ADMIN' ? 'role-tag role-tag-admin' : 'role-tag'}>
                {user?.role}
              </span>
            </div>
            <div className="account-meta">
              <span title={session?.expiresAtMs ? new Date(session.expiresAtMs).toLocaleString() : undefined}>
                Session: {verificationText}
              </span>
            </div>
            <div className="inline-actions">
              <button
                type="button"
                className="btn-secondary btn-sm"
                onClick={() => {
                  void checkSession();
                }}
                disabled={isCheckingSession}
              >
                {isCheckingSession ? 'Checking...' : 'Verify session'}
              </button>
              <button type="button" className="btn-secondary btn-sm" onClick={logout}>
                Sign out
              </button>
            </div>
          </div>
        </div>
      </header>

      <main className="workbench-main">
        <div className="workbench-page-header">
          <div>
            <h1>{title}</h1>
            <p>{subtitle}</p>
          </div>
        </div>

        {sessionCheckError && (
          <div className="alert-error" role="alert" aria-live="assertive">
            <span>{sessionCheckError}</span>
          </div>
        )}

        {children}
      </main>

      <footer className="site-footer">
        <div className="site-footer-inner">
          <span>LinkForge URL Shortener</span>
          <nav className="site-footer-links" aria-label="Footer">
            <Link to="/">Home</Link>
            <Link to="/dashboard">My Links</Link>
            {user?.role === 'ADMIN' && <Link to="/admin">Admin Console</Link>}
          </nav>
        </div>
      </footer>
    </div>
  );
}
