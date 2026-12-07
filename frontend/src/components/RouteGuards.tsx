import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';

function SessionCheckView() {
  return (
    <main className="auth-shell">
      <section className="auth-card" role="status" aria-live="polite">
        <header className="auth-header">
          <h1>Checking session</h1>
          <p>Verifying your authentication with the backend API.</p>
        </header>
      </section>
    </main>
  );
}

export function ProtectedRoute() {
  const { isAuthenticated, isInitialSessionCheck } = useAuth();
  const location = useLocation();

  if (isInitialSessionCheck) {
    return <SessionCheckView />;
  }

  if (!isAuthenticated) {
    return <Navigate to="/login" replace state={{ from: location }} />;
  }

  return <Outlet />;
}

export function AdminRoute() {
  const { isAuthenticated, isInitialSessionCheck, user } = useAuth();
  const location = useLocation();

  if (isInitialSessionCheck) {
    return <SessionCheckView />;
  }

  if (!isAuthenticated) {
    return <Navigate to="/login" replace state={{ from: location }} />;
  }

  if (user?.role !== 'ADMIN') {
    return <Navigate to="/dashboard" replace />;
  }

  return <Outlet />;
}

export function GuestRoute() {
  const { isAuthenticated, isInitialSessionCheck, user } = useAuth();

  if (isInitialSessionCheck) {
    return <SessionCheckView />;
  }

  if (isAuthenticated) {
    return <Navigate to={user?.role === 'ADMIN' ? '/admin' : '/dashboard'} replace />;
  }

  return <Outlet />;
}
