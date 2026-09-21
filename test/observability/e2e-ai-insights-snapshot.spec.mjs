import { test, expect } from '@playwright/test';

/**
 * AI 洞察 P1-4 — 统一证据快照接入的浏览器核对（设计 39 §4.1 / §6 第 2 步）。
 *
 * 核对目标：`AIInsightsPage` 顶层取到的**唯一一份** v2 快照，与摘要条呈现**逐项一致**，
 * 且 STALE 数据不被渲染成健康结论、空白不被渲染成"没事"。
 *
 * ── 断言策略（★ 数据驱动，不写死现场数字）──
 * 现场指标值随运行数据变化，因此期望值一律先读**同窗 v2 API** 再与 UI 比对；
 * 只对恒定口径做绝对断言（快照 ID 一致、快照身份一致、STALE 不得称健康）。
 *
 * ⚠️ 页面可见性依赖后端**内存态**开关 `aiInsightsEnabled`（缺省 false）⇒ 本 spec 会打开它，
 *    afterAll 一律还原为打开前的值（fail-closed 还原为 false 若读取失败）。
 * ⚠️ 改全局运行期状态 ⇒ **不可与其它 observability spec 并行**：单跑本文件，或 `--workers=1`。
 */
const UI = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const API = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';

/** 前端 `AppLayout.TIME_OPTIONS` 的 value→label 镜像：用于钉住「顶栏选项 == v2 supportedRanges」 */
const RANGE_LABEL = {
  '30m': '最近30分钟',
  '1h': '最近1小时',
  '6h': '最近6小时',
  '24h': '最近24小时',
};

test.describe.configure({ mode: 'serial' });

let previousSwitch = false;

test.beforeAll(async ({ request }) => {
  const res = await request.get(`${API}/settings`);
  expect(res.ok(), 'GET /api/v1/settings 失败').toBeTruthy();
  previousSwitch = (await res.json()).data?.aiInsightsEnabled === true;
  const patch = await request.patch(`${API}/settings`, { data: { aiInsightsEnabled: true } });
  expect(patch.ok(), 'PATCH /api/v1/settings 失败').toBeTruthy();
  expect((await patch.json()).data.aiInsightsEnabled, '开关未落定').toBe(true);
});

test.afterAll(async ({ request }) => {
  await request.patch(`${API}/settings`, { data: { aiInsightsEnabled: previousSwitch ?? false } });
});

/** 读 v2 快照（按 body.code 判定，不看 HTTP status） */
async function snapshotOf(request, range) {
  const res = await request.get(`${API}/ai/insights/v2/overview?range=${range}`);
  expect(res.ok(), `v2 overview(${range}) HTTP 失败：${res.status()}`).toBeTruthy();
  const body = await res.json();
  expect(body.code, `v2 overview(${range}) 业务码应为 0，实际 ${body.code}：${body.message || ''}`).toBe(0);
  return body.data;
}

/** 读单 Tab 切片；可带 `snapshotId`（带则要求服务端回**那一份**） */
async function tabSliceOf(request, tabKey, range, snapshotId) {
  const query = snapshotId ? `range=${range}&snapshotId=${encodeURIComponent(snapshotId)}` : `range=${range}`;
  const res = await request.get(`${API}/ai/insights/v2/tabs/${tabKey}?${query}`);
  expect(res.ok(), `v2 tabs/${tabKey} HTTP 失败：${res.status()}`).toBeTruthy();
  const body = await res.json();
  expect(body.code, `v2 tabs/${tabKey} 业务码应为 0，实际 ${body.code}：${body.message || ''}`).toBe(0);
  return body.data;
}

/** 读快照缓存诊断（扫描次数/命中/合并） */
async function cacheStatsOf(request) {
  const res = await request.get(`${API}/ai/insights/v2/cache`);
  expect(res.ok(), `v2 cache HTTP 失败：${res.status()}`).toBeTruthy();
  const body = await res.json();
  expect(body.code, `v2 cache 业务码应为 0，实际 ${body.code}`).toBe(0);
  return body.data;
}

/** 七 Tab 的稳定键（与后端 `InsightTabKey.keys()`、前端 `TAB_ITEMS` 同源） */
const TAB_KEYS = ['diagnosis', 'perf', 'token', 'external', 'funnel', 'satisfaction', 'accuracy'];

async function openInsights(page) {
  await page.goto(`${UI}/insight`, { waitUntil: 'domcontentloaded', timeout: 90000 });
  await expect(page.locator('.app-topbar').first()).toContainText('AI 洞察', { timeout: 45000 });
}

/** 等只读挂点落定（I-16）：data-loading 未归 0 时读数会把「还没到」当成「确实没有」 */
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

function escapeRegExp(text) {
  return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/**
 * ★ 「同窗对账」通用件（I-36）。
 *
 * `snapshotId` 形如 `snap-<catalogVersion>-aiins-rules-<ruleVersion>-<range>-<window.to 秒>`，
 * **尾部内嵌了每次重建都在变的窗口终点**（5 分钟步进）。因此：
 *   - 只有「版本 + 周期」前缀是跨请求稳定的期望值；
 *   - 拿页面取数**前后**任意一次抓到的**完整 ID** 当期望值，只要两次读数之间跨过一次边界就必然不等
 *     —— 本轮真踩（期望 `…-1h-1789632600`、实际 `…-1h-1789632900`），那是**断言缺陷**，不是产品问题。
 *
 * 所以这里：先钉住前缀（顺带证明窗口段真的换了、且两侧版本没漂移），数值一律以**同窗 API** 为准；
 * 一旦发现页面与 API 落在不同窗口，就重新取一次数再比（最多 3 次；单次命中边界概率 ≈ 取数耗时/300s）。
 *
 * @param refetch 取数动作，收到 attempt 序号；须保证第 2 轮起能把页面带回 `range` 窗。
 */
async function reconcileWithSameWindow(page, request, range, refetch) {
  const descriptor = await snapshotOf(request, range);
  // ★ 不要在这里硬编码任何字面量（如 `aiins-rules-`）：`ruleVersion` 自身已含该前缀，
  //   再拼一次就会得到 `…-aiins-rules-aiins-rules-…` ⇒ 正则永不匹配、整条用例超时（本轮真踩）。
  const prefix = `snap-${descriptor.catalogVersion}-${descriptor.ruleVersion}-${range}-`;
  const expected = new RegExp(`^${escapeRegExp(prefix)}\\d+$`);
  // 自校验：拼出来的前缀必须先能匹配 API 自己的 ID，否则报「格式假设错了」而不是「页面没落定」
  expect(
    descriptor.snapshotId.startsWith(prefix),
    `快照 ID 格式与预期不符（前缀拼装有误？）：${descriptor.snapshotId} 不以 ${prefix} 开头`
  ).toBeTruthy();

  for (let attempt = 1; attempt <= 3; attempt++) {
    await refetch(attempt);

    const shell = page.getByTestId('insight-readiness');
    // 真判据：窗口段确实落到了目标周期（沿用旧窗时 ID 会停在别的周期上）
    await expect(shell, `第 ${attempt} 次：摘要条未落到 ${range} 窗（或两侧版本漂移）`).toHaveAttribute(
      'data-snapshot-id',
      expected,
      { timeout: 90000 }
    );
    await waitSettled(page, 'insight-readiness');

    const pageId = await shell.getAttribute('data-snapshot-id');
    const snap = await snapshotOf(request, range);
    if (snap.snapshotId === pageId) return { pageId, snap };
    console.log(
      `[同窗对账] 第 ${attempt} 次读数跨过窗口边界：页面 ${pageId} / API ${snap.snapshotId} —— 重新取数`
    );
  }
  throw new Error(`连续 3 次都跨过 5 分钟窗口边界，未能完成同窗对账（range=${range}）`);
}

test('摘要条与同窗 v2 快照逐项一致，并暴露快照身份', async ({ page, request }) => {
  // ★ 必须同窗对账：先读 API 再开页面，若期间跨过 5 分钟边界，页面会落在新窗（I-36）
  const { snap } = await reconcileWithSameWindow(page, request, '24h', () => openInsights(page));
  const r = snap.dataReadiness;

  await expect(page.getByTestId('readiness-coverage-num')).toHaveText(
    `${r.coverageNumerator} / ${r.coverageDenominator}`
  );
  await expect(page.getByTestId('readiness-with-value-num')).toHaveText(String(r.withValue));
  // 同一次页面访问必须共享同一份快照（设计 §4.1）——用快照 ID 直接钉住
  await expect(page.getByTestId('insight-readiness')).toHaveAttribute('data-snapshot-id', snap.snapshotId);
  // 目录/规则版本必须可见（缺版本 ⇒ 结论不可复现）
  await expect(page.getByTestId('insight-readiness')).toContainText(snap.catalogVersion);
  await expect(page.getByTestId('insight-readiness')).toContainText(snap.ruleVersion);

  await page.screenshot({ path: 'tmp/test/aiins-snapshot/readiness-24h.png', fullPage: false });
});

test('全部为历史值时显式提示「仅历史参考」，不得渲染成健康或空白（I-29 / §4.2）', async ({
  page,
  request,
}) => {
  const r = (await snapshotOf(request, '24h')).dataReadiness;

  await openInsights(page);
  await waitSettled(page, 'insight-readiness');

  const notice = page.getByTestId('readiness-stale-notice');
  // ★ 判据是「当窗可判定的规则数」，不是 fresh===0：
  //   现场 fresh=2（USG-016/017 为日批/周批 SLA）但 ruleDefined=0 ⇒ 仍必须提示"当前判不了"。
  if (r.withValue > 0 && (r.ruleDefined ?? 0) === 0) {
    await expect(notice).toBeVisible();
    await expect(notice).toContainText('没有任何可形成当前结论的判定');
    await expect(notice).toContainText('已过期');
    await expect(notice).toContainText('历史参考');
    await expect(notice).toContainText('不生成当前告警或健康结论');
  } else {
    // 确有可判定数据时不显示该提示（同样必须断言，避免本条变成恒真）
    await expect(notice).toHaveCount(0);
  }

  // 摘要条不得把数据**判定为健康**。
  // ★ 注意：不能简单断言"不含『健康』二字"—— 纪律要求的文案「不生成当前告警或健康结论」
  //   本身就含"健康"，那样断言会把**正确**的否定式表述判成违规（本轮即踩）。
  //   正确做法是钉住"判定为健康"的具体措辞，并正向要求否定式声明存在。
  const shellText = await page.getByTestId('insight-readiness').innerText();
  for (const verdict of ['运行正常', '一切正常', '数据健康', '健康状态', '状态：健康', '状态:健康']) {
    expect(shellText, `摘要条不得出现"判定为健康"的措辞：${verdict}`).not.toContain(verdict);
  }
});

test('切换顶栏周期后重新取数，且数值与同窗 API 一致', async ({ page, request }) => {
  await openInsights(page);
  await waitSettled(page, 'insight-readiness');
  const beforeId = await page.getByTestId('insight-readiness').getAttribute('data-snapshot-id');
  expect(beforeId, '诊断页的缺省窗应为 24h').toMatch(/-24h-\d+$/);

  // ★ 不拿切窗前抓的完整快照 ID 当期望（尾部含 window.to()，跨边界必不等，见 I-36）
  const { pageId, snap } = await reconcileWithSameWindow(page, request, '1h', async (attempt) => {
    // reload 会回落到缺省窗（AppContext.timeRange 是内存态）⇒ 重试轮次先重新打开页面
    if (attempt > 1) await openInsights(page);
    await page.locator('.app-topbar-select').click();
    await page.locator('.ant-select-item-option', { hasText: RANGE_LABEL['1h'] }).click();
  });
  expect(pageId, `切窗后的快照应属于 1h 窗：${pageId}`).toMatch(/-1h-\d+$/);

  // ★ 数值本身即「确实重新取数」的证明：24h 窗有值、1h 窄窗恒空，
  //   若页面沿用旧窗，withValue 会停在 24h 的数字上而与同窗 API 对不上。
  await expect(page.getByTestId('readiness-with-value-num')).toHaveText(String(snap.dataReadiness.withValue));
  await expect(page.getByTestId('readiness-coverage-num')).toHaveText(
    `${snap.dataReadiness.coverageNumerator} / ${snap.dataReadiness.coverageDenominator}`
  );
});

test('顶栏周期选项与 v2 supportedRanges 一致（防两侧再次漂移，同 I-27 族）', async ({
  page,
  request,
}) => {
  const res = await request.get(`${API}/ai/insights/v2/rules`);
  expect(res.ok()).toBeTruthy();
  const rulesBody = await res.json();
  expect(rulesBody.code).toBe(0);
  const supported = rulesBody.data.supportedRanges;
  // tab 键也必须与前端 TAB_ITEMS 对齐，避免 /tabs/{key} 404
  expect(rulesBody.data.tabKeys.slice().sort()).toEqual(
    ['accuracy', 'diagnosis', 'external', 'funnel', 'perf', 'satisfaction', 'token'].sort()
  );

  await openInsights(page);
  await page.locator('.app-topbar-select').click();
  const labels = (await page.locator('.ant-select-item-option').allInnerTexts()).map((t) => t.trim());

  expect(labels.slice().sort()).toEqual(supported.map((r) => RANGE_LABEL[r]).sort());
});

/* ───────────────────────────── P2-1：受治理判定区（智能诊断）───────────────────────────── */

test('P2-1 受治理判定区与同窗 v2 快照逐项一致（当前异常 / 仅历史参考 / 数据待办）', async ({
  page,
  request,
}) => {
  const snap = await snapshotOf(request, '24h');

  await openInsights(page);
  await waitSettled(page, 'governed-findings');

  const shell = page.getByTestId('governed-findings');
  // 同一快照 ID：证明诊断 Tab 与顶栏摘要条消费的是同一份信封（设计 §4.1）
  await expect(shell).toHaveAttribute('data-snapshot-id', snap.snapshotId);
  await expect(shell).toHaveAttribute('data-current-count', String(snap.topInsights.length));
  await expect(shell).toHaveAttribute('data-reference-count', String(snap.historicalReferences.length));
  // 目录/规则版本必须可见，否则结论不可复现
  await expect(page.getByTestId('governed-envelope')).toContainText(snap.catalogVersion);
  await expect(page.getByTestId('governed-envelope')).toContainText(snap.ruleVersion);

  // 数据待办：总数与缺口数都与 API 一致
  const table = page.getByTestId('governed-backlog-table');
  await expect(table).toHaveAttribute('data-total', String(snap.dataBacklog.total));
  await expect(table).toHaveAttribute('data-bucketed', String(snap.dataBacklog.bucketed));

  await page.screenshot({ path: 'tmp/test/aiins-snapshot/governed-findings-24h.png', fullPage: true });
});

test('P2-1 ★ 越阈但过期的项只出现在「仅历史参考」，绝不冒充当前告警（I-29）', async ({
  page,
  request,
}) => {
  const snap = await snapshotOf(request, '24h');
  const r = snap.dataReadiness;

  await openInsights(page);
  await waitSettled(page, 'governed-findings');

  // ① 当前异常区的条数恒等于 API 的 topInsights —— 参考项不得混入
  await expect(page.getByTestId('governed-findings')).toHaveAttribute(
    'data-current-count',
    String(snap.topInsights.length)
  );

  if (snap.historicalReferences.length > 0) {
    // ② 每一条参考行都要带 reference-only 标记
    // ★ 限定在诊断 TAB 面板内：antd Tabs 的非激活面板也留在 DOM（P2-2 实测踩到：
    //   全局选择器会把另一个 Tab 的参考行一起数进来）。此处目前「恰好正确」，
    //   加作用域以免 spec 顺序一变就红。
    const rows = page.getByTestId('governed-findings').locator('[data-reference-only="1"]');
    await expect(rows).toHaveCount(snap.historicalReferences.length);
    // ③ 区块级必须显式声明「不得作为当前告警 / 不得据此处置」
    await expect(page.getByTestId('governed-reference-warning')).toContainText('不得作为当前告警');
    await expect(page.getByTestId('governed-reference-warning')).toContainText('不得据此处置');

    // ④ 参考行内不得出现任何「当前严重度」语义
    const firstId = snap.historicalReferences[0].metricId;
    const firstRow = page.getByTestId(`governed-reference-${firstId}`);
    await expect(firstRow).toContainText('仅历史参考');
    await expect(firstRow).toContainText('不构成当前告警');
    const rowText = await firstRow.innerText();
    for (const verdict of ['当前严重度', '当前告警：', 'HIGH']) {
      expect(rowText, `参考行不得出现当前告警语义：${verdict}`).not.toContain(verdict);
    }
    // ⑤ 回归守卫：JSX 里写 Markdown 的 `**` 会被原样渲染成星号（本轮真踩过）
    expect(rowText).not.toContain('**');
    expect(rowText).not.toContain('`');
  } else {
    await expect(page.getByTestId('governed-references-empty')).toBeVisible();
  }

  // ⑥ 「判不了」必须显式说出，而不是留白或写成「没问题」
  const cannotJudge = r.withValue > 0 && (r.ruleDefined ?? 0) === 0;
  if (snap.topInsights.length === 0) {
    const empty = page.getByTestId('governed-current-empty');
    await expect(empty).toBeVisible();
    if (cannotJudge) {
      await expect(empty).toContainText('没有任何可形成当前结论的判定');
      expect(await empty.innerText(), '不得把「判不了」写成「正常」').not.toContain('正常');
    } else {
      await expect(empty).toContainText('本窗没有越阈且可形成当前结论的项');
    }
  }
});

test('P2-1 数据待办与 API 逐桶对账，且六桶计数之和等于缺口数（可审计）', async ({ page, request }) => {
  const backlog = (await snapshotOf(request, '24h')).dataBacklog;

  await openInsights(page);
  await waitSettled(page, 'governed-findings');

  const nonEmpty = (backlog.buckets || []).filter((b) => b.count > 0);
  let renderedSum = 0;
  for (const bucket of nonEmpty) {
    const row = page.getByTestId(`governed-backlog-${bucket.bucket}`);
    await expect(row, `待办桶 ${bucket.bucket} 未渲染`).toBeVisible();
    await expect(row).toHaveAttribute('data-count', String(bucket.count));
    renderedSum += bucket.count;
  }
  // 页面渲染出的计数之和必须等于 API 的缺口数：少渲染一个桶就会让缺口被少算
  expect(renderedSum).toBe(backlog.bucketed);
  // 闭合关系：六桶 + 可自动判定 + 无法分类 == 目录覆盖行数
  expect(backlog.bucketed + backlog.autoJudged + backlog.unclassified).toBe(backlog.total);
  expect(backlog.unclassified, 'unclassified 非 0 表示有状态无法归属，缺口会被静默少算').toBe(0);
});

/* ─────────────────── P1 补测：SNP-02 / SNP-03 的运行态判据（缓存与快照一致性）─────────────────── */

/**
 * AIINS-SNP-02（运行态）：页头 + 七个 Tab 切片**共用一份快照**，整轮只发生一次全目录扫描。
 *
 * ★ 为什么必须在**运行态**再测一遍：服务层的用例用 mock 计数证明了「同键只算一次」，
 *   但证明不了「调用方真的走同一个键」。只要有一个 Tab 绕开共享快照（例如某个页面
 *   自己 `build()` 了一次），mock 计数照样好看，线上扫描次数却随 Tab 数线性增长 ——
 *   而用户看到的是「切 Tab 越来越慢」和「页头与表里偶尔不同窗」，没人能定位到根因。
 *   `scanCount` 是这条纪律唯一的运行时可观测量（也是 `/v2/cache` 存在的理由）。
 */
test('P1 补测 ★ 七个 Tab 切片共用一份快照：整轮至多一次全目录扫描（SNP-02）', async ({ request }) => {
  const range = '24h';
  const before = await cacheStatsOf(request);

  // 真实加载顺序：先页头，再七个 Tab（都带着页头那份 snapshotId）
  const overview = await snapshotOf(request, range);
  const slices = [];
  for (const tabKey of TAB_KEYS) {
    slices.push({ tabKey, slice: await tabSliceOf(request, tabKey, range, overview.snapshotId) });
  }

  const after = await cacheStatsOf(request);

  // ① 七个切片必须都回「页头那一份」——匹配标记由服务端给出，不靠调用方自己比对
  for (const { tabKey, slice } of slices) {
    expect(slice.snapshotId, `Tab ${tabKey} 的切片与页头不同快照`).toBe(overview.snapshotId);
    expect(slice.snapshotIdMatched, `Tab ${tabKey} 未被服务端确认命中请求的快照`).toBe(true);
    expect(slice.requestedSnapshotId).toBe(overview.snapshotId);
  }

  // ② 整轮最多只多一次扫描（若页头恰好复用了 TTL 内的既有快照，则为 0 次）
  const delta = after.scanCount - before.scanCount;
  expect(delta, `整轮（页头 + 七个 Tab）发生了 ${delta} 次全目录扫描，应为 0 或 1`).toBeLessThanOrEqual(1);
  // ③ 七个切片至少产生 7 次命中/合并，证明它们确实走了缓存而不是各扫一遍
  const hitDelta = after.hitCount + after.mergedCount - (before.hitCount + before.mergedCount);
  expect(hitDelta, `七个切片应全部命中/并入缓存，实际仅 ${hitDelta} 次`).toBeGreaterThanOrEqual(TAB_KEYS.length);
});

/**
 * AIINS-SNP-03（运行态）：带着**已失效**的 `snapshotId` 请求切片 ⇒ 服务端回整份新快照，
 * 并**明确告知没匹配上**，绝不假装命中、也不混合新旧定义。
 *
 * ★ 为什么不能「静默回最新的一份就好」：调用方拿到的数据看起来完全正常，
 *   但它与页头是两份不同版本的快照。跨 snapshotId 比较数值会得出「同一页里两个数」的现象，
 *   而任何一侧都不报错 —— 这类不一致没有出口时，只能靠运气发现。
 */
test('P1 补测 ★ 失效的 snapshotId 必须被显式拒绝匹配，而不是静默换一份（SNP-03）', async ({ request }) => {
  const range = '24h';
  const bogus = 'snap-999-not-a-real-catalog-deadbeef-24h-1';

  const slice = await tabSliceOf(request, 'token', range, bogus);

  expect(slice.snapshotIdMatched, '失效的 snapshotId 不得被判定为匹配').toBe(false);
  expect(slice.requestedSnapshotId).toBe(bogus);
  expect(slice.snapshotId, '回给调用方的必须是真实存在的那份快照 ID').not.toBe(bogus);
  const note = String(slice.snapshotIdNote || '');
  expect(note, '必须说清「已失效」与「不混合新旧定义」').toContain('已失效');
  expect(note).toContain('不混合');
  expect(note).toContain('不要跨 snapshotId 比较数值');

  // 回的那一份必须是**完整**的一份（信封齐备），而不是一个半成品切片：
  // 切片里的指标集合必须与规则表里挂在 token 上的 ID 集合完全一致
  const rulesRes = await request.get(`${API}/ai/insights/v2/rules`);
  expect(rulesRes.ok()).toBeTruthy();
  const rulesBody = await rulesRes.json();
  expect(rulesBody.code).toBe(0);
  const tokenRuleIds = rulesBody.data.rules
    .filter((rule) => (rule.tabs || []).includes('token'))
    .map((rule) => rule.metricId)
    .sort();
  expect(tokenRuleIds.length, '规则表里应有挂在 token 上的规则，否则本断言恒真').toBeGreaterThan(0);
  expect(slice.metrics.map((row) => row.metricId).sort()).toEqual(tokenRuleIds);

  const live = await snapshotOf(request, range);
  expect(slice.dataBacklog.total, '切片必须带完整的数据待办（目录级事实）').toBe(live.dataBacklog.total);
  expect(slice.dataBacklog.total).toBe(live.coverage.length);
  expect(slice.window.range).toBe(range);
});

/**
 * AIINS-SNP-13：**旧双写关闭、旧表为空，但受治理面有点** ⇒ 新快照照样有值。
 *
 * ★ 这条防的是「页面空了就悄悄把旧写入路径开回来」这个最省事的错误处置（设计 §6 第 3 步明文禁止）。
 *   判据由两条事实合取而成：① 旧链路自述「双写关闭 + 旧表 0 行」；② 同一时刻新快照 `withValue > 0`。
 *   两者同时成立，才说明值来自 `MetricQueryPort` 而不是旧表。
 */
test('P1 补测 ★ 旧表空且双写关闭，受治理快照仍有值：值不来自旧表（SNP-13）', async ({ request }) => {
  const debugRes = await request.get(`${API}/ai/debug/metric-names`);
  expect(debugRes.ok(), `GET /api/v1/ai/debug/metric-names 失败：${debugRes.status()}`).toBeTruthy();
  // ★ 该调试接口**直接返回载荷本身**（无 `{code,message,data}` 信封），而 v2 洞察接口
  //   一律带信封。此前写成恒定取 `.data` ⇒ 得到一个空对象、`typeof` 得 `undefined`，
  //   断言报的是「调试接口未返回 legacyDualWrite」，看起来像接口缺字段，实为**用例解错了信封**。
  //   （I-46 家族：报错信息指向的位置不是根因所在。）
  const debugBody = await debugRes.json();
  const debug = debugBody && debugBody.data ? debugBody.data : debugBody || {};

  // 前提断言：这三个数必须真的能读到，否则下面「不依赖旧表」的结论是在空集合上得出的
  expect(typeof debug.legacyDualWrite, '调试接口未返回 legacyDualWrite').toBe('boolean');
  expect(typeof debug.totalRows, '调试接口未返回 totalRows').toBe('number');

  const snap = await snapshotOf(request, '24h');
  const r = snap.dataReadiness;

  if (debug.legacyDualWrite === false && debug.totalRows === 0) {
    expect(
      r.withValue,
      '旧双写关闭且旧表 0 行时，受治理快照仍必须有值（否则说明页面依赖旧表）'
    ).toBeGreaterThan(0);
    // 值必须来自受治理查询面：证据里的 source 不得是旧表相关的回退名
    const withSource = (snap.coverage || []).filter((row) => row.value != null && row.source);
    expect(withSource.length, '有值的行必须自报数据来源').toBeGreaterThan(0);
    for (const row of withSource) {
      expect(String(row.source), `行 ${row.metricId} 的来源不像受治理面：${row.source}`).not.toContain('metrics_agg');
    }
  } else {
    // 现场若旧双写仍开着，本条不成立 —— 必须如实记录，不得据此声称通过
    test.info().annotations.push({
      type: 'BLOCKED_ENV',
      description: `旧双写未关闭（legacyDualWrite=${debug.legacyDualWrite}, totalRows=${debug.totalRows}）`,
    });
  }

  // 缺外部真值的项仍必须等待，不得因为「想让页面好看」而折算出一个准确率
  const waiting = (snap.coverage || []).filter((row) => String(row.queryStatus).startsWith('WAITING_'));
  expect(waiting.length, '目录中应仍有等待外部合同的项').toBeGreaterThan(0);
  for (const row of waiting) {
    expect(row.value, `等待态 ${row.metricId} 不得有值`).toBeNull();
  }
});
