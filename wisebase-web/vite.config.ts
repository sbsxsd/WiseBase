import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 本地开发代理：前端统一走 /api 前缀，按路径段分发到三个后端服务，
// 规避浏览器跨域限制；生产环境由 Nginx 承担同样的转发职责。
// - /api/auth/**      → auth 服务   :8081
// - /api/chat/**      → chat 服务   :8083
// - /api/kb|documents|search → kb 服务 :8082
// - /api/teach/**     → teach 服务  :8085
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  server: {
    port: 5173,
    proxy: {
      '/api/auth': 'http://localhost:8081',
      '/api/chat': 'http://localhost:8083',
      '/api/kb': 'http://localhost:8082',
      '/api/documents': 'http://localhost:8082',
      '/api/search': 'http://localhost:8082',
      '/api/teach': 'http://localhost:8085',
      '/api/admin': 'http://localhost:8086'
    }
  }
})
