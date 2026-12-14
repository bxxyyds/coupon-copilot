import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api/coupon': {
        target: 'http://127.0.0.1:8081',
        changeOrigin: true,
      },
      '/api/ai': {
        target: 'http://127.0.0.1:8083',
        changeOrigin: true,
      },
    },
  },
})
