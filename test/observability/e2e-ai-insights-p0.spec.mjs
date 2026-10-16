import { test, expect } from './legacy.auth.setup.mjs';

/**
 * AI 洞察 P0 可信度止血 — 浏览器核对（AIINS-P0-01 / 03 / 04 / 06 / 07）。
 *
 * 设计：docs/specs/observability/design/39-AI洞察指标关联与业务诊断-开发设计-0917.md §2.4 / §5.1 / §6
 * 用例：docs/tests/observability/AI洞察指标关联与业务诊断测试方案及用例-20260917.md 组 A
 *
 * ── 断言策略（★ 数据驱动，不写死现场数字）──
 * 页面值可随运行数据变化，因此期望值一律**先读同窗 API 现场求得**，再与 UI 比对；
 * 只对**恒定不变的口径**（如「空矩阵不得出 Cramér's V」「seed 台账不得上页」）做绝对断言。
 * ★ 但**「由产品计算的量」不得在用例里重算当期望值**（归一后的条数、聚合后的比率）：
 *   产品口径与用例重算口径必然分叉，红了以后看起来还像「页面漏了数据」。
 *   这类量只能核**产品自己声明的一致性**（挂点计数 ↔ 页面空态/文案同向）。
 *
 * ── 已知不可断言项 ──
 * ECharts 画在 canvas 里，DOM 读不到像素内容 ⇒ 图表类校验改用组件挂出的 data-* 只读钩子
 * （如 `[data-testid="satisfaction-session-hooks"]`）。**但钩子本身也是产品结构**：
 * 组件一改，挂在旧钩子上的用例就永远不可能通过（见下）。
 *
 * ── ★ 本文件在 P2/P3 后重写了四条用例（I-60）──
 * AIINS-P0-01 / 03 / 04 / 06 的第一版都按**已删除或已更名**的产品结构定位：
 *   `heatmap-awaiting-eval`（P2-8 删除 HeatmapChart）、「外部调用总览」标题与 DEMO 折叠按钮
 *   （P2-7 整块移除）、`funnel-cohort-hooks`（P2-6 改为「没 cohort 合同就不画漏斗」）、
 *   `sat-chart-hooks`（会话级区块重排后更名）。
 * 共同教训：**用例挂在产品结构上，产品结构变了用例必须同改**；否则失败的样子像产品坏了，
 *   而修法其实在用例。更坏的是有些分支会**恒真**（断言一个永不存在/永不显示的挂点），
 *   产品做对做错都绿 —— 那已经不是「测试过期」，而是测试失效。
 * 重写后一律改用「与实现无关的不变式 + 解耦证据（旧接口零调用）」。
 *
 * ⚠️ 本 spec 依赖并修改后端**内存态**开关 aiInsightsEnabled（缺省 false）。afterEach/afterAll
 *    一律 fail-closed 还原为 false —— 与 e2e-ai-insights-visibility.spec.mjs 同一纪律。
 * ⚠️⚠️ 改全局运行期状态 ⇒ **不能与其它 observability spec 并行**：
 *    ① 单跑本文件；或 ② `--workers=1` 全目录串行。
 */
const UI = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const API = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';
const SHOTS = 'tmp/test/aiins-p0';

async function getSwitch(request) {
  const res = await request.get(`${API}/settings`);
  expect(res.ok()).toBeTruthy();
  return (await res.json()).data.aiInsightsEnabled;
}

async function setSwitch(request, enabled) {
  const res = await request.patch(`${API}/settings`, { data: { aiInsightsEnabled: enabled } });
  expect(res.ok(), `PATCH /api/v1/settings 失败：${res.status()}`).toBeTruthy();
  const body = await res.json();
  expect(body.data.aiInsightsEnabled, '开关未按预期落定').toBe(enabled);
}

async function apiData(request, path) {
  const res = await request.get(`${API}${path}`);
  expect(res.ok(), `GET ${path} 失败：${res.status()}`).toBeTruthy();
  return (await res.json()).data;
}

/** 打开 AI 洞察页并切到指定 Tab（antd Tabs，role=tab） */
async function openTab(page, label) {
  await page.goto(`${UI}/insight`, { waitUntil: 'domcontentloaded', timeout: 90000 });
  await expect(page.locator('.app-topbar').first()).toContainText('AI 洞察', { timeout: 45000 });
  const tab = page.getByRole('tab', { name: label });
  await expect(tab).toBeVisible({ timeout: 30000 });
  await tab.click();
}

/**
 * 等「带 data-loading 的挂点」数据落定。
 *
 * ★ 任何随卡片**同步**渲染、属性由异步取数决定的只读挂点，其属性在响应返回前都是初始值
 *   ⇒ 直接读数会把「尚未加载」误判成「确实没有数据」，甚至在后端真实值恰好也是 0 时
 *   **假通过**（本轮 P0-06 即踩：unsatisfiedReasons 现场本就是 0）。
 *   故此类挂点统一带 data-loading，先等它归 0 再读属性。
 */
async function waitSettled(page, testId, timeout = 60000) {
  // 用选择器而非 elementHandle：Tab 重挂载/重渲染会让旧句柄失效
  await page.waitForFunction(
    (id) => {
      const el = document.querySelector(`[data-testid="${id}"]`);
      return !!el && el.getAttribute('data-loading') === '0';
    },
    testId,
    { timeout },
  );
}

/** 按顺序读多个 data-* 属性并用 `/` 拼成快照，便于整体断言 */
async function readHooks(hooks, attrs) {
  const values = [];
  for (const a of attrs) values.push(await hooks.getAttribute(a));
  return values.join('/');
}

test.afterEach(async ({ request }) => {
  await setSwitch(request, false);
});

test.afterAll(async ({ legacyAdminRequest: request }) => {
  await setSwitch(request, false);
});

test.describe('AI 洞察 P0 可信度止血（浏览器）', () => {
  // 用例间共享运行期开关与页面状态 ⇒ 串行，失败即中断，避免脏状态得出假结论
  test.describe.configure({ mode: 'serial' });

  test.beforeEach(async ({ page, request }) => {
    test.setTimeout(150000);
    page.on('pageerror', (err) => console.error('[pageerror]', err.message));
    // 状态卫生：进入本 spec 时开关应为缺省关闭
    expect(await getSwitch(request), '进入本 spec 时 AI 洞察应为关闭（缺省态）').toBe(false);
    await setSwitch(request, true);
  });

  // ── AIINS-P0-07 智能诊断：无固定更新时间、无写死诊断值 ──
  test('AIINS-P0-07 智能诊断摘要由真实来源构成，无「更新于 2 分钟前」「更多诊断信号」与写死百分比', async ({ page }) => {
    await openTab(page, '智能诊断');
    await expect(page.getByText('智能诊断摘要')).toBeVisible({ timeout: 45000 });

    // 写死的更新时间 / 扫描范围文案必须消失
    await expect(page.getByText(/更新于 2 分钟前/)).toHaveCount(0);
    await expect(page.getByText(/自动扫描 6 个 TAB/)).toHaveCount(0);
    await expect(page.getByText(/基于近 6h 数据/)).toHaveCount(0);

    // 写死的三条「更多诊断信号」及其数值必须消失
    await expect(page.getByText(/更多诊断信号/)).toHaveCount(0);
    await expect(page.getByText('重路由比率（Reroute） 14.2%')).toHaveCount(0);
    await expect(page.getByText('重试 0.9%')).toHaveCount(0);
    await expect(page.getByText('差 7.4%')).toHaveCount(0);

    // 换成真实摘要：先等来源落定，再核「旧引擎来源就绪 N/M + 本页加载时刻」。
    // ★ 不可直接断言具体的 N/M **字面量**，两个理由：
    //   ① 加载中会渲染「加载中…」，若未加 data-loading 判据，0/N 也会被放行
    //      （首跑截图即抓到 0/6 的加载态，非真实结论）；
    //   ② 分母本身是**产品口径**：P2 收尾把「来源数」由 6 收敛为「实际渲染的 2 个」，
    //      而本用例原先写死 `\d+\/6` 与「洞察来源就绪」⇒ 产品口径一变就**必然红**，
    //      且红的样子像"页面上没有摘要"（I-60：改了产品口径却漏改用例）。
    //   正确做法：从 data-source-total 读分母，把「文案与挂点自洽」当主判据，
    //   再单独钉住分母的真值（等于仍在渲染的两个旧引擎区块）。
    await waitSettled(page, 'diagnosis-summary-meta');
    const meta = page.getByTestId('diagnosis-summary-meta');
    await expect(meta).not.toContainText(/加载中/);
    await expect(meta).toContainText(/本页加载于/);
    const ready = await meta.getAttribute('data-ready-sources');
    const total = await meta.getAttribute('data-source-total');
    // 文案里的 N/M 必须与挂点属性逐字一致（防「文案与状态各说各话」）
    await expect(meta).toContainText(`旧引擎来源就绪 ${ready}/${total}`);
    // ★ 分母必须是**实际渲染的**旧引擎来源数：优先行动建议 + 慢会话根因表 = 2。
    //   停用的四块若仍计入分母，运维会把「2/6」读成「挂了 4 个」（P2 收尾 #24-b）。
    //   将来增减仍在渲染的旧引擎区块时，这里要**刻意**改，而不是被静默放过。
    expect(total, '来源分母应等于实际渲染的旧引擎来源数（行动建议 + 慢会话根因）').toBe('2');
    expect(Number(ready), '就绪数不得超出分母').toBeLessThanOrEqual(Number(total));
    await page.screenshot({ path: `${SHOTS}/p0-07-diagnosis.png`, fullPage: false });
  });

  // ── AIINS-P0-01 准确率分析：空样本不得出默认混淆结论 ──
  test('AIINS-P0-01 准确率分析：不渲染默认混淆矩阵 / Cramér\'s V / Top-3，且已与空壳旧接口解耦', async ({
    page,
    request,
  }) => {
    /* ★ 本用例第二轮重写的原因（I-60 同族，本战役第三次咬到）：
       P2-8 给 `AccuracyTab` 做的是**减法** —— 把 `HeatmapChart` 的整条渲染路径从本页删除，
       改由受治理等待态（`InsightWaitingCard`）承载。旧写法仍按**已删除组件**的挂点
       `heatmap-awaiting-eval` 分支断言，于是两个分支**同时坏掉**：
         ① `hasMatrix` 为真 ⇒ 断言「该挂点计数为 0」；该挂点已不存在 ⇒ **恒真**（真空断言，
            产品做对做错都绿）；
         ② `hasMatrix` 为假 ⇒ 断言「该挂点可见」；该挂点永远不会可见 ⇒ **恒红**。
       更根本的是：`hasMatrix` 取自 `GET /ai/accuracy-report`，而本页**已不再消费**该接口
       ⇒ 分支条件与页面状态**没有因果关系**，等于用一枚与页面无关的硬币决定断言走向。
       重写后：不再拿该接口做分支，只把「零次调用」当作解耦证据；期望值一律从同窗目录现算。 */

    // ★ 路由必须在 goto 之前挂（否则首次请求已经发出，计数永远为 0 —— 假绿）
    let legacyHits = 0;
    await page.route('**/ai/accuracy-report*', (route) => {
      legacyHits += 1;
      return route.continue();
    });

    // 期望值从**同窗目录覆盖**现算，不写死 WAITING_EXTERNAL（评测源接入后不该红）
    const overview = await apiData(request, '/ai/insights/v2/overview?range=24h');
    const coverage = overview?.coverage || [];
    const rowOf = (id) => coverage.find((r) => r.metricId === id) || null;
    // 镜像页面口径：只要三项目录行取到了**非空值**就算「有真实评测源」
    const expectedRealEvalSource = ['QLT-003', 'QLT-025', 'QLT-026'].some(
      (id) => rowOf(id)?.value != null,
    );

    await openTab(page, '准确率分析');

    // ① 锚点用**区域 testId**，不用文案。
    //    ★ 不能用 `getByText('意图混淆矩阵')`：等待卡的理由文案里也含这五个字，
    //      页面刚打开（目录未落定）时理由是「目录中未找到 QLT-026」⇒ 只 1 处命中而通过；
    //      目录落定后理由变成「意图混淆矩阵 WAITING_EXTERNAL…」⇒ 2 处命中触发 strict 违约。
    //      断言能否通过取决于**取数与断言的先后** —— 这是最坏的一种不稳定。
    const realEval = page.getByTestId('accuracy-real-eval-gaps');
    await expect(realEval).toBeVisible({ timeout: 45000 });
    await waitSettled(page, 'accuracy-tab');

    // ② 恒定口径：矩阵派生的结论在本页任何位置都不得出现
    await expect(page.getByText("Cramér's V", { exact: true })).toHaveCount(0);
    await expect(page.getByText('Top-3 混淆对', { exact: true })).toHaveCount(0);
    //    「不画矩阵」不能只靠「没有标题」来证明：矩阵本体（canvas/svg）也必须不存在
    await expect(page.locator('[data-testid="accuracy-tab"] canvas')).toHaveCount(0);

    // ③ 无受治理源 ⇒ 必须呈现等待态，且理由**逐字来自目录**（不写死、不美化）
    const confusionWait = page.getByTestId('accuracy-eval-confusion-waiting');
    await expect(confusionWait).toBeVisible({ timeout: 15000 });
    await expect(confusionWait).toContainText('无样本时不渲染矩阵');
    // ★ 作用域必须收在 `accuracy-real-eval-gaps` 之内：全局 `.ant-card` 的 `has` 会**同时命中
    //   「包含该挂点的每一个祖先卡」**，直接触发 strict 违约（本用例首跑即踩）。
    //   标题里必须出现目录 ID —— 这是「到底在等哪一项」的唯一可核对依据。
    const waitCard = realEval
      .locator('.ant-card')
      .filter({ has: page.getByTestId('accuracy-eval-confusion-waiting') });
    await expect(waitCard.locator('.ant-card-head-title')).toContainText('QLT-026');
    await expect(waitCard.locator('.ant-card-head-title')).toContainText("Cramér's V");

    const qlt026 = rowOf('QLT-026');
    if (qlt026) {
      await expect(confusionWait, '等待理由须带目录真实状态，不得写死').toContainText(
        qlt026.queryStatus,
      );
      if (qlt026.missingContract) {
        await expect(confusionWait, '缺的是哪份合同必须点名').toContainText(qlt026.missingContract);
      }
      /* ★ I-63 回归守卫：同一段理由里状态**不得出现两遍**。
         目录 `reason` 自带「目录等待态 WAITING_EXTERNAL：」前缀，与结构化状态位拼在一起
         就会重复；重复不是「更完整」，而是让读者怀疑这是两个不同的状态。
         这条断言在修复前必然红（实测出现 2 次），因此是这条纪律的有效守卫。 */
      const bodyText = await confusionWait.innerText();
      const occurrences = bodyText.split(qlt026.queryStatus).length - 1;
      expect(
        occurrences,
        `等待理由里状态 ${qlt026.queryStatus} 出现了 ${occurrences} 次（应为 1 次）`,
      ).toBe(1);
    } else {
      await expect(
        confusionWait,
        '目录无此项时须明说「目录没有这一项」，不得说成「这一项没数据」',
      ).toContainText('目录中未找到');
    }

    // ④ 页面对「有没有真实评测源」的判断必须与目录取值一致
    //    （写死 '0' 会在评测源落地后继续宣称「没有源」，把新到的数据挡在页面之外）
    await expect(page.getByTestId('accuracy-tab')).toHaveAttribute(
      'data-has-real-eval-source',
      expectedRealEvalSource ? '1' : '0',
    );

    // ⑤ 移除记录必须留档：否则后来者会把「默认矩阵」这块接回来而不知道它为什么被摘掉
    await expect(page.getByTestId('accuracy-removed-blocks')).toHaveAttribute('data-count', '3');

    // ⑥ 解耦证据：本页不得再调用那个「不报错但恒空壳」的旧接口
    expect(legacyHits, 'AccuracyTab 仍在调用旧的 /ai/accuracy-report（空壳接口）').toBe(0);

    await page.unroute('**/ai/accuracy-report*');
    await page.screenshot({ path: `${SHOTS}/p0-01-accuracy.png`, fullPage: false });
  });

  // ── AIINS-P0-03 外部调用：固定 seed 台账不得作为真实调用出现 ──
  test('AIINS-P0-03 外部调用：seed 台账整块移除、旧接口零调用、seed 行不上页', async ({
    page,
    request,
  }) => {
    /* ★ 本用例第二轮重写（I-60 同族）：P2-7 把旧实现**整块删掉** —— 不再调用
       `GET /api/v1/invocations`、不再有「外部调用总览」标题、也没有「展开 DEMO 台账」按钮。
       为什么删而不是收：P0 阶段只做到「seed 不计入汇总 + 默认折叠」，但**折叠区仍在页面内、
       且仍是 Skill/MCP 排名形态的表格**，读者很容易把它当成调用级真实台账。
       设计 §5.1 的裁决是彻底移除 —— 固定 seed 只允许出现在独立 DEMO 模式。
       旧用例按**已删除的标题与按钮**定位 ⇒ 从改造那一刻起就不可能通过。
       重写后不引用任何被删元素，改为「与实现无关的不变式 + 一条解耦证据」。 */

    // ★ 路由必须在 goto 之前挂（否则首次请求已经发出，计数恒 0 ⇒ 假绿）
    let legacyHits = 0;
    await page.route('**/api/v1/invocations*', (route) => {
      legacyHits += 1;
      return route.continue();
    });

    // 目录里那份固定台账：seed 行的**行名**与合计不得出现在页面上
    const rows = (await apiData(request, '/invocations?category=all').catch(() => [])) || [];
    const seedRows = rows.filter((r) => r && r.provenance === 'seed');
    const seedNames = seedRows.map((r) => r.name).filter(Boolean);
    const seedTotal = seedRows.reduce((s, r) => s + (Number(r.calls) || 0), 0);

    await openTab(page, '外部调用');

    const shell = page.getByTestId('external-tab');
    await expect(shell).toBeAttached({ timeout: 45000 });
    await waitSettled(page, 'external-tab');

    // ① 排名位置必须显式等待，并点名缺的是哪种源（责任方可追）
    const ranking = page.getByTestId('external-ranking-waiting');
    await expect(ranking).toBeVisible({ timeout: 15000 });
    await expect(ranking).toContainText('等待数据合同');
    await expect(ranking).toContainText('AGT-016');
    await expect(ranking).toContainText('AGT-017');
    await expect(ranking).toContainText('AGT-018');

    // ② 等待理由必须带目录真实状态（不写死）
    const overview = await apiData(request, '/ai/insights/v2/overview?range=24h');
    const rankRow = (overview?.coverage || []).find((r) => r.metricId === 'AGT-016');
    if (rankRow) await expect(ranking).toContainText(rankRow.queryStatus);

    // ③ 必须说清「旧的固定 DEMO 台账视图**已移除**」——只说「暂不显示」会被读成「只是折叠了」
    await expect(ranking).toContainText('已移除');
    await expect(ranking).toContainText('seed');

    // ④ P0 的折叠入口必须一起消失：留着按钮就说明台账视图还在页内
    await expect(page.getByRole('button', { name: /DEMO 台账/ })).toHaveCount(0);
    await expect(page.getByText('外部调用总览')).toHaveCount(0);

    /* ⑤ 核心止血判据：seed 台账的**行**不得作为当前调用出现在页面上。
       ★ 判据用「行名」而不是「每个 calls 数字」：calls 值里含 150 / 220 / 310 这类
         与耗时、样本量同量级的数，撞上页面其它数字就会**偶发假红**（断言必须挑稳定特征）。 */
    const pageText = await shell.innerText();
    for (const name of seedNames) {
      expect(pageText, `seed 台账行 ${name} 不得出现在外部调用页`).not.toContain(name);
    }
    if (seedTotal > 0) {
      expect(pageText, `seed 台账合计 ${seedTotal} 不得作为汇总出现`).not.toContain(String(seedTotal));
    }

    // ⑥ 解耦证据：页面不得再请求旧 seed 接口
    expect(legacyHits, 'ExternalCallTab 仍在调用旧的 /api/v1/invocations（固定 seed 台账）').toBe(0);

    await page.unroute('**/api/v1/invocations*');
    await page.screenshot({ path: `${SHOTS}/p0-03-external-call.png`, fullPage: false });
  });

  // ── AIINS-P0-04 业务转化漏斗：没 cohort 合同就不画漏斗，更不得把各阶段相加当总进入 ──
  test('AIINS-P0-04 业务转化漏斗：不拼漏斗、不求和当总进入、旧空壳接口零调用', async ({
    page,
    request,
  }) => {
    /* ★ 本用例第二轮重写（I-60 同族）：P2-6 的裁决比 P0 更彻底 ——
       P0 只是「总进入改取首阶段去重」，P2-6 是**没有 cohort 合同就不画漏斗**：
       `funnel-cohort-hooks` 这条「把漏斗数字暴露给测试」的钩子随图形一起删除。
       旧用例仍在等这条已删除的钩子 ⇒ **永远不会通过**；而它依赖的
       `GET /ai/conversion-funnel` 运行态实测是**全 0 空壳**（5 个 stage、entered 全 0），
       本页也已不再消费它。重写后不引用被删钩子，改为三条与实现无关的不变式 + 解耦证据。 */

    // ★ 路由必须在 goto 之前挂（否则首次请求已发出，计数恒 0 ⇒ 假绿）
    let legacyHits = 0;
    await page.route('**/ai/conversion-funnel*', (route) => {
      legacyHits += 1;
      return route.continue();
    });

    // 旧接口的**阶段名**：这份五阶段序列不得出现在页面上（它属于没有 cohort 合同的旧口径）
    const legacy = await apiData(request, '/ai/conversion-funnel').catch(() => null);
    const legacyStages = ((legacy?.stages || legacy?.details) || [])
      .map((s) => s.stage)
      .filter(Boolean);

    await openTab(page, '业务转化漏斗');

    const shell = page.getByTestId('funnel-tab');
    await expect(shell).toBeAttached({ timeout: 45000 });
    await waitSettled(page, 'funnel-tab');

    // ① 需要合同才能给的三块必须显式等待，并点名缺的是哪份合同
    await expect(page.getByTestId('funnel-contract-gaps')).toHaveAttribute('data-count', '3');
    const cohortWait = page.getByTestId('funnel-cohort-waiting');
    await expect(cohortWait).toBeVisible({ timeout: 15000 });
    await expect(cohortWait).toContainText('等待数据合同');
    await expect(cohortWait).toContainText('cohort');
    // ★ 口径铁律必须写在页面上，而不是只写在设计文档里：
    //   「总进入只取首阶段去重」「禁止逐阶段求和」—— 读者看不到就会被旧口径带回去
    await expect(cohortWait).toContainText('禁止逐阶段求和');

    // ② 不画漏斗：图形本体（canvas）不得存在，旧钩子也必须已消失
    await expect(shell.locator('canvas')).toHaveCount(0);
    await expect(page.getByTestId('funnel-cohort-hooks')).toHaveCount(0);

    // ③ 业务环节线索必须并列呈现、并**显式声明口径不同**（不是同一批人 ⇒ 不得拼漏斗）
    const lineage = page.getByTestId('funnel-lineage-table');
    if (await lineage.count()) {
      await expect(shell).toContainText('不是同一批人');
      await expect(shell).toContainText('不给出总转化率');
      await expect(shell).toContainText('也不把各行数值相加');
    }

    // ④ 旧口径的五阶段序列不得上页（用**阶段名**判定，不用数字：数字会同量级撞车而假红）
    const pageText = await shell.innerText();
    for (const stage of legacyStages) {
      expect(pageText, `旧漏斗阶段「${stage}」不得出现在页面上（已无 cohort 合同）`).not.toContain(
        stage,
      );
    }

    // ⑤ 解耦证据：页面不得再请求那个全 0 空壳接口
    expect(legacyHits, 'FunnelTab 仍在调用旧的 /ai/conversion-funnel（全 0 空壳）').toBe(0);

    await page.unroute('**/ai/conversion-funnel*');
    await page.screenshot({ path: `${SHOTS}/p0-04-funnel.png`, fullPage: false });
  });

  // ── AIINS-P0-06 用户满意度：字段映射真生效（诚实态由产品自己声明，不在用例里重算） ──
  test('AIINS-P0-06 用户满意度：差评原因与趋势按后端真实字段归一，空态与有数据态互斥', async ({
    page,
  }) => {
    /* ★ 本用例第二轮重写（I-60 同族）：`sat-chart-hooks` 已更名为 `satisfaction-session-hooks`
       （会话级区块整体重排，并补了 samples / 低评价会话表）。
       旧用例还犯了一条更隐蔽的错：它把**归一后的条数**当成期望值，在用例里用后端**原始字段**
       重新算了一遍（`unsatisfiedReasons.filter(count>0)`）。而 `normalizeReasons` 会丢掉
       「名称为空 / 值非有限 / 值 ≤ 0」三类条目 ⇒ 两边口径不同，只要夹具与现场不一致就会红，
       且红的样子像「页面漏了数据」。
       纪律：**「由产品计算的量」不得在用例里重算当期望值**。改为核**产品自己声明的一致性**：
       挂点里的计数与页面上「暂无…」两类空态必须互斥且同向 —— 这才是「字段映射真生效」的可判据。 */

    await openTab(page, '用户满意度');

    const hooks = page.getByTestId('satisfaction-session-hooks');
    await expect(hooks).toBeAttached({ timeout: 45000 });

    // ★ 先等落定再读数：LOADING 与 NO_DATA 必须分开（否则把「还没到」读成「确实没有」）
    await waitSettled(page, 'satisfaction-session-hooks');

    const snapshot = await readHooks(hooks, ['data-has-samples', 'data-trend-points', 'data-reason-count']);
    const [hasSamples, trendPoints, reasonCount] = snapshot.split('/');
    const shell = page.getByTestId('satisfaction-tab');

    // ① 趋势：挂点说 0 点 ⇒ 必须显式空态；说 > 0 点 ⇒ 不得再挂空态（不得出现「空轴假图」）
    if (Number(trendPoints) === 0) {
      await expect(shell).toContainText('暂无趋势数据');
    } else {
      await expect(shell).not.toContainText('暂无趋势数据');
    }

    // ② 差评原因：同上（旧实现恒空，P0 修的就是这条映射）
    if (Number(reasonCount) === 0) {
      await expect(shell).toContainText('暂无原因数据');
    } else {
      await expect(shell).not.toContainText('暂无原因数据');
    }

    // ③ 会话级样本：没拿到口径时必须说「未返回」，不得把 `Number(null) === 0` 变成「已评 0」
    if (hasSamples === '0') {
      await expect(shell).toContainText('会话级样本口径未返回');
    } else {
      await expect(shell).toContainText('已评');
      await expect(shell).not.toContainText('会话级样本口径未返回');
    }

    // ④ 会话级区块的窗口与页头**不同口径**（固定近 7 天），必须显式声明以免被当成同窗数字
    await expect(hooks).toHaveAttribute('data-loading', '0');
    await expect(page.getByTestId('satisfaction-low-sessions')).toHaveAttribute(
      'data-window',
      '7d-fixed',
    );

    await page.screenshot({ path: `${SHOTS}/p0-06-satisfaction.png`, fullPage: false });
  });
});
