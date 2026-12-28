import React from 'react';
import { act, render, screen, within } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import { getActiveLocale, setActiveLocale } from '../../i18n/locale';

/**
 * WP-3 / WP-4 / WP-5 的呈现层验收（INS-FE-04 / 07 / 08 / 09）。
 *
 * 这些用例只钉"读者会怎么理解"，不钉实现细节：
 *   - 1 类页面不得画满屏 100% 进度条；
 *   - 就绪详情随诊断开关显示；
 *   - 稀疏时间线用柱状而不是空荡的折线；
 *   - Agent 图仅保留错误率参考线；
 *   - Agent 性能页不得重复堆 Token 列。
 */

const mocks = vi.hoisted(() => ({ captureChartOption: vi.fn() }));

vi.mock('../../components/charts/EChart', () => ({
  default: ({ option }) => {
    mocks.captureChartOption(option);
    return <div data-testid="echart-stub" />;
  },
}));

// eslint-disable-next-line import/first
import { InsightAgentComparison, InsightTrend } from '../../components/InsightDataPanels';
// eslint-disable-next-line import/first
import { InsightTrafficEvidence } from '../../components/InsightEvidencePanels';
// eslint-disable-next-line import/first
import InsightPerformanceTable from '../../components/InsightPerformanceTable';
// eslint-disable-next-line import/first
import InsightReferenceSection from '../../components/InsightReferenceSection';
// eslint-disable-next-line import/first
import InsightSliceReadiness from '../../components/InsightSliceReadiness';

const WINDOW = { from: '2026-12-12T00:00:00Z', to: '2026-12-12T06:00:00Z' };

beforeEach(() => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  mocks.captureChartOption.mockClear();
});

test('INS-FE-04 单类页面降级为紧凑摘要行，多类页面才画水平分布条', () => {
  const { rerender } = render(<InsightTrafficEvidence
    rows={[{ system: 'bank', page: 'chat', visits: 13, knownVisitors: 4 }]} />);

  const compact = screen.getByTestId('insight-traffic-compact');
  expect(compact).toHaveAttribute('data-page-count', '1');
  expect(compact.querySelectorAll('.ix-kpi')).toHaveLength(3);
  expect(screen.getByTestId('insight-traffic')).toHaveTextContent('共 13 次访问');
  // 不再有满屏进度条
  expect(screen.getByTestId('insight-traffic').querySelector('.ix-evidence-count')).toBeNull();

  rerender(<InsightTrafficEvidence rows={[
    { system: 'bank', page: 'home', visits: 5, knownVisitors: 3 },
    { system: 'bank', page: 'wealth', visits: 3, knownVisitors: 2 },
    { system: 'bank', page: 'chat', visits: 2, knownVisitors: 2 },
  ]} />);

  const distribution = screen.getByTestId('insight-traffic-distribution');
  expect(distribution).toHaveAttribute('data-page-count', '3');
  expect(screen.getAllByText('首页').length).toBeGreaterThan(0);
  expect(screen.getByTestId('insight-traffic').querySelectorAll('.ix-evidence-count')).toHaveLength(3);
  expect(screen.getByTestId('insight-traffic').querySelector('details')).not.toHaveAttribute('open');
});

test('INS-FE-08 就绪详情默认隐藏，按诊断选项展示', () => {
  const snapshotId = 'snap-' + 'x'.repeat(120);
  render(<InsightSliceReadiness
    testIdPrefix="perf"
    counts={{ slice: 10, governed: 2, withValue: 6, waiting: 3, unavailable: 1, noData: 0, observationOnly: 4, stale: 2, undefinedRule: 1 }}
    unruledIds={['RUN-099']}
    verdict="auto"
    pending={false}
    snapshot={{ snapshotId, range: '24h', catalogVersion: 'v1', ruleVersion: 'r1' }}
  />);

  expect(screen.queryByTestId('perf-readiness-compact')).toBeNull();
  expect(screen.getByTestId('perf-readiness')).not.toBeVisible();
  expect(screen.getByTestId('perf-readiness-detail')).toHaveAttribute('hidden');
  expect(screen.getByTestId('perf-readiness').getAttribute('data-with-value')).toBe('6');
  expect(screen.getByTestId('perf-readiness').getAttribute('data-verdict')).toBe('auto');
  act(() => setObsDisplayOptions({ showInsightDiagnostics: true }));
  expect(screen.getByTestId('perf-readiness-detail')).toBeVisible();
});

test('INS-FE-08 历史参考默认隐藏，诊断模式保留明细', () => {
  render(<InsightReferenceSection testIdPrefix="perf" references={[
    { metricId: 'RUN-024', displayName: 'Token 消耗', ageText: '21 小时前', thresholdStatus: 'RISK',
      referenceSeverity: 'WARN', conclusion: '越阈但过期', ownerDomain: '平台工程',
      evidence: [{ value: 13, unit: 'Token' }] },
  ]} />);

  expect(screen.queryByTestId('perf-references')).not.toBeInTheDocument();
  act(() => setObsDisplayOptions({showInsightDiagnostics:true}));
  expect(screen.getByTestId('perf-reference-details')).toHaveAttribute('open');
  expect(screen.getByTestId('perf-references').getAttribute('data-count')).toBe('1');
  act(() => setObsDisplayOptions({}));
});

test('INS-FE-09 趋势图 2 个点用柱状、6 个点用折线', () => {
  const points = count => Array.from({ length: count }, (_, index) => ({
    at: new Date(Date.parse(WINDOW.from) + index * 600000).toISOString(),
    value: 10 + index,
  }));
  const { rerender } = render(<InsightTrend title="Token 用量趋势" testId="trend-sparse"
    observations={[{ metricId: 'RUN-014', points: points(2) }]}
    labels={{ 'RUN-014': 'Token 消耗' }} unit=" Token" window={WINDOW} plotSinglePoint />);

  const sparse = mocks.captureChartOption.mock.lastCall[0];
  expect(sparse.series[0].type).toBe('bar');
  expect(sparse.series[0].data).toHaveLength(2);

  rerender(<InsightTrend title="Token 用量趋势" testId="trend-dense"
    observations={[{ metricId: 'RUN-014', points: points(6) }]}
    labels={{ 'RUN-014': 'Token 消耗' }} unit=" Token" window={WINDOW} plotSinglePoint />);

  const dense = mocks.captureChartOption.mock.lastCall[0];
  expect(dense.series[0].type).toBe('line');
});

test('INS-FE-09 Agent 散点只保留错误率参考线', () => {
  setObsDisplayOptions({ showInsightDiagnostics: true });
  render(<InsightAgentComparison rows={[
    { agent: 'bank/Slow', calls: 4, latencySampleCount: 4, latencyP95: 5200, errorRate: 3 },
    { agent: 'bank/Fast', calls: 6, latencySampleCount: 6, latencyP95: 900, errorRate: 0.2 },
  ]} />);

  const bar = mocks.captureChartOption.mock.calls
    .map(([option]) => option.series[0]).find(series => series.type === 'bar');
  expect(bar).toBeDefined();
  expect(bar.markLine).toBeUndefined();
  expect(new Set(bar.data.map(item => item.itemStyle.color)).size).toBe(1);
  const scatterOption = mocks.captureChartOption.mock.calls
    .map(([option]) => option)
    .find(option => option?.series?.[0]?.type === 'scatter');
  expect(scatterOption).toBeTruthy();
  const markLine = scatterOption.series[0].markLine;
  expect(markLine.data).toEqual([
    expect.objectContaining({ yAxis: 1 }),
  ]);
});

test('INS-FE-07 Agent 性能表的 LLM 维度不再重复 Token 列', () => {
  const response = {
    rows: [{ model: 'bank/demo-model', calls: 4, latencySampleCount: 4, latencyP95: 800,
      errorRate: 0, inputTokens: 120, outputTokens: 30 }],
    loading: false,
  };
  const { rerender } = render(<InsightPerformanceTable response={response} dimension="llm" hideTokens />);
  const table = within(screen.getByRole('table'));
  expect(table.queryByRole('columnheader', { name: /输入 Token/ })).not.toBeInTheDocument();
  expect(table.getByRole('columnheader', { name: /P95 耗时/ })).toBeInTheDocument();

  // Token 页的折叠明细仍需要 tokenOnly 形态。
  rerender(<InsightPerformanceTable response={response} dimension="llm" tokenOnly />);
  const tokenTable = within(screen.getByRole('table'));
  expect(tokenTable.getByRole('columnheader', { name: /输入 Token/ })).toBeInTheDocument();
  expect(tokenTable.queryByRole('columnheader', { name: /P95 耗时/ })).not.toBeInTheDocument();
});

test('中英文切换后新增词条无缺译', () => {
  const previous = getActiveLocale();
  try {
    setActiveLocale('en-US');
    render(<InsightTrafficEvidence rows={[{ system: 'bank', page: 'chat', visits: 3, knownVisitors: 1 }]} />);
    expect(screen.getByTestId('insight-traffic')).toHaveTextContent('Page visit distribution');
    expect(screen.getByTestId('insight-traffic-compact')).toHaveTextContent('Page visited');
  } finally {
    setActiveLocale(previous);
  }
});
