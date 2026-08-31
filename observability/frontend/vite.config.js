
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
  build: {
    rollupOptions: {
      output: {
        manualChunks: vendorChunk,
      },
    },
  },
  server: {
    host: '127.0.0.1',
    port: 8765,
    strictPort: true,   // 端口被占用时报错，不自增到 3001/3002...
    open: false,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:9090',
        changeOrigin: true,
      },
      '/health': {
        target: 'http://127.0.0.1:9090',
        changeOrigin: true,
      }
    }
  }
})
