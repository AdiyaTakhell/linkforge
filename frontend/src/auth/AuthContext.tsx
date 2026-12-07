import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { getCurrentUser, loginUser, registerUser } from '../api/auth';
import { ApiError, apiRequest, type RequestOptions } from '../api/client';
import type { Role } from '../api/types';
import {
  AUTH_STORAGE_KEY,
  clearStoredSession,
  createSessionFromAuthResponse,
  isSessionExpired,
  loadStoredSession,
  saveStoredSession,
  type AuthSession,
} from './storage';

export interface AuthUser {
  email: string;
  role: Role;
}

export interface AuthContextValue {
  session: AuthSession | null;
  user: AuthUser | null;
  isAuthenticated: boolean;
  isCheckingSession: boolean;
  isInitialSessionCheck: boolean;
  sessionCheckError: string | null;
  lastCheckedAtMs: number | null;
  login: (email: string, password: string, signal?: AbortSignal) => Promise<AuthSession>;
  register: (email: string, password: string, signal?: AbortSignal) => Promise<AuthSession>;
  logout: () => void;
  checkSession: (signal?: AbortSignal) => Promise<AuthUser | null>;
  authorizedRequest: <T>(
    path: string,
    options?: Omit<RequestOptions, 'token' | 'onUnauthorized'>,
  ) => Promise<T>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

function normalizeRole(role: string): Role {
  return role === 'ADMIN' ? 'ADMIN' : 'CLIENT';
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<AuthSession | null>(() => loadStoredSession());
  const [verifiedToken, setVerifiedToken] = useState<string | null>(null);
  const [isCheckingSession, setIsCheckingSession] = useState<boolean>(
    () => loadStoredSession() !== null,
  );
  const [sessionCheckError, setSessionCheckError] = useState<string | null>(null);
  const [lastCheckedAtMs, setLastCheckedAtMs] = useState<number | null>(null);

  const manualCheckControllerRef = useRef<AbortController | null>(null);

  const logout = useCallback(() => {
    manualCheckControllerRef.current?.abort();
    manualCheckControllerRef.current = null;
    clearStoredSession();
    setSession(null);
    setVerifiedToken(null);
    setIsCheckingSession(false);
    setSessionCheckError(null);
    setLastCheckedAtMs(null);
  }, []);

  const applyAuthSession = useCallback((nextSession: AuthSession) => {
    if (isSessionExpired(nextSession)) {
      logout();
      return;
    }
    saveStoredSession(nextSession);
    setSession(nextSession);
    setVerifiedToken(nextSession.token);
    setIsCheckingSession(false);
    setSessionCheckError(null);
    setLastCheckedAtMs(Date.now());
  }, [logout]);

  const verifyTokenWithBackend = useCallback(
    async (token: string, signal?: AbortSignal): Promise<AuthUser | null> => {
      const currentUser = await getCurrentUser(token, { signal });
      const nextRole = normalizeRole(currentUser.role);
      const nextUser: AuthUser = {
        email: currentUser.email,
        role: nextRole,
      };

      setSession((prev) => {
        if (!prev || prev.token !== token) {
          return prev;
        }
        if (prev.email === nextUser.email && prev.role === nextUser.role) {
          return prev;
        }
        const updated: AuthSession = {
          ...prev,
          email: nextUser.email,
          role: nextUser.role,
        };
        saveStoredSession(updated);
        return updated;
      });
      setVerifiedToken(token);
      setSessionCheckError(null);
      setLastCheckedAtMs(Date.now());
      return nextUser;
    },
    [],
  );

  const checkSession = useCallback(
    async (signal?: AbortSignal): Promise<AuthUser | null> => {
      const activeSession = session && !isSessionExpired(session) ? session : null;
      if (!activeSession) {
        logout();
        return null;
      }

      manualCheckControllerRef.current?.abort();
      const controller = new AbortController();
      manualCheckControllerRef.current = controller;

      const onCallerAbort = () => controller.abort(signal?.reason);
      if (signal) {
        if (signal.aborted) {
          controller.abort(signal.reason);
        } else {
          signal.addEventListener('abort', onCallerAbort, { once: true });
        }
      }

      setIsCheckingSession(true);
      setSessionCheckError(null);

      try {
        return await verifyTokenWithBackend(activeSession.token, controller.signal);
      } catch (error) {
        if (error instanceof DOMException && error.name === 'AbortError') {
          return null;
        }
        if (error instanceof ApiError && (error.status === 401 || error.status === 403)) {
          logout();
          return null;
        }
        setSessionCheckError(
          error instanceof Error ? error.message : 'Unable to verify session with the server.',
        );
        return null;
      } finally {
        if (signal) {
          signal.removeEventListener('abort', onCallerAbort);
        }
        if (manualCheckControllerRef.current === controller) {
          manualCheckControllerRef.current = null;
          setIsCheckingSession(false);
        }
      }
    },
    [session, logout, verifyTokenWithBackend],
  );

  const login = useCallback(
    async (email: string, password: string, signal?: AbortSignal): Promise<AuthSession> => {
      const response = await loginUser({ email, password }, signal);
      const nextSession = createSessionFromAuthResponse(response);
      applyAuthSession(nextSession);
      return nextSession;
    },
    [applyAuthSession],
  );

  const register = useCallback(
    async (email: string, password: string, signal?: AbortSignal): Promise<AuthSession> => {
      const response = await registerUser({ email, password }, signal);
      const nextSession = createSessionFromAuthResponse(response);
      applyAuthSession(nextSession);
      return nextSession;
    },
    [applyAuthSession],
  );

  useEffect(() => {
    const activeToken = session && !isSessionExpired(session) ? session.token : null;
    if (!activeToken) {
      setIsCheckingSession(false);
      return;
    }
    if (verifiedToken === activeToken) {
      setIsCheckingSession(false);
      return;
    }

    let cancelled = false;
    const controller = new AbortController();
    setIsCheckingSession(true);
    setSessionCheckError(null);

    verifyTokenWithBackend(activeToken, controller.signal)
      .then(() => {
        if (!cancelled) {
          setIsCheckingSession(false);
        }
      })
      .catch((error: unknown) => {
        if (cancelled || (error instanceof DOMException && error.name === 'AbortError')) {
          return;
        }
        if (error instanceof ApiError && (error.status === 401 || error.status === 403)) {
          logout();
          return;
        }
        setSessionCheckError(
          error instanceof Error ? error.message : 'Unable to verify session with the server.',
        );
        setIsCheckingSession(false);
      });

    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [session, verifiedToken, logout, verifyTokenWithBackend]);

  useEffect(() => {
    if (!session || session.expiresAtMs === null) {
      return;
    }
    const remainingMs = session.expiresAtMs - Date.now();
    if (remainingMs <= 0) {
      logout();
      return;
    }
    // Cap timer delay to 32-bit signed max (~24.8 days) to prevent immediate setTimeout overflow.
    const delayMs = Math.min(remainingMs, 2_147_483_647);
    const timerId = globalThis.setTimeout(() => {
      if (session.expiresAtMs !== null && Date.now() >= session.expiresAtMs) {
        logout();
      }
    }, delayMs);

    return () => {
      globalThis.clearTimeout(timerId);
    };
  }, [session, logout]);

  useEffect(() => {
    const handleStorageChange = (event: StorageEvent) => {
      if (event.key !== AUTH_STORAGE_KEY && event.key !== null) {
        return;
      }
      const nextSession = loadStoredSession();
      setSession(nextSession);
      if (!nextSession) {
        setVerifiedToken(null);
        setIsCheckingSession(false);
        setSessionCheckError(null);
        setLastCheckedAtMs(null);
      } else {
        setVerifiedToken((prev) => (prev === nextSession.token ? prev : null));
      }
    };

    window.addEventListener('storage', handleStorageChange);
    return () => window.removeEventListener('storage', handleStorageChange);
  }, []);

  useEffect(() => {
    return () => {
      manualCheckControllerRef.current?.abort();
    };
  }, []);

  const activeSession = useMemo(
    () => (session && !isSessionExpired(session) ? session : null),
    [session],
  );
  const activeToken = activeSession?.token;

  const authorizedRequest = useCallback(
    <T,>(
      path: string,
      options: Omit<RequestOptions, 'token' | 'onUnauthorized'> = {},
    ) =>
      apiRequest<T>(path, {
        ...options,
        token: activeToken,
        onUnauthorized: logout,
      }),
    [activeToken, logout],
  );

  const value = useMemo<AuthContextValue>(() => {
    const isInitialSessionCheck =
      activeSession !== null && verifiedToken !== activeSession.token && isCheckingSession;
    return {
      session: activeSession,
      user: activeSession ? { email: activeSession.email, role: activeSession.role } : null,
      isAuthenticated: activeSession !== null,
      isCheckingSession,
      isInitialSessionCheck,
      sessionCheckError,
      lastCheckedAtMs,
      login,
      register,
      logout,
      checkSession,
      authorizedRequest,
    };
  }, [
    activeSession,
    verifiedToken,
    isCheckingSession,
    sessionCheckError,
    lastCheckedAtMs,
    login,
    register,
    logout,
    checkSession,
    authorizedRequest,
  ]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return context;
}
