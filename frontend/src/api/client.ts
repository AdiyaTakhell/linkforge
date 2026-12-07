import type { ProblemDetail } from './types';

const DEFAULT_TIMEOUT_MS = 15_000;

export interface ApiErrorOptions {
  status: number;
  detail: string;
  title?: string;
  validationErrors?: Record<string, string>;
  retryAfterSeconds?: number;
  requestId?: string;
  isNetworkError?: boolean;
  isTimeout?: boolean;
}

export class ApiError extends Error {
  readonly status: number;
  readonly title?: string;
  readonly detail: string;
  readonly validationErrors: Record<string, string>;
  readonly retryAfterSeconds?: number;
  readonly requestId?: string;
  readonly isNetworkError: boolean;
  readonly isTimeout: boolean;

  constructor(options: ApiErrorOptions) {
    super(options.detail);
    this.name = 'ApiError';
    this.status = options.status;
    this.title = options.title;
    this.detail = options.detail;
    this.validationErrors = options.validationErrors ?? {};
    this.retryAfterSeconds = options.retryAfterSeconds;
    this.requestId = options.requestId;
    this.isNetworkError = options.isNetworkError ?? false;
    this.isTimeout = options.isTimeout ?? false;
  }
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  token?: string | null;
  signal?: AbortSignal;
  timeoutMs?: number;
  onUnauthorized?: () => void;
}

export function getApiBaseUrl(): string {
  const raw = import.meta.env.VITE_API_BASE_URL ?? '';
  return raw.trim().replace(/\/+$/, '');
}

function parseRetryAfterSeconds(headerValue: string | null): number | undefined {
  if (!headerValue) {
    return undefined;
  }
  const parsed = Number(headerValue.trim());
  if (Number.isFinite(parsed) && parsed >= 0) {
    return Math.ceil(parsed);
  }
  return undefined;
}

function combineSignals(
  callerSignal: AbortSignal | undefined,
  timeoutSignal: AbortSignal,
): { signal: AbortSignal; cleanup: () => void } {
  if (!callerSignal) {
    return { signal: timeoutSignal, cleanup: () => {} };
  }
  if (typeof AbortSignal.any === 'function') {
    return { signal: AbortSignal.any([callerSignal, timeoutSignal]), cleanup: () => {} };
  }

  const controller = new AbortController();
  const abortFromCaller = () => controller.abort(callerSignal.reason);
  const abortFromTimeout = () => controller.abort(timeoutSignal.reason);

  if (callerSignal.aborted) {
    controller.abort(callerSignal.reason);
  } else if (timeoutSignal.aborted) {
    controller.abort(timeoutSignal.reason);
  } else {
    callerSignal.addEventListener('abort', abortFromCaller, { once: true });
    timeoutSignal.addEventListener('abort', abortFromTimeout, { once: true });
  }

  return {
    signal: controller.signal,
    cleanup: () => {
      callerSignal.removeEventListener('abort', abortFromCaller);
      timeoutSignal.removeEventListener('abort', abortFromTimeout);
    },
  };
}

async function parseErrorPayload(response: Response): Promise<ProblemDetail | null> {
  const contentType = response.headers.get('content-type') ?? '';
  if (!contentType.includes('json')) {
    return null;
  }
  try {
    return (await response.json()) as ProblemDetail;
  } catch {
    return null;
  }
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const {
    method = 'GET',
    body,
    token,
    signal: callerSignal,
    timeoutMs = DEFAULT_TIMEOUT_MS,
    onUnauthorized,
  } = options;

  const url = `${getApiBaseUrl()}${path}`;
  const timeoutController = new AbortController();
  const timeoutId = globalThis.setTimeout(() => {
    timeoutController.abort(new DOMException('Request timed out', 'TimeoutError'));
  }, timeoutMs);

  const { signal, cleanup } = combineSignals(callerSignal, timeoutController.signal);

  const headers = new Headers();
  headers.set('Accept', 'application/json, application/problem+json');
  if (body !== undefined) {
    headers.set('Content-Type', 'application/json');
  }
  if (token) {
    headers.set('Authorization', `Bearer ${token}`);
  }

  try {
    const response = await fetch(url, {
      method,
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
      signal,
    });

    const requestId = response.headers.get('X-Request-Id') ?? undefined;

    if (!response.ok) {
      const problem = await parseErrorPayload(response);
      const retryAfterSeconds = parseRetryAfterSeconds(response.headers.get('Retry-After'));

      if (response.status === 401 && token && onUnauthorized) {
        onUnauthorized();
      }

      const fallbackDetail =
        response.status === 429
          ? 'Too many requests. Please wait and try again.'
          : response.statusText || `Request failed with status ${response.status}`;

      throw new ApiError({
        status: problem?.status ?? response.status,
        title: problem?.title,
        detail: problem?.detail?.trim() || fallbackDetail,
        validationErrors: problem?.validationErrors,
        retryAfterSeconds,
        requestId,
      });
    }

    if (response.status === 204) {
      return undefined as T;
    }

    return (await response.json()) as T;
  } catch (error) {
    if (error instanceof ApiError) {
      throw error;
    }
    if (timeoutController.signal.aborted && !callerSignal?.aborted) {
      throw new ApiError({
        status: 0,
        detail: 'The request timed out. Please check your connection and try again.',
        isTimeout: true,
        isNetworkError: true,
      });
    }
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw error;
    }
    throw new ApiError({
      status: 0,
      detail: 'Unable to reach the server. Please check your network connection.',
      isNetworkError: true,
    });
  } finally {
    globalThis.clearTimeout(timeoutId);
    cleanup();
  }
}
