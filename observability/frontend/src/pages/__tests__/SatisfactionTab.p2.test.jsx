import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { dispatchGlobalRefresh } from '../../lib/pageRefresh';
import { AuthContext } from '../../security/AuthContext';

/**
 * P2-6 — 用户满意度 TAB 迁移到统一受治理快照。
 *
 * 设计 39 §5.1 把本 Tab 拆成三个**互不相通**的分区，这份用例钉的就是「不许相通」：
 *   ① 回答级反馈（受治理，当窗）：QLT-021/022/023 + BUS-001；
 *   ② 会话级评价（**另一来源**：会话评分表，固定近 7 天，不随顶栏周期）——
 *      运行态实测这份数据是真的（satisfied=3 / neutral=2 / satisfiedRate=60.0），
 *      所以保留；但它与 ① 不是同一批样本，两处比率不得互相代入；
 *   ③ 低评价会话：脱敏 + 回放。
 *
 * 另外三条是设计点名的诚实性规则：
 *   - **反馈 0 与无评分分开**：QLT-021 本窗 0 条 ≠ QLT-023「当窗无观测点」；
 *   - **低覆盖率不外推整体满意**；
 *   - **会话级样本必须有分母**：`sessionSamples` 缺失时明说「口径未返回」，不得显示 0。
 */

const mocks = vi.hoisted(() => ({
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
  fetchSatisfaction: vi.fn(),
  fetchMetricBatch: vi.fn(),
  openSessionReplay: vi.fn(),
}));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchInsightSnapshot: mocks.fetchInsightSnapshot,
    refreshInsightSnapshot: mocks.refreshInsightSnapshot,
    fetchInsightTab: mocks.fetchInsightTab,
    fetchSatisfaction: mocks.fetchSatisfaction,
    fetchMetricBatch: mocks.fetchMetricBatch,
  };
});

vi.mock('../../utils/nav', async (importOriginal) => {
  const actual = await importOriginal();
  return { ...actual, openSessionReplay: mocks.openSessionReplay };
});

const chartSpy = vi.hoisted(() => ({ options: [] }));
vi.mock('../../components/charts/EChart', () => ({
  default: ({ option }) => {
    chartSpy.options.push(option);
    return <div data-testid="echart-stub" />;
  },
}));

// eslint-disable-next-line import/first
import * as display from '../satisfactionDisplay';
import SatisfactionTab, { maskUserId, SHOW_SESSION_RATING } from '../SatisfactionTab';
// eslint-disable-next-line import/first
import { InsightSnapshotProvider } from '../../context/InsightSnapshotContext';
// eslint-disable-next-line import/first
import { SNAP_ID, metricRow, overviewPayload, slicePayload, waitSettled, WAIT } from './insightSliceHarness';

/**
 * 2026-12-10：会话评价卡（①）曾按 `SHOW_SESSION_RATING=false` 从版面隐藏（display:none）。
 * 2026-12-13：主人裁决恢复显示（`true`），以下用例全部恢复执行。
 *
 * 这 6 条用例断言的是**这张卡的可见性与可访问角色**（图例 list、每日明细 table、重试按钮），
 * 卡被隐藏时它们不成立 —— 因此按**同一个开关**跳过，而不是把断言改成「隐藏元素也算可见」。
 * 注意：其中趋势/覆盖 3 条断言的是 WP-5 **双轴组合图**的行为（2026-12-13 已按新图更新），
 * 不是隐藏前的旧单图。
 */
const sessionRatingTest = SHOW_SESSION_RATING ? test : test.skip;
afterEach(() => vi.restoreAllMocks());

/** ① 现场 satisfaction 切片：BUS-001 有值（带 channel/handoff_reason），QLT-021/022/023 全 NO_DATA。 */
function satisfactionSlice(overrides = {}) {
  const rows = [
    metricRow({
      metricId: 'QLT-021',
      displayName: '答案点赞数',
      unit: '{count}',
      displayUnit: '条',
      value: 0,
      sampleSize: 2,
      ...(overrides['QLT-021'] || {}),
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
      ...(overrides['QLT-022'] || {}),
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
      ...(overrides['QLT-023'] || {}),
    }),
    metricRow({
      metricId: 'QLT-031',
      displayName: '已评价回答点赞占比',
      unit: '1',
      displayUnit: '%',
      value: 0,
      sampleSize: 2,
      ...(overrides['QLT-031'] || {}),
    }),
    metricRow({
      metricId: 'BUS-001',
      displayName: '主动转人工次数',
      unit: '{count}',
      displayUnit: '次',
      value: 3,
      sampleSize: 1,
      scope: { channel: 'app', handoff_reason: 'keyword' },
      ...(overrides['BUS-001'] || {}),
    }),
  ];
  return slicePayload('satisfaction', rows, overrides.snapshotId || SNAP_ID);
}

/** ① 回答级近 7 天反馈分布与趋势。 */
const SESSION_OK = {
  granularity: 'answer',
  distribution: { satisfied: 3, unsatisfied: 2 },
  sessionSamples: { rated: 5, unrated: 17, total: 22, ratedRate: 22.7 },
  satisfiedRate: 60.0,
  trend: [
    { date: '2026-09-11', satisfiedRate: 55.0 },
    { date: '2026-09-12', satisfiedRate: 60.0 },
  ],
  unsatisfiedReasons: [
    { reason: '答非所问', count: 8, percentage: 53.3 },
    { reason: '响应太慢', count: 7, percentage: 46.7 },
  ],
  lowScoreSessions: [
    { systemKey: 'bank', producer: 'fixture-source', sessionId: 'sess-abcdef', userId: 'user-123456', domain: '转账', rating: 2, reason: '答非所问', duration: '3分12秒' },
  ],
};

function pieOption() {
  return chartSpy.options.find(
    (option) => option?.series?.some((series) => series.id === 'unsatisfied-reasons')
  );
}

function lineOption() {
  return chartSpy.options.find(
    (option) => Array.isArray(option?.series) && option.series.some((s) => s && s.type === 'line')
  );
}

test.each([
  [{ satisfied: 0, unsatisfied: 0 }, { rated: 0, unrated: 0, total: 0 }, 1, false],
  [{ satisfied: 3 }, { rated: 3, unrated: null, total: null }, 0, true],
  [{}, undefined, 0, false],
])('回答反馈区分零样本、部分评分和未取到评分 %o', async (distribution, sessionSamples, emptyCount, incomplete) => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  renderSatisfaction({ session: { distribution, sessionSamples, trend: [] } });
  await waitFor(() => expect(screen.getByTestId('satisfaction-session-hooks')).toHaveAttribute('data-loading', '0'));
  expect(screen.queryAllByText('暂无已评样本', { exact: true })).toHaveLength(emptyCount);
  expect(Boolean(screen.queryByText('评分分布数据不完整，暂不计算占比'))).toBe(incomplete);
  expect(screen.queryByTestId('insight-rating-distribution')).not.toBeInTheDocument();
});

test.each([
  [300, 1],
  [50000, 1],
])('回答反馈只保留分布图，不再渲染与左图重复的点赞/点踩计数条（%i 个已评）', async (rated, unsatisfiedCount) => {
  const { container } = renderSatisfaction({ session: {
    ...SESSION_OK,
    distribution: { satisfied: rated - unsatisfiedCount, unsatisfied: unsatisfiedCount },
    sessionSamples: { rated, unrated: 0, total: rated },
  } });

  await screen.findByTestId('insight-rating-distribution');
  expect(container.querySelector('.ix-bars')).toBeNull();
  expect(screen.queryByText(/^占已评 /)).not.toBeInTheDocument();
});

sessionRatingTest.each([false, true])('会话评价覆盖保留零会话和缺失日期（诊断=%s）', async diagnostics => {
  setObsDisplayOptions({ showInsightDiagnostics: diagnostics });
  renderSatisfaction({ session: {
    ...SESSION_OK, sessionSamples: { rated: 0, unrated: 5, total: 5 },
    distribution: { satisfied: 0, neutral: 0, unsatisfied: 0 },
    trend: [
      { date: '2026-09-14', rated: 0, unrated: 3, total: 3 },
      { date: '2026-09-15', rated: 0, unrated: 0, total: 0 },
      { date: '2026-09-16' },
      { date: '2026-09-17', rated: 0, unrated: 2, total: 2 },
    ],
  } });

  await waitFor(() => {
    const coverage = chartSpy.options.find(option => option.series?.some(series => series.stack === 'sessions'));
    expect(coverage.xAxis.data).toEqual(['2026-09-14', '2026-09-15', '2026-09-16', '2026-09-17']);
    expect(coverage.series.map(series => series.data)).toEqual([[0, 0, null, 0], [3, 0, null, 2]]);
  });
  expect(screen.getByTestId('insight-rating-distribution')).toHaveTextContent('0%');
  expect(screen.getByTestId('insight-rating-distribution')).toHaveAccessibleName('回答评价覆盖 · 已评价 0 / 5');
  expect(screen.queryByTestId('satisfaction-answer-table')).not.toBeInTheDocument();

  const summary = screen.getByText('每日评价明细', { exact: true });
  expect(summary.closest('details')).not.toHaveAttribute('open');
  fireEvent.click(summary);
  const details = within(screen.getByRole('table', { name: '每日评价明细' }));
  const values = details.getAllByRole('row').slice(1)
    .map(row => within(row).getAllByRole('cell').map(cell => cell.textContent));
  expect(values).toEqual([
    ['2026-09-14', '—', '0 / 3'],
    ['2026-09-15', '—', '0 / 0'],
    ['2026-09-16', '—', '—'],
    ['2026-09-17', '—', '0 / 2'],
  ]);
});

test.each([
  { satisfied: 3 },
  { satisfied: 3, unsatisfied: 0 },
])('评分档缺失或合计对不上已评样本时不展示占比 %o', async distribution => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  const { container } = renderSatisfaction({ session: { ...SESSION_OK, distribution } });
  expect(await screen.findByText('评分分布数据不完整，暂不计算占比')).toBeInTheDocument();
  expect(screen.getByTestId('insight-rating-distribution')).toHaveAccessibleName('回答评价覆盖 · 已评价 5 / 22');
  expect(container.querySelector('.ix-bars')).toBeNull();
  expect(screen.queryByText(/^占已评 /)).not.toBeInTheDocument();
});

function renderSatisfaction({ slice, session = SESSION_OK, permissions } = {}) {
  const overview = overviewPayload(SNAP_ID);
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockResolvedValue(slice || satisfactionSlice());
  mocks.fetchSatisfaction.mockResolvedValue(session);
  const page = (
    <InsightSnapshotProvider range="24h">
      <SatisfactionTab />
    </InsightSnapshotProvider>
  );
  return render(permissions ? (
    <AuthContext.Provider value={{ hasPermission: (code) => permissions.includes(code) }}>{page}</AuthContext.Provider>
  ) : page);
}

beforeEach(() => {
  setObsDisplayOptions({ showInsightDiagnostics: true });
  chartSpy.options.length = 0;
  mocks.fetchInsightSnapshot.mockReset();
  mocks.refreshInsightSnapshot.mockReset();
  mocks.fetchInsightTab.mockReset();
  mocks.fetchSatisfaction.mockReset();
  mocks.fetchMetricBatch.mockReset();
  mocks.openSessionReplay.mockReset();
  mocks.refreshInsightSnapshot.mockResolvedValue({});
  mocks.fetchMetricBatch.mockResolvedValue({});
});

test.each([
  { observations: { 'BUS-001': { value: 2 }, 'QLT-021': { value: 0 } }, state: 'OBSERVED', stale: false },
  { observations: {}, state: 'NO_DATA', stale: false },
  { observations: undefined, state: 'STALE', stale: true },
])('回答反馈的历史提示跟随卡片状态 $state', async ({ observations, state, stale }) => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  const slice = satisfactionSlice({ 'BUS-001': { value: 1, queryStatus: 'STALE', ruleStatus: 'STALE_REFERENCE_ONLY' } });
  slice.metrics = slice.metrics.map((row) => ({ ...row, queryStatus: 'STALE', ruleStatus: 'STALE_REFERENCE_ONLY' }));
  renderSatisfaction({ slice: { ...slice, observations } });
  await waitSettled('satisfaction-tab');

  expect(screen.getByTestId('satisfaction-kpi-BUS-001')).toHaveAttribute('data-state', state);
  expect(Boolean(screen.queryByTestId('satisfaction-stale-banner'))).toBe(stale);
});

test('P2-6 回答级反馈只消费 v2 切片，不再走 fetchMetricBatch 的第二个时间窗', async () => {
  renderSatisfaction();
  await waitSettled('satisfaction-tab');

  expect(mocks.fetchInsightTab.mock.calls[0][0]).toBe('satisfaction');
  expect(mocks.fetchMetricBatch).not.toHaveBeenCalled();
});

test('同一快照内一次顶栏刷新只重读一次各数据源', async () => {
  renderSatisfaction();
  await waitSettled('satisfaction-tab');
  await screen.findByText('已评 5 / 未评 17 / 共 22 条回答（已评占比 22.73%）。');
  mocks.fetchInsightSnapshot.mockClear();
  mocks.fetchInsightTab.mockClear();
  mocks.fetchSatisfaction.mockClear();
  mocks.fetchSatisfaction.mockResolvedValue({ ...SESSION_OK,
    sessionSamples: { rated: 5, unrated: 20, total: 25, ratedRate: 20 } });

  await act(async () => { dispatchGlobalRefresh(); });

  expect(mocks.fetchInsightSnapshot).toHaveBeenCalledTimes(1);
  expect(mocks.fetchInsightTab).toHaveBeenCalledTimes(1);
  expect(mocks.fetchInsightTab).toHaveBeenCalledWith('satisfaction', expect.objectContaining({ snapshotId: SNAP_ID }));
  expect(mocks.fetchSatisfaction).toHaveBeenCalledTimes(1);
  expect(await screen.findByText('已评 5 / 未评 20 / 共 25 条回答（已评占比 20%）。')).toBeInTheDocument();
});

test('P2-6 反馈 0 与「当窗无观测点」必须分开说清，不得混成同一件事', async () => {
  renderSatisfaction();
  await waitSettled('satisfaction-tab');

  const notes = screen.getByTestId('satisfaction-zero-notes').textContent;
  // QLT-031 有值 0 ⇒ 「确实一条都没有」
  expect(notes).toContain('QLT-031');
  expect(notes).toContain('确实一条都没有');
  // QLT-023 无观测点 ⇒ 既不是 0 也不是有反馈
  expect(notes).toContain('QLT-023');
  expect(notes).toContain('当窗无观测点');
});

test('P2-6 有值 0 的卡片 data-has-value 为 1（0 是合法观测，不是缺数据）', async () => {
  renderSatisfaction();
  await waitSettled('satisfaction-tab');

  const card = screen.getByTestId('satisfaction-kpi-QLT-031');
  expect(card.getAttribute('data-has-value')).toBe('1');
  expect(card.textContent).toContain('0');
});

test('P2-6 覆盖率缺失时不外推「整体满意」，且明说无法判断覆盖面', async () => {
  renderSatisfaction();
  await waitSettled('satisfaction-tab');

  const caveat = screen.getByTestId('satisfaction-coverage-caveat').textContent;
  expect(caveat).toContain('不得由点赞数反推「整体满意」');
});

test('P2-6 覆盖率不足 100% 时给出反推禁令', async () => {
  renderSatisfaction({ slice: satisfactionSlice({ 'QLT-023': { value: 0.42, sampleSize: 2, queryStatus: 'STALE', ruleStatus: 'STALE_REFERENCE_ONLY' } }) });
  await waitSettled('satisfaction-tab');

  const caveat = screen.getByTestId('satisfaction-coverage-caveat').textContent;
  expect(caveat).toContain('42%');
  expect(caveat).toContain('不得据此外推整体满意度');
});

test('P2-6 覆盖率满分时不出现多余禁令（避免噪声提示）', async () => {
  renderSatisfaction({ slice: satisfactionSlice({ 'QLT-023': { value: 1, sampleSize: 2, queryStatus: 'FRESH', ruleStatus: 'DEFINED' } }) });
  await waitSettled('satisfaction-tab');

  expect(screen.queryByTestId('satisfaction-coverage-caveat')).not.toBeInTheDocument();
});

test('P2-6 会话级样本带出已评 / 未评 / 总数，覆盖率不足时不得只报满意率', async () => {
  renderSatisfaction();
  await waitSettled('satisfaction-tab');

  const text = screen.getByTestId('satisfaction-session-samples').textContent;
  expect(text).toContain('已评 5');
  expect(text).toContain('未评 17');
  expect(text).toContain('共 22');
  expect(text).toContain('22.73%');
  const hooks = screen.getByTestId('satisfaction-session-hooks');
  expect(hooks.getAttribute('data-unrated')).toBe('17');
  expect(hooks.getAttribute('data-total')).toBe('22');
});

test.each([
  [{ rated: 1, unrated: 2499, total: 2500, ratedRate: 0 }, '0.04%'],
  [{ rated: 1, unrated: 49999, total: 50000, ratedRate: 0 }, '<0.01%'],
  [{ rated: 0, unrated: 2500, total: 2500, ratedRate: 0 }, '0%'],
  [{ rated: 0, unrated: 0, total: 0, ratedRate: 0 }, '不可计算'],
  [{ rated: 1, unrated: 2499, ratedRate: 0 }, '不可计算'],
  [{ rated: 1, unrated: 2498, total: 2500, ratedRate: 0 }, '不可计算'],
])('已评会话覆盖按有效分母计算：%o', async (sessionSamples, rate) => {
  renderSatisfaction({ session: {
    sessionSamples,
    distribution: { satisfied: sessionSamples.rated, neutral: 0, unsatisfied: 0 },
    trend: [],
  } });
  await waitFor(() => expect(screen.getByTestId('satisfaction-session-samples'))
    .toHaveTextContent(`已评占比 ${rate}）。`), WAIT);
});

test('P2-6 后端未返回 sessionSamples 时必须说「口径未返回」，不得显示 0 个未评', async () => {
  renderSatisfaction({ session: { ...SESSION_OK, sessionSamples: undefined } });
  await waitSettled('satisfaction-tab');

  const text = screen.getByTestId('satisfaction-session-samples').textContent;
  expect(text).toContain('样本口径未返回');
  expect(text).not.toContain('未评 0');
  expect(screen.getByTestId('satisfaction-session-hooks').getAttribute('data-has-samples')).toBe('0');
});

test('P2-6 差评原因读 unsatisfiedReasons（AIINS-P0-06 回归），饼图拿到真实原因与计数', async () => {
  vi.spyOn(display, 'SHOW_DISLIKE_REASONS', 'get').mockReturnValue(true);
  renderSatisfaction();
  await waitSettled('satisfaction-tab');

  await waitFor(() => {
    expect(pieOption()).toBeTruthy();
  }, WAIT);
  const data = pieOption().series.find((s) => s.type === 'pie').data;
  expect(data).toEqual([
    { name: '答非所问', value: 8 },
    { name: '响应太慢', value: 7 },
  ]);
  const legend = within(screen.getByRole('list', { name: '不满意原因分布（会话级）' }));
  const [first, second] = legend.getAllByRole('listitem').map(item => within(item));
  expect(first.getByText('答非所问')).toBeVisible();
  expect(first.getByText('8', { exact: true })).toBeVisible();
  expect(first.getByText('53.33%')).toBeVisible();
  expect(second.getByText('46.67%')).toBeVisible();
});

test('差评原因突出最常见的四类，并可展开低频原因查看原始计数与占比', async () => {
  vi.spyOn(display, 'SHOW_DISLIKE_REASONS', 'get').mockReturnValue(true);
  const unsatisfiedReasons = [
    { reason: '等待过久', count: 1 },
    { reason: '内容偏离问题', count: 2 },
    { reason: '业务办理失败', count: 157 },
    { reason: '页面跳转失败', count: 10 },
    { reason: '费用信息不全', count: 3 },
    { reason: '流程复杂', count: 4 },
    { reason: '转人工等待过长', count: 15 },
  ];
  renderSatisfaction({ session: {
    ...SESSION_OK,
    distribution: { satisfied: 0, neutral: 0, unsatisfied: 192 },
    sessionSamples: { rated: 192, unrated: 0, total: 192, ratedRate: 100 },
    unsatisfiedReasons,
  } });
  await waitFor(() => expect(pieOption()).toBeTruthy(), WAIT);

  const option = pieOption();
  const { data } = option.series.find(series => series.type === 'pie');
  expect(data.map(({ name, value }) => [name, value])).toEqual([
    ['业务办理失败', 157], ['转人工等待过长', 15], ['页面跳转失败', 10], ['流程复杂', 4], ['其他原因（3 类）', 6],
  ]);
  expect(data.reduce((sum, item) => sum + item.value, 0)).toBe(192);
  expect(new Set(option.color.slice(0, data.length)).size).toBe(data.length);

  const legend = screen.getByRole('list', { name: '不满意原因分布（会话级）' });
  expect(within(legend).getAllByRole('listitem')[0]).toHaveTextContent('81.77%');
  expect(within(legend).getAllByRole('listitem').at(-1)).toHaveTextContent('3.13%');
  const summary = screen.getByText('查看其他原因');
  expect(summary.closest('details')).not.toHaveAttribute('open');
  fireEvent.click(summary);
  const details = screen.getByRole('list', { name: '其他原因（3 类）' });
  const [first, second, third] = within(details).getAllByRole('listitem');
  expect(first).toHaveTextContent(/费用信息不全.*3.*1\.56%/);
  expect(second).toHaveTextContent(/内容偏离问题.*2.*1\.04%/);
  expect(third).toHaveTextContent(/等待过久.*1.*0\.52%/);
});

test('P2-6 会话满意度趋势读 [{date,satisfiedRate}]，不得退回默认周轴', async () => {
  renderSatisfaction();
  await waitSettled('satisfaction-tab');

  await waitFor(() => {
    expect(lineOption()).toBeTruthy();
  }, WAIT);
  const line = lineOption();
  expect(line.xAxis.data).toEqual(['2026-09-11', '2026-09-12']);
  expect(line.xAxis.axisLabel.formatter('2026-09-11')).toBe('09-11');
  expect(line.xAxis.axisLabel.formatter('#1')).toBe('#1');
  expect(line.series.find((s) => s.type === 'line').data).toEqual([55.0, 60.0]);
  expect(line.xAxis.data).not.toContain('周一');
});

sessionRatingTest('满意率趋势提示和可展开明细按日期保留已评、总样本、实测零和缺失', async () => {
  renderSatisfaction({ session: {
    ...SESSION_OK,
    trend: [
      { date: '2026-09-11', satisfiedRate: 100, rated: 1, unrated: 99, total: 100 },
      { date: '2026-09-12', satisfiedRate: 0, rated: 10, unrated: 0, total: 10 },
      { date: '2026-09-13', satisfiedRate: null, rated: 0, unrated: 10, total: 10 },
      { date: '2026-09-14', satisfiedRate: 60 },
      { date: '2026-09-15', satisfiedRate: 0.04, rated: 2500, unrated: 0, total: 2500 },
      { date: '2026-09-16', satisfiedRate: 0.002, rated: 50000, unrated: 0, total: 50000 },
    ],
  } });
  await waitFor(() => expect(lineOption()).toBeTruthy(), WAIT);
  const line = lineOption();
  // 双轴组合图（WP-5）：axis 触发时 ECharts 把**全部 series 的点**一起交给 formatter。
  const help = line.xAxis.data.map((axisValue, index) => {
    const points = line.series.map(series => ({
      seriesName: series.name,
      axisValue,
      axisValueLabel: line.xAxis.axisLabel.formatter(axisValue),
      value: series.data[index],
    }));
    return line.tooltip.formatter(points);
  });
  expect(help).toEqual([
    '2026-09-11\n已评价 1 / 100\n点赞率 100%',
    '2026-09-12\n已评价 10 / 10\n点赞率 0%',
    '2026-09-13\n已评价 0 / 10\n点赞率 —',
    '2026-09-14\n点赞率 60%',
    '2026-09-15\n已评价 2,500 / 2,500\n点赞率 0.04%',
    '2026-09-16\n已评价 50,000 / 50,000\n点赞率 <0.01%',
  ]);

  const summary = screen.getByText('每日评价明细', { exact: true });
  expect(summary.closest('details')).not.toHaveAttribute('open');
  fireEvent.click(summary);
  const details = within(screen.getByRole('table', { name: '每日评价明细' }));
  const values = details.getAllByRole('row').slice(1)
    .map(row => within(row).getAllByRole('cell').map(cell => cell.textContent));
  expect(values).toEqual([
    ['2026-09-11', '100%', '1 / 100'],
    ['2026-09-12', '0%', '10 / 10'],
    ['2026-09-13', '—', '0 / 10'],
    ['2026-09-14', '60%', '—'],
    ['2026-09-15', '0.04%', '2,500 / 2,500'],
    ['2026-09-16', '<0.01%', '50,000 / 50,000'],
  ]);
});

test('P2-6 两区窗口必须分别标注：当窗受治理指标同窗，趋势区固定近 7 天', async () => {
  renderSatisfaction();
  await waitSettled('satisfaction-tab');

  expect(screen.getByText(/回答级反馈（受治理指标 · 与页头同窗）/)).toBeInTheDocument();
  expect(screen.getByText('回答级 · 近 7 天')).toBeInTheDocument();
  expect(
    screen.getByText(/两处的比率不得互相代入/)
  ).toBeInTheDocument();
});

test('P2-6 低评价会话的用户标识必须脱敏，完整账号不得出现在页面上', async () => {
  const { container } = renderSatisfaction();
  await waitSettled('satisfaction-tab');

  expect(container.textContent).not.toContain('user-123456');
  expect(screen.getByTestId('satisfaction-low-sessions').textContent).toContain('us***6');
});

test('maskUserId 对短 ID 也不得原样输出（长度不足时统一打掩码）', () => {
  expect(maskUserId('u1')).toBe('u***');
  expect(maskUserId('user-123456')).toBe('us***6');
  expect(maskUserId(null)).toBe('—');
});

test('P2-6 回放按钮接通 nav.openSessionReplay，不再是一个假的 cursor:pointer', async () => {
  renderSatisfaction({ permissions: ['OBS_INSIGHT_READ', 'OBS_SESSION_READ'] });
  await waitSettled('satisfaction-tab');

  fireEvent.click(screen.getByTestId('satisfaction-replay-sess-abcdef'));
  expect(mocks.openSessionReplay).toHaveBeenCalledWith('sess-abcdef', { systemKey: 'bank', producer: 'fixture-source' });
});

test('只有洞察权限时保留低评价明细并隐藏回放列', async () => {
  renderSatisfaction({ permissions: ['OBS_INSIGHT_READ'] });
  await screen.findByText('us***6');
  const html = screen.getByTestId('satisfaction-low-sessions').innerHTML;
  expect(html).not.toMatch(/sess-abcdef|fixture-source|user-123456/);
  const table = within(screen.getByTestId('satisfaction-low-sessions'));
  expect(table.getByText('us***6')).toBeInTheDocument();
  expect(table.queryByRole('columnheader', { name: '回放' })).not.toBeInTheDocument();
  expect(table.queryByRole('button', { name: '查看回放' })).not.toBeInTheDocument();
});

test('回放授权不能补全缺失的生产者，也不能把用户标识用作行键', async () => {
  const session = { ...SESSION_OK, lowScoreSessions: [0, 1].map(() => ({
    ...SESSION_OK.lowScoreSessions[0], producer: undefined,
  })) };
  renderSatisfaction({ session, permissions: ['OBS_INSIGHT_READ', 'OBS_SESSION_READ'] });
  await waitSettled('satisfaction-tab');
  const table = screen.getByTestId('satisfaction-low-sessions');
  expect(table.innerHTML).not.toMatch(/sess-abcdef|user-123456/);
  expect(Array.from(table.querySelectorAll('[data-row-key]'), row => row.dataset.rowKey)).toEqual(['0', '1']);
  const actions = within(table).getAllByRole('button', { name: '查看回放' });
  expect(actions).toHaveLength(2);
  actions.forEach(button => expect(button).toBeDisabled());
});

test('同系统的同名会话按生产者区分，分别打开对应回放', async () => {
  const session = { ...SESSION_OK, lowScoreSessions: ['producer-a', 'producer-b'].map(producer => ({
    ...SESSION_OK.lowScoreSessions[0], systemKey: 'bank', producer, reason: producer,
  })) };
  renderSatisfaction({ session, permissions: ['OBS_INSIGHT_READ', 'OBS_SESSION_READ'] });
  await screen.findByText('producer-b');

  const table = within(screen.getByTestId('satisfaction-low-sessions'));
  for (const producer of ['producer-a', 'producer-b']) {
    const row = table.getByRole('row', { name: new RegExp(producer) });
    expect(row).toHaveAttribute('data-row-key', JSON.stringify(['bank', producer, 'sess-abcdef']));
    fireEvent.click(within(row).getByRole('button', { name: '查看回放' }));
    expect(mocks.openSessionReplay).toHaveBeenLastCalledWith('sess-abcdef', { systemKey: 'bank', producer });
  }
});

sessionRatingTest('会话评价取数失败时隐藏空样本提示，重试只刷新会话评价', async () => {
  const overview = overviewPayload(SNAP_ID);
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockResolvedValue(satisfactionSlice());
  mocks.fetchSatisfaction.mockRejectedValueOnce(new Error('sat down')).mockResolvedValue(SESSION_OK);

  render(
    <InsightSnapshotProvider range="24h">
      <SatisfactionTab />
    </InsightSnapshotProvider>
  );
  await waitSettled('satisfaction-tab');

  const warning = await screen.findByTestId('satisfaction-session-error');
  expect(warning).toHaveTextContent('回答反馈暂时无法加载');
  expect(screen.queryByTestId('satisfaction-session-samples')).not.toBeInTheDocument();
  expect(screen.queryByText('暂无已评样本')).not.toBeInTheDocument();
  expect(screen.queryByTestId('satisfaction-low-sessions')).not.toBeInTheDocument();
  expect(screen.getByTestId('satisfaction-kpis').querySelectorAll('[data-testid^="satisfaction-kpi-"]')).toHaveLength(3);
  const overviewCalls = mocks.fetchInsightSnapshot.mock.calls.length;
  const sliceCalls = mocks.fetchInsightTab.mock.calls.length;
  fireEvent.click(within(warning).getByRole('button', { name: '重试加载回答反馈' }));
  expect(await screen.findByTestId('insight-rating-distribution')).toBeInTheDocument();
  expect(screen.queryByTestId('satisfaction-session-error')).not.toBeInTheDocument();
  expect(mocks.fetchSatisfaction).toHaveBeenCalledTimes(2);
  expect(mocks.fetchInsightSnapshot).toHaveBeenCalledTimes(overviewCalls);
  expect(mocks.fetchInsightTab).toHaveBeenCalledTimes(sliceCalls);
});

test('P2-6 受治理取数失败：显式区分「没拿到数」与「本窗没有用户反馈」', async () => {
  const overview = overviewPayload(SNAP_ID);
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockRejectedValue(new Error('boom'));
  mocks.fetchSatisfaction.mockResolvedValue(SESSION_OK);

  render(
    <InsightSnapshotProvider range="24h">
      <SatisfactionTab />
    </InsightSnapshotProvider>
  );

  await waitFor(() => {
    expect(screen.getByTestId('satisfaction-error')).toBeInTheDocument();
  }, WAIT);
  expect(screen.getByTestId('satisfaction-error').textContent).toContain(
    '不代表「本窗没有用户反馈」'
  );
});

test('P2-6 判定档只信后端的 ruleDefined（现场为 0 ⇒ none）', async () => {
  renderSatisfaction();
  await waitSettled('satisfaction-tab');

  const readiness = screen.getByTestId('satisfaction-readiness');
  expect(readiness.getAttribute('data-verdict')).toBe('none');
  expect(readiness.getAttribute('data-rule-defined')).toBe('0');
  expect(screen.getByTestId('satisfaction-verdict').textContent).toContain('没有');
});

test('P2-6 加载中不显示任何 0 或结论；LOADING 与 NO_DATA 分开', async () => {
  const overview = overviewPayload(SNAP_ID);
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockReturnValue(new Promise(() => {}));
  mocks.fetchSatisfaction.mockReturnValue(new Promise(() => {}));

  render(
    <InsightSnapshotProvider range="24h">
      <SatisfactionTab />
    </InsightSnapshotProvider>
  );

  await waitFor(() => {
    expect(screen.getByTestId('satisfaction-tab').getAttribute('data-loading')).toBe('1');
  }, WAIT);
  expect(screen.getByTestId('satisfaction-kpi-QLT-031').textContent).toContain('—');
  expect(screen.getByTestId('satisfaction-session-hooks').getAttribute('data-loading')).toBe('1');
  expect(screen.getByTestId('satisfaction-session-samples').textContent).toContain('加载中');
  expect(screen.getByTestId('satisfaction-verdict').textContent).toContain('尚未取到');
});
