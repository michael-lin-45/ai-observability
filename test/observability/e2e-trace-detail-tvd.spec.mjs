import { test, expect } from './legacy.auth.setup.mjs';
import { findTraceAcrossPages } from './fixtures/trace-page-search.mjs';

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
    // A stale/unknown trace may be represented by a 200 response with an
    // empty tree. It is not valid UI evidence and must not become the fallback.
    if (flat.length === 0) continue;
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

/** 优先无 GRAPH_RUN 的短树，避免全量种子胖树触发 auto-compact。 */
async function pickShortTrace(request) {
  const list = await (await request.get(`${api}/traces?size=50`)).json();
  const items = list?.data?.content || [];
  const walk = (nodes, out) => (nodes || []).forEach((n) => { out.push(n); walk(n.children, out); });
  let best = null;
  for (const item of items) {
    const resp = await (await request.get(`${api}/traces/${item.traceId}`)).json();
    const d = resp?.data;
    if (!d) continue;
    const flat = [];
    walk(d.spanTree || [], flat);
    if (flat.length === 0) continue;
    const hasGraph = flat.some((s) => String(s.spanKind).toUpperCase() === 'GRAPH_RUN');
    const n = flat.length;
    const score = (hasGraph ? 1000 : 0) + n;
    if (!best || score < best.score) best = { traceId: d.traceId, n, hasGraph, score };
  }
  return best;
}

/**
 * 选择一条真实包含 L1-ChatService 及其模型 SYSTEM 输入的近期 CHAT trace。
 * 不使用历史硬编码 TraceID，避免数据保留/重放异常让 UI 契约测试失真。
 */
async function pickChatTraceWithSystemInput(request) {
  const list = await (await request.get(`${api}/traces?size=50`)).json();
  const items = list?.data?.content || [];
  const walk = (nodes, out) => (nodes || []).forEach((node) => {
    out.push(node);
    walk(node.children, out);
  });

  for (const item of items) {
    const response = await request.get(`${api}/traces/${item.traceId}`);
    if (!response.ok()) continue;
    const body = await response.json();
    const detail = body?.data;
    if (!detail) continue;

    const spans = [];
    walk(detail.spanTree || [], spans);
    const chatAgent = spans.find((span) => /L1-ChatService/i.test(String(span.operationName || '')));
    const chatLlm = spans.find((span) =>
      String(span.spanKind || '').toUpperCase() === 'GEN_AI'
      && /ChatService-LLM/i.test(String(span.operationName || ''))
      && /^\[SYSTEM\]/.test(String(span.ioPrompt || ''))
    );
    if (chatAgent && chatLlm) {
      return { traceId: detail.traceId, llmSpanId: chatLlm.spanId };
    }
  }
  return null;
}

/**
 * 按真实 trace 内容选择场景，不依赖已过期的固定 TraceID。
 * 详情接口对不存在的 ID 兼容返回 200 + 空 spanTree，因此空树必须视为
 * “不存在”，否则 UI 会打开一个看似成功但没有任何结构的空抽屉。
 */
async function findTrace(request, predicate, systemKey = null, size = 50, scanAllPages = false, traceId = null) {
  return findTraceAcrossPages({ request, api, predicate, systemKey, size, scanAllPages, traceId });
}

function hasOperation(spans, pattern) {
  return spans.some((span) => pattern.test(String(span.operationName || '')));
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
    const list = await (await request.get(`${api}/traces?size=1`)).json();
    const row = list?.data?.content?.[0];
    if (!row) test.skip(true, '后端无 trace 数据');
    await page.goto(`${base}/trace`, { waitUntil: 'domcontentloaded' });
    const detailBtn = page.getByTestId('trace-open-detail').first();
    await expect(detailBtn).toBeVisible({ timeout: 30000 });
    const clickedId = await detailBtn.getAttribute('data-trace-id');
    expect(clickedId).toBeTruthy();
    await detailBtn.click();
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 15000 });
    await expect(page.getByTestId('tvd-trace-id')).toHaveText(clickedId, { timeout: 15000 });
    // 头部双指标 + 状态 chip
    await expect(page.getByText('E2E 总耗时')).toBeVisible();
    await expect(page.getByText('E2E 首响')).toBeVisible();
    // 参数取值：E2E 首响 = 接口 ttftMs；E2E 总耗时 = 接口 totalDurationMs
    const rowDetail = await (await request.get(`${api}/traces/${clickedId}`)).json();
    const d = rowDetail?.data || {};
    // E2E 首响与模型 TTFT 不可互相代填；缺证据必须保持未知。
    const ttft = d.e2eFirstMs;
    const dur = d.totalDurationMs ?? d.durationMs;
    if (ttft != null) {
      const expected = ttft >= 1000 ? `${(ttft / 1000).toFixed(2)}s` : `${Math.round(ttft)}ms`;
      await expect(page.getByTestId('tvd-stat-e2e')).toContainText(expected, { timeout: 10000 });
    } else {
      await expect(page.getByTestId('tvd-stat-e2e')).toContainText('—');
    }
    if (dur != null) {
      const expectedTotal = dur >= 1000 ? `${(dur / 1000).toFixed(2)}s` : `${Math.round(dur)}ms`;
      await expect(page.getByTestId('tvd-stat-total')).toContainText(expectedTotal, { timeout: 10000 });
    }
    // 深链写入
    await expect.poll(() => page.evaluate(() => window.location.hash))
      .toContain('trace=' + clickedId);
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
    if (picked.graphDefinition) {
      await expect(page.getByTestId('tvd-gsvg')).toBeVisible();
    } else {
      await expect(page.getByTestId('tvd-collected-title')).toHaveText('已采集调用');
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
    await expect(page.locator('aside, [role="complementary"]').first()).toBeVisible();
    // 侧栏海军蓝渐变（#16305a → #122449）
    const siderBg = await page.evaluate(() => {
      // AppLayout exposes the fixed sidebar as the complementary landmark;
      // depending on the Ant Design wrapper version, the implementation class
      // is not guaranteed to be `.ant-layout-sider` in the rendered DOM.
      const el = document.querySelector('aside, [role="complementary"]');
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
    // 条件边不再画已触发/未触发
    expect(body).not.toMatch(/已触发|未触发/);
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

  test('E2E-091 抽屉默认仅业务步骤；短树无 compact，胖树允许溢出 compact', async ({ page, request }) => {
    test.setTimeout(120000);
    const short = await pickShortTrace(request);
    if (!short) test.skip(true, '后端无 trace 数据');
    await page.goto(`${base}/trace#trace=${short.traceId}`, { waitUntil: 'domcontentloaded' });
    const drawer = page.getByTestId('trace-drawer');
    await expect(drawer).toBeVisible({ timeout: 20000 });
    await expect(page.getByTestId('tvd-wfview')).toBeVisible({ timeout: 15000 });
    const biz = page.getByTestId('tvd-bizfilter');
    await expect(biz).toBeVisible();
    await expect(biz).toHaveText('显示全部');
    await expect(biz).toHaveAttribute('aria-pressed', 'true');
    if (!short.hasGraph && short.n <= 10) {
      await expect.poll(async () => (await drawer.getAttribute('class')) || '').not.toMatch(/\bcompact\b/);
    }
  });

  test('E2E-092 transfer 运行视图仅一个菱形', async ({ page, request }) => {
    test.setTimeout(120000);
    const pickedTransfer = await findTrace(request, (_detail, spans) =>
      hasOperation(spans, /TransferGraph/i) && hasOperation(spans, /L0-DomainRouter/i),
    process.env.OBS_E2E_GRAPH_SYSTEM_KEY);
    if (!pickedTransfer) test.skip(true, '近期无带 TransferGraph 的 transfer trace');
    const id = pickedTransfer.detail.traceId;
    await page.goto(`${base}/trace#trace=${id}&view=graph`, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 20000 });
    await expect(page.getByTestId('tvd-gsvg')).toBeVisible({ timeout: 15000 });
    await expect(page.locator('#tvd-gsvg [data-kind="router"]')).toHaveCount(1, { timeout: 10000 });
    await page.getByTestId('tvd-tabwf').click();
    const rows = await page.locator('.tvd-row').allTextContents();
    const joined = rows.join('\n');
    expect(joined).toMatch(/L0-DomainRouter|agent\.router L0/);
  });

  test('E2E-093 chat Inspector 空态不含治理开关关闭', async ({ page, request }) => {
    test.setTimeout(120000);
    const pickedChat = await findTrace(request, (_detail, spans) =>
      hasOperation(spans, /L0-DomainRouter/i) && hasOperation(spans, /L1-ChatService/i));
    if (!pickedChat) test.skip(true, '近期无带 L1-ChatService 的 CHAT trace');
    const id = pickedChat.detail.traceId;
    await page.goto(`${base}/trace#trace=${id}&view=wf&sel=`, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 20000 });
    const rows = await page.locator('.tvd-row').allTextContents();
    expect(rows.join('\n')).toMatch(/L0-DomainRouter|L1-ContextRouter|L1-SubGraphRouter|agent\.router/);
    const llmRow = page.locator('.tvd-row').filter({ hasText: /L1:qwen|qwen3/ }).first();
    if (await llmRow.count()) {
      await llmRow.click();
      const empty = page.getByTestId('tvd-dbody');
      await expect(empty).toBeVisible();
      const text = await empty.textContent();
      expect(text || '').not.toContain('治理开关关闭');
    }
  });

  test('E2E-094 旧 keep-open 转账 flatten 后 L0/L1/Graph 并列且默认无慢徽标', async ({ page, request }) => {
    test.setTimeout(120000);
    // Small histories scan all authorized pages. Restored high-volume copies use
    // an exact candidate selected by owned read-only SQL; the API still verifies
    // that trace under the same granted systemKey. No recent-window false negative.
    const selectedTraceId = process.env.OBS_E2E_LEGACY_TRACE_ID || null;
    const selectedSystemKey = process.env.OBS_E2E_GRAPH_SYSTEM_KEY || null;
    if (selectedTraceId && !selectedSystemKey) {
      throw new Error('A preselected legacy trace requires OBS_E2E_GRAPH_SYSTEM_KEY');
    }
    const pickedLegacy = await findTrace(request, (_detail, spans) => {
      const l0 = spans.find((span) => /L0-DomainRouter/i.test(String(span.operationName || '')));
      const l1 = spans.find((span) => /L1-SubGraphRouter/i.test(String(span.operationName || '')));
      const graph = spans.find((span) => /TransferGraph/i.test(String(span.operationName || '')));
      const parentById = new Map(spans.map((span) => [span.spanId, span.parentSpanId]));
      if (!l0 || !l1 || !graph || !spans.every((span) => Number(span.durationMs ?? 0) < 2000)) return false;
      let parent = graph.parentSpanId;
      while (parent) {
        if (parent === l0.spanId) return true;
        parent = parentById.get(parent);
      }
      return false;
    }, selectedSystemKey, 100, true, selectedTraceId);
    if (!pickedLegacy && selectedTraceId) {
      throw new Error('The preselected real legacy trace is not readable or no longer satisfies the E2E-094 predicate');
    }
    if (!pickedLegacy) test.skip(true, '授权系统全历史无符合L0/L1/TransferGraph且无慢徽标条件的真实Trace');
    const id = pickedLegacy.detail.traceId;
    await page.goto(`${base}/trace#trace=${id}`, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 20000 });
    // The drawer shell becomes visible before the asynchronous detail payload
    // has rendered. Wait for the three contract rows instead of sampling the
    // DOM during that intermediate loading state.
    await expect(page.locator('.tvd-row').filter({ hasText: 'L0-DomainRouter' }).first())
      .toBeVisible({ timeout: 15000 });
    await expect(page.locator('.tvd-row').filter({ hasText: 'L1-SubGraphRouter' }).first())
      .toBeVisible({ timeout: 15000 });
    await expect(page.locator('.tvd-row').filter({ hasText: 'TransferGraph' }).first())
      .toBeVisible({ timeout: 15000 });
    const pads = await page.evaluate(() => {
      const visible = [...document.querySelectorAll('.tvd-row')]
        .filter((el) => !el.classList.contains('kind-hidden'))
        .map((el) => ({
          name: el.querySelector('.tvd-name')?.textContent || '',
          pad: parseInt(el.querySelector('.tvd-structure-cell')?.style?.paddingLeft || '0', 10),
        }));
      const padOf = (re) => visible.find((r) => re.test(r.name))?.pad;
      return {
        padL0: padOf(/L0-DomainRouter/),
        padL1: padOf(/L1-SubGraphRouter/),
        padGraph: padOf(/TransferGraph/),
        slowBadge: [...document.querySelectorAll('.tvd-slowb')].length,
      };
    });
    expect(pads.padL0).toBeDefined();
    expect(pads.padL1).toBe(pads.padL0);
    expect(pads.padGraph).toBe(pads.padL0);
    expect(pads.slowBadge).toBe(0);
  });

  test('E2E-095 CHAT LLM 输入含 SYSTEM', async ({ page, request }) => {
    test.setTimeout(120000);
    const pickedChat = await pickChatTraceWithSystemInput(request);
    if (!pickedChat) test.skip(true, '近期无同时包含 L1-ChatService 与 SYSTEM 输入的 CHAT trace');
    await page.goto(`${base}/trace#trace=${pickedChat.traceId}&view=wf`, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 20000 });
    const joined = (await page.locator('.tvd-row').allTextContents()).join('\n');
    expect(joined).toMatch(/L1-ChatService/);
    const llmRow = page.locator(`.tvd-row[data-id="${pickedChat.llmSpanId}"]`);
    await expect(llmRow).toBeVisible({ timeout: 10000 });
    await llmRow.click();
    await page.getByTestId('tvd-dtab-in').click();
    await expect(page.getByTestId('tvd-io-system')).toBeVisible({ timeout: 10000 });
    const sys = await page.getByTestId('tvd-io-system').textContent();
    expect(sys || '').toMatch(/银行助手|领域路由|L0/);
  });

  test('E2E-097 转账定义拓扑单 END、前置 L0/L1、条件边无 ASK_RECEIVER', async ({ page, request }) => {
    test.setTimeout(120000);
    const pickedTransfer = await findTrace(request, (detail, spans) =>
      Boolean(detail.graphDefinition)
      && hasOperation(spans, /TransferGraph/i)
      && hasOperation(spans, /L0-DomainRouter/i),
    process.env.OBS_E2E_GRAPH_SYSTEM_KEY);
    if (!pickedTransfer) test.skip(true, '近期无带图定义的 TransferGraph trace');
    const id = pickedTransfer.detail.traceId;
    await page.goto(`${base}/trace#trace=${id}&view=graph`, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 20000 });
    const svg = page.getByTestId('tvd-gsvg');
    await expect(svg).toBeVisible({ timeout: 15000 });
    await expect(page.getByTestId('tvd-g-end')).toHaveCount(1);
    const text = await svg.textContent();
    expect(text || '').toMatch(/L0-DomainRouter/);
    expect(text || '').toMatch(/L1-/);
    expect(text || '').not.toContain('ASK_RECEIVER');
    expect(text || '').not.toMatch(/已触发|未触发/);
    await expect(page.getByTestId('tvd-g-cluster')).toBeVisible();
    await expect(page.getByTestId('tvd-g-cluster')).toContainText(/TransferGraph|图运行/);
  });

  test('E2E-103 图设置会话缓存：展开原子默认开、10% 步进、切 TAB 保持', async ({ page, request }) => {
    test.setTimeout(120000);
    await getPicked(request);
    if (!picked) test.skip(true, '后端无 trace 数据');
    await page.goto(`${base}/trace#trace=${picked.traceId}&view=graph`, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 20000 });
    await expect(page.getByTestId('tvd-gsvg')).toBeVisible({ timeout: 15000 });
    // 1)「展开原子步骤」默认 on（P2-1 0910 改）；降级链无该按钮时跳过此项
    const expand = page.getByTestId('tvd-gexpand');
    if (await expand.count()) {
      await expect(expand).toHaveAttribute('aria-pressed', 'true');
      await expect(expand).toHaveClass(/on/);
    }
    // 2) 缩放 10% 步进：fit 初值可能非 100%，以初值 +10%/+20% 断言
    const pct = page.getByTestId('tvd-gzoom-pct');
    await expect(pct).toHaveText(/^\d+%$/);
    const initial = parseInt((await pct.textContent()).replace('%', ''), 10);
    await page.getByTestId('tvd-gzoom-in').click();
    await expect(pct).toHaveText(`${initial + 10}%`);
    await page.getByTestId('tvd-gzoom-in').click();
    await expect(pct).toHaveText(`${initial + 20}%`);
    // 3) 切瀑布 TAB 再回运行视图：GraphRunView 卸载重挂，缩放与开关状态保持
    await page.getByTestId('tvd-tabwf').click();
    await expect(page.getByTestId('tvd-wfview')).toBeVisible();
    await page.getByTestId('tvd-tabgraph').click();
    await expect(page.getByTestId('tvd-gsvg')).toBeVisible({ timeout: 15000 });
    await expect(pct).toHaveText(`${initial + 20}%`);
    if (await expand.count()) {
      await expect(expand).toHaveAttribute('aria-pressed', 'true');
      await expect(expand).toHaveClass(/on/);
    }
  });
});
