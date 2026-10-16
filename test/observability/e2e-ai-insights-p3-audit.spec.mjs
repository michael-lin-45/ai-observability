import { test, expect } from './legacy.auth.setup.mjs';

/**
 * AI 洞察 P3 —— 运维闭环（人工处置留痕）的浏览器与 HTTP 合同核对（设计 39 §6 第 4 步）。
 *
 * 核对目标（三件事都必须**从页面/接口上**可验证，而不是只在单测里成立）：
 *   ① 只有「当前异常」行渲染处置动作；历史参考行**不得**有处置按钮
 *      —— 给历史事实一个「确认」按钮，等于把「曾经越阈」升格成「现在要处理」。
 *   ② 确认 / 驳回 / 已处理只写审计表，写完后**页面上真的读得到**留痕条数与处理时长。
 *   ③ 幂等与极值：同一个 `eventId` 重放不得写出第二条；三个聚合量取**极值**而不是
 *      「数组里的第一条/最后一条」—— 后者会让「换一个查询方法」静默改变结果（I-57）。
 *
 * ── 断言策略 ────────────────────────────────────────────────────────────────
 * ★ 现场「当前异常」可能为空（实测 24h 下 RISK/WARN 全落在 STALE 项上）⇒ 若直接依赖现场数据，
 *   本 spec 的点击分支会**永远不执行**，而「没被覆盖的分支 = 没被验证的行为」（I-63 家族）。
 *   因此这里用 `page.route` **注入一条合成命中**：页面渲染路径是真的，被点的是注入项，
 *   留痕也写在一个明显是测试产物的 `findingId` 上，不污染现场命中的留痕。
 * ★ 时间一律取**相对现在**的过去值（I-58）：写死某一天时，只要运行时的真实墙钟还没到那一天，
 *   就会被服务端的「detectedAt 超前」防护判 400 —— 那是用例自伤，不是产品问题。
 *
 * ⚠️ 页面可见性依赖后端**内存态**开关 `aiInsightsEnabled`（缺省 false）⇒ 本 spec 会打开它，
 *    afterAll 一律还原为打开前的值（读取失败则 fail-closed 还原为 false）。
 * ⚠️ 改全局运行期状态 ⇒ **不可与其它 observability spec 并行**：单跑本文件，或 `--workers=1`。
 */
const UI = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const API = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';

test.describe.configure({ mode: 'serial' });

let previousSwitch = false;

test.beforeAll(async ({ legacyAdminRequest: request }) => {
  const res = await request.get(`${API}/settings`);
  expect(res.ok(), 'GET /api/v1/settings 失败').toBeTruthy();
  previousSwitch = (await res.json()).data?.aiInsightsEnabled === true;
  const patch = await request.patch(`${API}/settings`, { data: { aiInsightsEnabled: true } });
  expect(patch.ok(), 'PATCH /api/v1/settings 失败').toBeTruthy();
  expect((await patch.json()).data.aiInsightsEnabled, '开关未落定').toBe(true);
});

test.afterAll(async ({ legacyAdminRequest: request }) => {
  await request.patch(`${API}/settings`, { data: { aiInsightsEnabled: previousSwitch ?? false } });
});

async function openInsights(page) {
  await page.goto(`${UI}/insight`, { waitUntil: 'domcontentloaded', timeout: 90000 });
  await expect(page.locator('.app-topbar').first()).toContainText('AI 洞察', { timeout: 45000 });
}

/** 等只读挂点落定（I-16）：`data-loading` 未归 0 时读数会把「还没到」当成「确实没有」 */
async function waitSettled(page, testId, timeout = 90000) {
  await page.waitForFunction(
    (id) => {
      const el = document.querySelector(`[data-testid="${id}"]`);
      return !!el && el.getAttribute('data-loading') === '0';
    },
    testId,
    { timeout }
  );
}

async function postAudit(request, payload) {
  const res = await request.post(`${API}/ai/insights/v2/audit`, { data: payload });
  expect(res.ok(), `POST /v2/audit HTTP 失败：${res.status()}`).toBeTruthy();
  return res.json();
}

async function timelineOf(request, findingId) {
  const res = await request.get(`${API}/ai/insights/v2/audit?findingId=${encodeURIComponent(findingId)}`);
  expect(res.ok(), `GET /v2/audit HTTP 失败：${res.status()}`).toBeTruthy();
  const body = await res.json();
  expect(body.code, `GET /v2/audit 业务码应为 0，实际 ${body.code}`).toBe(0);
  return body.data;
}

/**
 * P3 的 HTTP 合同：只追加 / 幂等 / 聚合取极值。
 *
 * ★ 为什么这些判断必须在**运行态**上再跑一遍：单测用的是内存假仓储，返回顺序由用例自己决定；
 *   真实仓储的排序、`Instant` 的精度截断、以及「同一毫秒内两次写入」都会影响聚合量。
 */
test('P3 ★ 留痕只追加、幂等重放不产生第二条，且聚合取极值（不依赖输入顺序）', async ({ request }) => {
  const findingId = `E2E-P3-${Date.now()}-AIINS-RUN-001-P95`;
  const detectedAt = new Date(Date.now() - 900_000).toISOString();

  // ① 首次确认：必须真的落一条
  const first = await postAudit(request, {
    eventId: `${findingId}::CONFIRMED::1`,
    findingId,
    findingKind: 'CURRENT',
    metricId: 'RUN-001',
    ruleId: 'RULE-RUN-001-P95',
    snapshotId: 'e2e-snap',
    detectedAt,
    action: 'CONFIRMED',
    actor: 'e2e-ops',
    note: 'E2E：已确认',
  });
  expect(first.code, `首次写入被拒：${first.message || ''}`).toBe(0);
  expect(first.data.recorded, '首次写入应真的落库').toBe(true);
  expect(first.data.event.action).toBe('CONFIRMED');

  // ② 同一 eventId 重放：**不得**写出第二条（前端双击/网络重试就是这个场景）
  const replay = await postAudit(request, {
    eventId: `${findingId}::CONFIRMED::1`,
    findingId,
    findingKind: 'CURRENT',
    metricId: 'RUN-001',
    detectedAt,
    action: 'CONFIRMED',
    actor: 'e2e-ops',
  });
  expect(replay.code).toBe(0);
  expect(replay.data.recorded, '幂等重放不得被判成新写入').toBe(false);
  expect(String(replay.data.reason)).toContain('幂等');

  let timeline = await timelineOf(request, findingId);
  expect(timeline.eventCount, '幂等重放后仍应只有 1 条').toBe(1);
  expect(timeline.hasAny).toBe(true);
  expect(timeline.handled).toBe(true);
  expect(timeline.detectedAt).toBe(detectedAt);

  // ③ 追加一条**更早的** detectedAt 的 NAVIGATED（下钻留痕）：
  //    起点取极值 ⇒ 处理时长应变长；NAVIGATED 不终止计时，终点不变
  const navDetectedAt = new Date(Date.now() - 1_200_000).toISOString();
  const navigated = await postAudit(request, {
    eventId: `${findingId}::NAVIGATED::1`,
    findingId,
    findingKind: 'CURRENT',
    metricId: 'RUN-001',
    detectedAt: navDetectedAt,
    action: 'NAVIGATED',
    actor: 'e2e-ops',
  });
  expect(navigated.data.recorded).toBe(true);

  const afterNavigate = await timelineOf(request, findingId);
  expect(afterNavigate.eventCount).toBe(2);
  expect(afterNavigate.detectedAt, 'detectedAt 必须取**最早**一条').toBe(navDetectedAt);
  expect(afterNavigate.handled, 'NAVIGATED 不算处置').toBe(true);
  expect(
    afterNavigate.handlingSeconds,
    '起点提前 300 秒 ⇒ 处理时长必须随之变长（证明取极值而不是首条）'
  ).toBeGreaterThan(timeline.handlingSeconds);

  // ④ 再追加一条**更晚**的处置动作：终点取**最早一条已处置** ⇒ 时长不得被拉长
  const secondAction = await postAudit(request, {
    eventId: `${findingId}::REJECTED::1`,
    findingId,
    findingKind: 'CURRENT',
    metricId: 'RUN-001',
    detectedAt: navDetectedAt,
    action: 'REJECTED',
    actor: 'e2e-ops',
  });
  expect(secondAction.data.recorded).toBe(true);

  const afterSecondAction = await timelineOf(request, findingId);
  expect(afterSecondAction.eventCount).toBe(3);
  expect(
    Math.abs(afterSecondAction.handlingSeconds - afterNavigate.handlingSeconds),
    '终点必须取**最早一条已处置**，不能改成刚提交那一条的时刻'
  ).toBeLessThanOrEqual(5);

  // ⑤ 时间线顺序：按 occurredAt 升序，且每个事件自带 findingId（可追溯到命中）
  const occurred = afterSecondAction.events.map((event) => event.occurredAt);
  expect(occurred).toEqual([...occurred].sort());
  for (const event of afterSecondAction.events) {
    expect(event.findingId).toBe(findingId);
  }

  // ⑥ 只做过下钻的命中：不得凭空算出一个处理时长（`null` ≠ 0）
  const onlyNavigatedId = `${findingId}-NAVONLY`;
  await postAudit(request, {
    eventId: `${onlyNavigatedId}::NAVIGATED::1`,
    findingId: onlyNavigatedId,
    findingKind: 'CURRENT',
    metricId: 'RUN-001',
    detectedAt,
    action: 'NAVIGATED',
    actor: 'e2e-ops',
  });
  const navOnly = await timelineOf(request, onlyNavigatedId);
  expect(navOnly.handled).toBe(false);
  expect(navOnly.handlingSeconds, '「不知道起点」与「零耗时」是两件事').toBeNull();
  expect(navOnly.handlingNote).toContain('不计处理时长');

  // ⑦ 空时间线：必须是「没有留痕」而不是「0 秒处理时长」
  const empty = await timelineOf(request, `${findingId}-NEVER`);
  expect(empty.hasAny).toBe(false);
  expect(empty.eventCount).toBe(0);
  expect(empty.handlingSeconds).toBeNull();
});

/** 时钟防护：客户端时钟明显超前时必须显式拒绝，而不是算出「−3 小时」这种不可能值。 */
test('P3 ★ 客户端时钟超前超过容差必须被拒，而不是算出一个负的处理时长', async ({ request }) => {
  const findingId = `E2E-P3-CLOCK-${Date.now()}`;
  const future = new Date(Date.now() + 3_600_000).toISOString();

  const body = await postAudit(request, {
    eventId: `${findingId}::CONFIRMED::1`,
    findingId,
    findingKind: 'CURRENT',
    metricId: 'RUN-001',
    detectedAt: future,
    action: 'CONFIRMED',
    actor: 'e2e-ops',
  });

  expect(body.code, '超前 1 小时的 detectedAt 必须被拒').toBe(400);
  expect(String(body.message || '')).toContain('无法计算处理时长');

  const timeline = await timelineOf(request, findingId);
  expect(timeline.eventCount, '被拒的请求不得留下任何留痕').toBe(0);
});

/** 非法的动作与找不到的 key 一律显式拒绝，不静默存下去。 */
test('P3 ★ 非法动作与空 findingId 一律显式拒绝', async ({ request }) => {
  const illegal = await postAudit(request, {
    eventId: `E2E-P3-BAD-${Date.now()}`,
    findingId: 'AIINS-RUN-001-P95',
    action: 'AUTO_FIX',
  });
  expect(illegal.code).toBe(400);
  expect(String(illegal.message || '')).toContain('action 必须是');

  const noFinding = await postAudit(request, {
    eventId: `E2E-P3-NOFIND-${Date.now()}`,
    action: 'CONFIRMED',
  });
  expect(noFinding.code).toBe(400);
  expect(String(noFinding.message || '')).toContain('findingId');
});

/**
 * P3 的 UI 合同（注入一条合成命中，使点击分支**必然被执行**）。
 *
 * 三条断言：
 *   ① 当前异常行渲染处置动作，且初始「尚无人工处置留痕」；
 *   ② 点击「确认」后页面上真的读到「1 条留痕 · 处理时长 …」，并与 API 时间线一致；
 *   ③ 历史参考行**没有**处置按钮（否则历史事实被升格为当前待办）。
 */
test('P3 ★ 只有当前异常行可处置：点确认后页面读到留痕与处理时长，历史参考行无处置按钮', async ({
  page,
  request,
}) => {
  const stamp = Date.now();
  const findingId = `E2E-P3-UI-${stamp}-AIINS-RUN-001-P95`;
  const metricId = 'RUN-001';
  const detectedAt = new Date(Date.now() - 900_000).toISOString();

  // ── 合成一份**完全自洽**的注入夹具：1 条当前异常 + 1 条历史参考 ──
  //
  // ★ 必须拦 `overview`，不能只拦 `tabs/diagnosis`：
  //   `governed-findings` 的两个计数挂点（`data-current-count` / `data-reference-count`）
  //   取自 `useInsightSnapshot()`，也就是 **overview 信封**。只拦 tab 时计数仍来自现场
  //   数据 —— 本用例首跑就是这样红的：现场（已灌真实流量）有 2 条当前异常，
  //   `data-current-count` 得 "2" 而断言写着 "1"。
  //   **把期望值写成字面量本身没错（输入已被夹具完全决定），错在只固定了输入的一半。**
  //
  // ★ 同时注入一条历史参考，让「参考行不得有处置动作」这条断言**非真空**：
  //   现场 `historicalReferences` 常为 0，不注入则该循环一次都不执行 = 恒真
  //   （I-32/I-33 家族：否定断言在空集合上恒成立）。
  const injectedCurrent = {
    insightId: findingId,
    metricId,
    tabKey: 'diagnosis',
    category: '可靠性',
    severity: 'HIGH',
    boundary: 'L2',
    conclusion: `${metricId} 的 P95 为 6000 毫秒，超过目录阈值（预警=3000 风险=5000）。`,
    impact: '用户等待时间变长。',
    recommendedAction: '先核对受治理产出与链路，再决定处置。',
    reviewCondition: '复核条件：先恢复产出，再连续 3 个同窗周期不再越阈（当前阈值 预警=3000 风险=5000）。',
    ownerDomain: 'Agent 平台',
    generatorVersion: 'e2e-injected',
    window: '5m',
    scope: { agent_id: 'bankAssistant' },
    confidence: null,
    evidence: [
      {
        metricId,
        statistic: 'P95',
        statisticWindow: '5m',
        value: 6000,
        unit: 'ms',
        displayUnit: 'ms',
        sampleSize: 40,
        sliceCount: 1,
        status: 'FRESH',
        source: 'prometheus',
        sourceUpdatedAt: detectedAt,
        latestPointAt: detectedAt,
        pointAgeSeconds: 900,
        catalogVersion: 'e2e',
        ruleVersion: 'e2e',
      },
    ],
    limitations: [],
    links: [
      {
        kind: 'metric-catalog',
        label: `在指标实时监控中查看 ${metricId}`,
        href: `/catalog?metricId=${metricId}`,
      },
    ],
  };

  const injectedReference = {
    referenceId: `E2E-P3-UI-${stamp}-AIINS-RUN-012-P95`,
    metricId: 'RUN-012',
    tabKey: 'diagnosis',
    category: '成本治理',
    thresholdStatus: 'RISK',
    referenceSeverity: 'MEDIUM',
    referenceOnly: true,
    conclusion: 'RUN-012 的 P95 当时为 8000 毫秒，超过目录阈值（预警=3000 风险=5000）；该点已超出新鲜度 SLA，仅供历史参考。',
    recommendedAction: '先恢复受治理产出，再评估是否仍需处置。',
    reviewCondition: '复核条件：先恢复产出，再连续 3 个同窗周期不再越阈。',
    ownerDomain: '模型平台',
    ageSeconds: 7200,
    ageText: '约 2.0 小时前',
    confidence: null,
    evidence: [
      {
        metricId: 'RUN-012',
        statistic: 'P95',
        statisticWindow: '5m',
        value: 8000,
        unit: 'ms',
        displayUnit: 'ms',
        sampleSize: 40,
        sliceCount: 1,
        source: 'prometheus',
        sourceUpdatedAt: detectedAt,
        latestPointAt: detectedAt,
        pointAgeSeconds: 7200,
        catalogVersion: 'e2e',
        ruleVersion: 'e2e',
      },
    ],
    limitations: ['不得作为当前告警'],
    links: [],
  };

  await page.route('**/ai/insights/v2/overview*', async (route) => {
    const response = await route.fetch();
    const body = await response.json();
    const data = body && body.data;
    if (data) {
      data.topInsights = [injectedCurrent];
      data.historicalReferences = [injectedReference];
    }
    await route.fulfill({ response, json: body });
  });

  await openInsights(page);
  await waitSettled(page, 'governed-findings');

  const shell = page.getByTestId('governed-findings');
  // ★ 前提：合成命中真的渲染出来了。缺这一句，下面的操作会在「空页面」上跑
  //   而全都「通过」（真空通过）。
  //   两个计数都必须是 1（而非「>=1」）—— 输入已由 overview 注入夹具完全决定，
  //   所以 1 是夹具的性质、不是现场数据算出来的量（I-60 纪律的正确用法）。
  await expect(shell).toHaveAttribute('data-current-count', '1');
  await expect(shell).toHaveAttribute('data-reference-count', '1');
  const row = page.getByTestId(`governed-current-${metricId}`);
  await expect(row).toBeVisible();

  const actions = page.getByTestId(`finding-actions-${findingId}`);
  await expect(actions).toBeVisible();
  await expect(actions).toHaveAttribute('data-handled', '0');
  await expect(page.getByTestId(`finding-audit-${findingId}`)).toContainText('尚无人工处置留痕');
  // 处置动作按钮只有三个，且**没有任何**「自动修复」类动作（设计 §6：写业务动作另立方案）
  await expect(page.getByTestId(`finding-action-${findingId}-CONFIRMED`)).toBeVisible();
  await expect(page.getByTestId(`finding-action-${findingId}-REJECTED`)).toBeVisible();
  await expect(page.getByTestId(`finding-action-${findingId}-RESOLVED`)).toBeVisible();
  expect(await actions.innerText(), '不得出现自动执行/写业务动作').not.toContain('修复');

  // ③ 历史参考行不得有处置按钮
  const referenceRows = shell.locator('[data-reference-only="1"]');
  const referenceCount = await referenceRows.count();
  // ★ 非真空守卫：夹具注入了 1 条参考，就必须渲染出 1 条。
  //   缺这一句，一旦注入失效（或现场参考为 0），下面的循环一次都不执行 —— 断言恒真。
  expect(referenceCount, '注入的参考行未渲染，下面的循环会恒真').toBe(1);
  for (let index = 0; index < referenceCount; index += 1) {
    const text = await referenceRows.nth(index).innerText();
    expect(text, '历史参考行不得出现处置动作').not.toContain('确认');
    await expect(referenceRows.nth(index).locator('[data-testid^="finding-action-"]')).toHaveCount(0);
  }

  // ② 点「确认」→ 留痕落库 → 页面读回
  await page.getByTestId(`finding-audit-note-${findingId}`).fill('E2E：已确认（注入命中）');
  await page.getByTestId(`finding-action-${findingId}-CONFIRMED`).click();

  await expect(actions).toHaveAttribute('data-event-count', '1', { timeout: 30000 });
  await expect(actions).toHaveAttribute('data-handled', '1');
  await expect(page.getByTestId(`finding-audit-${findingId}`)).toContainText('1 条留痕');
  await expect(page.getByTestId(`finding-audit-${findingId}`)).toContainText('处理时长');

  // 页面读数与 API 时间线必须一致（否则就是「页面上说处理完了、审计里没有」）
  const timeline = await timelineOf(request, findingId);
  expect(timeline.eventCount).toBe(1);
  expect(timeline.handled).toBe(true);
  expect(timeline.handlingSeconds).toBeGreaterThanOrEqual(890);
  expect(timeline.handlingSeconds).toBeLessThanOrEqual(1000);
  expect(timeline.events[0].note).toBe('E2E：已确认（注入命中）');
  const principal = (await (await request.get(`${API}/auth/me`)).json()).data.username;
  expect(timeline.events[0].actor).toBe(principal);
  expect(timeline.events[0].actor).not.toBe('ops-ui');
  await expect(actions).toHaveAttribute('data-handling-seconds', String(timeline.handlingSeconds));

  await page.screenshot({ path: 'tmp/test/aiins-p3/finding-actions.png', fullPage: true });
});
