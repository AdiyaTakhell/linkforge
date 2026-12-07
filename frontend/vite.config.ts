import { loadEnv, type ProxyOptions } from 'vite';
import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';

function createBackendProxy(target: string): ProxyOptions {
  return {
    target,
    changeOrigin: true,
    configure: (proxy) => {
      proxy.on('proxyReq', (proxyReq) => {
        // Strip browser Origin on dev-proxied requests so prod CORS doesn't reject localhost:5173.
        proxyReq.removeHeader('origin');
      });
    },
  };
}

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, '.', '');
  const proxyTarget = env.VITE_DEV_PROXY_TARGET || 'http://localhost:8080';
  const backendProxy = createBackendProxy(proxyTarget);

  return {
    plugins: [react()],
    server: {
      port: 5173,
      proxy: {
        '/api': backendProxy,
        '/actuator': backendProxy,
      },
    },
    test: {
      environment: 'jsdom',
      globals: true,
      setupFiles: './src/test/setup.ts',
      clearMocks: true,
    },
  };
});
