import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// The built dashboard is served by the NestJS API (api/public), so it shares the API's origin.
export default defineConfig({
  plugins: [react()],
  build: { outDir: '../api/public', emptyOutDir: true },
  server: { proxy: { '/api': 'http://localhost:3000' } },
})
