import { test, expect } from './legacy.auth.setup.mjs';

/**
 * AI 洞察 P2-3 — Token TAB 迁移到统一受治理快照的浏览器核对（设计 39 §5.1 / §6 第 3 步）。
 *
 * 核对目标：`TokenCostTab` 的每一个非空数字与时刻，都能追到**同窗** `GET /v2/tabs/token` 切片；
 * 且「切片值不当总量」「逐行时刻不得被源级时刻冒充（I-42）」「观察项不产出判定」
 * 「缺合同的图显式等待」「旧无源接口不再被调用」都在真实浏览器里成立。
 *
 * ── 断言策略（数据驱动，不写死现场数字）──
 * 期望值一律先读同窗 v2 切片再与 UI 比对；只对恒定口径做绝对断言。
 * 现场示例：`RUN-024` 的观测点会随窗口滑出 ⇒ `pointAgeSeconds=null`。这是**正确行为**，
 * 因此本 spec 对「有值 / 无值 / 无点」三种情况分别断言，不假设某个固定值。
 *
 * ⚠️ 页面可见性依赖后端**内存态**开关 `aiInsightsEnabled`（缺省 false）⇒ 本 spec 打开它，
 *    afterAll 一律还原（读取失败则 fail-closed 还原为 false）。
 * ⚠️ 改全局运行期状态 ⇒ **不可与其它 observability spec 并行**：单跑本文件，或 `--workers=1`。
 */
const UI = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const API = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';

const RANGE_24H = '24h';
/** ★ 标签是「用量」而非「成本」：本 TAB 无任何金额（无批准价格表，设计 §5.1）。 */
const TAB_LABEL = 'Token 用量';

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

/** 读 v2 `token` 切片（按 body.code 判定，不看 HTTP status）。 */
async function tokenSliceOf(request, range = RANGE_24H) {
  const res = await request.get(`${API}/ai/insights/v2/tabs/token?range=${range}`);
  expect(res.ok(), `v2 tabs/token(${range}) HTTP 失败：${res.status()}`).toBeTruthy();
  const body = await res.json();
  expect(body.code, `v2 tabs/token(${range}) 业务码应为 0，实际 ${body.code}：${body.message || ''}`).toBe(0);
  return body.data;
}

async function openInsights(page) {
  await page.goto(`${UI}/insight`, { waitUntil: 'domcontentloaded', timeout: 90000 });
  await expect(page.locator('.app-topbar').first()).toContainText('AI 洞察', { timeout: 45000 });
}

/** 切到 Token TAB（懒加载 ⇒ 切完必须等它自己的落定挂点，I-16）。 */
async function openToken(page) {
  await openInsights(page);
  await page.locator('.insights-tabs .ant-tabs-tab', { hasText: TAB_LABEL }).click();
  await waitSettled(page, 'token-cost-tab');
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
 * `snapshotId` 尾部内嵌 `window.to()`（5 分钟步进）⇒ 拿跨请求抓到的完整 ID 当期望值必然间歇性红。
 */
async function reconcileTokenSlice(page, request, range, refetch) {
  for (let attempt = 1; attempt <= 3; attempt += 1) {
    await refetch(attempt);
    const shell = page.getByTestId('token-cost-tab');
    const pageId = await shell.getAttribute('data-snapshot-id');
    expect(pageId, '快照身份必须存在；含授权范围的不透明令牌不按旧尾部格式解析').toBeTruthy();
    const slice = await tokenSliceOf(request, range);
    expect(slice.window.range).toBe(range);
    if (slice.snapshotId === pageId) return { pageId, slice };
    console.log(
      `[同窗对账] 第 ${attempt} 次读数跨过窗口边界：页面 ${pageId} / API ${slice.snapshotId} —— 重新取数`
    );
  }
  throw new Error(`连续 3 次都跨过 5 分钟窗口边界，未能完成同窗对账（range=${range}）`);
}

/** 契约口径（I-39）：受治理 = 有 `ruleId`；`SCANNED_UNDEFINED` 不算。 */
const governedOf = (slice) => (slice.metrics || []).filter((m) => !!m.ruleId);
const unruledOf = (slice) =>
  (slice.metrics || []).filter((m) => !m.ruleId && m.ruleStatus === 'SCANNED_UNDEFINED');
/** 契约口径：值只在**有限数字**时才算有值（`Number(null) === 0` 陷阱）。 */
const hasValue = (m) => typeof m.value === 'number' && Number.isFinite(m.value);

/** 首期 Token KPI（与页面 `KPI_SPECS` 同源）。 */
const TOKEN_KPIS = [
  { metricId: 'RUN-011', kindLabel: 'Token' },
  { metricId: 'RUN-012', kindLabel: 'Token' },
  { metricId: 'RUN-014', kindLabel: 'Token' },
  { metricId: 'RUN-024', kindLabel: 'Token/轮' },
];

/** 镜像前端 `ageTextOf`，用于「不得用源级年龄冒充本行时刻」的否定断言。 */
function ageText(seconds) {
  if (seconds == null || !isFinite(seconds) || seconds < 0) return null;
  if (seconds < 60) return `${Math.round(seconds)} 秒前`;
  if (seconds < 3600) return `${Math.round(seconds / 60)} 分钟前`;
  if (seconds < 86400) return `${(seconds / 3600).toFixed(1)} 小时前`;
  return `${(seconds / 86400).toFixed(1)} 天前`;
}

/* ───────────────────────────── 用例 ───────────────────────────── */

test('P2-3 切片与页头同窗，计数与信封与 API 逐项一致', async ({ page, request }) => {
  const { slice } = await reconcileTokenSlice(page, request, RANGE_24H, () => openToken(page));

  const shell = page.getByTestId('token-cost-tab');
  await expect(shell).toHaveAttribute('data-metric-count', String(slice.metrics.length));
  await expect(shell).toHaveAttribute('data-rule-metric-count', String(governedOf(slice).length));
  // 带 model 标签的行数（矩阵只收这些）
  const withModel = slice.metrics.filter((m) => m.scope && m.scope.model != null);
  await expect(shell).toHaveAttribute('data-model-slice-count', String(withModel.length));

  const readiness = page.getByTestId('token-readiness');
  await expect(readiness).toHaveAttribute('data-with-value', String(governedOf(slice).filter(hasValue).length));
  await expect(readiness).toHaveAttribute('data-rule-defined', String(slice.dataReadiness?.ruleDefined ?? 0));
  // ★ I-61：切片数改用**结构化挂点**比对。原先写 `toContainText('本窗切片 N 项')` ——
  //   它把「数值对不对」绑死在「措辞长什么样」上：措辞一改（本例正因迁移公共件而改）就假红，
  //   而失败信息是「元素不含指定文本」，看不出是数值错还是文案变。
  await expect(readiness).toHaveAttribute('data-slice', String(slice.metrics.length));
  await expect(readiness).toHaveAttribute('data-observation-only', String(
    governedOf(slice).filter((m) => (m.thresholdStatus ?? 'UNKNOWN') === 'UNKNOWN').length,
  ));

  const envelope = page.getByTestId('token-envelope');
  await expect(envelope).toContainText(slice.catalogVersion);
  await expect(envelope).toContainText(slice.ruleVersion);

  // ★ 同一页访问必须共享一份快照
  const headerId = await page.getByTestId('insight-readiness').getAttribute('data-snapshot-id');
  expect(headerId, '本 TAB 与页头摘要条不在同一份快照上').toBe(slice.snapshotId);

  await page.screenshot({ path: 'tmp/test/aiins-token/token-24h.png', fullPage: true });
});

test('P2-3 四个 KPI 逐项标量纲；0 是合法观测、没拿到值才显示「—」', async ({ page, request }) => {
  const { slice } = await reconcileTokenSlice(page, request, RANGE_24H, () => openToken(page));
  const byId = new Map(slice.metrics.map((m) => [m.metricId, m]));

  for (const { metricId, kindLabel } of TOKEN_KPIS) {
    const card = page.getByTestId(`token-kpi-${metricId}`);
    await expect(card).toContainText(metricId);
    await expect(card, `${metricId} 缺量纲标签`).toContainText(kindLabel);
  }
  // 单轮平均与周期总量的分母不同（轮 vs 窗）⇒ 不得标成同一个量纲
  await expect(page.getByTestId('token-kpi-RUN-024')).toContainText('Token/轮');

  for (const { metricId } of TOKEN_KPIS) {
    const row = byId.get(metricId);
    const card = page.getByTestId(`token-kpi-${metricId}`);
    if (!row || !hasValue(row)) {
      // 没拿到值 ⇒ 必须「—」，且**不得**因为 `Number(null) === 0` 显示成 0
      await expect(card).toHaveAttribute('data-has-value', '0');
      await expect(card).toContainText('—');
    } else {
      await expect(card).toHaveAttribute('data-has-value', '1');
      // 有值就照实显示（含 0）
      await expect(card).not.toContainText('状态 加载中');
    }
    // ★ 缺失字段不得渲染成字面量 null（I-45）：本轮 E2E 实测 `RUN-024 · null（5m） · 样本 0`，
    //   根因是「当窗无观测点」的行 `statistic=null` 而卡片对该字段漏了兜底。
    const cardText = await card.innerText();
    expect(cardText, `${metricId} 卡片不得出现字面量 null`).not.toContain('null');
  }
});

test('★ P2-3 逐行数据点时刻必须用 pointAgeSeconds，不得被源级 ageSeconds 冒充（I-42）', async ({
  page,
  request,
}) => {
  const { slice } = await reconcileTokenSlice(page, request, RANGE_24H, () => openToken(page));
  const byId = new Map(slice.metrics.map((m) => [m.metricId, m]));

  for (const { metricId } of TOKEN_KPIS) {
    const row = byId.get(metricId);
    if (!row) continue;
    const card = page.getByTestId(`token-kpi-${metricId}`);

    if (row.pointAgeSeconds == null) {
      // 当窗无观测点 ⇒ 必须如实标出，且**不得回退**成源级年龄
      await expect(card, `${metricId} 无点时应如实标出`).toHaveAttribute('data-point-age-seconds', '');
      if (hasValue(row)) {
        await expect(card).toContainText('数据点时刻未知');
      } else {
        // 无值行由**状态列**表达（NO_DATA ⇒「当窗无观测点」），此时卡片不另写「时刻未知」
        // —— E2E 首版把「无点必写时刻未知」当成了通用规则，对无值行误红（断言过严）。
        await expect(card).toHaveAttribute('data-has-value', '0');
        await expect(card).toContainText('—');
        await expect(card).toContainText('当窗无观测点');
      }
      const srcText = ageText(row.ageSeconds);
      if (srcText) {
        // ★ 否定断言必须**锚定卡片自己的标签**，不能裸用 `not.toContainText(srcText)`：
        //   `ageText` 产出「N 分钟前」这种短串，而现场源级 2 分钟、逐行 12 分钟 ⇒
        //   卡片文本「… · 数据点 12 分钟前」**天然包含**「2 分钟前」，
        //   裸子串否定必然误红 —— **产品是对的（显示的是本行时刻），错的是判据**。
        //   锚上「数据点 」前缀后，只有当实现真的回退成源级年龄时才会命中。
        await expect(card, `${metricId} 不得回退成源级年龄 ${srcText}`).not.toContainText(`数据点 ${srcText}`);
      }
    } else {
      const onPage = Number(await card.getAttribute('data-point-age-seconds'));
      const fromApi = Number(row.pointAgeSeconds);
      // ★ 不能用等号断言两边相等：`pointAgeSeconds = now - latestPointAt`，而 `now` 取的是
      //   **各自请求时刻** ⇒ 页面与 API 两次请求之间必然有秒级漂移（本轮实测 78505 vs 78502）。
      //   同一份快照内该值不是常量 —— 与「跨请求抓 snapshotId 当期望值必然间歇性红」是同一条纪律。
      expect(
        Math.abs(onPage - fromApi),
        `${metricId} 页面时刻与切片时刻应同源（允许请求间隔内秒级漂移）`
      ).toBeLessThanOrEqual(180);

      const pointText = ageText(row.pointAgeSeconds);
      const srcText = ageText(row.ageSeconds);
      // ★ 核心：源级与逐行不一致时，页面必须说本行时刻，而不是源级时刻。
      //   ①**正向**：卡片文本里必须出现「本行数据点时刻」的措辞（不受秒级漂移影响）。
      if (pointText) {
        await expect(card, `${metricId} 应显示本行数据点时刻 ${pointText}`).toContainText(pointText);
      }
      //   ②**负向**：同上，裸子串否定会被 `12 分钟前 ⊃ 2 分钟前` 污染，必须锚定「数据点 」。
      //     口径实际不同时（相差远超 180s 漂移容差），上面的
      //     `data-point-age-seconds ≈ pointAgeSeconds` 已足以排除「回退成源级年龄」：
      //     若实现回退，onPage 就会等于 ageSeconds，两者之差必然远超容差而红。
      if (srcText && pointText && srcText !== pointText) {
        await expect(card, `${metricId} 用源级年龄冒充了本行时刻`).not.toContainText(`数据点 ${srcText}`);
      }
    }
  }
});

test('P2-3 模型切片不得当总量：只收带 model 的行，未带的单列点名（含闭合关系）', async ({
  page,
  request,
}) => {
  const { slice } = await reconcileTokenSlice(page, request, RANGE_24H, () => openToken(page));
  const rows = slice.metrics || [];
  const tokenRows = rows.filter((m) => m.metricId === 'RUN-011' || m.metricId === 'RUN-012');
  const withModel = tokenRows.filter((m) => m.scope && m.scope.model != null);
  const models = new Set(withModel.map((m) => m.scope.model));

  const matrix = page.getByTestId('token-model-matrix');
  await expect(matrix).toHaveAttribute('data-row-count', String(models.size));
  // ★ 必须点明切片值不是总量：RUN-011/012 的 displayName 写着「周期总⋯」，值却取自单个 model
  await expect(matrix).toContainText('不是全模型总量');
  await expect(matrix).toContainText('全模型总量见 RUN-014');

  // 未带 model 的行单列点名，绝不复制进矩阵
  const unslicedModel = rows.length - withModel.length;
  if (unslicedModel > 0) {
    await expect(page.getByTestId('token-unsliced-model')).toHaveAttribute('data-count', String(unslicedModel));
  } else {
    await expect(page.getByTestId('token-unsliced-model')).toHaveCount(0);
  }

  if (models.size === 0) {
    await expect(page.getByTestId('token-model-matrix-empty')).toBeVisible();
    /* ★ I-63：无标签时**不得**兜底造一个「假模型」行。
       曾经的实现把无 `model` 标签的行归到一个 `（未带 model 标签）` 分组，于是矩阵里
       出现一行「不是模型的模型」，而同一张卡片标题写着「仅列出当前确有 model 标签的行」、
       下方又声明这些行「不复制到各模型」—— 同卡自相矛盾；更严重的是读者会把该行的
       **总体值**读成某个模型的切片值，正是 §5.1 明令禁止的「把总量当切片」。
       运行态实测本分支就是现场（RUN-011/012 的 `scope = {}`，六类标签一个都没有）。 */
    await expect(
      page.getByTestId('token-cost-tab').locator('[data-testid="token-model-slice"]'),
      '无 model 标签时矩阵不得渲染任何行（含兜底假模型）',
    ).toHaveCount(0);
    await expect(page.getByTestId('token-table-model')).toHaveCount(0);
    // 空态必须说清「是这一窗没带标签，不是没采集」，并点名是哪几项
    if (tokenRows.length > 0) {
      const empty = page.getByTestId('token-model-matrix-empty');
      await expect(empty).toContainText('不是「没采集」');
      for (const m of tokenRows) await expect(empty).toContainText(m.metricId);
    }
    return;
  }
  const table = page.getByTestId('token-table-model');
  await expect(table).toHaveAttribute('data-row-count', String(models.size));
  // 挂点限定在本 TAB 面板内：antd 非激活面板仍在 DOM 里，全局选择器会被其它 TAB 污染
  await expect(page.getByTestId('token-cost-tab').locator('[data-testid="token-model-slice"]')).toHaveCount(
    models.size
  );
});

test('P2-3 观察项必须显式说「不产出正常/异常判定」，判定档与 API 一致', async ({ page, request }) => {
  const { slice } = await reconcileTokenSlice(page, request, RANGE_24H, () => openToken(page));
  const ruleDefined = slice.dataReadiness?.ruleDefined ?? 0;
  const governed = governedOf(slice);
  const observationOnly = governed.filter((m) => (m.thresholdStatus ?? 'UNKNOWN') === 'UNKNOWN').length;

  const readiness = page.getByTestId('token-readiness');
  await expect(readiness).toHaveAttribute('data-verdict', ruleDefined > 0 ? 'auto' : 'none');

  if (observationOnly > 0) {
    const note = page.getByTestId('token-observation-only');
    await expect(note).toBeVisible();
    await expect(note).toContainText(String(observationOnly));
    await expect(note).toContainText('不产出');
    await expect(note).toContainText('判定');
    // 加载中/未落定时不得把「观察项」写成「正常」
    await expect(readiness).not.toContainText('本窗可自动判定 0 项');
  }

  // 「扫过但无规则」的项必须单列点名、不进受治理分母（I-39）
  const unruled = unruledOf(slice);
  if (unruled.length > 0) {
    const box = page.getByTestId('token-unruled');
    await expect(box).toBeVisible();
    await expect(box).toContainText(String(unruled.length));
    for (const m of unruled.slice(0, 3)) await expect(box).toContainText(m.metricId);
  }

  // ★ 不得输出肯定式判定（收窄到具体措辞，避免命中页面自己的否定式说明）
  const text = await readiness.innerText();
  for (const phrase of ['判定为', '运行正常', '系统健康', '一切正常', '状态：正常']) {
    expect(text, `覆盖区不得输出肯定式判定：${phrase}`).not.toContain(phrase);
  }
});

test('P2-3 缺数据合同的项显式等待，不画替代图（按意图拆解 / 人民币成本）', async ({ page }) => {
  await openToken(page);

  const byIntent = page.getByTestId('token-intent-waiting');
  await expect(byIntent).toBeVisible();
  await expect(byIntent).toContainText('等待数据合同');
  await expect(byIntent).toContainText('intent');
  await expect(byIntent).toContainText('不暗中改称');

  const cost = page.getByTestId('token-cost-waiting');
  await expect(cost).toBeVisible();
  await expect(cost).toContainText('等待数据合同');
  await expect(cost).toContainText('价格表');
  await expect(cost).toContainText('不用估算值代替');
});

test('★ P2-3 不得再调用读恒空表的旧接口，也不得呈现无源金额', async ({ page, request }) => {
  // ★ 必须在 goto 之前挂路由，否则首次请求已经发出
  let legacyHits = 0;
  await page.route('**/ai/token-cost*', (route) => {
    legacyHits += 1;
    return route.continue();
  });

  const { slice } = await reconcileTokenSlice(page, request, RANGE_24H, () => openToken(page));
  const governed = governedOf(slice);

  // 旧 `GET /ai/token-cost` 读 `metrics_agg`（legacy-dual-write=false ⇒ 恒 0 行），
  // 三种 type 全部返回空壳：不报错、code 0、页面显示「暂无数据」—— 静默空。
  expect(legacyHits, 'Token TAB 仍在调用旧的 /ai/token-cost').toBe(0);

  const root = page.getByTestId('token-cost-tab');
  const text = await root.innerText();
  // 无价格表合同 ⇒ 不得出现任何金额；出现 `¥` 就说明有估算值被冒充成了成本
  expect(text).not.toContain('¥');
  expect(text).not.toContain('成本拆解');
  expect(text).not.toContain('**');

  // 全行超出 SLA 时必须有横幅级说明（现场 token 4 行全 STALE）
  const allStale = governed.length > 0 && governed.every((m) => m.ruleStatus === 'STALE_REFERENCE_ONLY');
  await expect(root).toHaveAttribute('data-all-stale', allStale ? '1' : '0');
  if (allStale) {
    const banner = page.getByTestId('token-stale-banner');
    await expect(banner).toBeVisible();
    await expect(banner).toContainText('仅作历史参考');
  }

  await page.unroute('**/ai/token-cost*');
});

test('P2-3 单 TAB 取数失败说「没拿到数」并可重试，其他区域不受影响', async ({ page, request }) => {
  await page.route('**/insights/v2/tabs/token*', (route) =>
    route.fulfill({ status: 500, contentType: 'application/json', body: '{"code":500,"message":"boom"}' })
  );

  await openInsights(page);
  await page.locator('.insights-tabs .ant-tabs-tab', { hasText: TAB_LABEL }).click();

  const alert = page.getByTestId('token-error');
  await expect(alert).toBeVisible({ timeout: 60000 });
  await expect(alert).toContainText('Token 用量未取到数据');
  // 「没拿到数」不得被读成「确实没有消耗」
  await expect(alert).toContainText('不代表');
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

  await page.unroute('**/insights/v2/tabs/token*');
});
