import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';

// jsdom 测试环境 + jest-dom；版本与项目的 Vite 5 工具链保持一致。
export default defineConfig({
  plugins: [react()],
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: ['./src/test/setup.js'],
    css: false,
    // Windows + jsdom + React 18 在 ARIA 角色/事件触发路径上比 Linux CI 慢；
    // 把单测 timeout 从默认 5s 提到 15s，避免误报超时，同时仍能捕获死循环。
    testTimeout: 15000,
    include: [
      'src/**/*.test.{js,jsx,ts,tsx}',
      'src/**/__tests__/*.{test,spec}.{js,jsx,ts,tsx}',
    ],
  },
});
