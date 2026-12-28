import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, test, vi } from 'vitest';

const mocks = vi.hoisted(() => ({
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
  fetchAgentPerformance: vi.fn(),
  fetchInsightsReport: vi.fn(),
  fetchInsightsActions: vi.fn(),
  refreshInsights: vi.fn(),
  fetchRootCause: vi.fn(),
  fetchSatisfaction: vi.fn(),
  fetchInsightAudit: vi.fn(),
  recordInsightAudit: vi.fn(),
  openSessionReplay: vi.fn(),
  navigate: vi.fn(),
  captureChartOption: vi.fn(),
}));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchInsightSnapshot: mocks.fetchInsightSnapshot,
    refreshInsightSnapshot: mocks.refreshInsightSnapshot,
    fetchInsightTab: mocks.fetchInsightTab,
    fetchAgentPerformance: mocks.fetchAgentPerformance,
    fetchInsightsReport: mocks.fetchInsightsReport,
    fetchInsightsActions: mocks.fetchInsightsActions,
    refreshInsights: mocks.refreshInsights,
    fetchRootCause: mocks.fetchRootCause,
    fetchSatisfaction: mocks.fetchSatisfaction,
    fetchInsightAudit: mocks.fetchInsightAudit,
    recordInsightAudit: mocks.recordInsightAudit,
  };
});

vi.mock('../../utils/nav', async (importOriginal) => {
  const actual = await importOriginal();
  return { ...actual, openSessionReplay: mocks.openSessionReplay };
});

vi.mock('react-router-dom', async (importOriginal) => {
  const actual = await importOriginal();
  return { ...actual, useNavigate: () => mocks.navigate };
});

vi.mock('../../components/charts/EChart', () => ({
  default: ({ option, onEvents }) => {
    mocks.captureChartOption(option, onEvents);
    return <div data-testid="echart-stub" />;
  },
}));

// eslint-disable-next-line import/first
import AIInsightsPage from '../AIInsightsPage';
// eslint-disable-next-line import/first
import DiagnosisUnified from '../../components/DiagnosisUnified';
// eslint-disable-next-line import/first
import AgentPerfTab from '../AgentPerfTab';
// eslint-disable-next-line import/first
import TokenCostTab from '../TokenCostTab';
// eslint-disable-next-line import/first
import SatisfactionTab from '../SatisfactionTab';
// eslint-disable-next-line import/first
import { InsightSnapshotProvider } from '../../context/InsightSnapshotContext';
// eslint-disable-next-line import/first
import { SystemScopeContext } from '../../context/SystemScopeContext';
// eslint-disable-next-line import/first
import { AuthContext } from '../../security/AuthContext';
// eslint-disable-next-line import/first
import { emit } from '../../utils/nav';
import { InsightAgentComparison, InsightCallLedger, InsightIntentUsage, InsightPerformanceRanking, InsightTrend } from '../../components/InsightDataPanels';
import { InsightSlowSessions, InsightTokenDistribution } from '../../components/InsightEvidencePanels';
import InsightRagPanel, { ragScopeLabel } from '../../components/InsightRagPanel';

const SNAP_ID = 'snap-framework-agnostic-2026-10-03';
const ALL_SYSTEMS = ['mbank-demo', 'mobile-bank-jiuwen-java', 'langchain-assistant'];

function scopeValue(systemKey) {
  return {
    mode: systemKey ? 'single' : 'all',
    selectedSystemKey: systemKey || null,
    readableSystemKeys: ALL_SYSTEMS,
    generation: systemKey ? 2 : 1,
    isLegacy: false,
    selectSystem: () => true,
    refreshScope: async () => null,
  };
}

function authValue() {
  return {
    user: { id: 'u1', username: 'admin', permissions: ['OBS_INSIGHT_READ', 'OBS_INSIGHT_ACTION'] },
    loading: false,
    hasPermission: () => true,
    hasAnyPermission: () => true,
  };
}

function overviewPayload(appliedSystems = ['mobile-bank-jiuwen-java']) {
  return {
    snapshotId: SNAP_ID,
    window: { range: '24h', from: '2026-10-02T00:00:00Z', to: '2026-10-03T00:00:00Z' },
    catalogVersion: '2026-09-14.8',
    sourceSha256: 'sha',
    ruleVersion: 'aiins-rules-2026-09-17.2',
    generatedAt: '2026-10-03T00:00:00Z',
    appliedSystems,
    coverage: [],
    dataReadiness: { withValue: 4, ruleDefined: 2, waiting: 0 },
    topInsights: [],
    historicalReferences: [],
    dataBacklog: { total: 4, bucketed: 4, autoJudged: 2, unclassified: 0, buckets: [] },
    tabSummaries: {},
  };
}

function metricRow(overrides = {}) {
  return {
    metricId: 'RUN-001',
    displayName: '端到端响应耗时 P95',
    statistic: 'P95',
    statisticWindow: '5m',
    unit: 'ms',
    displayUnit: '毫秒',
    value: 1850,
    sampleSize: 20,
    sliceCount: 1,
    scope: {},
    source: 'prometheus',
    queryStatus: 'FRESH',
    ruleStatus: 'DEFINED',
    ruleId: 'RULE-RUN-001',
    thresholdStatus: 'NORMAL',
    latestPointAt: '2026-10-03T00:00:00Z',
    pointAgeSeconds: 15,
    ...overrides,
  };
}

beforeEach(() => {
  setObsDisplayOptions({ showInsightDiagnostics: true });
  vi.clearAllMocks();
  mocks.fetchAgentPerformance.mockReset();
  mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload());
  mocks.refreshInsightSnapshot.mockResolvedValue(overviewPayload());
  mocks.fetchInsightAudit.mockResolvedValue({ hasAny: false });
  mocks.fetchInsightsReport.mockResolvedValue({
    slowSessions: {
      triggered: true,
      p90Seconds: 8.5,
      thresholdSeconds: 3.0,
      rows: [
        {
          sessionId: 'sess-jw-slow-1',
          systemKey: 'mobile-bank-jiuwen-java',
          durationSeconds: 9,
          turnCount: 2,
          intentFlow: '转账汇款',
          rootCauseCategory: 'LLM 调用慢',
          mainAgent: 'TransferAgent',
        },
      ],
    },
  });
  mocks.fetchInsightsActions.mockResolvedValue([]);
  mocks.fetchSatisfaction.mockResolvedValue({
    totalSessions: 10,
    satisfied: 6,
    neutral: 2,
    unsatisfied: 2,
    satisfiedRate: 60.0,
    sessionSamples: { rated: 10, unrated: 0, total: 10 },
    trend: [{ date: '2026-10-03', total: 10, satisfied: 6, satisfiedRate: 60.0 }],
    lowScoreSessions: [
      {
        sessionId: 'sess-jw-unsat-1',
        systemKey: 'mobile-bank-jiuwen-java',
        producer: 'jiuwen-prod',
        userId: 'user1234',
        domain: '信用卡分期',
        rating: 'unsatisfied',
        reason: '响应超时',
        duration: '2m 5s',
        query: '分期手续费多少',
      },
    ],
    unsatisfiedReasons: [{ reason: '响应超时', count: 2 }],
  });
});

function renderViewerInsights(initialEntry = '/') {
  const permissions = ['OBS_INSIGHT_READ', 'OBS_METRICS_READ'];
  const viewer = {
    ...authValue(),
    user: { id: 'viewer', username: 'viewer', permissions },
    hasPermission: (permission) => permissions.includes(permission),
  };
  render(
    <MemoryRouter initialEntries={[initialEntry]}>
      <AuthContext.Provider value={viewer}>
        <SystemScopeContext.Provider value={scopeValue('mbank-demo')}>
          <AIInsightsPage />
        </SystemScopeContext.Provider>
      </AuthContext.Provider>
    </MemoryRouter>
  );
}

describe('AI Insights closed window and viewer access', () => {
  const closedWindow = { range: '24h', from: '2026-11-30T09:40:00Z', to: '2026-12-01T09:40:00Z', step: '5m' };
  const initialSnapshot = () => ({
    ...overviewPayload(['mbank-demo']),
    window: closedWindow,
    coverage: [metricRow({ metricId: 'BUS-017', queryStatus: 'NO_DATA', value: null })],
    dataReadiness: { withValue: 0, fresh: 0, stale: 0, noData: 1, ruleDefined: 0 },
  });

  test.each([
    ['accuracy', 'accuracy-tab', 'accuracy-error'],
    ['external', 'external-tab', 'external-error'],
    ['funnel', 'funnel-tab', 'funnel-error'],
    ['satisfaction', 'satisfaction-tab', 'satisfaction-error'],
    ['perf', 'agent-perf-tab', 'perf-error'],
    ['token', 'token-cost-tab', 'token-error'],
  ])('摘要请求失败后 %s 结束加载，重试恢复该页签', async (tabKey, root, error) => {
    const overview = initialSnapshot();
    mocks.fetchInsightSnapshot.mockRejectedValueOnce(new Error('fixture overview unavailable'))
      .mockResolvedValue(overview);
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: overview.snapshotId, tabKey, window: overview.window,
      appliedSystems: ['mbank-demo'], metrics: [],
    });
    renderViewerInsights(`/insight?tab=${tabKey}`);

    // accuracy 是首条用例且页签最重：空闲机器 1–4 秒，16 个 worker 满载时实测 8–18 秒。
    const alert = await screen.findByTestId(error, {}, { timeout: 15000 });
    expect(screen.getByTestId(root)).toHaveAttribute('data-loading', '0');
    expect(screen.queryByTestId(`${tabKey}-readiness`)).not.toBeInTheDocument();
    expect(mocks.fetchInsightTab).not.toHaveBeenCalled();
    fireEvent.click(within(alert).getByRole('button', { name: /重\s*试/ }));
    await waitFor(() => {
      expect(screen.queryByTestId(error)).not.toBeInTheDocument();
      expect(screen.getByTestId(root)).toHaveAttribute('data-loading', '0');
      expect(screen.getByTestId(`${tabKey}-readiness`)).toBeVisible();
      expect(mocks.fetchInsightTab).toHaveBeenCalledWith(tabKey, expect.objectContaining({
        snapshotId: overview.snapshotId, systemKey: 'mbank-demo',
      }));
    }, { timeout: 10000 });
  }, 40000);

  test('viewer sees the returned boundary, reloads by GET and can open a qualifying diagnosis', async () => {
    const findingId = 'BUS-017-replay';
    mocks.fetchInsightSnapshot
      .mockResolvedValueOnce(initialSnapshot())
      .mockResolvedValue({
        ...initialSnapshot(),
        snapshotId: 'snap-after-closure',
        window: { ...closedWindow, from: '2026-11-30T09:45:00Z', to: '2026-12-01T09:45:00Z' },
        coverage: [metricRow({ metricId: 'BUS-017', value: 0, thresholdStatus: 'RISK' })],
        dataReadiness: { withValue: 1, fresh: 1, stale: 0, ruleDefined: 1 },
        topInsights: [{
          insightId: findingId,
          metricId: 'BUS-017',
          severity: 'HIGH',
          conclusion: '卡片点击率低于阈值',
          links: [{ kind: 'metric', label: '指标全景', href: '/catalog?metricId=BUS-017' }],
        }],
      });

    renderViewerInsights();
    const windowStatus = await screen.findByTestId('insight-window');
    expect(windowStatus).toHaveTextContent('2026-11-30 17:40:00 至 2026-12-01 17:40:00');
    expect(windowStatus).toHaveTextContent(/最早可在 2026-12-01 17:45:00 闭合后重新读取/);
    expect(await screen.findByTestId('governed-current-empty', {}, { timeout: 6000 })).toHaveTextContent('已闭合窗口内暂无可用观测值');
    expect(screen.queryByTestId(`finding-link-${findingId}-metric`)).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '重新读取快照' }));
    const metricLink = await screen.findByTestId(`finding-link-${findingId}-metric`);
    expect(screen.getByTestId('insight-window')).toHaveTextContent('至 2026-12-01 17:45:00');
    expect(mocks.fetchInsightSnapshot).toHaveBeenCalledTimes(2);
    expect(mocks.fetchInsightSnapshot).toHaveBeenLastCalledWith(expect.objectContaining({ range: '24h', systemKey: 'mbank-demo' }));
    expect(mocks.refreshInsightSnapshot).not.toHaveBeenCalled();
    expect(screen.getByTestId(`finding-action-${findingId}-CONFIRMED`)).toBeDisabled();
    fireEvent.click(metricLink);
    const target = new URL(window.location.hash.slice(1), window.location.origin);
    expect(target.pathname).toBe('/catalog');
    expect(Object.fromEntries(target.searchParams)).toMatchObject({
      metricId: 'BUS-017',
      evidenceFrom: '2026-11-30T09:45:00.000Z',
      evidenceTo: '2026-12-01T09:45:00.000Z',
      evidenceStep: '5m',
    });
    expect(mocks.recordInsightAudit).not.toHaveBeenCalled();
    window.location.hash = '';
  });

  test('expired observations and gated samples are distinct from missing authorization', async () => {
    mocks.fetchInsightSnapshot.mockResolvedValue({
      ...initialSnapshot(),
      coverage: [
        metricRow({ metricId: 'BUS-017', value: 0, queryStatus: 'STALE', ruleStatus: 'STALE_REFERENCE_ONLY' }),
        metricRow({ metricId: 'RUN-004', sampleSize: 1, ruleStatus: 'SAMPLE_BELOW_MINIMUM' }),
      ],
      dataReadiness: { withValue: 2, fresh: 1, stale: 1, ruleDefined: 0, sampleBelowMinimum: 1 },
    });
    renderViewerInsights();
    const empty = await screen.findByTestId('governed-current-empty', {}, { timeout: 6000 });
    expect(empty).toHaveTextContent('1 项观测已过期，仅供历史参考');
    expect(empty).toHaveTextContent('1 项样本未达到规则要求');
    expect(screen.queryByTestId('governed-current-list')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '重新读取快照' })).toBeEnabled();
    expect(screen.queryByText('洞察快照访问被拒绝')).not.toBeInTheDocument();
  });

  test('403 renders an access error without rendering an empty observation or retrying as an action', async () => {
    mocks.fetchInsightSnapshot.mockRejectedValue(Object.assign(new Error('Forbidden'), { response: { status: 403 } }));
    renderViewerInsights();
    expect(await screen.findByText('洞察快照访问被拒绝')).toBeInTheDocument();
    expect(await screen.findByText('当前账号或系统范围暂无法读取洞察判定')).toBeInTheDocument();
    expect(screen.queryByTestId('governed-current-empty')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '重新读取快照' })).not.toBeInTheDocument();
    expect(mocks.refreshInsightSnapshot).not.toHaveBeenCalled();
  });
});

describe('AI Insights framework-agnostic behavior', () => {
  test('趋势横轴和悬浮时间使用相同的北京时间', () => {
    const at = '2026-10-03T05:05:00Z';
    render(<InsightTrend title="Token 用量趋势" observations={[
      { metricId: 'RUN-011', system: 'bank', points: [{ at, value: 0 }] },
    ]} labels={{ 'RUN-011': '输入 Token' }} unit=" Token" plotSinglePoint />);
    const { xAxis, tooltip } = mocks.captureChartOption.mock.lastCall[0];
    expect(xAxis.axisLabel.formatter(Date.parse(at))).toBe('13:05');
    expect(xAxis.axisPointer.label.formatter({ value: Date.parse(at) })).toBe('2026/10/03 13:05:00');
    expect(tooltip.valueFormatter(0)).toBe('0 Token');
  });

  test('覆盖率趋势保留真实零值，纵轴使用完整百分比量程', () => {
    render(<InsightTrend title="回答评价覆盖率" observations={[
      { metricId: 'QLT-023', system: 'bank', points: [
        { at: '2026-10-03T05:00:00Z', value: 0 }, { at: '2026-10-03T05:05:00Z', value: 0 },
      ] },
    ]} labels={{ 'QLT-023': '回答评价覆盖率' }} unit="%" />);
    const { yAxis, series } = mocks.captureChartOption.mock.lastCall[0];
    expect(yAxis).toMatchObject({ min: 0, max: 100, axisLabel: { formatter: '{value}%' } });
    expect(series[0].data.map(point => point[1])).toEqual([0, 0]);
  });

  test('只有一个观测点时，检索空结果率仍按查询类型区分同系统切片', () => {
    const at = '2026-10-03T05:05:00Z';
    const observation = { metricId: 'QLT-011', system: 'bank' };
    render(<InsightTrend title="检索空结果占比" testId="quality-trend" observations={[
      { ...observation, scope: { knowledge_base: 'catalog', query_type: 'keyword' }, points: [{ at, value: 0 }] },
      { ...observation, scope: { knowledge_base: 'catalog', query_type: 'hybrid' }, points: [{ at, value: 0.25 }] },
    ]} labels={{ 'QLT-011': '检索空结果占比' }} unit="%" />);
    const panel = within(screen.getByTestId('quality-trend'));
    expect(panel.getByText('bank · catalog · keyword').closest('.ix-observation')).toHaveTextContent('0%');
    expect(panel.getByText('bank · catalog · hybrid').closest('.ix-observation')).toHaveTextContent('25%');
  });

  test('Token 趋势单模型显示完整系列名，多模型使用可多选图例栏而非箭头翻页', () => {
    const first = { metricId: 'RUN-011', system: 'mobile-bank-jiuwen-java',
      model: 'qwen3.6-flash-2026-04-16', points: [{ at: '2026-10-03T05:05:00Z', value: 8 }] };
    const props = { title: 'Token 用量趋势', labels: { 'RUN-011': '输入 Token' }, unit: ' Token', plotSinglePoint: true };
    const { rerender } = render(<InsightTrend {...props} observations={[first]} />);
    const seriesName = `${first.model} · ${first.system}`;
    expect(screen.getByText(seriesName)).toBeVisible();
    expect(screen.queryByTestId('trend-series-legend')).not.toBeInTheDocument();
    expect(mocks.captureChartOption.mock.lastCall[0].legend).toBeUndefined();

    rerender(<InsightTrend {...props} observations={[first, { ...first, model: 'another-model' }]} />);
    const legendBar = screen.getByTestId('trend-series-legend');
    expect(within(legendBar).getByRole('button', { name: seriesName })).toHaveAttribute('aria-pressed', 'true');
    expect(within(legendBar).getByRole('button', { name: `another-model · ${first.system}` })).toHaveAttribute('aria-pressed', 'true');
    expect(mocks.captureChartOption.mock.lastCall[0].legend).toBeUndefined();
  });

  test('Token 趋势更改采样范围后保留当前指标的图例筛选', () => {
    const points = [{ at: '2026-10-03T05:05:00Z', value: 8 }, { at: '2026-10-03T05:10:00Z', value: 12 }];
    const labels = { 'RUN-011': '输入 Token', 'RUN-012': '输出 Token' };
    const observations = Object.keys(labels).flatMap(metricId => ['model-a', 'model-b'].map(model =>
      ({ metricId, model, system: 'bank', points })));
    render(<InsightTrend title="Token 用量趋势" observations={observations} labels={labels} unit=" Token"
      window={{ from: '2026-10-03T05:00:00Z', to: '2026-10-03T06:00:00Z' }} />);
    const chart = () => mocks.captureChartOption.mock.lastCall[0];
    const hiddenModel = chart().series[0].name;
    const keptModel = chart().series[1].name;
    const allSamples = chart().xAxis.min;

    fireEvent.click(screen.getByRole('button', { name: hiddenModel }));
    expect(chart().series.map(s => s.name)).toEqual([keptModel]);

    const focus = screen.getByRole('button', { name: '聚焦有采样区间' });
    fireEvent.click(focus);
    expect(chart().xAxis.min).not.toBe(allSamples);
    expect(chart().series.map(s => s.name)).toEqual([keptModel]);
    fireEvent.click(focus);
    expect(chart().xAxis.min).toBe(allSamples);
    expect(chart().series.map(s => s.name)).toEqual([keptModel]);

    const metrics = screen.getByRole('combobox', { name: '选择指标' });
    fireEvent.change(metrics, { target: { value: 'RUN-012' } });
    expect(chart().series.map(s => s.name)).toEqual([hiddenModel, keptModel]);
    fireEvent.change(metrics, { target: { value: 'RUN-011' } });
    expect(chart().series.map(s => s.name)).toEqual([keptModel]);
  });

  test('RAG 明细保留实际有值的时延百分位和空结果比例', () => {
    const at = '2026-10-03T05:05:00Z';
    const observation = (metricId, index, values) => ({ metricId, system: 'bank', scope: { index }, at, ...values });
    render(<InsightRagPanel observations={[
      observation('RUN-006', 'median', { p50: 0 }),
      observation('RUN-006', 'tail', { p99: 140 }),
      observation('RUN-006', 'preferred', { p50: 10, p95: 95, p99: 110 }),
      observation('RUN-006', 'value', { value: 20 }),
      observation('QLT-011', 'ratio', { value: 0 }),
    ]} />);
    const cell = (index, col) => within(screen.getByRole('row', { name: new RegExp(`索引 ${index}`) })).getAllByRole('cell')[col];
    expect(cell('median', 1)).toHaveTextContent('0 msP50');
    expect(cell('tail', 1)).toHaveTextContent('140 msP99');
    expect(cell('preferred', 1)).toHaveTextContent('95 msP95');
    expect(cell('value', 1)).toHaveTextContent(/^20 ms$/);
    expect(cell('ratio', 4)).toHaveTextContent(/^0%$/);
  });

  test('单样本显示实测值，明确区分 Trace 样本与无数据', () => {
    render(<InsightRagPanel observations={[
      { metricId: 'RUN-007', system: 'bank', scope: { rerank_model: 'xop3qwen8breranker' },
        count: 1, value: 149, p95: 250 },
      { metricId: 'RUN-006', system: 'bank', count: 0, value: 0 },
      { metricId: 'RUN-008', system: 'bank', count: 2.1052631578947367, value: 42, p95: 88 },
      { metricId: 'RUN-007', system: 'sparse', count: 1.0526315789473684, value: 250, p95: 485 },
    ]} calls={[{kind: 'RAG', name: 'RAG:retrieve', system: 'other', latencyP95: 12, latencySamples: 2}]} />);
    const cells = within(screen.getByRole('row', { name: /bank/ })).getAllByRole('cell');
    expect(cells[1]).toHaveTextContent('—');
    expect(cells[2]).toHaveTextContent('149 ms单次实测xop3qwen8breranker');
    expect(cells[2]).not.toHaveTextContent('P95');
    expect(screen.getByText('Trace 样本 2')).toBeInTheDocument();
    expect(cells[3]).toHaveTextContent('88 msP95估算样本数 2.11');
    const sparse = screen.getByRole('row', { name: /sparse/ });
    expect(sparse).toHaveTextContent('250 ms窗口均值估算样本数 1.05');
    expect(sparse).not.toHaveTextContent('单次实测');
    expect(sparse).not.toHaveTextContent('P95');
  });

  test('RAG 链路按系统横向汇总为一行以兼容多系统/多 Agent 场景', () => {
    const at = '2026-12-14T15:05:00Z';
    render(<InsightRagPanel observations={[
      { metricId: 'RUN-006', system: 'mbank-demo', scope: { index: 'demo-v1', query_type: 'text' }, at, p95: 11381.66 },
      { metricId: 'RUN-007', system: 'mbank-demo', scope: { rerank_model: 'local-v1', top_k: 3 }, at, p95: 0.95 },
      { metricId: 'RUN-008', system: 'mbank-demo', scope: { candidate_count: 8, top_k: 3 }, at, p95: 11381.66 },
      { metricId: 'RUN-006', system: 'mobile-bank-jiuwen-java', scope: { index: 'demo-v1', query_type: 'text' }, at, p95: 29000 },
    ]} />);
    const rows = within(screen.getByTestId('external-rag-observations')).getAllByRole('row');
    expect(rows).toHaveLength(3); // 1 header + 2 system rows
    const mbankCells = within(screen.getByRole('row', { name: /mbank-demo/ })).getAllByRole('cell');
    expect(mbankCells[1]).toHaveTextContent('11,381.66 msP95');
    expect(mbankCells[2]).toHaveTextContent('0.95 msP95');
    expect(mbankCells[3]).toHaveTextContent('11,381.66 msP95');
  });

  test('同系统多个 RUN-008 切片取最新观测，不再裂出只有总耗时的重复行', () => {
    const oldAt = '2026-12-14T15:05:00Z';
    const at = '2026-12-15T05:05:00Z';
    render(<InsightRagPanel observations={[
      { metricId: 'RUN-006', system: 'mobile-bank-jiuwen-java', at, p95: 485,
        scope: { index: 'demo-product-catalog-v1', vector_store: 'simple', query_type: 'text', top_k: '8' } },
      { metricId: 'RUN-007', system: 'mobile-bank-jiuwen-java', at, p95: 4.75,
        scope: { rerank_model: 'local-product-metadata-v1', top_k: '3', candidate_count: '8' } },
      { metricId: 'RUN-008', system: 'mobile-bank-jiuwen-java', at: oldAt, p95: 29000,
        scope: { top_k: '1', candidate_count: '0' } },
      { metricId: 'RUN-008', system: 'mobile-bank-jiuwen-java', at, p95: 1950,
        scope: { top_k: '1', candidate_count: '1' } },
      { metricId: 'QLT-011', system: 'mobile-bank-jiuwen-java', at, value: 0, scope: {} },
    ]} />);
    const rows = within(screen.getByTestId('external-rag-observations')).getAllByRole('row');
    expect(rows).toHaveLength(2); // 1 header + 1 system row
    const cells = within(rows[1]).getAllByRole('cell');
    expect(cells[1]).toHaveTextContent('485 msP95');
    expect(cells[2]).toHaveTextContent('4.75 msP95');
    expect(cells[3]).toHaveTextContent('1,950 msP95');
    expect(cells[4]).toHaveTextContent('0%');
    expect(rows[1]).not.toHaveTextContent('29,000');
  });

  test('RAG 空结果占比按知识库区分同系统同查询类型的明细', () => {
    const observation = { metricId: 'QLT-011', system: 'bank', at: '2026-10-03T05:05:00Z' };
    const scope = { query_type: 'hybrid', intent: 'TRANSFER', modality: 'text' };
    render(<InsightRagPanel observations={[
      { ...observation, scope: { ...scope, knowledge_base: 'products' }, value: 0 },
      { ...observation, scope: { ...scope, knowledge_base: 'services' }, value: 0.25 },
    ]} />);
    const products = screen.getByRole('row', { name: /知识库 products/ });
    expect(products).toHaveTextContent('查询类型 hybrid');
    expect(products).toHaveTextContent('业务意图');
    expect(products).toHaveTextContent('内容类型 text');
    expect(within(products).getByText('0%', { exact: true })).toBeVisible();
    const services = screen.getByRole('row', { name: /知识库 services/ });
    expect(within(services).getByText('25%', { exact: true })).toBeVisible();
  });

  test.each([
    ['RUN-006', 'index', '索引', ['scope-a', 'scope-b'], {}, ''],
    ['RUN-007', 'rerank_model', '重排模型', ['scope-a', 'scope-b'], {}, ''],
    ['RUN-006', 'query_type', '查询类型', ['text', 'hybrid'], { index: 'wealth' }, '索引 wealth · '],
  ])('同系统同 Top K 的 RAG 切片在明细和趋势中区分 %s %s', (metricId, dimension, label, names, scope, prefix) => {
    const observations = names.map((name, index) => ({
      metricId, system: 'bank', scope: { ...scope, [dimension]: name, top_k: '8' },
      at: '2026-10-03T05:05:00Z', p95: 100 + index,
      points: [{ at: '2026-10-03T05:00:00Z', value: 50 + index }, { at: '2026-10-03T05:05:00Z', value: 100 + index }],
    }));

    render(<><InsightRagPanel observations={observations} /><InsightTrend title="RAG 时延趋势"
      observations={observations} labels={{ [metricId]: 'RAG P95' }} unit=" ms" scopeLabel={ragScopeLabel} /></>);

    for (const name of names) expect(screen.getByText(`${prefix}${label} ${name} · 取前 8 条`)).toBeVisible();
    const { series } = mocks.captureChartOption.mock.lastCall[0];
    expect(series.map(item => item.name)).toEqual(names.map(name => `bank · ${prefix}${label} ${name} · 取前 8 条`));
    expect(series.map(item => item.data.at(-1)[1])).toEqual([100, 101]);
  });

  test.each([
    [{ inputTokens: 0, outputTokens: 0 }, '0', false],
    [{ inputTokens: 0, outputTokens: null }, '已记录 0 Token', true],
    [{ inputTokens: 12, outputTokens: 3, calls: 4, inputSamples: 4, outputSamples: 2 }, '已记录 15 Token', true],
  ])('Token 分布区分完整观测与部分用量 %o', (usage, total, partial) => {
    render(<InsightTokenDistribution rows={[{ intent: 'WEALTH_FILTER', ...usage }]} />);
    const distribution = screen.getByTestId('insight-token-distribution');
    expect(distribution.querySelector('.ix-evidence-total')).toHaveTextContent(total);
    const note = within(distribution).queryByText('部分输入或输出用量未记录。');
    expect(Boolean(note)).toBe(partial);
  });

  test('已归属 Token 分布用环形图和降序图例，标签含完整意图与真实用量', () => {
    render(<InsightTokenDistribution rows={[
      { intent: 'WEALTH_INTERPRET', inputTokens: 16, outputTokens: 4 },
      { intent: 'WEALTH_FILTER', inputTokens: 3, outputTokens: 0 },
    ]} />);
    const bars = within(screen.getByTestId('insight-token-bars'));
    const items = bars.getAllByRole('listitem');
    // 降序：20 Token 的理财解读排在 3 Token 的理财筛选之前。
    expect(items[0]).toHaveTextContent('理财解读');
    expect(items[0]).toHaveTextContent('20');
    expect(items[1]).toHaveTextContent('理财筛选');
    expect(items[1]).toHaveTextContent('3');
    expect(screen.queryByTestId('token-sampling-model')).not.toBeInTheDocument();
    const slices = screen.getByTestId('insight-token-ring').querySelectorAll('circle[stroke-dasharray]');
    expect(slices).toHaveLength(2);
    expect(parseFloat(slices[0].getAttribute('stroke-dasharray'))).toBeCloseTo(100 * 20 / 23);
    expect(items[0]).toHaveTextContent('86.96%');
    // 环形图不需要图例筛选，也不再有"图中显示 X / Y"的隐藏份额提示。
    expect(screen.queryByTestId('insight-token-visible-share')).not.toBeInTheDocument();
    expect(screen.queryByRole('group', { name: '已归属 Token 分布' })).not.toBeInTheDocument();
  });

  test('同名意图在 Token 条形与明细中均可区分', () => {
    const rows = [
      { intent: 'CHAT', inputTokens: 20, outputTokens: 0 },
      { intent: 'CHITCHAT', inputTokens: 5, outputTokens: 0 },
      { intent: 'TRANSFER', inputTokens: 0, outputTokens: 0 },
    ].map(row => ({ ...row, system: 'bank', model: 'test-model' }));
    render(<><InsightTokenDistribution rows={rows} /><InsightIntentUsage rows={rows} /></>);
    const bars = within(screen.getByTestId('insight-token-bars'));
    const items = bars.getAllByRole('listitem');
    expect(items[0]).toHaveTextContent('闲聊 · CHAT');
    expect(items[1]).toHaveTextContent('闲聊 · CHITCHAT');
    expect(items[0].textContent).not.toEqual(items[1].textContent);
    const details = within(screen.getByTestId('insight-intent-usage'));
    expect(details.getByRole('row', { name: /闲聊 · CHAT .*20 0/ })).toBeInTheDocument();
    expect(details.getByRole('row', { name: /闲聊 · CHITCHAT .*5 0/ })).toBeInTheDocument();
    expect(details.getByRole('cell', { name: '转账', exact: true })).toBeInTheDocument();
  });

  test('会话耗时区分 P90 样本量和较慢会话明细条数', () => {
    const measurement = { samples: 8, p90Ms: 5000, rows: [
      { system: 'bank', producer: 'app', sessionId: 'slow-1', startedAt: '2026-10-03T00:00:00Z', durationMs: 5000, turns: 1 },
    ] };
    const { rerender } = render(<InsightSlowSessions measurement={measurement} />);
    expect(screen.getByText('P90 样本 8 个会话')).toBeInTheDocument();
    expect(screen.getByText('较慢的会话 · 显示 1 条')).toBeInTheDocument();
    expect(screen.getAllByRole('row')).toHaveLength(2);
    rerender(<InsightSlowSessions measurement={{ ...measurement, rows: [] }} />);
    expect(screen.getByText('所选时段暂无慢会话明细')).toBeInTheDocument();
  });

  test('诊断 P95 排行保留仅有时延的 Agent', () => {
    render(<InsightAgentComparison rows={[
      { agent: 'bank/SlowRouter', calls: 3, latencySampleCount: 3, latencyP95: 6200, errorRate: null },
      { agent: 'bank/PairedAgent', calls: 3, latencySampleCount: 3, latencyP95: 2500, errorRate: 0 },
    ]} />);
    const ranking = within(screen.getByTestId('insight-agent-comparison'));
    expect(ranking.getAllByRole('listitem')).toHaveLength(2);
    expect(ranking.getAllByRole('listitem')[0]).toHaveTextContent('SlowRouter');
    expect(ranking.getAllByRole('listitem')[0]).toHaveTextContent('3 个时延样本');
    expect(ranking.queryByText('Agent P95 耗时与错误率')).not.toBeInTheDocument();
  });

  test('调用明细分别显示失败次数和可查看的链路数', () => {
    const identity = { system: 'bank', kind: 'RAG', name: 'retrieve' };
    render(<InsightCallLedger rows={[{ ...identity, calls: 7, failed: 7, succeeded: 0, outcomes: 7 }]}
      failureTraces={[{ ...identity, traceIds: ['a'.repeat(32), 'b'.repeat(32)] }]} />);
    const action = screen.getByRole('button', { name: '查看 2 条链路' });
    expect(action.closest('td')).toHaveTextContent('7');
    fireEvent.click(action);
    expect(screen.getAllByRole('menuitem')).toHaveLength(2);
  });

  test('诊断错误率散点先选可比样本，再按 P95 限制数量', () => {
    const counts = { calls: 10, latencySampleCount: 10 };
    const slow = Array.from({ length: 8 }, (_, index) => ({
      ...counts, agent: `bank/slow-${index}`, latencyP95: 5000 - index * 100, errorRate: null,
    }));
    render(<InsightAgentComparison rows={[
      ...slow,
      { ...counts, agent: 'bank/paired-a', latencyP95: 1800, errorRate: 10 },
      { ...counts, agent: 'bank/paired-b', latencyP95: 1600, errorRate: 0 },
      { ...counts, agent: 'bank/partial', latencyP95: 1200, latencySampleCount: 9, errorRate: 20 },
    ]} />);

    const panel = within(screen.getByTestId('insight-agent-comparison'));
    expect(panel.getAllByRole('listitem')).toHaveLength(8);
    expect(panel.getByText('Agent P95 耗时与错误率 · 2 个 Agent')).toBeInTheDocument();
    const { series } = mocks.captureChartOption.mock.lastCall[0];
    expect(series[0].data.map(({ name, value }) => [name, value])).toEqual([
      ['bank/paired-a', [1800, 10]], ['bank/paired-b', [1600, 0]],
    ]);
  });

  test('外部调用构成汇总同类记录，台账筛选保留完整分母', () => {
    render(<InsightCallLedger rows={[
      { system: 'bank', kind: 'RAG', name: 'retrieve', calls: 2 },
      { system: 'bank', kind: 'RAG', name: 'rerank', calls: 1 },
      { system: 'bank', kind: 'SKILL', name: 'confirm', calls: 1 },
    ]} />);
    const composition = within(screen.getByTestId('insight-call-mix'));
    expect(composition.getAllByRole('listitem')[0]).toHaveTextContent(/知识检索（RAG）.*3.*75%/);
    expect(composition.getAllByRole('listitem')[1]).toHaveTextContent(/技能（SKILL）.*1.*25%/);
    fireEvent.click(screen.getByRole('button', { name: 'SKILL' }));
    expect(screen.getByText('已记录调用 1 次')).toBeInTheDocument();
    expect(screen.queryByRole('row', { name: /retrieve/ })).not.toBeInTheDocument();
    expect(composition.getAllByRole('listitem')).toHaveLength(2);
    fireEvent.click(screen.getByRole('button', { name: 'MCP' }));
    expect(screen.getByText('所选时段暂无 MCP 调用记录')).toBeInTheDocument();
    expect(composition.getAllByRole('listitem')).toHaveLength(2);
    fireEvent.click(screen.getByRole('button', { name: '全部' }));
    expect(screen.getByRole('row', { name: /retrieve/ })).toBeInTheDocument();
    expect(screen.queryByText('所选时段暂无 MCP 调用记录')).not.toBeInTheDocument();
  });

  test('模型时延排行按 P95 排序并保留同名模型的系统区分', () => {
    render(<InsightPerformanceRanking dimension="llm" rows={[
      { model: 'bank-a/model', latencyP95: 200, latencySampleCount: 9 },
      { model: 'bank-b/model', latencyP95: 600, latencySampleCount: 2 },
      { model: 'bank-a/unobserved', latencyP95: null, latencySampleCount: 0 },
    ]} />);
    const ranking = within(screen.getByTestId('insight-perf-ranking'));
    expect(ranking.getAllByRole('listitem')).toHaveLength(2);
    expect(ranking.getAllByRole('listitem')[0]).toHaveTextContent('bank-b/model');
    expect(ranking.getAllByRole('listitem')[0]).toHaveTextContent('2 个时延样本');
  });

  test('调用台账保留未记录的结果并显示实际时延样本数', () => {
    const { rerender } = render(<InsightCallLedger rows={[
      { system: 'bank', kind: 'TOOL', name: 'partial', calls: 5, succeeded: 1, failed: 1, outcomes: 2, latencyP95: 150, latencySamples: 1 },
      { system: 'bank', kind: 'SKILL', name: 'unknown', calls: 2, succeeded: 0, failed: 0, outcomes: 0 },
    ]} />);
    expect(screen.getAllByRole('columnheader', { name: '结果未记录' }).length).toBeGreaterThan(0);
    const partial = within(screen.getByRole('row', { name: /partial/ }));
    expect(partial.getByRole('cell', { name: '3' })).toBeInTheDocument();
    expect(partial.getByRole('cell', { name: /150 ms.*1 个时延样本/ })).toBeInTheDocument();
    expect(within(screen.getByRole('row', { name: /unknown/ })).getAllByRole('cell', { name: '—' })).toHaveLength(3);

    rerender(<InsightCallLedger rows={[{ system: 'bank', kind: 'TOOL', name: 'full',
      calls: 1, succeeded: 1, failed: 0, outcomes: 1 }]} />);
    expect(screen.queryByRole('columnheader', { name: '结果未记录' })).not.toBeInTheDocument();
  });

  test('七个一级页签常驻并支持方向键、Home 和 End', async () => {
    renderViewerInsights();
    const navigation = within(screen.getByRole('tablist', { name: 'AI 洞察' }));
    expect(navigation.getAllByRole('tab')).toHaveLength(7);
    const first = navigation.getByRole('tab', { name: '智能诊断', selected: true });
    first.focus();
    fireEvent.keyDown(first, { key: 'ArrowRight' });
    const accuracy = navigation.getByRole('tab', { name: '准确率分析', selected: true });
    expect(document.activeElement).toBe(accuracy);
    expect(screen.getByRole('tabpanel', { name: '准确率分析' })).toHaveAttribute('id', accuracy.getAttribute('aria-controls'));
    fireEvent.keyDown(accuracy, { key: 'End' });
    const last = navigation.getByRole('tab', { name: '用户满意度', selected: true });
    fireEvent.keyDown(last, { key: 'Home' });
    expect(first).toHaveAttribute('aria-selected', 'true');
    expect(document.activeElement).toBe(first);
    expect(screen.getByRole('tabpanel', { name: '智能诊断' })).toHaveAttribute('id', first.getAttribute('aria-controls'));
  });

  test('洞察地址可恢复 LLM 维度及所选模型', async () => {
    const overview = overviewPayload(['mbank-demo']);
    mocks.fetchInsightSnapshot.mockResolvedValue(overview);
    mocks.fetchInsightTab.mockResolvedValue({ ...overview, tabKey: 'perf', metrics: [], sliceMetrics: [
      metricRow({ metricId: 'RUN-004', scope: { model: 'bank/model' }, value: 250 }),
    ] });
    renderViewerInsights('/insight?tab=perf&perfDimension=llm&perfModel=bank%2Fmodel');

    expect(await screen.findByTestId('perf-model-RUN-004')).toHaveTextContent('250 ms');
    expect(screen.getByRole('tab', { name: 'Agent 性能', selected: true })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'LLM 维度' })).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('combobox', { name: '按模型筛选' })).toHaveValue('bank/model');
  });

  test('外部调用根据地址恢复分页，切换调用类型后从第一页开始', async () => {
    const system = 'mbank-demo';
    const calls = ['TOOL', 'RAG'].flatMap(kind => Array.from({ length: 12 }, (_, i) => ({
      system, kind, name: `${kind}-${i + 1}`, calls: 1, outcomes: 1, succeeded: 1, failed: 0,
    })));
    mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload([system]));
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID,
      tabKey: 'external',
      window: { range: '24h' },
      appliedSystems: [system],
      dataReadiness: { ruleDefined: 0 },
      metrics: [],
      observations: { calls },
    });
    renderViewerInsights('/insight?tab=external&callType=TOOL&callPage=2');

    const ledger = within(await screen.findByTestId('insight-call-ledger'));
    expect(ledger.getByText('TOOL-11')).toBeInTheDocument();
    expect(ledger.queryByText('TOOL-1')).not.toBeInTheDocument();
    fireEvent.click(ledger.getByRole('button', { name: 'TOOL', exact: true }));
    expect(ledger.getByText('TOOL-11')).toBeInTheDocument();
    fireEvent.click(ledger.getByRole('button', { name: 'RAG', exact: true }));
    expect(await ledger.findByText('RAG-1')).toBeInTheDocument();
    expect(ledger.queryByText('RAG-11')).not.toBeInTheDocument();
  });

  test('准确率分析根据地址恢复智能体，并按当前选择统计路由意图', async () => {
    const system = 'mbank-demo';
    const agent = 'fixture-router';
    const route = { system, intent: 'TRANSFER', turns: 7 };
    mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload([system]));
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID,
      tabKey: 'accuracy',
      window: { range: '24h' },
      appliedSystems: [system],
      dataReadiness: { ruleDefined: 0 },
      metrics: [],
      observations: {
        routes: [route],
        agentRoutes: [{ ...route, agent, turns: 3 }, { ...route, agent: null, turns: 4 }],
      },
    });
    const filter = JSON.stringify([system, agent]);
    const params = new URLSearchParams({ tab: 'accuracy', routeAgent: filter });
    renderViewerInsights(`/insight?${params}`);

    const report = within(await screen.findByTestId('insight-intent-evidence'));
    expect(report.getByTestId('insight-route-ring')).toHaveTextContent('3轮');
    expect(screen.queryByText('所选时段暂无已标注的准确率样本')).not.toBeInTheDocument();
    const selector = report.getByRole('combobox', { name: '执行智能体' });
    expect(report.getByText('共 1 类意图 · 3 轮')).toBeInTheDocument();
    fireEvent.mouseDown(selector);
    fireEvent.click(screen.getAllByText(`${agent} · ${system}`).at(-1));
    expect(report.getByText('共 1 类意图 · 7 轮')).toBeInTheDocument();
  });

  test('AIInsightsPage maps legacy rag/agent tab deep-links without blanking', async () => {
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID,
      tabKey: 'perf',
      window: { range: '24h' },
      appliedSystems: ['mobile-bank-jiuwen-java'],
      dataReadiness: { ruleDefined: 0 },
      metrics: [],
      sliceMetrics: [],
      topInsights: [],
      historicalReferences: [],
    });

    render(
      <MemoryRouter>
        <AuthContext.Provider value={authValue()}>
          <SystemScopeContext.Provider value={scopeValue('mobile-bank-jiuwen-java')}>
            <InsightSnapshotProvider>
              <AIInsightsPage />
            </InsightSnapshotProvider>
          </SystemScopeContext.Provider>
        </AuthContext.Provider>
      </MemoryRouter>
    );

    act(() => emit('ai-insights:tab', { tabKey: 'rag' }));
    await waitFor(() => {
      expect(screen.getByRole('tab', { name: '外部调用', selected: true })).toHaveTextContent('外部调用');
    });

    act(() => emit('ai-insights:tab', { tabKey: 'agent' }));
    await waitFor(() => {
      expect(screen.getByRole('tab', { name: 'Agent 性能', selected: true })).toHaveTextContent('Agent 性能');
    });
  });

  test('同一查询时段刷新智能诊断时重新读取 Agent 耗时排行', async () => {
    setObsDisplayOptions({ showInsightDiagnostics: false });
    const system = 'mbank-demo';
    const overview = overviewPayload([system]);
    const performance = latencyP95 => ({
      data: { tables: { agent: [{ agent: `${system}/fixture-router`, calls: 2, latencySampleCount: 2, latencyP95 }] } },
      meta: { appliedSystems: [system] },
    });
    mocks.fetchInsightSnapshot.mockResolvedValue(overview);
    mocks.fetchAgentPerformance
      .mockResolvedValueOnce(performance(125))
      .mockResolvedValue(performance(225));
    renderViewerInsights('/insight');

    const ranking = within(await screen.findByTestId('insight-agent-comparison'));
    expect(ranking.getByText('125 ms')).toBeInTheDocument();
    act(() => { window.dispatchEvent(new Event('global-refresh')); });
    expect(await screen.findByText('225 ms')).toBeInTheDocument();
    expect(mocks.fetchAgentPerformance.mock.calls.map(([args]) => [args.dimension, args.from, args.to]))
      .toEqual(Array(2).fill(['agent', overview.window.from, overview.window.to]));
    expect(mocks.fetchInsightsReport).not.toHaveBeenCalled();
  });

  test('DiagnosisUnified passes selected systemKey to insights APIs and trace jump', async () => {
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID,
      tabKey: 'diagnosis',
      window: { range: '24h' },
      appliedSystems: ['mobile-bank-jiuwen-java'],
      dataReadiness: { ruleDefined: 0 },
      metrics: [],
      topInsights: [],
      historicalReferences: [],
    });

    render(
      <MemoryRouter>
        <AuthContext.Provider value={authValue()}>
          <SystemScopeContext.Provider value={scopeValue('mobile-bank-jiuwen-java')}>
            <InsightSnapshotProvider>
              <DiagnosisUnified />
            </InsightSnapshotProvider>
          </SystemScopeContext.Provider>
        </AuthContext.Provider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(mocks.fetchInsightsReport).toHaveBeenCalledWith({ systemKey: 'mobile-bank-jiuwen-java' });
      expect(mocks.fetchInsightsActions).toHaveBeenCalledWith({ systemKey: 'mobile-bank-jiuwen-java' });
    });

    await waitFor(() => {
      expect(screen.getByText('TransferAgent')).toBeInTheDocument();
    });

    fireEvent.click(document.querySelector('.ant-table-row-expand-icon'));
    await waitFor(() => {
      expect(screen.getByText('sess-jw-slow-1')).toBeInTheDocument();
    });
    fireEvent.click(screen.getByText('sess-jw-slow-1'));
    expect(mocks.navigate).toHaveBeenCalledWith('/trace?sessionId=sess-jw-slow-1&systemKey=mobile-bank-jiuwen-java');
  });

  test('SatisfactionTab scopes fetchSatisfaction, localizes string unsatisfied rating, and passes systemKey on replay', async () => {
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID,
      tabKey: 'satisfaction',
      window: { range: '24h' },
      appliedSystems: ['mobile-bank-jiuwen-java'],
      dataReadiness: { ruleDefined: 0 },
      metrics: [],
      topInsights: [],
      historicalReferences: [],
    });

    render(
      <MemoryRouter>
        <SystemScopeContext.Provider value={scopeValue('mobile-bank-jiuwen-java')}>
          <InsightSnapshotProvider>
            <SatisfactionTab />
          </InsightSnapshotProvider>
        </SystemScopeContext.Provider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(mocks.fetchSatisfaction).toHaveBeenCalledWith({ systemKey: 'mobile-bank-jiuwen-java' });
    });

    await waitFor(() => {
      const lowTable = screen.getByTestId('satisfaction-low-sessions');
      expect(within(lowTable).getByText('信用卡分期')).toBeInTheDocument();
      expect(within(lowTable).getByText('2m 5s')).toBeInTheDocument();
      expect(within(lowTable).getByText('不满意')).toBeInTheDocument();
    });
    expect(screen.queryByText(/unsatisfied 分/)).toBeNull();

    fireEvent.click(screen.getByTestId('satisfaction-replay-sess-jw-unsat-1'));
    expect(mocks.openSessionReplay).toHaveBeenCalledWith('sess-jw-unsat-1', {
      systemKey: 'mobile-bank-jiuwen-java',
      producer: 'jiuwen-prod',
    });
  });

  test('AgentPerfTab renders multi-agent and multi-model sliceMetrics without collapsing', async () => {
    mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload(ALL_SYSTEMS));
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID,
      tabKey: 'perf',
      window: { range: '24h' },
      appliedSystems: ALL_SYSTEMS,
      dataReadiness: { ruleDefined: 1 },
      metrics: [
        metricRow({
          metricId: 'RUN-001',
          value: 3200,
          sliceCount: 2,
          scope: { agent_id: 'TransferAgent', system_key: 'mobile-bank-jiuwen-java' },
        }),
      ],
      sliceMetrics: [
        metricRow({
          metricId: 'RUN-001',
          value: 1100,
          sliceCount: 2,
          scope: { agent_id: 'RouterAgent', system_key: 'mobile-bank-jiuwen-java' },
        }),
        metricRow({
          metricId: 'RUN-001',
          value: 3200,
          sliceCount: 2,
          scope: { agent_id: 'TransferAgent', system_key: 'mobile-bank-jiuwen-java' },
        }),
        metricRow({
          metricId: 'RUN-004',
          displayName: 'LLM 调用耗时 P95',
          value: 950,
          sliceCount: 2,
          scope: { model: 'qwen3-32b', system_key: 'mobile-bank-jiuwen-java' },
        }),
        metricRow({
          metricId: 'RUN-004',
          displayName: 'LLM 调用耗时 P95',
          value: 1450,
          sliceCount: 2,
          scope: { model: 'gpt-4o', system_key: 'langchain-assistant' },
        }),
      ],
      topInsights: [],
      historicalReferences: [],
    });

    render(
      <MemoryRouter>
        <SystemScopeContext.Provider value={scopeValue(null)}>
          <InsightSnapshotProvider>
            <AgentPerfTab />
          </InsightSnapshotProvider>
        </SystemScopeContext.Provider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByTestId('perf-table-agent')).toHaveAttribute('data-row-count', '2');
    });
    const agentCells = screen.getAllByTestId('perf-agent-slice').map((el) => el.textContent);
    expect(agentCells.some((t) => t.includes('RouterAgent'))).toBe(true);
    expect(agentCells.some((t) => t.includes('TransferAgent'))).toBe(true);

    fireEvent.click(screen.getByTestId('perf-dim-llm'));
    await waitFor(() => {
      expect(screen.getByTestId('perf-table-llm')).toHaveAttribute('data-row-count', '2');
    });
    const llmCells = screen.getAllByTestId('perf-llm-slice').map((el) => el.textContent);
    expect(llmCells.some((t) => t.includes('qwen3-32b'))).toBe(true);
    expect(llmCells.some((t) => t.includes('gpt-4o'))).toBe(true);
  });

  test('同一快照内刷新 Token 用量会重新读取模型统计', async () => {
    const system = 'mbank-demo';
    const overview = overviewPayload([system]);
    const performance = inputTokens => ({
      data: { kpis: { inputTokens, outputTokens: 5, totalTokens: inputTokens + 5 }, tables: { llm: [] } },
      meta: { appliedSystems: [system] },
    });
    mocks.fetchInsightSnapshot.mockResolvedValue(overview);
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID, tabKey: 'token', window: overview.window,
      appliedSystems: [system], dataReadiness: { ruleDefined: 0 }, metrics: [],
    });
    mocks.fetchAgentPerformance
      .mockResolvedValueOnce(performance(111))
      .mockResolvedValueOnce(performance(211))
      .mockResolvedValue(performance(311));
    renderViewerInsights('/insight?tab=token');

    const totals = within(await screen.findByTestId('insight-token-window-total'));
    expect(totals.getByText('111', { exact: true })).toBeInTheDocument();
    act(() => { window.dispatchEvent(new Event('global-refresh')); });
    expect(await screen.findByText('211', { exact: true })).toBeInTheDocument();
    expect(mocks.fetchAgentPerformance.mock.calls.map(([args]) => [args.from, args.to]))
      .toEqual(Array(2).fill([overview.window.from, overview.window.to]));

    mocks.fetchInsightSnapshot.mockResolvedValue({ ...overview, generatedAt: '2026-10-03T00:01:00Z' });
    act(() => { window.dispatchEvent(new Event('global-refresh')); });
    expect(await screen.findByText('311', { exact: true })).toBeInTheDocument();
    expect(mocks.fetchAgentPerformance).toHaveBeenCalledTimes(3);
  });

  test.each([
    [null, ['0', '25', '—'], true],
    [25, ['0', '25', '25'], false],
  ])('模型用量按实际记录区分部分汇总与完整汇总（合计 %s）', async (totalTokens, numbers, partial) => {
    const system = 'mbank-demo';
    const overview = overviewPayload([system]);
    mocks.fetchInsightSnapshot.mockResolvedValue(overview);
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID, tabKey: 'token', window: overview.window,
      appliedSystems: [system], dataReadiness: { ruleDefined: 0 }, metrics: [],
    });
    mocks.fetchAgentPerformance.mockResolvedValue({
      data: {
        kpis: { inputTokens: 0, outputTokens: 25, totalTokens },
        tables: { token: [
          { model: `${system}/alpha`, inputTokens: 0, outputTokens: 20 },
          { model: `${system}/beta`, inputTokens: partial ? null : 0, outputTokens: 5 },
        ] },
      },
      meta: { appliedSystems: [system] },
    });
    renderViewerInsights('/insight?tab=token');

    const totals = await screen.findByTestId('insight-token-window-total');
    expect(Array.from(totals.querySelectorAll('.ix-kpi .ix-kpi__value'), value => value.textContent)).toEqual(numbers);
    expect(Boolean(within(totals).queryByText('模型调用仅记录了部分用量，合计暂不可用。'))).toBe(partial);
    expect(Boolean(within(totals).queryByTestId('insight-token-direction-mix'))).toBe(!partial);
  });

  test('Token model usage pairs directions by full scope regardless of row and tag order', async () => {
    const baseScope = { model: 'shared-model', system_key: 'mbank-demo', modality: 'text' };
    const row = (direction, agent, version, value) => metricRow({
      metricId: direction === 'input' ? 'RUN-011' : 'RUN-012',
      unit: '{token}',
      value,
      scope: direction === 'input'
        ? { ...baseScope, agent_id: agent, model_version: version, 'gen_ai.token.type': direction }
        : { 'gen_ai.token.type': direction, model_version: version, agent_id: agent, ...baseScope },
    });
    mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload(['mbank-demo']));
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID,
      tabKey: 'token',
      window: { range: '24h' },
      appliedSystems: ['mbank-demo'],
      metrics: [],
      sliceMetrics: [row('input', 'agent-a', 'v1', 100), row('input', 'agent-b', 'v1', 300),
        row('output', 'agent-b', 'v1', 80), row('output', 'agent-a', 'v1', 40), row('output', 'agent-a', 'v2', 90)],
    });

    render(
      <MemoryRouter>
        <SystemScopeContext.Provider value={scopeValue('mbank-demo')}>
          <InsightSnapshotProvider>
            <TokenCostTab />
          </InsightSnapshotProvider>
        </SystemScopeContext.Provider>
      </MemoryRouter>
    );

    const table = await screen.findByTestId('token-table-model');
    expect(table).toHaveAttribute('data-row-count', '3');
    const cells = (name) => within(within(table).getByRole('row', { name })).getAllByRole('cell');
    expect(cells(/agent-a · v1/)[1]).toHaveTextContent('100');
    expect(cells(/agent-a · v1/)[2]).toHaveTextContent('40');
    expect(cells(/agent-b · v1/)[1]).toHaveTextContent('300');
    expect(cells(/agent-b · v1/)[2]).toHaveTextContent('80');
    expect(cells(/text · agent-a · v2/)[1]).toHaveTextContent('本模型无该切片');
    expect(cells(/text · agent-a · v2/)[2]).toHaveTextContent('90');
  });

  test.each([true, false])('TokenCostTab uses the confirmed window for model and intent usage (different slice: %s)', async mismatch => {
    const overview = overviewPayload(ALL_SYSTEMS);
    const sliceWindow = { ...overview.window, from: '2026-10-01T23:55:00Z', to: '2026-10-02T23:55:00Z' };
    const expectedWindow = mismatch ? sliceWindow : overview.window;
    mocks.fetchInsightSnapshot.mockResolvedValue(overview);
    mocks.fetchAgentPerformance.mockImplementation(async ({ from, to }) => {
      const matches = from === expectedWindow.from && to === expectedWindow.to;
      const inputTokens = matches ? 371 : 999;
      return {
        data: {
          kpis: { inputTokens, outputTokens: 5, totalTokens: inputTokens + 5 },
          tables: { token: [{ model: matches ? 'expected-window-model' : 'wrong-window-model', inputTokens: 50, outputTokens: 10 }] },
          usageByIntent: [
            { system: 'mobile-bank-jiuwen-java', intent: 'WEALTH_FILTER', model: 'overlapping-trace-model', inputTokens: 900, outputTokens: 10 },
            { system: 'mbank-demo', intent: 'TRANSFER', model: 'fallback-model', inputTokens: 50, outputTokens: 10 },
          ],
        },
        meta: { appliedSystems: ALL_SYSTEMS },
      };
    });
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: mismatch ? `${SNAP_ID}-previous` : SNAP_ID,
      tabKey: 'token',
      window: mismatch ? sliceWindow : { range: '24h' },
      appliedSystems: ALL_SYSTEMS,
      dataReadiness: { ruleDefined: 0 },
      observations: { byIntent: [
        { system: 'mobile-bank-jiuwen-java', intent: 'WEALTH_FILTER', model: 'published-model', inputTokens: 80, outputTokens: 20 },
      ] },
      metrics: [
        metricRow({
          metricId: 'RUN-011',
          displayName: '周期总输入 Token',
          unit: '{token}',
          displayUnit: 'Token',
          value: 1200,
          ruleId: 'RULE-RUN-011',
          thresholdStatus: 'UNKNOWN',
          sliceCount: 2,
          scope: { model: 'qwen3-32b', system_key: 'mobile-bank-jiuwen-java' },
        }),
      ],
      sliceMetrics: [
        metricRow({
          metricId: 'RUN-011',
          displayName: '周期总输入 Token',
          unit: '{token}',
          displayUnit: 'Token',
          value: 1200,
          ruleId: 'RULE-RUN-011',
          thresholdStatus: 'UNKNOWN',
          sliceCount: 2,
          scope: { model: 'qwen3-32b', system_key: 'mobile-bank-jiuwen-java' },
        }),
        metricRow({
          metricId: 'RUN-011',
          displayName: '周期总输入 Token',
          unit: '{token}',
          displayUnit: 'Token',
          value: 800,
          ruleId: 'RULE-RUN-011',
          thresholdStatus: 'UNKNOWN',
          sliceCount: 2,
          scope: { model: 'qwen3-32b', system_key: 'langchain-assistant' },
        }),
        metricRow({
          metricId: 'RUN-014',
          displayName: '周期总 Token 消耗',
          unit: '{token}',
          displayUnit: 'Token',
          value: 2000,
          ruleId: 'RULE-RUN-014',
          thresholdStatus: 'UNKNOWN',
          sliceCount: 1,
          scope: { intent: 'transfer_limit', system_key: 'mobile-bank-jiuwen-java' },
        }),
      ],
      topInsights: [],
      historicalReferences: [],
    });

    render(
      <MemoryRouter>
        <SystemScopeContext.Provider value={scopeValue(null)}>
          <InsightSnapshotProvider>
            <TokenCostTab />
          </InsightSnapshotProvider>
        </SystemScopeContext.Provider>
      </MemoryRouter>
    );

    if (mismatch) expect(await screen.findByTestId('token-window-mismatch', {}, { timeout: 10000 })).toBeVisible();
    expect(await screen.findByTestId('token-table-model', {}, { timeout: 10000 })).toHaveAttribute('data-row-count', '2');
    const modelCells = screen.getAllByTestId('token-model-slice').map((el) => el.textContent);
    expect(modelCells.some((t) => t.includes('mobile-bank-jiuwen-java'))).toBe(true);
    expect(modelCells.some((t) => t.includes('langchain-assistant'))).toBe(true);
    expect(screen.getByTestId('token-intent-table')).toHaveAttribute('data-row-count', '1');
    expect(within(screen.getByTestId('token-intent-table')).getByTestId('token-intent-slice')).toHaveTextContent('transfer_limit');
    const totals = within(await screen.findByTestId('insight-token-window-total', {}, { timeout: 10000 }));
    expect(totals.getByText('371', { exact: true })).toBeVisible();
    expect(screen.getByText('expected-window-model', { exact: true })).toBeVisible();
    expect(screen.queryByText('wrong-window-model', { exact: true })).not.toBeInTheDocument();
    expect(mocks.fetchAgentPerformance.mock.calls.map(([args]) => [args.from, args.to]))
      .toEqual([[expectedWindow.from, expectedWindow.to]]);
    const usage = within(screen.getByTestId('insight-intent-usage'));
    expect(await usage.findByText('fallback-model')).toBeVisible();
    expect(usage.getByText('published-model')).toBeVisible();
    expect(usage.queryByText('overlapping-trace-model')).not.toBeInTheDocument();
    expect(screen.getByTestId('insight-token-distribution').querySelector('.ix-evidence-total')).toHaveTextContent('160');
  }, 20000);
});
