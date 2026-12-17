import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 开发服务器跑在 Vite 自己的端口上，/api 反向代理到后端 8080。
// 浏览器只看到同源的 /api，因此开发时不需要后端额外放行跨域。
export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true
      }
    }
  }
})
