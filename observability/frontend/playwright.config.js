import { defineConfig } from '@playwright/test';

// Playwright E2E 配置——用于 test/observability/e2e-observability.spec.mjs
// 运行：npx playwright test（从 observability/frontend/ 目录）
export default defineConfig({
  testDir: '../../test/observability',
  testMatch: /.*\.spec\.mjs$/,
  timeout: 30000,
  use: {
    baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765',
    headless: true,
    screenshot: 'only-on-failure',
  },
  projects: [
    { name: 'chromium', use: { browserName: 'chromium' } },
  ],
});
