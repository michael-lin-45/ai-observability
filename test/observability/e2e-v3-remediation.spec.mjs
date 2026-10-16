import { test, expect } from './legacy.auth.setup.mjs';

// Observability Vite is :8765. :5173 is bank-ui and will fail these markers.
//
// ★★ 0915：本 spec 从前用 `page.goto('/session')` 这类**以 `/` 开头的路径**。
//    在 baseURL 不带路径时（本地 8765）没问题；但一放到**子路径部署**下
//    （云端 OBS_UI_BASE_URL=https://<cloud-demo-host>/obs），Playwright 按 URL 规则解析
//    `new URL('/session', '.../obs')` ⇒ **`/obs` 被吃掉**，实际请求的是
//    https://<cloud-demo-host>/session，页面根本渲染不出来。
//    而当时的断言 `toHaveURL(/\/session/)` 只查 pathname 含 `/session` ⇒ **假通过**；
//    E2E-004 更是「页面没渲染 ⇒ 自然没请求」的**真空通过**（恒真断言）。
//    ⇒ 一律**显式拼 UI 前缀**，并把 URL 断言加强为「必须带着部署前缀」。
const UI = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
// ★ 0915 统一口径：OBS_API_BASE_URL **含 /api/v1**（与仓内多数 spec 一致，避免云端分批跑）。
const API = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';

/** 把 URL 前缀转成正则字面量，用于断言「URL 确实带着这个前缀」。 */
const esc = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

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

    await page.goto(`${UI}/session`, { waitUntil: 'domcontentloaded' });
    // 必须带着部署前缀（子路径部署下 /obs 不能丢）
    await expect(page).toHaveURL(new RegExp(`^${esc(UI)}/session`), { timeout: 20000 });
    await expect(page.getByText('会话回放', { exact: true }).first()).toBeVisible({ timeout: 20000 });

    await page.goto(`${UI}/insight`, { waitUntil: 'domcontentloaded' });
    await expect(page).toHaveURL(new RegExp(`^${esc(UI)}/insight`), { timeout: 20000 });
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
    await page.goto(`${UI}/dashboard`, { waitUntil: 'domcontentloaded' });
    // ★ 先证明「总览大屏真的渲染了」再断言"没发 realtime 请求" ——
    //   否则页面根本没打开时 realtimeHits 恒为空，这条断言恒真、白测。
    await expect(page).toHaveURL(new RegExp(`^${esc(UI)}/dashboard`), { timeout: 20000 });
    await expect(page.getByText('总览大屏', { exact: true }).first()).toBeVisible({ timeout: 20000 });
    await page.waitForTimeout(5000);
    expect(realtimeHits, realtimeHits.join('\n')).toEqual([]);
  });
});
