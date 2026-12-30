import react, { reactCompilerPreset } from '@vitejs/plugin-react'
import babel from '@rolldown/plugin-babel'
import { defineConfig, loadEnv } from 'vite'

// https://vite.dev/config/
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  // 开发期默认把 /api 转到本地 Spring Boot，后端路径本身就带 /api，不做重写
  const proxyTarget = env.VITE_API_PROXY_TARGET?.trim() || 'http://localhost:8080'

  return {
    plugins: [react(), babel({ presets: [reactCompilerPreset()] })],
    server: {
      // 开发期不落浏览器磁盘缓存，避免 ERR_CACHE_READ_FAILURE 导致模块加载失败
      headers: {
        'Cache-Control': 'no-store, no-cache, must-revalidate',
        Pragma: 'no-cache',
        Expires: '0',
      },
      // 未配置时仍可用 /api 代理到本地后端联调
      proxy: {
        '/api': {
          target: proxyTarget,
          changeOrigin: true,
        },
        // 头像等上传文件由后端静态供给，开发期一并转过去
        '/upload': {
          target: proxyTarget,
          changeOrigin: true,
        },
      },
    },
  }
})
