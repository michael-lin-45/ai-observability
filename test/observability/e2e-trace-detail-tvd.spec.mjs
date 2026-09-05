import { test, expect } from '@playwright/test';

/**
 * E2E — Trace 详情 TVD v2.0 抽屉（方案B 金融风）
 *
 * 用例文档：《AI业务可观测测试用例-Trace详情UI升级-v2.0-0905.md》§9 TC-E2E-080~089
 * UI 规格：《AI业务可观测Trace详情页-UI实现规格-v2.0-0904.md》§10
 * 前置：demo-prom 全栈启动（前端 127.0.0.1:8765、backend 127.0.0.1:9090 健康）。
 */
const base = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const api = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';

/** 取一条含 GRAPH_RUN 的 trace（无则退回第一条），返回 {traceId, graphRunSpanId, nodeSpanId, ttftMs, durMs}。 */
async function pickTrace(request) {
  // 列表按时间倒序且实时注入流量，最新 20 条可能恰好无 Graph Run——扫描窗口放大到 50 条
  const list = await (await request.get(`${api}/traces?size=50`)).json();
  const items = list?.data?.content || [];
  let detail = null;
  // GRAPH_RUN 嵌套在 HTTP 根 span 之下，必须递归展平后判定
  const walk = (nodes, out) => (nodes || []).forEach((n) => { out.push(n); walk(n.children, out); });
  for (const item of items) {
    const resp = await (await request.get(`${api}/traces/${item.traceId}`)).json();
    const d = resp?.data;
    if (!d) continue;
    const flat = [];
    walk(d.spanTree || [], flat);
    if (flat.some((s) => String(s.spanKind).toUpperCase() === 'GRAPH_RUN')) {
      detail = d;
      break;
    }
    if (!detail) detail = d;
  }
  if (!detail) return null;
  const flat = [];
  walk(detail.spanTree || [], flat);
  const runSpan = flat.find((s) => String(s.spanKind).toUpperCase() === 'GRAPH_RUN');
  const nodeSpan = flat.find((s) => String(s.spanKind).toUpperCase() === 'GRAPH_NODE');
  return {
    traceId: detail.traceId,
    graphDefinition: detail.graphDefinition || null,
    ttftMs: detail.e2eFirstMs ?? detail.ttftMs ?? detail.ttft,
    durMs: detail.totalDurationMs ?? detail.durationMs,
    graphRunSpanId: runSpan ? runSpan.spanId : null,
    graphTitle: runSpan
      ? (runSpan.graphId || String(runSpan.operationName || '').replace(/^agent\.graph\.run\s*/i, ''))
      : null,
    nodeSpanId: nodeSpan ? nodeSpan.spanId : null,
    nodeTitle: nodeSpan ? (nodeSpan.nodeId || nodeSpan.operationName) : null,
  };
}

test.describe('E2E Trace 详情 TVD 抽屉', () => {
  let picked;
  let picking;

  /** 用例内惰性求值（beforeAll 的 request fixture 与 test 级行为存在差异，缓存保证只扫一次）。 */
  async function getPicked(request) {
    if (!picking) picking = pickTrace(request);
    picked = await picking;
    return picked;
  }

  test('080 列表 → 查看详情按钮打开抽屉（按钮点击正确性 + 参数取值）', async ({ page, request }) => {
    test.setTimeout(120000);
    // 以列表首行为断言基准（按钮打开的就是首行）
    const list = await (await request.get(`${api}/traces?size=1`)).json();
    const row = list?.data?.content?.[0];
    if (!row) test.skip(true, '后端无 trace 数据');
    await page.goto(`${base}/trace`, { waitUntil: 'domcontentloaded' });
    // 列表行存在 → 点击「查看」
    const detailBtn = page.getByText('查看', { exact: true }).first();
    await expect(detailBtn).toBeVisible({ timeout: 30000 });
    await detailBtn.click();
    // 抽屉打开：头部骨架
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 15000 });
    // 打开的是所点行对应的 trace
    await expect(page.getByTestId('tvd-trace-id')).toHaveText(row.traceId, { timeout: 15000 });
    // 头部双指标 + 状态 chip
    await expect(page.getByText('E2E 总耗时')).toBeVisible();
    await expect(page.getByText('E2E 首响')).toBeVisible();
    // 参数取值：E2E 首响 = 接口 ttftMs；E2E 总耗时 = 接口 totalDurationMs
    const rowDetail = await (await request.get(`${api}/traces/${row.traceId}`)).json();
    const d = rowDetail?.data || {};
    // E2E 首响 = RUN-003 口径（后端 e2eFirstMs）；旧后端回退 ttftMs
    const ttft = d.e2eFirstMs ?? d.ttftMs ?? d.ttft;
    const dur = d.totalDurationMs ?? d.durationMs;
    if (ttft != null) {
      const expected = ttft >= 1000 ? `${(ttft / 1000).toFixed(2)}s` : `${Math.round(ttft)}ms`;
      await expect(page.getByTestId('tvd-stat-e2e')).toContainText(expected, { timeout: 10000 });
    }
    if (dur != null) {
      const expectedTotal = dur >= 1000 ? `${(dur / 1000).toFixed(2)}s` : `${Math.round(dur)}ms`;
      await expect(page.getByTestId('tvd-stat-total')).toContainText(expectedTotal, { timeout: 10000 });
    }
    // 深链写入
    await expect.poll(() => page.evaluate(() => window.location.hash))
      .toContain('trace=' + row.traceId);
  });

  test('081 双视图切换 + 菜单 + ESC 分层 + 关闭按钮（按钮点击正确性）', async ({ page, request }) => {
    test.setTimeout(120000);
    await getPicked(request);
    if (!picked) test.skip(true, '后端无 trace 数据');
    // 经深链打开 picked trace 的抽屉（等价于列表行点击后的状态）
    await page.goto(`${base}/trace#trace=${picked.traceId}`, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 20000 });
    await expect(page.getByTestId('tvd-trace-id')).toHaveText(picked.traceId, { timeout: 15000 });

    // 视图 Tab 互斥
    await page.getByTestId('tvd-tabgraph').click();
    await expect(page.getByTestId('tvd-tabgraph')).toHaveAttribute('aria-selected', 'true');
    if (picked.graphRunSpanId) {
      await expect(page.getByTestId('tvd-gsvg')).toBeVisible();
    } else {
      await expect(page.getByTestId('tvd-graph-empty')).toBeVisible();
    }
    await page.getByTestId('tvd-tabwf').click();
    await expect(page.getByTestId('tvd-tabwf')).toHaveAttribute('aria-selected', 'true');
    await expect(page.getByTestId('tvd-wfview')).toBeVisible();

    // 对象筛选菜单开合
    await page.getByTestId('tvd-object-menu-button').click();
    await expect(page.locator('#tvd-object-menu')).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(page.locator('#tvd-object-menu')).toBeHidden();

    // 显示模式菜单 → 精简布局
    await page.getByTestId('tvd-display-menu-button').click();
    await expect(page.locator('#tvd-display-menu')).toBeVisible();
    await page.getByText('标准视图：结构树+瀑布图+Span详情', { exact: false }).click();
    await expect(page.locator('#tvd-display-menu')).toBeVisible();

    // 行点击 → Inspector 更新（单一详情入口）
    if (picked.nodeSpanId) {
      await page.locator(`.tvd-row[data-id="${picked.nodeSpanId}"]`).click();
      await expect(page.getByTestId('tvd-dtitle')).toContainText(picked.nodeTitle, { timeout: 10000 });
    }

    // 关闭按钮 → 返回列表（抽屉消失，hash 清空）
    await page.getByTestId('tvd-close').click();
    await expect(page.getByTestId('trace-drawer')).toHaveCount(0);
    await expect.poll(() => page.evaluate(() => window.location.hash)).toBe('');
  });

  test('083 深链直达：新页签 #trace=&view=graph&sel= 落地对应视图与选中', async ({ page, request }) => {
    test.setTimeout(120000);
    await getPicked(request);
    if (!picked || !picked.graphRunSpanId || !picked.nodeSpanId) {
      test.skip(true, '后端无含 GRAPH_RUN 的 trace');
    }
    const hash = `#trace=${picked.traceId}&view=graph&sel=${picked.nodeSpanId}`;
    await page.goto(`${base}/trace${hash}`, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 20000 });
    // 直达运行视图
    await expect(page.getByTestId('tvd-tabgraph')).toHaveAttribute('aria-selected', 'true', { timeout: 10000 });
    await expect(page.getByTestId('tvd-gsvg')).toBeVisible();
    // sel 定位：Inspector 标题为该节点
    await expect(page.getByTestId('tvd-dtitle')).toContainText(picked.nodeTitle, { timeout: 10000 });
  });

  test('082 页面跳转：深链选中后浏览器后退恢复上一状态', async ({ page, request }) => {
    test.setTimeout(120000);
    await getPicked(request);
    if (!picked || !picked.graphRunSpanId || !picked.nodeSpanId) {
      test.skip(true, '后端无含 GRAPH_RUN 的 trace');
    }
    await page.goto(`${base}/trace#trace=${picked.traceId}&view=wf&sel=${picked.graphRunSpanId}`, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 20000 });
    await expect(page.getByTestId('tvd-dtitle')).toContainText(picked.graphTitle, { timeout: 10000 });

    // 用户点击节点（pushState）→ 后退恢复 GRAPH_RUN 选中
    await page.locator(`.tvd-row[data-id="${picked.nodeSpanId}"]`).click();
    await expect(page.getByTestId('tvd-dtitle')).toContainText(picked.nodeTitle, { timeout: 10000 });
    await page.goBack();
    await expect(page.getByTestId('tvd-dtitle')).toContainText(picked.graphTitle, { timeout: 10000 });
  });

  test('086 壳层海军蓝换肤：侧栏渐变 + 顶栏渐变金线', async ({ page }) => {
    test.setTimeout(120000);
    await page.goto(`${base}/dashboard`, { waitUntil: 'domcontentloaded' });
    // 侧栏海军蓝渐变（#16305a → #122449）
    const siderBg = await page.evaluate(() => {
      const el = document.querySelector('.ant-layout-sider');
      return el ? getComputedStyle(el).backgroundImage || getComputedStyle(el).background : '';
    });
    expect(siderBg).toContain('rgb(22, 48, 90)');
    expect(siderBg).toContain('rgb(18, 36, 73)');
    // 顶栏海军蓝渐变
    const topbarBg = await page.evaluate(() => {
      const el = document.querySelector('.app-topbar');
      return el ? getComputedStyle(el).backgroundImage : '';
    });
    expect(topbarBg).toContain('rgb(28, 61, 110)');
    // 顶栏金色装饰线（::before 高 2px）
    const hasGoldLine = await page.evaluate(() => {
      const el = document.querySelector('.app-topbar');
      if (!el) return false;
      const st = getComputedStyle(el, '::before');
      return st.content !== 'none' && st.height === '2px' && st.backgroundImage.includes('rgb(184, 134, 11)');
    });
    expect(hasGoldLine).toBe(true);
  });

  test('087 控制台无新增 error（抽屉全交互流程）', async ({ page, request }) => {
    test.setTimeout(120000);
    await getPicked(request);
    if (!picked) test.skip(true, '后端无 trace 数据');
    const errors = [];
    page.on('console', (msg) => { if (msg.type() === 'error') errors.push(msg.text()); });
    page.on('pageerror', (err) => errors.push(`pageerror: ${err.message}`));
    await page.goto(`${base}/trace#trace=${picked.traceId}`, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 20000 });
    // 全交互流程：双视图切换 → 行选中 → 五页签 → ESC 分层关闭（全部限时防悬挂）
    await page.getByTestId('tvd-tabgraph').click({ timeout: 5000 });
    await page.getByTestId('tvd-tabwf').click({ timeout: 5000 });
    if (picked.nodeSpanId) {
      await page.locator(`.tvd-row[data-id="${picked.nodeSpanId}"]`).click({ timeout: 5000 }).catch(() => {});
    }
    for (const tab of ['mt', 'at', 'ev', 'in', 'out']) {
      await page.getByTestId(`tvd-dtab-${tab}`).click({ timeout: 3000 }).catch(() => {});
    }
    await page.keyboard.press('Escape').catch(() => {});
    // 允许 3s 余量收集异步 console
    await page.waitForTimeout(3000);
    expect(errors).toEqual([]);
  });

  test('090 P1 定义拓扑：有 graphDefinition 的 trace 渲染未执行节点与条件边标注', async ({ page, request }) => {
    test.setTimeout(120000);
    await getPicked(request);
    if (!picked || !picked.graphDefinition) test.skip(true, '后端无带图定义的 trace');
    await page.goto(`${base}/trace#trace=${picked.traceId}&view=graph`, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 20000 });
    const svg = page.getByTestId('tvd-gsvg');
    await expect(svg).toBeVisible({ timeout: 10000 });
    // 工具条出现「图定义快照」与「展开原子步骤」（P2-1）
    await expect(page.getByText('图定义快照')).toBeVisible();
    await expect(page.getByTestId('tvd-gexpand')).toBeVisible();
    const body = await svg.evaluate((el) => el.textContent);
    // 条件边标注（已触发/未触发至少各一，视 Run 路径而定至少出现一种）
    expect(body).toMatch(/已触发|未触发/);
    // 未执行节点存在（含定义节点数 > occ 数时）
    const unexecuted = await svg.locator('[data-unexecuted]').count();
    const executedCount = await svg.locator('.g-node:not([data-unexecuted])').count();
    expect(executedCount).toBeGreaterThan(0);
    if (unexecuted > 0) {
      // 点击未执行节点不伪造选中（dtitle 不变）
      const before = await page.getByTestId('tvd-dtitle').textContent();
      await svg.locator('[data-unexecuted]').first().click();
      expect(await page.getByTestId('tvd-dtitle').textContent()).toBe(before);
    }
  });

  test('088 窄屏（1024px）无横向溢出', async ({ page, request }) => {
    test.setTimeout(120000);
    await getPicked(request);
    if (!picked) test.skip(true, '后端无 trace 数据');
    await page.setViewportSize({ width: 1024, height: 800 });
    await page.goto(`${base}/trace#trace=${picked.traceId}`, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 20000 });
    const widths = await page.evaluate(() => ({
      scrollWidth: document.documentElement.scrollWidth,
      innerWidth: window.innerWidth,
    }));
    expect(widths.scrollWidth).toBeLessThanOrEqual(widths.innerWidth);
  });
});
