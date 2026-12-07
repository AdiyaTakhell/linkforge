export type Role = 'CLIENT' | 'ADMIN';

export interface AuthResponse {
  token: string;
  tokenType: string;
  email: string;
  role: Role;
}

export interface CurrentUserResponse {
  email: string;
  role: Role;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface RegisterRequest {
  email: string;
  password: string;
}

export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  timestamp?: string;
  validationErrors?: Record<string, string>;
}

export interface ShortUrlResponse {
  shortCode: string;
  originalUrl: string;
  createdAt: string;
  expiresAt: string | null;
  clickCount: number;
}

export interface CreateShortUrlRequest {
  originalUrl: string;
  customCode?: string;
  expiresAt?: string;
}

export interface ClientDashboardStatsResponse {
  totalLinks: number;
  totalClicks: number;
  activeLinks: number;
  expiredLinks: number;
  topLinks: ShortUrlResponse[];
  recentLinks: ShortUrlResponse[];
}

export interface AdminShortUrlResponse {
  id: number;
  shortCode: string;
  originalUrl: string;
  createdAt: string;
  expiresAt: string | null;
  clickCount: number;
  isExpired: boolean;
  userId: number | null;
  userEmail: string | null;
}

export interface UserSummaryResponse {
  id: number;
  email: string;
  role: Role;
  createdAt: string;
  totalLinks: number;
  totalClicks: number;
}

export interface AdminDashboardStatsResponse {
  totalUsers: number;
  clientUsers: number;
  adminUsers: number;
  totalLinks: number;
  userLinks: number;
  anonymousLinks: number;
  totalClicks: number;
  activeLinks: number;
  expiredLinks: number;
  topLinks: AdminShortUrlResponse[];
  recentUsers: UserSummaryResponse[];
}

export interface PagedResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  numberOfElements: number;
  first: boolean;
  last: boolean;
  hasNext: boolean;
  hasPrevious: boolean;
  empty: boolean;
}

export interface MessageResponse {
  message: string;
}

export interface ClickCountResponse {
  shortCode: string;
  clickCount: number;
}
