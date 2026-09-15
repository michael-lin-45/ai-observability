import { test, expect } from '@playwright/test';

// Observability Vite is :8765. :5173 is bank-ui and will fail these markers.
// ★ 0915 统一口径：OBS_API_BASE_URL **含 /api/v1**（与仓内多数 spec 一致，避免云端分批跑）。
const API = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';

/**
 * ★ 0915：AI 洞察改为**默认关闭**（后端 `obs.ai-insights-enabled` 缺省 false，服务重启后自动关）。
 * 因此「/insight 路由能渲染」这条冒烟必须先**显式打开**开关，跑完再还原成关闭（新缺省）。
 * ⚠️ 本文件因此会改全局运行期开关 ⇒ 与 `e2e-ai-insights-visibility.spec.mjs` 一样，
 *    不能与其它 observability spec 并行（playwright.config.mjs 默认 `workers: 1` 已保证串行）。
 */
async function setAiInsights(request, enabled) {
  const res = await request.patch(`${API}/settings`, { data: { aiInsightsEnabled: enabled } });
  expect(res.ok(), `PATCH /api/v1/settings 失败：${res.status()}`).toBeTruthy();
}

test.describe('v3 remediation E2E', () => {
  test('E2E-001 sidebar session and insight routes render', async ({ page, request }) => {
    test.setTimeout(60000);
    await setAiInsights(request, true);

    await page.goto('/session', { waitUntil: 'domcontentloaded' });
    await expect(page).toHaveURL(/\/session/);
    await expect(page.getByText('会话回放', { exact: true }).first()).toBeVisible({ timeout: 20000 });
    await page.goto('/insight', { waitUntil: 'domcontentloaded' });
    await expect(page).toHaveURL(/\/insight/);
    await expect(page.getByText('AI 洞察', { exact: true }).first()).toBeVisible({ timeout: 20000 });

    // 还原为新缺省（关闭），避免把「洞察已打开」的运行态留给后续 spec 与线上
    await setAiInsights(request, false);
  });

  test('E2E-004 dashboard polling skips /metrics/realtime', async ({ page }) => {
    test.setTimeout(45000);
    const realtimeHits = [];
    const batchHits = [];
    page.on('request', (req) => {
      const url = req.url();
      if (url.includes('/metrics/realtime')) {
        realtimeHits.push(url);
      }
      if (url.includes('/metrics/query/batch') || url.includes('/metrics/batch')) {
        batchHits.push(url);
      }
    });
    await page.goto('/dashboard', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(5000);
    expect(realtimeHits, realtimeHits.join('\n')).toEqual([]);
  });
});
