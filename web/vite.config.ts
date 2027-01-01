/// <reference types="vitest/config" />
import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

// The backend runs on 8080 (local profile). Proxying /api keeps the browser same-origin, so no CORS is needed.
// Set CENTSIBLE_API_URL to point the proxy at a backend elsewhere.
export default defineConfig(({ mode }) => ({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': { target: loadEnv(mode, '.', 'CENTSIBLE_').CENTSIBLE_API_URL ?? 'http://localhost:8080', changeOrigin: false },
    },
  },
  build: {
    sourcemap: false,
  },
  test: {
    environment: 'node',
    include: ['src/**/*.test.ts'],
  },
}));
