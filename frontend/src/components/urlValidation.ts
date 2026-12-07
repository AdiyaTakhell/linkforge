export type CreateUrlField = 'originalUrl' | 'customCode' | 'expiresAt';
export type CreateUrlFieldErrors = Partial<Record<CreateUrlField, string>>;

const CUSTOM_CODE_REGEX = /^[a-zA-Z0-9_-]*$/;
const RESERVED_SHORT_CODES = new Set([
  'api',
  'auth',
  'login',
  'register',
  'logout',
  'dashboard',
  'admin',
  'client',
  'public',
  'urls',
  'actuator',
  'health',
  'info',
  'metrics',
  'swagger-ui',
  'v3',
  'error',
  'favicon',
  'robots',
  'assets',
]);

export interface ValidateCreateUrlOptions {
  originalUrl: string;
  customCode: string;
  expiresAtLocal: string;
  maxTtlHours?: number;
}

/**
 * Validates short URL creation inputs against the backend DTO and expiration constraints.
 */
export function validateCreateShortUrlForm({
  originalUrl,
  customCode,
  expiresAtLocal,
  maxTtlHours,
}: ValidateCreateUrlOptions): CreateUrlFieldErrors {
  const errors: CreateUrlFieldErrors = {};
  const trimmedUrl = originalUrl.trim();

  if (!trimmedUrl) {
    errors.originalUrl = 'Original URL must not be blank';
  } else if (trimmedUrl.length > 2048) {
    errors.originalUrl = 'Original URL cannot exceed 2048 characters';
  } else {
    try {
      const parsed = new URL(trimmedUrl);
      if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
        errors.originalUrl = 'Original URL must use http or https protocol';
      }
    } catch {
      errors.originalUrl = 'Original URL must be a valid URL';
    }
  }

  const trimmedCode = customCode.trim();
  if (trimmedCode.length > 16) {
    errors.customCode = 'Custom short code cannot exceed 16 characters';
  } else if (trimmedCode && !CUSTOM_CODE_REGEX.test(trimmedCode)) {
    errors.customCode = 'Custom short code must be alphanumeric with optional dashes or underscores';
  } else if (trimmedCode && RESERVED_SHORT_CODES.has(trimmedCode.toLowerCase())) {
    errors.customCode = `Short code '${trimmedCode}' is reserved and cannot be used`;
  }

  if (expiresAtLocal) {
    const parsedTime = Date.parse(expiresAtLocal);
    const now = Date.now();
    if (Number.isNaN(parsedTime) || parsedTime <= now) {
      errors.expiresAt = 'Expiration date must be in the future';
    } else if (
      maxTtlHours !== undefined &&
      parsedTime > now + maxTtlHours * 60 * 60 * 1000
    ) {
      errors.expiresAt = `Anonymous short URLs cannot exceed ${maxTtlHours} hours validity`;
    }
  }

  return errors;
}
