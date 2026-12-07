import { ApiError } from '../api/client';

export interface ParsedAuthError<TField extends string> {
  banner: string | null;
  fieldErrors: Partial<Record<TField, string>>;
}

export function extractAuthError<TField extends string>(
  error: unknown,
  allowedFields: readonly TField[],
): ParsedAuthError<TField> {
  if (error instanceof ApiError) {
    const fieldErrors: Partial<Record<TField, string>> = {};
    for (const field of allowedFields) {
      const msg = error.validationErrors[field];
      if (msg) {
        fieldErrors[field] = msg;
      }
    }

    if (error.status === 429) {
      const waitMsg =
        error.retryAfterSeconds !== undefined
          ? `Too many requests. Please wait ${error.retryAfterSeconds}s and try again.`
          : 'Too many requests. Please wait a moment and try again.';
      return { banner: waitMsg, fieldErrors };
    }

    const hasMappedFieldErrors = Object.keys(fieldErrors).length > 0;
    const banner =
      hasMappedFieldErrors && error.status === 400
        ? 'Please correct the highlighted fields.'
        : error.detail;

    return { banner, fieldErrors };
  }

  if (error instanceof Error) {
    return { banner: error.message, fieldErrors: {} };
  }

  return {
    banner: 'An unexpected error occurred. Please try again.',
    fieldErrors: {},
  };
}
