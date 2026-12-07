export type FieldErrors<TField extends string> = Partial<Record<TField, string>>;

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const MIN_PASSWORD_LENGTH = 8;
const MAX_BCRYPT_BYTES = 72;

export function utf8ByteLength(value: string): number {
  return new TextEncoder().encode(value).length;
}

export function validateLoginForm(
  email: string,
  password: string,
): FieldErrors<'email' | 'password'> {
  const errors: FieldErrors<'email' | 'password'> = {};

  if (!email.trim()) {
    errors.email = 'Email must not be blank';
  }

  if (!password || !password.trim()) {
    errors.password = 'Password must not be blank';
  } else if (utf8ByteLength(password) > MAX_BCRYPT_BYTES) {
    errors.password = 'Password cannot be longer than 72 bytes';
  }

  return errors;
}

export function validateRegisterForm(
  email: string,
  password: string,
  confirmPassword: string,
): FieldErrors<'email' | 'password' | 'confirmPassword'> {
  const errors: FieldErrors<'email' | 'password' | 'confirmPassword'> = {};
  const trimmedEmail = email.trim();

  if (!trimmedEmail) {
    errors.email = 'Email must not be blank';
  } else if (!EMAIL_PATTERN.test(trimmedEmail)) {
    errors.email = 'Email must be a valid email address';
  }

  if (!password || !password.trim()) {
    errors.password = 'Password must not be blank';
  } else if (password.length < MIN_PASSWORD_LENGTH || password.length > MAX_BCRYPT_BYTES) {
    errors.password = 'Password must be between 8 and 72 characters';
  } else if (utf8ByteLength(password) > MAX_BCRYPT_BYTES) {
    errors.password = 'Password cannot exceed 72 UTF-8 bytes';
  }

  if (!confirmPassword) {
    errors.confirmPassword = 'Please confirm your password';
  } else if (password !== confirmPassword) {
    errors.confirmPassword = 'Passwords do not match';
  }

  return errors;
}
