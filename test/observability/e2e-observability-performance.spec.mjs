import { test, expect } from './legacy.auth.setup.mjs';

/**
 * 性能回归门槛：只验证用户可感知的首个结果，不把开发模式的全量
 * 网络收敛时间当成页面可用时间。阈值留出 Vite 冷启动和共享演示机余量。
 */
const base = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const INTERACTIVE_BUDGET_MS = 5000;

test('指标全景首卡在交互预算内出现', async ({ page }) => {
  const startedAt = Date.now();
  await page.goto(`${base}/catalog`, { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('metric-tile').first()).toBeVisible({ timeout: 30000 });

  const firstTileMs = Date.now() - startedAt;
  expect(firstTileMs).toBeLessThan(INTERACTIVE_BUDGET_MS);
  expect(await page.getByTestId('metric-tile').count()).toBeGreaterThan(0);
});

test('Trace 列表首屏在交互预算内出现且不重复请求', async ({ page }, testInfo) => {
  const startedAt = Date.now();
  const listRequests = [];
  const requestStarts = new Map();
  const timings = [];
  page.on('request', (request) => {
    const url = new URL(request.url());
    requestStarts.set(request, Date.now());
    if (url.pathname === '/api/v1/traces') listRequests.push(request);
  });
  page.on('requestfinished', (request) => {
    const start = requestStarts.get(request);
    timings.push({ path: new URL(request.url()).pathname, startedMs: start - startedAt, durationMs: Date.now() - start });
  });

  await page.goto(`${base}/trace`, { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('trace-open-detail').first()).toBeVisible({ timeout: 30000 });

  const firstRowMs = Date.now() - startedAt;
  await testInfo.attach('trace-first-result-timings', {
    body: JSON.stringify({ firstRowMs, budgetMs: INTERACTIVE_BUDGET_MS, timings }), contentType: 'application/json',
  });
  expect(firstRowMs).toBeLessThan(INTERACTIVE_BUDGET_MS);
  expect(listRequests).toHaveLength(1);
  expect(await page.locator('tbody tr').count()).toBeGreaterThan(0);
});

test('会话回放跳转 Trace 在交互预算内打开详情抽屉', async ({ page }) => {
  const startedAt = Date.now();
  await page.goto(`${base}/session`, { waitUntil: 'domcontentloaded' });
  await page.getByText('查看', { exact: true }).first().waitFor({ state: 'visible', timeout: 30000 });
  await page.getByText('查看', { exact: true }).first().click();

  const traceButton = page.getByText(/查看本轮 Trace|查看完整链路/).first();
  await traceButton.waitFor({ state: 'visible', timeout: 30000 });
  await traceButton.click();
  await page.waitForURL(/\/trace\?traceId=/, { timeout: 30000 });
  await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 30000 });

  const drawerMs = Date.now() - startedAt;
  expect(drawerMs).toBeLessThan(INTERACTIVE_BUDGET_MS);
});
