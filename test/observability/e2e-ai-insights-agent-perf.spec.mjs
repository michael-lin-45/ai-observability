import { test, expect } from './legacy.auth.setup.mjs';

/**
 * AI 洞察 P2-2 — Agent 性能 TAB 迁移到统一受治理快照的浏览器核对（设计 39 §5 / §6 第 3 步 P2-2）。
 *
 * 核对目标：`AgentPerfTab` 的每一个非空数字与状态，都能追到**同窗** `GET /v2/tabs/perf` 切片；
 * 且「判不了」不被写成「正常」、分布图缺合同时显式等待、越阈过期项不冒充当前告警。
 *
 * ── 断言策略（数据驱动，不写死现场数字）──
 * 期望值一律先读同窗 v2 切片再与 UI 比对；只对恒定口径做绝对断言。
 *
 * ⚠️ 页面可见性依赖后端**内存态**开关 `aiInsightsEnabled`（缺省 false）⇒ 本 spec 打开它，
 *    afterAll 一律还原（读取失败则 fail-closed 还原为 false）。
 * ⚠️ 改全局运行期状态 ⇒ **不可与其它 observability spec 并行**：单跑本文件，或 `--workers=1`。
 *
 * 注：本文件与 `e2e-ai-insights-snapshot.spec.mjs` 有少量同名辅助函数（`openInsights` 等）。
 *     这是**刻意**的：第 3 个 Tab 接入时再抽公共件，此刻不动 P2-1 已绿文件（与
 *     `ReferenceSection` 的抽取时机一致，见设计 §6 P2-2「仍未做」）。
 */
const UI = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const API = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';

/** 顶栏周期控件的 label 镜像（用于断言顶栏选项与 supportedRanges 一致时复用，本文件暂只用 24h）。 */
const RANGE_24H = '24h';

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

/* ───────────────────────────── 辅助件 ───────────────────────────── */

/** 读 v2 `perf` 切片（按 body.code 判定，不看 HTTP status）。 */
async function perfSliceOf(request, range = RANGE_24H) {
  const res = await request.get(`${API}/ai/insights/v2/tabs/perf?range=${range}`);
  expect(res.ok(), `v2 tabs/perf(${range}) HTTP 失败：${res.status()}`).toBeTruthy();
  const body = await res.json();
  expect(body.code, `v2 tabs/perf(${range}) 业务码应为 0，实际 ${body.code}：${body.message || ''}`).toBe(0);
  return body.data;
}

async function openInsights(page) {
  await page.goto(`${UI}/insight`, { waitUntil: 'domcontentloaded', timeout: 90000 });
  await expect(page.locator('.app-topbar').first()).toContainText('AI 洞察', { timeout: 45000 });
}

/** 切到 Agent 性能 TAB（懒加载 ⇒ 切完必须等它自己的落定挂点，I-16）。 */
async function openAgentPerf(page) {
  await openInsights(page);
  await page.locator('.insights-tabs .ant-tabs-tab', { hasText: 'Agent 性能' }).click();
  await waitSettled(page, 'agent-perf-tab');
}

/** 等只读挂点落定：`data-loading` 未归 0 时读数会把「还没到」当成「确实没有」。 */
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

/**
 * ★ 「同窗对账」：页面与 API 必须落在**同一个 5 分钟窗**。
 *
 * `snapshotId` 尾部内嵌 `window.to()`（5 分钟步进，见 I-36）⇒ 拿跨请求抓到的完整 ID 当期望值必然间歇性红。
 * 这里只要求「页面显示的快照 ID == 紧接着读到的同窗切片快照 ID」，不一致就重新取数（最多 3 次）。
 */
async function reconcilePerfSlice(page, request, range, refetch) {
  for (let attempt = 1; attempt <= 3; attempt += 1) {
    await refetch(attempt);
    const shell = page.getByTestId('agent-perf-tab');
    const pageId = await shell.getAttribute('data-snapshot-id');
    expect(pageId, '快照身份必须存在；含授权范围的不透明令牌不按旧尾部格式解析').toBeTruthy();

    const slice = await perfSliceOf(request, range);
    expect(slice.window.range).toBe(range);
    if (slice.snapshotId === pageId) return { pageId, slice };
    console.log(
      `[同窗对账] 第 ${attempt} 次读数跨过窗口边界：页面 ${pageId} / API ${slice.snapshotId} —— 重新取数`
    );
  }
  throw new Error(`连续 3 次都跨过 5 分钟窗口边界，未能完成同窗对账（range=${range}）`);
}

/** 契约口径（设计 §6 P2-2 / I-39）：**受治理 = 有 `ruleId`**，`SCANNED_UNDEFINED` 不算。 */
const governedOf = (slice) => (slice.metrics || []).filter((m) => !!m.ruleId);
const unruledOf = (slice) =>
  (slice.metrics || []).filter((m) => !m.ruleId && m.ruleStatus === 'SCANNED_UNDEFINED');
/** 契约口径：值只在**有限数字**时才算有值（`Number(null) === 0` 陷阱，见 §2.1 陷阱表）。 */
const hasValue = (m) => typeof m.value === 'number' && Number.isFinite(m.value);

/* ───────────────────────────── 用例 ───────────────────────────── */

test('P2-2 切片与页头同窗，且指标计数/信封与 API 逐项一致', async ({ page, request }) => {
  const { slice } = await reconcilePerfSlice(page, request, RANGE_24H, () => openAgentPerf(page));

  const shell = page.getByTestId('agent-perf-tab');
  await expect(shell).toHaveAttribute('data-metric-count', String(slice.metrics.length));
  await expect(shell).toHaveAttribute('data-rule-metric-count', String(governedOf(slice).length));

  // 覆盖与可判定性：三个计数都必须与切片口径对得上（分母不含「扫过但无规则」的项，I-39）
  const readiness = page.getByTestId('perf-readiness');
  await expect(readiness).toHaveAttribute('data-with-value', String(governedOf(slice).filter(hasValue).length));
  await expect(readiness).toHaveAttribute(
    'data-rule-defined',
    String(slice.dataReadiness?.ruleDefined ?? 0)
  );
  // ★ I-61：切片数改用**结构化挂点**比对（原先的 `toContainText('本窗切片 N 项')` 把数值断言
  //   绑死在措辞上，措辞一改就假红且看不出是数值错还是文案变）。
  await expect(readiness).toHaveAttribute('data-slice', String(slice.metrics.length));

  // 目录/规则版本必须可见，否则结论不可复现
  const envelope = page.getByTestId('perf-envelope');
  await expect(envelope).toContainText(slice.catalogVersion);
  await expect(envelope).toContainText(slice.ruleVersion);

  // ★ 同一页访问必须共享一份快照：本 TAB 的快照 ID == 页头摘要条的快照 ID
  const headerId = await page.getByTestId('insight-readiness').getAttribute('data-snapshot-id');
  expect(headerId, '本 TAB 与页头摘要条不在同一份快照上').toBe(slice.snapshotId);

  await page.screenshot({ path: 'tmp/test/aiins-snapshot/agent-perf-24h.png', fullPage: true });
});

test('P2-2 维度明细只收带该切片的行，未带切片的单列点名（不把总体值复制给每个 Agent/模型）', async ({
  page,
  request,
}) => {
  const { slice } = await reconcilePerfSlice(page, request, RANGE_24H, () => openAgentPerf(page));
  const rows = slice.metrics || [];

  const withAgent = rows.filter((m) => m.scope && m.scope.agent_id != null);
  const withModel = rows.filter((m) => m.scope && m.scope.model != null);

  // Agent 维度
  const agentTable = page.getByTestId('perf-table-agent');
  await expect(agentTable).toHaveAttribute('data-column', 'agent_id');
  await expect(agentTable).toHaveAttribute('data-row-count', String(withAgent.length));
  // ★ 闭合关系：表内行 + 未带切片的项 == 切片总行数（漏掉一侧就会有指标静默消失）。
  //   挂点只在「确有未带切片的项」时渲染 ⇒ 必须分支断言，否则 0 项时挂点不存在会误红。
  const unslicedAgent = rows.length - withAgent.length;
  if (unslicedAgent > 0) {
    await expect(page.getByTestId('perf-unsliced-agent')).toHaveAttribute(
      'data-count',
      String(unslicedAgent)
    );
  } else {
    await expect(page.getByTestId('perf-unsliced-agent')).toHaveCount(0);
  }

  // LLM 维度（切 Tab 后挂点改名，不能复用 agent 的计数）
  await page.getByTestId('perf-dim-llm').click();
  await expect(page.getByTestId('perf-table-llm')).toHaveAttribute('data-column', 'model');
  await expect(page.getByTestId('perf-table-llm')).toHaveAttribute(
    'data-row-count',
    String(withModel.length)
  );
  const unslicedModel = rows.length - withModel.length;
  if (unslicedModel > 0) {
    await expect(page.getByTestId('perf-unsliced-llm')).toHaveAttribute(
      'data-count',
      String(unslicedModel)
    );
  } else {
    await expect(page.getByTestId('perf-unsliced-llm')).toHaveCount(0);
  }
});

test('P2-2 判不了必须说出来：判定档与 API 一致，且绝不输出肯定式结论', async ({ page, request }) => {
  const { slice } = await reconcilePerfSlice(page, request, RANGE_24H, () => openAgentPerf(page));
  const ruleDefined = slice.dataReadiness?.ruleDefined ?? 0;
  const governedWithValue = governedOf(slice).filter(hasValue).length;

  const readiness = page.getByTestId('perf-readiness');
  // 结构化判据（不靠文本子串）：0 项可判定 ⇒ 判定档必须是 none，而不是「可判定 0 项」
  await expect(readiness).toHaveAttribute('data-verdict', ruleDefined > 0 ? 'auto' : 'none');

  if (governedWithValue > 0 && ruleDefined === 0) {
    await expect(readiness).toContainText('没有任何可形成当前结论的判定');
    await expect(readiness).toContainText('有值不等于能出当前结论');
  }

  // 「扫过但无规则」的项必须单列点名、不进受治理分母（I-39）
  const unruled = unruledOf(slice);
  if (unruled.length > 0) {
    const box = page.getByTestId('perf-unruled');
    await expect(box).toBeVisible();
    await expect(box).toContainText(String(unruled.length));
    for (const m of unruled.slice(0, 3)) await expect(box).toContainText(m.metricId);
  } else {
    await expect(page.getByTestId('perf-unruled')).toHaveCount(0);
  }

  // ★ 不得输出肯定式判定 —— 收窄到「判定为 X」的具体措辞，不能简单断言「不含『正常』二字」：
  //   纪律要求的否定式说明（「不给出可用性判定」）与 I-32/I-33/I-41 的自我命中坑。
  const text = await readiness.innerText();
  for (const phrase of ['判定为', '运行正常', '系统健康', '一切正常', '状态：正常']) {
    expect(text, `覆盖区不得输出肯定式判定：${phrase}`).not.toContain(phrase);
  }
});

test('P2-2 缺可合并分布合同时两张分布图显式等待，不得伪造 P25/P75 与散点轴', async ({
  page,
  request,
}) => {
  await openAgentPerf(page);

  const box = page.getByTestId('perf-boxplot-waiting');
  const scatter = page.getByTestId('perf-scatter-waiting');
  await expect(box).toBeVisible();
  await expect(scatter).toBeVisible();
  await expect(box).toContainText('等待数据合同');
  await expect(box).toContainText('没有 P25/P75');
  await expect(scatter).toContainText('配对样本');

  // 回归守卫：这些措辞曾在无分布来源时把读者带向「盒子 = P25~P75」
  const pageText = await page.getByTestId('agent-perf-tab').innerText();
  expect(pageText).not.toContain('盒子 = P25');
  expect(pageText).not.toContain('须线顶端');
});

test('P2-2 越阈但已过期的项只出现在参考分区，绝不冒充当前告警（I-29 / §4.2）', async ({
  page,
  request,
}) => {
  const { slice } = await reconcilePerfSlice(page, request, RANGE_24H, () => openAgentPerf(page));
  const refs = slice.historicalReferences || [];

  const section = page.getByTestId('perf-references');
  await expect(section).toHaveAttribute('data-count', String(refs.length));

  if (refs.length === 0) {
    await expect(page.getByTestId('perf-references-empty')).toBeVisible();
    return;
  }

  // ★ 必须限定在**本 TAB 面板内**：antd Tabs 的非激活面板仍留在 DOM（默认不销毁），
  //   全局选择器会把「智能诊断」Tab 的参考行一起数进来 —— 本轮实测得到 7（诊断 5 + 本 TAB 2）
  //   而非本 TAB 的 2。属断言被同页其它 Tab 污染（I-33/I-41 同族，这次跨的是 Tab 面板）。
  await expect(
    page.getByTestId('agent-perf-tab').locator('[data-reference-only="1"]')
  ).toHaveCount(refs.length);
  const warning = page.getByTestId('perf-reference-warning');
  await expect(warning).toContainText('不得作为当前告警');
  await expect(warning).toContainText('不得据此处置');

  const first = page.getByTestId(`perf-reference-${refs[0].metricId}`);
  await expect(first).toContainText('仅历史参考');
  await expect(first).toContainText('不构成当前告警');
  const rowText = await first.innerText();
  for (const verdict of ['当前严重度', '当前告警：', 'HIGH']) {
    expect(rowText, `参考行不得出现当前告警语义：${verdict}`).not.toContain(verdict);
  }
  // 回归守卫：JSX 里写 Markdown 的 `**`/反引号会被原样渲染（I-32）
  expect(rowText).not.toContain('**');
  expect(rowText).not.toContain('`');
});

test('P2-2 单 TAB 取数失败说「没拿到数」并可重试，其他区域不受影响（AIINS-E2E-03）', async ({
  page,
  request,
}) => {
  // ★ 必须在 goto 之前挂路由，否则首次请求已经发出
  await page.route('**/insights/v2/tabs/perf*', (route) =>
    route.fulfill({ status: 500, contentType: 'application/json', body: '{"code":500,"message":"boom"}' })
  );

  await openInsights(page);
  await page.locator('.insights-tabs .ant-tabs-tab', { hasText: 'Agent 性能' }).click();

  const alert = page.getByTestId('perf-error');
  await expect(alert).toBeVisible({ timeout: 60000 });
  await expect(alert).toContainText('Agent 性能未取到数据');
  await expect(alert).toContainText('不代表');
  // 「没拿到数」必须可重试（antd Button 会把两个汉字拆成两个文本节点，按 role 取更稳）
  await expect(alert.locator('button')).toBeVisible();

  // ★ 单个 TAB 失败不得打垮整页：摘要条仍落定且带同一份快照身份
  await waitSettled(page, 'insight-readiness');
  const headerId = await page.getByTestId('insight-readiness').getAttribute('data-snapshot-id');
  const overview = (await (await request.get(`${API}/ai/insights/v2/overview?range=24h`)).json()).data;
  expect(overview.window.range).toBe('24h');
  expect(headerId).toBe(overview.snapshotId);
  const rulesRes = await request.get(`${API}/ai/insights/v2/rules`);
  const ruleVersion = (await rulesRes.json()).data.ruleVersion;
  await expect(page.getByTestId('insight-readiness')).toContainText(ruleVersion);

  await page.unroute('**/insights/v2/tabs/perf*');
});
