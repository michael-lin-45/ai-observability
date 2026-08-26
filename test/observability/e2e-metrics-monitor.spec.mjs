import { test, expect } from '@playwright/test';

/**
 * E2E-004 指标实时监控页面（/catalog）
 *
 * 规格：《AI业务可观测落地设计规格-v1.1-指标实时监控页面规格-0826.md》§14.4
 * 用例文档：《AI业务可观测测试用例-v1.1-0826.md》§8.1 E2E-004.1 ~ .12
 * 前置：demo-prom 全栈启动（start-observability-stack.ps1 -Component all），
 *       前端 127.0.0.1:8765、backend 127.0.0.1:9090 健康。
 */
const base = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const api = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';

test.describe('E2E-004 指标实时监控', () => {
  test('004.1 路由可达 + 菜单入口 + 页面标题', async ({ page }) => {
    await page.goto(`${base}/catalog`);
    // 页面主体渲染
    await expect(page.getByTestId('metrics-monitor-page')).toBeVisible();
    // 顶部栏标题
    await expect(page.getByText('指标实时监控', { exact: true }).first()).toBeVisible();
    // 实时状态条
    await expect(page.getByText(/实时监控/).first()).toBeVisible();
    // 侧边栏菜单项存在
    await expect(page.getByText('指标实时监控', { exact: true }).last()).toBeVisible();
  });

  test('004.2 默认渲染指标卡片（含 metric_id）', async ({ page }) => {
    await page.goto(`${base}/catalog`);
    // 等待卡片渲染（真实 catalog 有 78 项）
    await expect(page.getByTestId('metric-tile').first()).toBeVisible({ timeout: 15000 });
    // 命中数 = 78（默认视图仅 STANDARD）
    await expect(page.getByTestId('hit-count')).toHaveText('78', { timeout: 15000 });
    // 页脚说明
    await expect(page.getByText(/78 个有效指标/)).toBeVisible();
  });

  test('004.3 维度筛选（D2 运行性能）+ 二级维度 chips', async ({ page }) => {
    await page.goto(`${base}/catalog`);
    await expect(page.getByTestId('metric-tile').first()).toBeVisible({ timeout: 15000 });
    await page.getByTitle('D2 运行性能').click();
    // 78 有效指标中 D2 组 = 15（RUN 17 项 − RUN-015/016 两个灰标）
    await expect(page.getByTestId('hit-count')).toHaveText('15', { timeout: 10000 });
    // 二级维度 chips 出现（D2 组含「端到端体验」等）
    await expect(page.getByRole('button', { name: /端到端体验/ }).first().or(page.getByText('端到端体验').first())).toBeVisible();
  });

  test('004.4 搜索：按 ID / 名称 / 口径匹配 + 空态', async ({ page }) => {
    await page.goto(`${base}/catalog`);
    await expect(page.getByTestId('metric-tile').first()).toBeVisible({ timeout: 15000 });
    const search = page.getByPlaceholder('搜索指标名称 / ID / 口径');
    // 按 metric_id
    await search.fill('RUN-004');
    await expect(page.getByTestId('hit-count')).toHaveText('1', { timeout: 10000 });
    // 无命中 → 空态
    await search.fill('不存在的指标xyz');
    await expect(page.getByTestId('hit-count')).toHaveText('0', { timeout: 10000 });
    await expect(page.getByText(/没有命中指标/)).toBeVisible();
  });

  test('004.5 三种排序切换不报错且命中数不变', async ({ page }) => {
    await page.goto(`${base}/catalog`);
    await expect(page.getByTestId('metric-tile').first()).toBeVisible({ timeout: 15000 });
    for (const label of ['按变化幅度', '按状态', '按二级维度分组']) {
      await page.getByText(label, { exact: true }).click();
      await expect(page.getByTestId('hit-count')).toHaveText('78', { timeout: 10000 });
    }
  });

  test('004.6 时间范围切换（1h/6h/24h）', async ({ page }) => {
    await page.goto(`${base}/catalog`);
    await expect(page.getByTestId('metric-tile').first()).toBeVisible({ timeout: 15000 });
    for (const label of ['近 1h', '近 6h', '近 24h']) {
      await page.getByText(label, { exact: true }).click();
      // 状态条显示「范围 近 Xh」（唯一文本，避免与 Segmented 标签歧义）
      await expect(page.getByText(`范围 ${label}`)).toBeVisible();
    }
  });

  test('004.8 卡片信息完整性 + 004.9 详情下钻', async ({ page }) => {
    await page.goto(`${base}/catalog`);
    await expect(page.getByTestId('metric-tile').first()).toBeVisible({ timeout: 15000 });
    // 点击第一张卡片 → 详情弹窗（DEMO 结构：三块统计 + 信息网格）
    await page.getByTestId('metric-tile').first().click();
    const modal = page.getByTestId('detail-modal-body');
    await expect(modal).toBeVisible();
    await expect(modal.getByText('当前值', { exact: true })).toBeVisible();
    await expect(modal.getByText('环比变化', { exact: true })).toBeVisible();
    await expect(modal.getByText('一级维度', { exact: true })).toBeVisible();
    await expect(modal.getByText('二级维度', { exact: true })).toBeVisible();
    // 关闭
    await page.getByRole('button', { name: 'Close' }).click();
  });

  test('004.10 数据诚实性：待评测指标不渲染为 0 或正常', async ({ page }) => {
    await page.goto(`${base}/catalog`);
    await expect(page.getByTestId('metric-tile').first()).toBeVisible({ timeout: 15000 });
    // 搜索 QLT-003：命中 3 个（QLT-003 及口径引用它的 QLT-025/026）
    await page.getByPlaceholder('搜索指标名称 / ID / 口径').fill('QLT-003');
    await expect(page.getByTestId('hit-count')).toHaveText('3', { timeout: 10000 });
    const tile = page.getByTestId('metric-tile').filter({ hasText: 'QLT-003' }).first();
    await expect(tile.getByText(/待评测|需外部输入/)).toBeVisible();
    // 该卡片不显示「正常」徽标
    await expect(tile.getByText('正常')).toHaveCount(0);
  });
});

test.describe('E2E-004.11 catalog 接口契约', () => {
  test('默认 78 项 STANDARD；include_low=true 返回 84 项；字段完整', async ({ request }) => {
    const res = await request.get(`${api}/metrics/catalog`);
    expect(res.ok()).toBeTruthy();
    const body = await res.json();
    expect(body.code).toBe(0);
    const list = body.data;
    expect(list.length).toBe(78);
    // 字段完整性
    const first = list[0];
    for (const key of ['metricId', 'displayName', 'dimension', 'subDimension', 'status', 'implementationPriority', 'definition', 'dataSource']) {
      expect(first).toHaveProperty(key);
    }
    // 全部 STANDARD
    expect(list.every((e) => e.implementationPriority === 'STANDARD')).toBeTruthy();
    // include_low=true → 84
    const resAll = await request.get(`${api}/metrics/catalog?includeLow=true`);
    const bodyAll = await resAll.json();
    expect(bodyAll.data.length).toBe(84);
    // dimension 过滤（78 有效中 D2 = 15：RUN 17 − RUN-015/016 两个灰标）
    const resD2 = await request.get(`${api}/metrics/catalog?dimension=D2`);
    const bodyD2 = await resD2.json();
    expect(bodyD2.data.length).toBe(15);
    expect(bodyD2.data.every((e) => e.dimension === 'D2')).toBeTruthy();
  });
});
