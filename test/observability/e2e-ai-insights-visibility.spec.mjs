import { test, expect } from './legacy.auth.setup.mjs';

/**
 * 「AI 洞察」显隐开关 E2E（系统设置可配置显隐）
 *
 * 设计：docs/specs/observability/design/33-AI洞察显隐开关-开发设计-0914.md
 * 报告：docs/tests/observability/AI洞察显隐开关测试报告-20260914.md
 *
 * 覆盖 4 处收口：① 侧栏菜单项 ② /insight 路由 ③ 大屏「查看智能诊断 →」 ④ 诊断行下钻（同一入口体系）
 *
 * ⚠️ 本用例会改线上运行态设置（后端内存态）。afterEach/afterAll 一律还原为**关闭**
 *    —— 因为「AI 洞察」自 0915 起**缺省就是关闭**（后端重启后自动关，主人裁决）。
 *    从前还原成「显示」会把洞察打开留在线上，正是「重启后被打开」之外的**第二条**被打开的路径。
 *    `e2e-observability.spec.mjs` 对 /insight 已做正反两态容错，还原成关闭不会打挂它。
 *
 * ⚠️⚠️ 运行约束：**本 spec 改的是全局运行期开关，不能与其它 observability spec 并行**。
 *    Playwright 默认按文件分 worker（多文件 = 多 worker 并行），并发时会出现
 *    "本 spec 把开关关掉 → 隔壁 spec 断言 /insight 显示 AI 洞察" 的真实互踩（0914 实测踩到）。
 *    两种正确跑法：
 *      ① 单跑本文件（单文件即单 worker）：`node node_modules/@playwright/test/cli.js test test/observability/e2e-ai-insights-visibility.spec.mjs`
 *      ② 全目录跑时强制串行：`... test test/observability --workers=1`
 */

const UI = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
// ★ 0915 统一口径：OBS_API_BASE_URL **含 /api/v1**（与仓内多数 spec 一致）。
// 从前这里是 `...:9090` 不含后缀、在调用处再拼 `/api/v1`，于是云端要跑多个 spec 时
// 无法用一个变量值同时满足两种口径（7 个含、2 个不含）⇒ 只能分批跑，必踩坑。
const API = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';

const SWITCH = '[data-testid="settings-ai-insights-switch"]';
const STRIP = '[data-testid="diagnosis-insight-strip"]';
const DEEPLINK = '[data-testid="diagnosis-insight-deeplink"]';

const sidebar = (page) => page.locator('aside').first();
const topbar = (page) => page.locator('.app-topbar').first();

async function getSwitch(request) {
  const res = await request.get(`${API}/settings`);
  expect(res.ok()).toBeTruthy();
  const body = await res.json();
  return body.data.aiInsightsEnabled;
}

async function setSwitch(request, enabled) {
  const res = await request.patch(`${API}/settings`, { data: { aiInsightsEnabled: enabled } });
  expect(res.ok(), `PATCH /api/v1/settings 失败：${res.status()}`).toBeTruthy();
  const body = await res.json();
  expect(body.data.aiInsightsEnabled, '开关未按预期落定').toBe(enabled);
  return body.data;
}

// fail-closed 还原：无论用例成败，都把开关恢复成**关闭**（0915 起的新缺省）
// afterEach：把 on 窗口压缩到单个用例之内（中途失败也不会把 on 状态留给别的 spec）
test.afterEach(async ({ request }) => {
  await setSwitch(request, false);
});

// afterAll：文件级兜底
test.afterAll(async ({ legacyAdminRequest: request }) => {
  await setSwitch(request, false);
});

test.describe('AI 洞察显隐开关（系统设置）', () => {
  // 用例之间有状态顺序依赖（off → on → off → A/B），失败即中断，避免用脏状态得出假结论。
  test.describe.configure({ mode: 'serial' });

  test.beforeEach(async ({ page }) => {
    test.setTimeout(120000);
    page.on('pageerror', (err) => console.error('[pageerror]', err.message));
  });

  test('关闭态（★ 也是重启后的缺省态）：侧栏无菜单项、大屏下钻入口消失、/insight 直链回落总览', async ({ page, request }) => {
    // ★ 0915 主人裁决：服务重启后 AI 洞察必须**自动关闭**（缺省 false）。
    //   分工说明（避免断言语义混淆）：
    //     · 「缺省值就是 false」由后端单测 aiInsightsEnabledDefaultsFalseAndRoundTrips /
    //       ymlExplicitTrueEnablesAiInsights 钉住；
    //     · 「重启后确实回落 false」由云端验收（换 jar 后重启、回读 /api/v1/settings）钉住；
    //     · 下面这条断言钉的是**状态卫生**：本 spec 进来时开关就应当是关闭的。
    //       若为 true —— 要么上一轮 E2E 没还原成功（afterAll 失效），要么有人手工打开了。
    //       E2E 不该去重启服务，所以这里不能直接验证"重启后的缺省"。
    expect(await getSwitch(request),
      '进入本 spec 时 AI 洞察应为关闭（缺省态）；为 true 说明 afterEach/afterAll 还原失效').toBe(false);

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

  test('开启态（在设置页打开后）：侧栏有菜单项、大屏入口存在、/insight 正常渲染', async ({ page, request }) => {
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

    /* ★★ 2026-09-18 修正：本条原先在这里**立刻**数行，拿到 0 就 `test.skip`，
       并把理由写成「旧引擎载荷 rows 恒为空 ⇒ 本 E2E 在本产品态下**永久跳过**（不是环境偶发）」。
       实测证明该判据与理由**都是错的**：
         · `DiagnosisInsightStrip` 无自有请求，数据来自父级 `insight` prop；数据未到时
           **外壳照样渲染**（headline 空、rows 空数组）⇒「容器已可见」≠「数据已落定」；
         · 立刻 `rows().count()` 读到的是**加载中的瞬时 0**，而不是「确实没有行」；
         · 现场实测（`tmp/debug/probe-diagnosis-strip.mjs`，开关置 on）：该页**确实渲染 2 行**
           —— `diagnosis-row-RUN-004`（模型 TTFT P99 4816.7ms > 4000ms）、
           `diagnosis-row-AGT-002`（Agent 执行成功率 95% < 97%）。
       ⇒ 根因是**三态违规**（LOADING 被读成 NO_DATA，I-16 家族），后果是
       **一个本可运行的用例被错误判据永久静音，还输出了一条与现场相反的产品结论**。
       修法：① 产品侧补落定挂点 `data-loading`（`insight` 未到 = 1）；
             ② 本处**先等落定再数行**，`skip` 只作为数据态守卫，且理由不再宣称"永久"。 */
    await expect(page.locator(STRIP)).toHaveAttribute('data-loading', '0', { timeout: 45000 });

    const total = await rows().count();
    test.skip(
      total === 0,
      '本次运行落定后诊断行数仍为 0 ⇒ 跳过（**数据态**，不是「本产品态永久跳过」）：' +
        '`insight.rows` 为空只说明这一窗没有超阈值的受治理项，' +
        '或该 zone 在显示配置里被隐藏 —— 两者都随数据/配置变化，可再跑。' +
        '若长期为 0，应先查 `/api/v1/ai/insights/v2/*` 是否返回了超阈值行，' +
        '再决定是否重指向受治理路径（等价门控契约另有覆盖：单测 ' +
        '`DiagnosisInsightStrip.test.jsx`（夹具驱动）；受治理路径的行内下钻与处置动作 → ' +
        'E2E `e2e-ai-insights-p3-audit.spec.mjs`）。',
    );

    await expect(row()).toHaveJSProperty('tagName', 'BUTTON');
    await row().click();
    await expect(page).toHaveURL(/\/insight/, { timeout: 30000 });

    // B：关闭态 —— 行退化为 div，点击不再跳转
    await setSwitch(request, false);
    await page.goto(`${UI}/dashboard`, { waitUntil: 'domcontentloaded', timeout: 90000 });
    await expect(page.locator(STRIP)).toBeVisible({ timeout: 45000 });
    await expect(page.locator(STRIP)).toHaveAttribute('data-loading', '0', { timeout: 45000 });
    await expect(row()).toHaveJSProperty('tagName', 'DIV');

    await row().click();
    await page.waitForTimeout(1500);
    await expect(page).toHaveURL(/\/dashboard$/, { timeout: 15000 });
  });
});
