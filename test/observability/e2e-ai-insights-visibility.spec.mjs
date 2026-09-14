import { test, expect } from '@playwright/test';

/**
 * 「AI 洞察」显隐开关 E2E（系统设置可配置显隐）
 *
 * 设计：docs/specs/observability/design/33-AI洞察显隐开关-开发设计-0914.md
 * 报告：docs/tests/observability/AI洞察显隐开关测试报告-20260914.md
 *
 * 覆盖 4 处收口：① 侧栏菜单项 ② /insight 路由 ③ 大屏「查看智能诊断 →」 ④ 诊断行下钻（同一入口体系）
 *
 * ⚠️ 本用例会改线上运行态设置（后端内存态）。afterAll 一律还原为「显示」，
 *    否则会连带打挂 e2e-observability.spec.mjs（它断言 /insight 显示「AI 洞察」）。
 *
 * ⚠️⚠️ 运行约束：**本 spec 改的是全局运行期开关，不能与其它 observability spec 并行**。
 *    Playwright 默认按文件分 worker（多文件 = 多 worker 并行），并发时会出现
 *    "本 spec 把开关关掉 → 隔壁 spec 断言 /insight 显示 AI 洞察" 的真实互踩（0914 实测踩到）。
 *    两种正确跑法：
 *      ① 单跑本文件（单文件即单 worker）：`node node_modules/@playwright/test/cli.js test test/observability/e2e-ai-insights-visibility.spec.mjs`
 *      ② 全目录跑时强制串行：`... test test/observability --workers=1`
 */

const UI = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const API = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090';

const SWITCH = '[data-testid="settings-ai-insights-switch"]';
const STRIP = '[data-testid="diagnosis-insight-strip"]';
const DEEPLINK = '[data-testid="diagnosis-insight-deeplink"]';

const sidebar = (page) => page.locator('aside').first();
const topbar = (page) => page.locator('.app-topbar').first();

async function getSwitch(request) {
  const res = await request.get(`${API}/api/v1/settings`);
  expect(res.ok()).toBeTruthy();
  const body = await res.json();
  return body.data.aiInsightsEnabled;
}

async function setSwitch(request, enabled) {
  const res = await request.patch(`${API}/api/v1/settings`, { data: { aiInsightsEnabled: enabled } });
  expect(res.ok(), `PATCH /api/v1/settings 失败：${res.status()}`).toBeTruthy();
  const body = await res.json();
  expect(body.data.aiInsightsEnabled, '开关未按预期落定').toBe(enabled);
  return body.data;
}

// fail-closed 还原：无论用例成败，都把开关恢复成「显示」
// afterEach：把 off 窗口压缩到单个用例之内（中途失败也不会把 off 状态留给别的 spec）
test.afterEach(async ({ request }) => {
  await setSwitch(request, true);
});

// afterAll：文件级兜底
test.afterAll(async ({ request }) => {
  await setSwitch(request, true);
});

test.describe('AI 洞察显隐开关（系统设置）', () => {
  // 用例之间有状态顺序依赖（off → on → off → A/B），失败即中断，避免用脏状态得出假结论。
  test.describe.configure({ mode: 'serial' });

  test.beforeEach(async ({ page }) => {
    test.setTimeout(120000);
    page.on('pageerror', (err) => console.error('[pageerror]', err.message));
  });

  test('关闭态：侧栏无菜单项、大屏下钻入口消失、/insight 直链回落总览', async ({ page, request }) => {
    await setSwitch(request, false);

    // ① 侧栏：AI 洞察消失，其它项不受影响
    await page.goto(`${UI}/dashboard`, { waitUntil: 'domcontentloaded', timeout: 90000 });
    await expect(sidebar(page).getByText('系统设置', { exact: true })).toBeVisible({ timeout: 30000 });
    await expect(sidebar(page).getByText('总览大屏', { exact: true })).toBeVisible();
    await expect(sidebar(page).getByText('AI 洞察', { exact: true })).toHaveCount(0);
    await page.screenshot({ path: 'tmp/test/ai-insights-visibility/closed-sidebar.png', fullPage: false });

    // ② 大屏诊断摘要：数据条仍在，但「查看智能诊断 →」下钻入口消失
    await expect(page.locator(STRIP)).toBeVisible({ timeout: 45000 });
    await expect(page.locator(DEEPLINK)).toHaveCount(0);

    // ③ 直链 /insight 被拦回总览大屏
    await page.goto(`${UI}/insight`, { waitUntil: 'domcontentloaded', timeout: 90000 });
    await expect(page).toHaveURL(/\/dashboard$/, { timeout: 45000 });
    // 顶栏标题取自 ROUTE_META['/dashboard'].title（不是侧栏菜单文案「总览大屏」）
    await expect(topbar(page)).toContainText('AI 业务可观测总览', { timeout: 15000 });
  });

  test('开启态（现状）：侧栏有菜单项、大屏入口存在、/insight 正常渲染', async ({ page, request }) => {
    await setSwitch(request, true);

    await page.goto(`${UI}/dashboard`, { waitUntil: 'domcontentloaded', timeout: 90000 });
    await expect(sidebar(page).getByText('AI 洞察', { exact: true })).toBeVisible({ timeout: 30000 });

    // 正向对照：关闭态断言「入口消失」的前提是真有那么一个入口
    await expect(page.locator(STRIP)).toBeVisible({ timeout: 45000 });
    await expect(page.locator(DEEPLINK)).toBeVisible({ timeout: 15000 });
    await page.screenshot({ path: 'tmp/test/ai-insights-visibility/open-dashboard-deeplink.png', fullPage: false });

    // /insight 正常可达
    await page.goto(`${UI}/insight`, { waitUntil: 'domcontentloaded', timeout: 90000 });
    await expect(page).toHaveURL(/\/insight/);
    await expect(topbar(page)).toContainText('AI 洞察', { timeout: 45000 });
  });

  test('设置页开关：真实点击可关可开，侧栏即时生效（无需刷新）', async ({ page, request }) => {
    await setSwitch(request, true);

    await page.goto(`${UI}/settings`, { waitUntil: 'domcontentloaded', timeout: 90000 });
    const sw = page.locator(SWITCH);
    await expect(sw).toHaveAttribute('aria-checked', 'true', { timeout: 30000 });
    await page.screenshot({ path: 'tmp/test/ai-insights-visibility/settings-switch-on.png', fullPage: false });

    // 关闭：开关状态 + 侧栏菜单项**即时**消失（验证事件广播，不需要刷新页面）
    await sw.click();
    await expect(sw).toHaveAttribute('aria-checked', 'false', { timeout: 15000 });
    await expect(sidebar(page).getByText('AI 洞察', { exact: true })).toHaveCount(0);
    await page.screenshot({ path: 'tmp/test/ai-insights-visibility/settings-switch-off.png', fullPage: false });
    expect(await getSwitch(request), '后端应已落定为 false').toBe(false);

    // 重新打开：即时恢复
    await sw.click();
    await expect(sw).toHaveAttribute('aria-checked', 'true', { timeout: 15000 });
    await expect(sidebar(page).getByText('AI 洞察', { exact: true })).toBeVisible();
    expect(await getSwitch(request), '后端应已还原为 true').toBe(true);
  });

  test('诊断行下钻 A/B：开启时可点跳转，关闭时退化为纯展示', async ({ page, request }) => {
    const rows = () => page.locator('[data-testid^="diagnosis-row-"]');
    const row = () => rows().first();

    // A：开启态 —— 行是可点按钮，点击跳到 /insight
    await setSwitch(request, true);
    await page.goto(`${UI}/dashboard`, { waitUntil: 'domcontentloaded', timeout: 90000 });
    await expect(page.locator(STRIP)).toBeVisible({ timeout: 45000 });

    // 6h 窗口可能无超阈值项（诊断为 UNJUDGABLE）⇒ 尝试放宽到 7 天，争取拿到真实诊断行
    if ((await rows().count()) === 0) {
      const sel = page.locator('.app-topbar-select').first();
      if (await sel.count()) {
        try {
          await sel.click();
          await page.getByTitle('最近7天').click({ timeout: 8000 });
          await page.waitForTimeout(4000);
        } catch (err) {
          console.warn('[e2e] 放宽时间范围失败，继续按当前窗口判定：', err.message);
        }
      }
    }

    const total = await rows().count();
    test.skip(total === 0, '当前数据窗口无诊断行（无预警/高危项），行下钻 A/B 由单测 DiagnosisInsightStrip 覆盖');

    await expect(row()).toHaveJSProperty('tagName', 'BUTTON');
    await row().click();
    await expect(page).toHaveURL(/\/insight/, { timeout: 30000 });

    // B：关闭态 —— 行退化为 div，点击不再跳转
    await setSwitch(request, false);
    await page.goto(`${UI}/dashboard`, { waitUntil: 'domcontentloaded', timeout: 90000 });
    await expect(page.locator(STRIP)).toBeVisible({ timeout: 45000 });
    await expect(row()).toHaveJSProperty('tagName', 'DIV');

    await row().click();
    await page.waitForTimeout(1500);
    await expect(page).toHaveURL(/\/dashboard$/, { timeout: 15000 });
  });
});
