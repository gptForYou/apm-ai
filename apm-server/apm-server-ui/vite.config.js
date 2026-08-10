import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 3000,
    proxy: {
      '/api': {
        target: 'http://localhost:12800',
        changeOrigin: true
      }
    }
  },
  build: {
    outDir: '../apm-server-core/src/main/resources/static',
    emptyOutDir: true
  }
})
