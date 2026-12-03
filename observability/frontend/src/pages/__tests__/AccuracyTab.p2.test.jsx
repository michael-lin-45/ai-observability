import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { InsightIntentEvidence } from '../../components/InsightEvidencePanels';
import { beforeEach, expect, test, vi } from 'vitest';

/**
 * P2-8 — 准确率分析 TAB 迁移到统一受治理快照。
 *
 * 这份用例的核心是一条**减法**：把「准确率」这个名字从没有准确率数据的地方收回来。
 *   - 真实评测准确率（QLT-003/025/026）目录状态就是 `WAITING_EXTERNAL` ⇒ 只显示等待态，
 *     等待原因必须**取自目录真实状态**，不写死；
 *   - 旧的 `GET /ai/accuracy-report`（运行态实测 `trend.series[0].data = []`、
 *     `rewrite = []`、`confusion.totalSamples = 0`、`overallStats = "暂无准确率样本"`）
 *     必须**不再被调用** —— 它此前一直把四块空图挂在「准确率」标题下；
 *   - 代理信号（QLT-011 / QLT-021 / QLT-022 / QLT-023）必须**就地标注不是准确率**，
 *     且拒答率（QLT-027）与转兜底率（BUS-003）按设计不进本页；
 *   - 混淆矩阵 / Cramér's V / 改写准确率**无受治理源** ⇒ 不渲染矩阵，也不得出现
 *     任何默认矩阵推导出的数值（旧 DEFAULT_MATRIX 的 Cramér's V = 0.82）。
 */

const mocks = vi.hoisted(() => ({
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
  fetchAIAccuracyReport: vi.fn(),
}));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchInsightSnapshot: mocks.fetchInsightSnapshot,
    refreshInsightSnapshot: mocks.refreshInsightSnapshot,
    fetchInsightTab: mocks.fetchInsightTab,
    fetchAIAccuracyReport: mocks.fetchAIAccuracyReport,
  };
});

const chartSpy = vi.hoisted(() => ({ options: [] }));
vi.mock('../../components/charts/EChart', () => ({
  default: ({ option }) => {
    chartSpy.options.push(option);
    return <div data-testid="echart-stub" />;
  },
}));

// eslint-disable-next-line import/first
import AccuracyTab from '../AccuracyTab';
// eslint-disable-next-line import/first
import { InsightSnapshotProvider } from '../../context/InsightSnapshotContext';
// eslint-disable-next-line import/first
import { SNAP_ID, metricRow, overviewPayload, slicePayload, waitSettled, WAIT } from './insightSliceHarness';

/** 旧的空壳报告：它的任何一个数字出现在页面上都算失败。 */
const EMPTY_REPORT = {
  overallStats: '暂无准确率样本',
  trend: { categories: [], series: [{ name: '意图准确率', data: [] }] },
  rewrite: [],
  rootCauses: [],
  confusion: { labels: [], matrix: [], totalSamples: 0 },
};

/** 现场 accuracy 切片：4 行（QLT-011/021/022/023）全 NO_DATA。 */
function accuracySlice(snapshotId = SNAP_ID) {
  return slicePayload(
    'accuracy',
    [
      metricRow({
        metricId: 'QLT-011',
        displayName: '检索空结果占比',
        unit: '1',
        displayUnit: '%',
        value: null,
        sampleSize: 0,
        queryStatus: 'NO_DATA',
        ruleStatus: 'NO_DATA',
      }),
      metricRow({
        metricId: 'QLT-021',
        displayName: '答案点赞数',
        unit: '{count}',
        displayUnit: '条',
        value: null,
        sampleSize: 0,
        queryStatus: 'NO_DATA',
        ruleStatus: 'NO_DATA',
      }),
      metricRow({
        metricId: 'QLT-022',
        displayName: '答案点踩数',
        unit: '{count}',
        displayUnit: '条',
        value: null,
        sampleSize: 0,
        queryStatus: 'NO_DATA',
        ruleStatus: 'NO_DATA',
      }),
      metricRow({
        metricId: 'QLT-023',
        displayName: '有评价回答覆盖率',
        unit: '1',
        displayUnit: '%',
        value: null,
        sampleSize: 0,
        queryStatus: 'NO_DATA',
        ruleStatus: 'NO_DATA',
      }),
    ],
    snapshotId
  );
}

/** 目录覆盖：真实评测三项 = WAITING_EXTERNAL。 */
function coverageWithEvalGap() {
  return [
    {
      metricId: 'QLT-003',
      displayName: '意图识别准确率',
      catalogStatus: 'AVAILABLE',
      queryStatus: 'WAITING_EXTERNAL',
      ruleStatus: 'WAITING',
      value: null,
      reason: '等待外部评测批次回传',
      responsibilityDomain: '算法团队',
    },
    {
      metricId: 'QLT-025',
      displayName: '改写准确率',
      catalogStatus: 'AVAILABLE',
      queryStatus: 'WAITING_EXTERNAL',
      ruleStatus: 'WAITING',
      value: null,
      missingContract: '标注真值批次',
      responsibilityDomain: '算法团队',
    },
    {
      metricId: 'QLT-026',
      displayName: '意图混淆矩阵样本量',
      catalogStatus: 'AVAILABLE',
      queryStatus: 'WAITING_EXTERNAL',
      ruleStatus: 'WAITING',
      value: null,
      reason: '等待标注样本',
      responsibilityDomain: '算法团队',
    },
  ];
}

function renderAccuracy(coverage = coverageWithEvalGap(), slice = accuracySlice(SNAP_ID)) {
  const overview = overviewPayload(SNAP_ID);
  overview.coverage = coverage;
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockResolvedValue(slice);
  return render(
    <InsightSnapshotProvider range="24h">
      <AccuracyTab />
    </InsightSnapshotProvider>
  );
}

beforeEach(() => {
  setObsDisplayOptions({ showInsightDiagnostics: true });
  chartSpy.options.length = 0;
  mocks.fetchInsightSnapshot.mockReset();
  mocks.refreshInsightSnapshot.mockReset();
  mocks.fetchInsightTab.mockReset();
  mocks.fetchAIAccuracyReport.mockReset();
  mocks.refreshInsightSnapshot.mockResolvedValue({});
  mocks.fetchAIAccuracyReport.mockResolvedValue(EMPTY_REPORT);
});

test('只有一种检索观测时仍明确显示指标名称', async () => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  const slice = accuracySlice(SNAP_ID);
  renderAccuracy(undefined, { ...slice, observations: { trend: [{
    metricId: 'QLT-011', system: 'bank', points: [{ at: slice.window.to, value: 1 }],
  }] } });
  await waitSettled('accuracy-tab');
  const trend = screen.getByTestId('insight-quality-trend');
  expect(trend).toHaveTextContent('检索空结果占比');
  expect(trend).toHaveTextContent('100%');
  expect(trend.querySelector('select')).not.toBeInTheDocument();
  expect(trend).not.toHaveTextContent('采样范围');
});

test.each([
  [{ routes: [] }, '所选时段无路由意图记录'],
  [{}, '暂未取得路由意图数据'],
])('路由意图空态区分无记录与数据未取到（%j）', async (observations, message) => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  renderAccuracy(undefined, { ...accuracySlice(), observations });
  await waitSettled('accuracy-tab');

  const panel = within(screen.getByTestId('insight-intent-evidence'));
  expect(panel.getByText('路由意图分布')).toBeVisible();
  expect(panel.getByText(message)).toBeVisible();
  expect(panel.queryByRole('list')).not.toBeInTheDocument();
  expect(panel.queryByRole('combobox')).not.toBeInTheDocument();
});

test('切片加载中或无权读取切片时，路由意图卡不显示空态', async () => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  let rejectSlice;
  mocks.fetchInsightTab.mockReturnValueOnce(new Promise((_, reject) => { rejectSlice = reject; }));
  renderAccuracy();
  await waitFor(() => expect(mocks.fetchInsightTab).toHaveBeenCalled());

  expect(screen.getByTestId('accuracy-tab')).toHaveAttribute('data-loading', '1');
  expect(screen.queryByTestId('insight-intent-evidence')).not.toBeInTheDocument();

  rejectSlice(Object.assign(new Error('Forbidden'), { response: { status: 403 } }));
  expect(await screen.findByTestId('accuracy-error')).toBeVisible();
  expect(screen.queryByTestId('insight-intent-evidence')).not.toBeInTheDocument();
});

test.each([true, false])('准确率趋势默认展示查询时段并可聚焦（切片附带窗口 %s）', async hasWindow => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  const slice = accuracySlice(SNAP_ID);
  const from = Date.parse(slice.window.from);
  const to = Date.parse(slice.window.to);
  const times = [to - 600000, to - 300000];
  const points = times.map((at, index) => ({ at: new Date(at).toISOString(), value: index / 2 }));
  renderAccuracy(undefined, { ...slice, window: hasWindow ? slice.window : null, observations: { trend: [
    { metricId: 'QLT-011', system: 'bank', points },
    { metricId: 'QLT-023', system: 'bank', points },
  ] } });
  await waitSettled('accuracy-tab');

  expect(chartSpy.options.slice(-2).map(chart => [chart.xAxis.min, chart.xAxis.max])).toEqual([[from, to], [from, to]]);
  expect(within(screen.getByTestId('insight-quality-trend')).getByText('bank')).toBeVisible();
  const trend = within(screen.getByTestId('insight-feedback-trend'));
  expect(trend.getByText('bank')).toBeVisible();
  fireEvent.click(trend.getByRole('button', { name: '聚焦有采样区间' }));
  expect(chartSpy.options.at(-1).xAxis).toMatchObject({ min: times[0], max: times[1] });
});

test.each([false, true])('历史提示按展示的检索与反馈取值决定（当窗反馈 %s）', async hasFeedback => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  const slice = accuracySlice(SNAP_ID);
  const stale = { queryStatus: 'STALE', ruleStatus: 'STALE_REFERENCE_ONLY' };
  renderAccuracy(undefined, { ...slice, metrics: [
    metricRow({ ...stale, metricId: 'QLT-011', value: 0.05, unit: '1', displayUnit: '%' }),
    metricRow({ ...stale, metricId: 'QLT-021', value: 2 }),
  ], observations: {
    routes: [{ system: 'bank', intent: 'WEALTH_FILTER', turns: 7 }],
    ...(hasFeedback ? { 'QLT-021': { value: 0, systems: ['bank'] } } : {}),
  } });
  await waitSettled('accuracy-tab');

  expect(screen.getByTestId('insight-intent-evidence')).toHaveTextContent('7 轮');
  if (hasFeedback) {
    expect(screen.getByTestId('accuracy-kpi-QLT-021')).toHaveAttribute('data-state', 'OBSERVED');
    expect(screen.getByTestId('accuracy-kpi-QLT-021')).toHaveTextContent('0');
    expect(screen.queryByTestId('accuracy-stale-banner')).not.toBeInTheDocument();
  } else {
    const banner = screen.getByTestId('accuracy-stale-banner');
    expect(banner).toHaveTextContent('检索与反馈指标仅有历史观测');
    expect(banner.closest('.ix-card')).toContainElement(screen.getByTestId('accuracy-proxy-kpis'));
  }
});

test('路由意图将系统与意图同列显示，轮次和置信度仍按系统呈现', async () => {
  const slice = accuracySlice(SNAP_ID);
  const routes = [
    { intent: 'WEALTH_FILTER', system: 'mobile-bank-jiuwen-java', turns: 7, averageConfidence: 0, confidenceSamples: 2 },
    { intent: 'WEALTH_FILTER', system: 'mbank-demo', turns: 3, confidenceSamples: 0 },
  ];
  const agentRoutes = routes.map(row => ({ ...row, agent: 'Agent-A' }));
  renderAccuracy(undefined, { ...slice, observations: { routes, agentRoutes } });
  await waitSettled('accuracy-tab');

  const table = within(screen.getByTestId('insight-intent-evidence'));
  fireEvent.click(table.getByText('路由意图明细'));
  const jiuwen = within(table.getByRole('row', { name: /mobile-bank-jiuwen-java/ }));
  expect(jiuwen.getByRole('cell', { name: /理财筛选.*mobile-bank-jiuwen-java/ })).toBeInTheDocument();
  expect(jiuwen.getByText('7', { exact: true })).toBeInTheDocument();
  expect(jiuwen.getByRole('cell', { name: /0%.*2 条样本/ })).toBeInTheDocument();
  const bank = within(table.getByRole('row', { name: /mbank-demo/ }));
  expect(bank.getByText('3', { exact: true })).toBeInTheDocument();
  expect(bank.getByRole('cell', { name: '—' })).toBeInTheDocument();

  const filter = table.getByRole('combobox', { name: '执行智能体' });
  fireEvent.change(filter, { target: { value: JSON.stringify(['mbank-demo', 'Agent-A']) } });
  expect(table.queryByRole('columnheader', { name: '平均置信度' })).not.toBeInTheDocument();
  expect(table.getByRole('row', { name: /mbank-demo/ })).toHaveTextContent('3');

  fireEvent.change(filter, { target: { value: JSON.stringify(['mobile-bank-jiuwen-java', 'Agent-A']) } });
  expect(table.getByRole('columnheader', { name: '平均置信度' })).toBeInTheDocument();
  expect(table.getByRole('cell', { name: /0%.*2 条样本/ })).toBeInTheDocument();
});

test('意图图表汇总数量和长尾，并按同名智能体的所属系统筛选', () => {
  const rows = Array.from({ length: 10 }, (_, index) => ({ system: 'bank-a', intent: `intent-${index}`, turns: 1 }));
  rows.push({ system: 'bank-b', intent: 'intent-0', turns: 5 });
  const agentRows = rows.map((row, index) => ({ ...row, agent: index < 2 || index === 10 ? 'Agent-A' : null }));
  render(<InsightIntentEvidence rows={rows} agentRows={agentRows} />);

  const chart = within(screen.getByRole('list', { name: '路由意图分布' }));
  expect(chart.getAllByRole('listitem')).toHaveLength(9);
  expect(chart.getAllByRole('listitem')[0]).toHaveTextContent(/intent-0.*6.*40%/);
  expect(chart.getAllByRole('listitem').at(-1)).toHaveTextContent(/其他意图.*2/);
  expect(screen.getByText('已归属智能体 7 / 15 轮')).toBeInTheDocument();
  const filter = screen.getByRole('combobox', { name: '执行智能体' });
  fireEvent.change(filter, { target: { value: JSON.stringify(['bank-b', 'Agent-A']) } });
  expect(chart.getAllByRole('listitem')).toHaveLength(1);
  expect(chart.getByRole('listitem')).toHaveTextContent(/intent-0.*5.*100%/);
  fireEvent.change(filter, { target: { value: 'unassigned' } });
  expect(chart.getAllByRole('listitem')).toHaveLength(8);
  expect(screen.getByText('共 8 类意图 · 8 轮')).toBeInTheDocument();
});

test('路由图及明细区分同名意图，切换智能体后保留区别', () => {
  const rows = [{ system: 'bank', intent: 'CHAT', turns: 7 }, { system: 'bank', intent: 'CHITCHAT', turns: 3 }];
  const agentRows = rows.map((row, index) => ({ ...row, agent: `Assistant${index + 1}` }));
  render(<InsightIntentEvidence rows={rows} agentRows={agentRows} />);

  const chart = within(screen.getByRole('list', { name: '路由意图分布' }));
  expect(chart.getAllByRole('listitem')[0]).toHaveTextContent(/闲聊 · CHAT.*7.*70%/);
  expect(chart.getAllByRole('listitem')[1]).toHaveTextContent(/闲聊 · CHITCHAT.*3.*30%/);
  fireEvent.click(screen.getByText('路由意图明细'));
  const table = within(screen.getByRole('table'));
  expect(table.getByText('闲聊 · CHAT', { exact: true })).toBeInTheDocument();
  expect(table.getByText('闲聊 · CHITCHAT', { exact: true })).toBeInTheDocument();

  fireEvent.change(screen.getByRole('combobox', { name: '执行智能体' }), {
    target: { value: JSON.stringify(['bank', 'Assistant2']) },
  });
  expect(chart.getByRole('listitem')).toHaveTextContent(/闲聊 · CHITCHAT.*3.*100%/);
});

test('P2-8 不再请求旧的 accuracy-report（全空壳），只消费 v2 切片', async () => {
  renderAccuracy();
  await waitSettled('accuracy-tab');

  expect(mocks.fetchInsightTab.mock.calls[0][0]).toBe('accuracy');
  expect(mocks.fetchAIAccuracyReport).not.toHaveBeenCalled();
});

test('P2-8 真实评测三项显式等待，原因取自目录真实状态（WAITING_EXTERNAL），不是写死', async () => {
  renderAccuracy();
  await waitSettled('accuracy-tab');

  const gaps = screen.getByTestId('accuracy-real-eval-gaps');
  expect(gaps.getAttribute('data-count')).toBe('3');
  expect(screen.getByTestId('accuracy-eval-accuracy-waiting').textContent).toContain('WAITING_EXTERNAL');
  expect(screen.getByTestId('accuracy-eval-accuracy-waiting').textContent).toContain('等待外部评测批次回传');
  expect(screen.getByTestId('accuracy-eval-rewrite-waiting').textContent).toContain('标注真值批次');
  expect(screen.getByTestId('accuracy-eval-confusion-waiting').textContent).toContain('等待标注样本');
});

/**
 * ★ I-63 回归守卫 —— **现场形态**的等待理由。
 *
 * 本仓此前一直没覆盖这个形态，缺陷因此活了下来：夹具里的 `reason` 是「等待标注样本」
 * 这类**干净短句**，而**现场**的 `reason` 是
 * 「目录等待态 WAITING_EXTERNAL：未发源查询，须先补齐数据源/实现合同，不会因源恢复自动变绿」
 * —— 自带状态前缀，且同时带 `missingContract`。旧实现把「状态位 + （缺合同：…）+ ：reason」
 * 拼成一句话，于是同一状态在一句话里说了两遍，并把「缺哪份合同」埋进 120+ 字无换行的长串。
 * 教训：**夹具比现场干净**时，用例是在替缺陷背书（它验证的是理想数据，不是生产数据）。
 */
test('I-63 现场形态的等待理由：状态只说一遍、缺的合同独立成段', async () => {
  renderAccuracy([
    {
      metricId: 'QLT-026',
      displayName: '多模态场景识别准确率',
      catalogStatus: 'WAITING_EXTERNAL',
      queryStatus: 'WAITING_EXTERNAL',
      ruleStatus: 'WAITING',
      value: null,
      reason:
        '目录等待态 WAITING_EXTERNAL：未发源查询，须先补齐数据源/实现合同，不会因源恢复自动变绿',
      missingContract: '外部测评系统未接入：缺少多模态意图标注集及 QLT-003/004 证据',
      responsibilityDomain: '模型质量/知识工程/业务评估',
    },
  ]);
  await waitSettled('accuracy-tab');

  const body = screen.getByTestId('accuracy-eval-confusion-waiting');
  const text = body.textContent;

  // ① 状态只出现一次（修复前现场实测 2 次）
  const occurrences = text.split('WAITING_EXTERNAL').length - 1;
  expect(occurrences, `状态出现了 ${occurrences} 次，应只 1 次`).toBe(1);
  // ② 缺的合同独立成段、逐字呈现，不再被塞进长句
  expect(text).toContain('缺合同：外部测评系统未接入：缺少多模态意图标注集及 QLT-003/004 证据');
  // ③ 状态回声被剥掉，只保留后果说明
  expect(text).toContain('未发源查询，须先补齐数据源/实现合同，不会因源恢复自动变绿');
  expect(text).not.toContain('目录等待态 WAITING_EXTERNAL：');
  // ④ 三段各占一行：状态 / 缺的合同 / 后果（而不是「缺什么：{长句}」这一种形态）
  expect(body.querySelectorAll('.ix-reason__item').length).toBe(3);
  // ★ 标签要**在本卡内**核：本页有三张等待卡，全局 `getByText('缺什么')` 会命中三处而报重复
  expect(body.textContent).toContain('缺什么');
});

test('P2-8 目录缺 QLT-003/025/026 时必须说「目录未找到」，不编状态', async () => {
  renderAccuracy([]);
  await waitSettled('accuracy-tab');

  expect(screen.getByTestId('accuracy-eval-accuracy-waiting').textContent).toContain(
    '目录中未找到 QLT-003'
  );
  expect(screen.getByTestId('accuracy-eval-missing').textContent).toContain('QLT-025');
});

test('P2-8 旧空壳报告的结论与图表都不得出现', async () => {
  const { container } = renderAccuracy();
  await waitSettled('accuracy-tab');

  // 旧 DEFAULT_MATRIX 推导出的 Cramér's V = 0.82：任何默认矩阵值都不得出现
  expect(container.textContent).not.toContain('0.82');
  // 旧趋势折线、热力图的图例/轴说明不得出现
  expect(screen.queryByText('行=实际 · 列=预测')).not.toBeInTheDocument();
  // 本页不得有任何 ECharts 实例承载旧的四块图
  expect(screen.queryByTestId('echart-stub')).not.toBeInTheDocument();
  expect(chartSpy.options).toHaveLength(0);
  // 顶部那条「准确率概览」单行摘要条（读 overallStats 字符串）也不得再出现
  expect(screen.queryByText('准确率概览')).not.toBeInTheDocument();
});

test('P2-8 代理信号区在标题上就写清「不是准确率」', async () => {
  renderAccuracy();
  await waitSettled('accuracy-tab');

  expect(screen.getByText(/代理信号（检索命中与用户反馈 · 不是准确率）/)).toBeInTheDocument();
  const caveat = screen.getByTestId('accuracy-proxy-caveat').textContent;
  expect(caveat).toContain('不是');
  expect(caveat).toContain('覆盖率不足时不能反推整体满意度或正确率');
});

test('P2-8 拒答率 QLT-027 与转兜底率 BUS-003 不得作为指标行 / KPI 进入本页', async () => {
  const { container } = renderAccuracy();
  await waitSettled('accuracy-tab');

  // ★ 断言对象是「有没有把它们当指标呈现」，不是「有没有提到它们」：
  //   口径说明里必须提到它们被放去了哪里，否则读者会以为漏了。
  expect(screen.queryByTestId('accuracy-kpi-QLT-027')).not.toBeInTheDocument();
  expect(screen.queryByTestId('accuracy-kpi-BUS-003')).not.toBeInTheDocument();
  expect(screen.getByTestId('accuracy-proxy-table').textContent).not.toContain('QLT-027');
  expect(screen.getByTestId('accuracy-proxy-table').textContent).not.toContain('BUS-003');
  expect(screen.queryByTestId('accuracy-proxy-table')).not.toBeNull();
  // 代理信号区的 4 张 KPI 恰为 QLT-011/021/022/023，没有第 5 项混入
  expect(screen.getByTestId('accuracy-kpi-QLT-011')).toBeInTheDocument();
  expect(container.querySelectorAll('[data-testid^="accuracy-kpi-"]')).toHaveLength(4);
  expect(screen.getByTestId('accuracy-proxy-caveat').textContent).toContain('归入诊断与业务质量线索');
});

test('P2-8 代理信号四张 KPI 逐项标量纲，占比与计数不混', async () => {
  renderAccuracy();
  await waitSettled('accuracy-tab');

  expect(screen.getByTestId('accuracy-kpi-QLT-011').textContent).toContain('占比');
  expect(screen.getByTestId('accuracy-kpi-QLT-021').textContent).toContain('计数');
  expect(screen.getByTestId('accuracy-kpi-QLT-022').textContent).toContain('计数');
  expect(screen.getByTestId('accuracy-kpi-QLT-023').textContent).toContain('占比');
});

test('P2-8 不渲染混淆矩阵（无样本时必须显式等待，不得用默认矩阵填充）', async () => {
  renderAccuracy();
  await waitSettled('accuracy-tab');

  const removed = screen.getByTestId('accuracy-removed-blocks');
  expect(removed.getAttribute('data-count')).toBe('3');
  expect(removed.textContent).toContain('不渲染矩阵');
  expect(removed.textContent).toContain('默认矩阵兜底');
  // 本页不得有任何图表实例（旧的趋势折线与热力图路径都已移除）
  expect(screen.queryByTestId('echart-stub')).not.toBeInTheDocument();
  expect(chartSpy.options).toHaveLength(0);
});

test('P2-8 无观测点的行显示「—」且状态为 NO_DATA，不当成 0 准确率', async () => {
  renderAccuracy();
  await waitSettled('accuracy-tab');

  const card = screen.getByTestId('accuracy-kpi-QLT-011');
  expect(card.getAttribute('data-has-value')).toBe('0');
  expect(card.getAttribute('data-state')).toBe('NO_DATA');
  expect(card.textContent).toContain('—');
});

test('P2-8 判定档只信后端的 ruleDefined（现场为 0 ⇒ none）', async () => {
  renderAccuracy();
  await waitSettled('accuracy-tab');

  const readiness = screen.getByTestId('accuracy-readiness');
  expect(readiness.getAttribute('data-verdict')).toBe('none');
  expect(readiness.getAttribute('data-rule-defined')).toBe('0');
  expect(screen.getByTestId('accuracy-verdict').textContent).toContain('没有');
});

test('P2-8 页头标记本页当前没有真实评测源（供下游与 E2E 对账）', async () => {
  renderAccuracy();
  await waitSettled('accuracy-tab');

  expect(screen.getByTestId('accuracy-tab').getAttribute('data-has-real-eval-source')).toBe('0');
  expect(screen.getByTestId('accuracy-tab').getAttribute('data-metric-count')).toBe('4');
});

test('P2-8 真实评测源一旦落地，标记必须能翻成 1（不是永久写死 0）', async () => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  const overview = overviewPayload(SNAP_ID);
  overview.coverage = coverageWithEvalGap().map((row) => ({
    ...row,
    queryStatus: 'FRESH',
    ruleStatus: 'DEFINED',
    value: row.metricId === 'QLT-025' ? 0 : row.metricId === 'QLT-026' ? 23 : 0.942,
    displayUnit: row.metricId === 'QLT-026' ? undefined : '%',
  }));
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockResolvedValue(accuracySlice(SNAP_ID));

  render(
    <InsightSnapshotProvider range="24h">
      <AccuracyTab />
    </InsightSnapshotProvider>
  );
  await waitSettled('accuracy-tab');

  // ★ 写死 '0' 会在评测源落地后继续宣称「没有源」，把新到的数据挡在页面之外，
  //   而这一位正是下游与 E2E 用来判断本页状态的地方。故由目录取值现算。
  expect(screen.getByTestId('accuracy-tab').getAttribute('data-has-real-eval-source')).toBe('1');
  const evaluations = screen.getByTestId('accuracy-measured-evaluations');
  expect(evaluations).toHaveTextContent('94.2%');
  expect(evaluations).toHaveTextContent('0%');
  expect(evaluations).toHaveTextContent('23');
  expect(screen.queryByText('所选时段暂无已标注的准确率样本')).not.toBeInTheDocument();
});

test('P2-8 取数失败：显式区分「没拿到数」与「答得不准」', async () => {
  const overview = overviewPayload(SNAP_ID);
  overview.coverage = coverageWithEvalGap();
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockRejectedValue(new Error('boom'));

  render(
    <InsightSnapshotProvider range="24h">
      <AccuracyTab />
    </InsightSnapshotProvider>
  );

  await waitFor(() => {
    expect(screen.getByTestId('accuracy-error')).toBeInTheDocument();
  }, WAIT);
  expect(screen.getByTestId('accuracy-error').textContent).toContain('不代表「模型答得不准」');
});

test('P2-8 加载中不显示任何 0 或结论；LOADING 与 NO_DATA 分开', async () => {
  const overview = overviewPayload(SNAP_ID);
  overview.coverage = coverageWithEvalGap();
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockReturnValue(new Promise(() => {}));

  render(
    <InsightSnapshotProvider range="24h">
      <AccuracyTab />
    </InsightSnapshotProvider>
  );

  await waitFor(() => {
    expect(screen.getByTestId('accuracy-tab').getAttribute('data-loading')).toBe('1');
  }, WAIT);
  expect(screen.getByTestId('accuracy-kpi-QLT-011').textContent).toContain('—');
  expect(screen.getByTestId('accuracy-verdict').textContent).toContain('尚未取到');
});
