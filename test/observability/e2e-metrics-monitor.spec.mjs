import { test, expect, postJson } from './legacy.auth.setup.mjs';

/**
 * E2E-004 指标全景（/catalog）
 *
 * 命名（0915 更名）：菜单/顶栏/页面内标题统一为 4 字「指标全景」，与展示配置页签口径一致；
 * 沿革：「指标实时监控」→（0914）「指标监控」→（0915）「指标全景」；
 * 旧称仅保留在历史文档与测试报告文件名中。
 * 现行合同：版本化目录（当前 96/90，数量随权威字典版本变化）+
 * 展示配置生产视图。
 * 设计：《14-全量播种E2E失败修复-0909.md》
 * 方案：《全量播种E2E失败修复-0909-测试方案.md》
 * 历史 v1.1 78/84 不再作为自动化预期。
 */
const base = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const api = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';

const PAGE_TIMEOUT = 30000;

function unwrapList(body) {
  const data = body?.data;
  if (Array.isArray(data)) return data;
  if (Array.isArray(data?.metrics)) return data.metrics;
  return [];
}

function productionCounts(metrics, hiddenIds) {
  const hidden = new Set(hiddenIds || []);
  let visible = 0;
  let drawer = 0;
  const byDim = {};
  for (const entry of metrics || []) {
    if (!entry || hidden.has(entry.metricId)) continue;
    if (entry.dimension === 'D7') {
      const tier = entry.displayTier;
      if (tier === 'GOVERNANCE_DRAWER') {
        drawer += 1;
        continue;
      }
      if (tier === 'DERIVED_HIDDEN') continue;
      visible += 1;
      byDim.D7 = (byDim.D7 || 0) + 1;
      continue;
    }
    if (entry.implementationPriority === 'LOW') continue;
    visible += 1;
    const dim = entry.dimension || 'other';
    byDim[dim] = (byDim[dim] || 0) + 1;
  }
  return { hit: visible + drawer, visible, drawer, byDim };
}

async function catalogContext(request) {
  const std = await (await request.get(`${api}/metrics/catalog`)).json();
  const all = await (await request.get(`${api}/metrics/catalog?includeLow=true`)).json();
  const d2 = await (await request.get(`${api}/metrics/catalog?dimension=D2`)).json();
  const cfg = await (await request.get(`${api}/display-config`)).json();
  const metrics = unwrapList(all);
  const hidden = cfg?.data?.monitor?.hiddenMetricIds || [];
  const prod = productionCounts(metrics, hidden);
  return {
    standardN: unwrapList(std).length,
    includeLowN: metrics.length,
    d2ApiN: unwrapList(d2).length,
    hidden,
    prod,
    metrics,
  };
}

async function openCatalog(page) {
  await page.goto(`${base}/catalog`, { waitUntil: 'domcontentloaded', timeout: 90000 });
  await expect(page.getByTestId('metrics-monitor-page')).toBeVisible({ timeout: PAGE_TIMEOUT });
  await expect(page.getByTestId('metric-tile').first()).toBeVisible({ timeout: PAGE_TIMEOUT });
}

test.describe('E2E-004 指标全景', () => {
  test('004.1 路由可达 + 菜单入口 + 页面标题', async ({ page }) => {
    await page.goto(`${base}/catalog`, { waitUntil: 'domcontentloaded', timeout: 90000 });
    await expect(page.getByTestId('metrics-monitor-page')).toBeVisible({ timeout: PAGE_TIMEOUT });
    await expect(page.getByText('指标全景', { exact: true }).first()).toBeVisible();
    await expect(page.getByText(/指标全景/).first()).toBeVisible();
    await expect(page.getByText('指标全景', { exact: true }).last()).toBeVisible();
  });

  test('004.2 默认生产视图：查询全部目录，命中数跟 hidden/LOW/治理抽屉', async ({ page, request }) => {
    const ctx = await catalogContext(request);
    await openCatalog(page);
    await expect(page.getByTestId('query-count')).toHaveText(`${ctx.includeLowN}/${ctx.includeLowN}`, { timeout: PAGE_TIMEOUT });
    await expect(page.getByTestId('hit-count')).toHaveText(String(ctx.prod.hit), { timeout: PAGE_TIMEOUT });
    await expect(page.getByText(/生产视图默认隐藏/).first()).toBeVisible();
  });

  test('004.3 维度筛选（D2 运行性能）+ 二级维度 chips', async ({ page, request }) => {
    const ctx = await catalogContext(request);
    await openCatalog(page);
    await page.getByText('D2 运行性能', { exact: true }).first().click();
    await expect(page.getByTestId('hit-count')).toHaveText(String(ctx.prod.byDim.D2 || 0), { timeout: 10000 });
    await expect(page.getByText('端到端体验').first()).toBeVisible();
  });

  test('004.4 搜索：按 ID / 名称 / 口径匹配 + 空态', async ({ page }) => {
    await openCatalog(page);
    const search = page.getByPlaceholder('搜索指标名称 / ID / 口径');
    await search.fill('RUN-004');
    await expect(page.getByTestId('hit-count')).toHaveText('1', { timeout: 10000 });
    await search.fill('不存在的指标xyz');
    await expect(page.getByTestId('hit-count')).toHaveText('0', { timeout: 10000 });
    await expect(page.getByText(/没有命中指标/)).toBeVisible();
  });

  test('004.5 三种排序切换不报错且命中数不变', async ({ page }) => {
    await openCatalog(page);
    const hit = (await page.getByTestId('hit-count').textContent())?.trim();
    expect(Number(hit)).toBeGreaterThan(0);
    for (const label of ['按变化幅度', '按状态', '按二级维度分组']) {
      await page.getByText(label, { exact: true }).click();
      await expect(page.getByTestId('hit-count')).toHaveText(hit, { timeout: 10000 });
    }
  });

  test('004.6 时间范围切换（顶栏统一控件驱动 30m/1h/6h/24h）', async ({ page }) => {
    await openCatalog(page);
    // 2026-09-15 起周期控件统一到顶栏右上角（与总览大屏共用 AppContext.timeRange），
    // 指标全景页不再自建 Segmented；这里改从顶栏下拉切换。
    const cases = [
      ['最近30分钟', '近 30m'],
      ['最近1小时', '近 1h'],
      ['最近6小时', '近 6h'],
      ['最近24小时', '近 24h'],
    ];
    for (const [option, label] of cases) {
      await page.locator('.app-topbar-select:not([data-testid="system-scope-select"])').first().click();
      await page.getByRole('option', { name: option }).click();
      await expect(page.getByText(`批量取数 · ${label}`)).toBeVisible();
    }
  });

  test('004.8 卡片信息完整性 + 004.9 详情下钻', async ({ page }) => {
    await openCatalog(page);
    await page.getByTestId('metric-tile').first().click();
    const modal = page.getByTestId('detail-modal-body');
    await expect(modal).toBeVisible();
    // Labels follow the governed aggregation semantics; they are deliberately
    // not frozen to the old generic "当前值 / 窗口变化" wording.
    await expect(modal.getByText(/^(当前值|窗口合计|窗口峰值|窗口谷值|窗口均值|窗口去重数)$/)).toBeVisible();
    await expect(modal.getByText('窗内趋势', { exact: true })).toBeVisible();
    await expect(modal.getByText('一级维度', { exact: true })).toBeVisible();
    await expect(modal.getByText('二级维度', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: /Close|关闭/ }).click();
  });

  test('004.10 数据诚实性：可见等待/空数据不渲染为正常', async ({ page, request }) => {
    const ctx = await catalogContext(request);
    await openCatalog(page);
    // Wait for the batch response before inspecting labels; otherwise the
    // initial empty render could make the assertion vacuously pass.
    await expect(page.getByText(/刷新于 \d{2}:\d{2}:\d{2}/).first()).toBeVisible({ timeout: PAGE_TIMEOUT });
    const waiting = (ctx.metrics || []).find((entry) =>
      String(entry.status || '').startsWith('WAITING') && !ctx.hidden.includes(entry.metricId)
      && entry.implementationPriority !== 'LOW');
    if (waiting) {
      await page.getByPlaceholder('搜索指标名称 / ID / 口径').fill(waiting.metricId);
      await expect(page.getByTestId('hit-count')).not.toHaveText('0', { timeout: 10000 });
      const tile = page.getByTestId('metric-tile').filter({ hasText: waiting.metricId }).first();
      await expect(tile.getByText(/待评测|需外部输入|待数据源|暂无数据/)).toBeVisible();
      await expect(tile.getByText('正常')).toHaveCount(0);
      return;
    }
    const emptyTile = page.getByTestId('metric-tile').filter({ hasText: /暂无数据|待评测|需外部输入/ }).first();
    // A seeded run may make every visible metric fresh/stale.  In that case
    // there is no empty tile to inspect; the contract is still satisfied as
    // long as the page renders data and does not invent a waiting label.
    if (await emptyTile.count()) {
      await expect(emptyTile).toBeVisible({ timeout: 15000 });
      await expect(emptyTile.getByText('正常')).toHaveCount(0);
    } else {
      await expect(page.getByTestId('metric-tile').first()).toBeVisible({ timeout: 15000 });
      await expect(page.getByTestId('metric-tile').filter({ hasText: /暂无数据|待评测|需外部输入/ })).toHaveCount(0);
    }
  });
});

test.describe('E2E-004.11 catalog 接口契约', () => {
  test('默认仅返回 STANDARD；includeLow=true 返回全量；字段完整', async ({ request }) => {
    const res = await request.get(`${api}/metrics/catalog`);
    expect(res.ok()).toBeTruthy();
    const body = await res.json();
    expect(body.code).toBe(0);
    const list = unwrapList(body);
    const allResponse = await request.get(`${api}/metrics/catalog?includeLow=true`);
    expect(allResponse.ok()).toBeTruthy();
    const allBody = await allResponse.json();
    const allList = unwrapList(allBody);
    const standardCount = allList.filter((entry) => entry.implementationPriority === 'STANDARD').length;
    expect(list.length).toBe(standardCount);
    const first = list[0];
    for (const key of ['metricId', 'displayName', 'dimension', 'subDimension', 'status', 'implementationPriority', 'definition', 'dataSource']) {
      expect(first).toHaveProperty(key);
    }
    expect(list.every((entry) => entry.implementationPriority === 'STANDARD')).toBeTruthy();
    expect(allList.length).toBeGreaterThanOrEqual(list.length);
    const resD2 = await request.get(`${api}/metrics/catalog?dimension=D2`);
    const bodyD2 = await resD2.json();
    // The dimension endpoint keeps the legacy default (STANDARD only), while
    // includeLow=true intentionally exposes LOW entries as well. Compare it
    // with the STANDARD slice rather than the full catalog's D2 count.
    expect(unwrapList(bodyD2).length).toBe(list.filter((entry) => entry.dimension === 'D2').length);
    expect(unwrapList(bodyD2).every((entry) => entry.dimension === 'D2')).toBeTruthy();
  });
});

test.describe('E2E-004.12 外部系统等待契约', () => {
  test('测评与安全围栏未接入时返回 WAITING_EXTERNAL 且不造数', async ({ request }) => {
    const to = new Date();
    const from = new Date(to.getTime() - 5 * 60 * 1000);
    const res = await postJson(request, `${api}/metrics/query/batch`, {
        metricIds: ['QLT-003', 'GOV-001', 'GOV-008'],
        from: from.toISOString(),
        to: to.toISOString(),
        step: '5m',
    });
    expect(res.ok()).toBeTruthy();
    const body = await res.json();
    expect(body.code).toBe(0);
    for (const metricId of ['QLT-003', 'GOV-001', 'GOV-008']) {
      const item = body.data?.[metricId];
      expect(item, metricId).toBeTruthy();
      expect(item.status, metricId).toBe('WAITING_EXTERNAL');
      expect(item.source, metricId).toBe('catalog');
      expect(item.points, metricId).toEqual([]);
      expect(item).not.toHaveProperty('value');
    }
  });
});

test.describe('E2E-004.13 二次整改指标合同', () => {
  test('BUS-008 可查询、RUN-014 总量与 RUN-024 单轮均耗可查询', async ({ request }) => {
    const to = new Date();
    const from = new Date(to.getTime() - 60 * 60 * 1000);
    const query = await postJson(request, `${api}/metrics/query/batch`, {
        metricIds: ['BUS-001', 'BUS-008', 'RUN-014', 'RUN-024', 'REL-005', 'REL-018'],
        from: from.toISOString(),
        to: to.toISOString(),
        step: '5m',
    });
    expect(query.ok()).toBeTruthy();
    const body = await query.json();
    expect(body.data?.['BUS-008']?.status).not.toBe('NOT_IMPLEMENTED');
    expect(body.data?.['BUS-001']?.status).not.toBe('NOT_IMPLEMENTED');
    expect(body.data?.['REL-005']?.status).not.toBe('NOT_IMPLEMENTED');
    expect(body.data?.['RUN-024']?.status).not.toBe('WAITING_SOURCE');

    const catalog = unwrapList(await (await request.get(`${api}/metrics/catalog?includeLow=true`)).json());
    expect(catalog.find((entry) => entry.metricId === 'RUN-014')?.displayName)
      .toBe('周期总Token消耗量');
    expect(catalog.find((entry) => entry.metricId === 'RUN-024')?.displayName)
      .toBe('单轮交互平均总Token');
    expect(catalog.find((entry) => entry.metricId === 'BUS-001')?.displayName)
      .toBe('主动转人工次数');
    expect(catalog.find((entry) => entry.metricId === 'BUS-001')?.definition)
      .toContain('不要求客服系统确认');

    const config = await (await request.get(`${api}/display-config`)).json();
    const diagnosis = config.data?.dashboard?.zones?.find((zone) => zone.id === 'diagnosis');
    expect(diagnosis?.cards || []).toEqual([]);
    const tokenCard = config.data?.dashboard?.zones
      ?.find((zone) => zone.id === 'B')
      ?.cards?.find((card) => card.id === 'b-token');
    expect(tokenCard).toBeTruthy();
    // 展示配置是可编辑的：当前主指标为 RUN-024（单轮均耗），用户也可以
    // 后续改成知识库检索耗时等其它指标。只禁止旧的输入+输出复合表达式，
    // 不把某一次用户选择写死为 E2E 合同。
    expect(String(tokenCard.primary?.expr || '')).not.toBe('RUN-011 + RUN-012');
    if (tokenCard.primary?.expr === 'RUN-024') {
      expect((tokenCard.secondary || []).map((item) => item.expr)).toContain('RUN-014');
    }
    expect(config.data?.monitor?.hiddenMetricIds || [])
      .not.toEqual(expect.arrayContaining(['QLT-023', 'BUS-002', 'BUS-003', 'BUS-008', 'RUN-024']));
  });

  test('REL-001 与 REL-018 有样本时卡片保留值和曲线', async ({ page, request }) => {
    const to = new Date();
    const from = new Date(to.getTime() - 6 * 60 * 60 * 1000);
    const query = await postJson(request, `${api}/metrics/query/batch`, {
        metricIds: ['REL-001', 'REL-018'],
        from: from.toISOString(),
        to: to.toISOString(),
        step: '5m',
    });
    expect(query.ok()).toBeTruthy();
    const body = await query.json();
    for (const metricId of ['REL-001', 'REL-018']) {
      const item = body.data?.[metricId];
      expect(item, metricId).toBeTruthy();
      expect(['FRESH', 'STALE'], metricId).toContain(item.status);
      expect(item.points?.length || 0, metricId).toBeGreaterThan(0);
    }

    await openCatalog(page);
    const search = page.getByPlaceholder('搜索指标名称 / ID / 口径');
    for (const metricId of ['REL-001', 'REL-018']) {
      await search.fill(metricId);
      const tile = page.getByTestId('metric-tile').filter({ hasText: metricId }).first();
      await expect(tile).toBeVisible({ timeout: PAGE_TIMEOUT });
      await expect(tile.getByTestId('metric-value')).not.toHaveText('—', { timeout: PAGE_TIMEOUT });
      await expect(tile.locator('canvas')).toHaveCount(1, { timeout: PAGE_TIMEOUT });
    }
  });
});
