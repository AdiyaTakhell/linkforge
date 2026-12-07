import { apiRequest, getApiBaseUrl, type RequestOptions } from './client';
import type {
  AdminDashboardStatsResponse,
  AdminShortUrlResponse,
  ClickCountResponse,
  ClientDashboardStatsResponse,
  CreateShortUrlRequest,
  MessageResponse,
  PagedResponse,
  Role,
  ShortUrlResponse,
  UserSummaryResponse,
} from './types';

export type AuthorizedRequestFn = <T>(
  path: string,
  options?: Omit<RequestOptions, 'token' | 'onUnauthorized'>,
) => Promise<T>;

export interface PageQueryParams {
  page?: number;
  size?: number;
  sort?: string;
  search?: string;
  userId?: number;
}

function buildQueryString(params: PageQueryParams): string {
  const searchParams = new URLSearchParams();
  if (params.page !== undefined) {
    searchParams.set('page', String(params.page));
  }
  if (params.size !== undefined) {
    searchParams.set('size', String(params.size));
  }
  if (params.sort) {
    searchParams.set('sort', params.sort);
  }
  const trimmedSearch = params.search?.trim();
  if (trimmedSearch) {
    searchParams.set('search', trimmedSearch);
  }
  if (params.userId !== undefined && Number.isFinite(params.userId)) {
    searchParams.set('userId', String(params.userId));
  }
  const query = searchParams.toString();
  return query ? `?${query}` : '';
}

export function buildShortRedirectUrl(shortCode: string): string {
  const apiBase = getApiBaseUrl();
  if (apiBase) {
    return `${apiBase}/${shortCode}`;
  }
  if (typeof window !== 'undefined') {
    const { protocol, hostname, origin } = window.location;
    if (hostname === 'localhost' || hostname === '127.0.0.1') {
      return `${protocol}//${hostname}:8080/${shortCode}`;
    }
    return `${origin}/${shortCode}`;
  }
  return `/${shortCode}`;
}

export function fetchClientStats(
  authorizedRequest: AuthorizedRequestFn,
  signal?: AbortSignal,
): Promise<ClientDashboardStatsResponse> {
  return authorizedRequest<ClientDashboardStatsResponse>('/api/v1/client/stats', { signal });
}

export function fetchClientUrls(
  authorizedRequest: AuthorizedRequestFn,
  params: PageQueryParams = {},
  signal?: AbortSignal,
): Promise<PagedResponse<ShortUrlResponse>> {
  return authorizedRequest<PagedResponse<ShortUrlResponse>>(
    `/api/v1/client/urls${buildQueryString(params)}`,
    { signal },
  );
}

function buildCreateShortUrlBody(payload: CreateShortUrlRequest): CreateShortUrlRequest {
  const body: CreateShortUrlRequest = {
    originalUrl: payload.originalUrl.trim(),
  };
  const trimmedCode = payload.customCode?.trim();
  if (trimmedCode) {
    body.customCode = trimmedCode;
  }
  if (payload.expiresAt) {
    body.expiresAt = payload.expiresAt;
  }
  return body;
}

export function createPublicShortUrl(
  payload: CreateShortUrlRequest,
  signal?: AbortSignal,
): Promise<ShortUrlResponse> {
  return apiRequest<ShortUrlResponse>('/api/v1/public/urls', {
    method: 'POST',
    body: buildCreateShortUrlBody(payload),
    signal,
  });
}

export function fetchPublicClickCount(
  shortCode: string,
  signal?: AbortSignal,
): Promise<ClickCountResponse> {
  return apiRequest<ClickCountResponse>(
    `/api/v1/public/urls/${encodeURIComponent(shortCode.trim())}/clicks`,
    { method: 'GET', signal },
  );
}

export function createShortUrl(
  authorizedRequest: AuthorizedRequestFn,
  payload: CreateShortUrlRequest,
  signal?: AbortSignal,
): Promise<ShortUrlResponse> {
  return authorizedRequest<ShortUrlResponse>('/api/v1/urls', {
    method: 'POST',
    body: buildCreateShortUrlBody(payload),
    signal,
  });
}

export function deleteClientUrl(
  authorizedRequest: AuthorizedRequestFn,
  shortCode: string,
): Promise<MessageResponse> {
  return authorizedRequest<MessageResponse>(
    `/api/v1/client/urls/${encodeURIComponent(shortCode)}`,
    { method: 'DELETE' },
  );
}

export function fetchAdminStats(
  authorizedRequest: AuthorizedRequestFn,
  signal?: AbortSignal,
): Promise<AdminDashboardStatsResponse> {
  return authorizedRequest<AdminDashboardStatsResponse>('/api/v1/admin/stats', { signal });
}

export function fetchAdminUrls(
  authorizedRequest: AuthorizedRequestFn,
  params: PageQueryParams = {},
  signal?: AbortSignal,
): Promise<PagedResponse<AdminShortUrlResponse>> {
  return authorizedRequest<PagedResponse<AdminShortUrlResponse>>(
    `/api/v1/admin/urls${buildQueryString(params)}`,
    { signal },
  );
}

export function deleteAdminUrl(
  authorizedRequest: AuthorizedRequestFn,
  shortCode: string,
): Promise<MessageResponse> {
  return authorizedRequest<MessageResponse>(
    `/api/v1/admin/urls/${encodeURIComponent(shortCode)}`,
    { method: 'DELETE' },
  );
}

export function fetchAdminUsers(
  authorizedRequest: AuthorizedRequestFn,
  params: PageQueryParams = {},
  signal?: AbortSignal,
): Promise<PagedResponse<UserSummaryResponse>> {
  return authorizedRequest<PagedResponse<UserSummaryResponse>>(
    `/api/v1/admin/users${buildQueryString(params)}`,
    { signal },
  );
}

export function updateAdminUserRole(
  authorizedRequest: AuthorizedRequestFn,
  userId: number,
  role: Role,
): Promise<UserSummaryResponse> {
  return authorizedRequest<UserSummaryResponse>(`/api/v1/admin/users/${userId}/role`, {
    method: 'PATCH',
    body: { role },
  });
}

export function deleteAdminUser(
  authorizedRequest: AuthorizedRequestFn,
  userId: number,
): Promise<MessageResponse> {
  return authorizedRequest<MessageResponse>(`/api/v1/admin/users/${userId}`, {
    method: 'DELETE',
  });
}
