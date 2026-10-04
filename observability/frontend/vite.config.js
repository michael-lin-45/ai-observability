
import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

function vendorChunk(id) {
  const normalized = id.replace(/\\/g, '/')

  if (/\/node_modules\/(react|react-dom|react-router|react-router-dom|scheduler)\//.test(normalized)) {
    return 'react-vendor'
  }

  if (normalized.includes('/node_modules/zrender/')) return 'charts-renderer'
  if (normalized.includes('/node_modules/echarts-for-react/')
      || normalized.includes('/node_modules/echarts/')) {
    return 'charts-vendor'
  }

  if (normalized.includes('/node_modules/@ant-design/icons')) return 'antd-icons'
  if (normalized.includes('/node_modules/@ant-design/')
      || normalized.includes('/node_modules/@rc-component/')
      || normalized.includes('/node_modules/rc-')) {
    return 'antd-runtime'
  }

  if (normalized.includes('/node_modules/antd/es/')) return 'antd-components'

  return undefined
}

export default defineConfig({
  plugins: [react()],

  /*
   * base 决定静态资源 URL 前缀，必须与部署方式一致：
   *   - 独立域名 / 独立端口（应用跑在根路径）→ 默认 '/'   ← 当前云端方案（obs.<ip>.nip.io）
   *   - 路径前缀部署（nginx location /obs/）→ VITE_BASE=/obs/ npm run build
   * 改 base 无需同步改 router：main.jsx 的 basename 跟随 import.meta.env.BASE_URL，
   * 所以这里改完即自动对齐。
   */
  base: process.env.VITE_BASE || '/',

  build: {
    rollupOptions: {
      output: {
        manualChunks: vendorChunk,
      },
    },
  },
  server: {
    host: '127.0.0.1',
    // 默认仍是 8765/9090。Task6 干净库用 OBS_UI_PORT / OBS_API_PROXY_TARGET 换独立端口，不改默认部署。
    port: Number(process.env.OBS_UI_PORT || 8765),
    strictPort: true,   // 端口被占用时报错，不自增到 3001/3002...
    open: false,
    proxy: {
      '/api': {
        target: process.env.OBS_API_PROXY_TARGET || 'http://127.0.0.1:9090',
        changeOrigin: true,
      },
      '/health': {
        target: process.env.OBS_API_PROXY_TARGET || 'http://127.0.0.1:9090',
        changeOrigin: true,
      }
    }
  }
})
