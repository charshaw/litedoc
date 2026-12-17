import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  base: '/sd/',
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      '/sd/api': 'http://127.0.0.1:8080',
      '/sd/git': 'http://127.0.0.1:8080',
    },
  },
  build: {
    outDir: 'dist',
    emptyOutDir: true,
  },
})

