import react from '@vitejs/plugin-react';
import type { Plugin } from 'vite';
import { defineConfig } from 'vitest/config';

const docsIndex = (): Plugin => ({
  name: 'docs-index',
  apply: 'serve',
  configureServer(server) {
    server.middlewares.use((req, _res, next) => {
      const path = req.url?.split('?')[0] ?? '';
      if (path === '/docs' || path === '/docs/' || /^\/docs\/[a-z0-9-]+\/?$/.test(path)) {
        req.url = `${path.endsWith('/') ? path : `${path}/`}index.html`;
      }
      next();
    });
  },
});

export default defineConfig({
  base: './',
  plugins: [react(), docsIndex()],
  server: { port: 5173 },
  build: { target: 'es2022', chunkSizeWarningLimit: 900 },
  test: { environment: 'node', include: ['src/**/*.test.ts', 'scripts/**/*.test.mjs'] },
});
