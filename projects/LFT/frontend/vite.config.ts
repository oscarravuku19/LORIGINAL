/// <reference types="vitest/config" />
import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';

// Dev server proxies keep browser requests same-origin:
//   /api, /actuator -> Java backend   (LFT_DEV_JAVA_TARGET,   default http://localhost:8080)
//   /py             -> Python service (LFT_DEV_PYTHON_TARGET, default http://localhost:8000)
// The Python service only allows CORS from :8080, so the browser must not call it directly.
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'LFT_DEV_');
  const javaTarget = env.LFT_DEV_JAVA_TARGET || 'http://localhost:8080';
  const pythonTarget = env.LFT_DEV_PYTHON_TARGET || 'http://localhost:8000';

  // Report an unreachable backend as 502 (not Vite's default 500) so the UI shows "unreachable".
  const unreachable = (service: string) => (proxy: { on: (ev: 'error', cb: (err: Error, req: unknown, res: unknown) => void) => void }) => {
    proxy.on('error', (_err, _req, res) => {
      const r = res as { headersSent?: boolean; writeHead?: (s: number, h: Record<string, string>) => void; end: (b?: string) => void };
      if (r.writeHead && !r.headersSent) r.writeHead(502, { 'Content-Type': 'application/json' });
      r.end(JSON.stringify({ success: false, message: `${service} is unreachable (dev proxy).`, data: null }));
    });
  };

  return {
    plugins: [react(), tailwindcss()],
    server: {
      port: 5173,
      strictPort: true,
      proxy: {
        '/api': { target: javaTarget, changeOrigin: false, configure: unreachable('Java backend') },
        '/actuator': { target: javaTarget, changeOrigin: false, configure: unreachable('Java backend') },
        '/py': {
          target: pythonTarget,
          changeOrigin: true,
          rewrite: (p) => p.replace(/^\/py/, ''),
          configure: unreachable('Python service'),
        },
      },
    },
    build: {
      sourcemap: false,
      chunkSizeWarningLimit: 900,
    },
    test: {
      environment: 'jsdom',
      globals: false,
      setupFiles: ['./src/test/setup.ts'],
      css: false,
    },
  };
});
