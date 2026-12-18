import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

// The dashboard calls the API on its own origin (/api/v1). In development Vite forwards /api to the
// backend on port 8000, so the browser's httpOnly refresh cookie stays same-origin (SameSite=Strict).
const backend = process.env.ORBIT_BACKEND ?? 'http://127.0.0.1:8000'

export default defineConfig({
  plugins: [react()],
  server: { port: 5173, strictPort: true, proxy: { '/api': backend } },
  preview: { port: 4173, strictPort: true, proxy: { '/api': backend } },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    css: false,
  },
})
