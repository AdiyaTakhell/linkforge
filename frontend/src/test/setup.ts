import '@testing-library/jest-dom/vitest';
import { cleanup } from '@testing-library/react';
import { afterEach } from 'vitest';
import { clearStoredSession } from '../auth/storage';

afterEach(() => {
  cleanup();
  clearStoredSession();
});
