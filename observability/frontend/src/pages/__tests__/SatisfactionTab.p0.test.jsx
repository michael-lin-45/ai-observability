import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import React from 'react';
import { render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

/**
 * AIINS-P0-06 — 满意度字段错配修复（**P2 迁移后的守卫版**）。
 *
 * 后端 `GET /api/v1/ai/satisfaction` 实际返回（SatisfactionService）：
 *   distribution: {satisfied, neutral, unsatisfied}
 *   sessionSamples: {rated, unrated, total, ratedRate}
 *   satisfiedRate: number
 *   trend: [{date, satisfiedRate}]                    ← 前端原按 {categories, values} 读 ⇒ 恒用默认周轴
 *   unsatisfiedReasons: [{reason, count, percentage}] ← 前端原按 satData.reasons 读 ⇒ 恒空
 *   lowScoreSessions: [...]
 *
 * P0 修的两处错配（差评原因恒空、趋势恒用默认周轴）与一处口径错（计数当百分比画进度条）
 * 在 P2 迁移后**仍然适用**：它们是「会话级评价」这一分区的契约，与受治理切片并存。
 * 本文件的断言对象因此是会话级分区，不涉及回答级切片。
 */

const mocks = vi.hoisted(() => ({
  fetchSatisfaction: vi.fn(),
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
}));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchSatisfaction: mocks.fetchSatisfaction,
    fetchInsightSnapshot: mocks.fetchInsightSnapshot,
    refreshInsightSnapshot: mocks.refreshInsightSnapshot,
    fetchInsightTab: mocks.fetchInsightTab,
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
import * as display from '../satisfactionDisplay';
import SatisfactionTab from '../SatisfactionTab';
afterEach(() => vi.restoreAllMocks());
// eslint-disable-next-line import/first
import { InsightSnapshotProvider } from '../../context/InsightSnapshotContext';
// eslint-disable-next-line import/first
import { SNAP_ID, metricRow, overviewPayload, slicePayload, waitSettled, WAIT } from './insightSliceHarness';

const SAT = {
  distribution: { satisfied: 12, unsatisfied: 8 },
  sessionSamples: { rated: 20, unrated: 5, total: 25, ratedRate: 80.0 },
  satisfiedRate: 60.0,
  trend: [
    { date: '2026-09-11', satisfiedRate: 55.0 },
    { date: '2026-09-12', satisfiedRate: 60.0 },
  ],
  unsatisfiedReasons: [
    { reason: '答非所问', count: 8, percentage: 53.3 },
    { reason: '响应太慢', count: 7, percentage: 46.7 },
  ],
  lowScoreSessions: [],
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

function renderSatisfaction() {
  mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload(SNAP_ID));
  mocks.fetchInsightTab.mockResolvedValue(
    slicePayload('satisfaction', [
      metricRow({ metricId: 'QLT-021', displayName: '答案点赞数', unit: '{count}', displayUnit: '条', value: null, queryStatus: 'NO_DATA', ruleStatus: 'NO_DATA' }),
      metricRow({ metricId: 'QLT-022', displayName: '答案点踩数', unit: '{count}', displayUnit: '条', value: null, queryStatus: 'NO_DATA', ruleStatus: 'NO_DATA' }),
      metricRow({ metricId: 'QLT-023', displayName: '有评价回答覆盖率', unit: '1', displayUnit: '%', value: null, queryStatus: 'NO_DATA', ruleStatus: 'NO_DATA' }),
      metricRow({ metricId: 'BUS-001', displayName: '主动转人工次数', unit: '{count}', displayUnit: '次', value: 3 }),
    ])
  );
  mocks.fetchSatisfaction.mockResolvedValue(SAT);
  return render(
    <InsightSnapshotProvider range="24h">
      <SatisfactionTab />
    </InsightSnapshotProvider>
  );
}

beforeEach(() => {
  setObsDisplayOptions({ showInsightDiagnostics: true });
  chartSpy.options.length = 0;
  mocks.fetchSatisfaction.mockReset();
  mocks.fetchInsightSnapshot.mockReset();
  mocks.refreshInsightSnapshot.mockReset();
  mocks.fetchInsightTab.mockReset();
  mocks.refreshInsightSnapshot.mockResolvedValue({});
});

/**
 * 等会话级分区落定：以产品挂出的 data-loading 为显式门禁，不靠时序运气。
 * ★ 门禁上限 5s：整个 `__tests__` 目录并行跑时 provider 首次 fetch 落定会超过 1s。
 */
async function waitSessionSettled() {
  await waitFor(
    () => {
      expect(screen.getByTestId('satisfaction-session-hooks').getAttribute('data-loading')).toBe('0');
    },
    { timeout: 5000 }
  );
}

test('默认隐藏固定点踩原因，即使会话返回原因也不展示分布', async () => {
  expect(display.SHOW_DISLIKE_REASONS).toBe(false);
  renderSatisfaction();
  await waitSessionSettled();
  expect(pieOption()).toBeUndefined();
  expect(screen.queryByRole('list', { name: '不满意原因分布（会话级）' })).not.toBeInTheDocument();
});

test('AIINS-P0-06 差评原因读 unsatisfiedReasons，饼图得到真实原因与计数', async () => {
  vi.spyOn(display, 'SHOW_DISLIKE_REASONS', 'get').mockReturnValue(true);
  renderSatisfaction();
  await waitSessionSettled();

  // 原实现读 satData.reasons ⇒ 恒走空态
  expect(screen.queryByText('暂无原因数据')).not.toBeInTheDocument();

  await waitFor(() => {
    expect(pieOption()).toBeTruthy();
  }, WAIT);
  const data = pieOption().series.find((s) => s.type === 'pie').data;
  expect(data).toEqual([
    { name: '答非所问', value: 8 },
    { name: '响应太慢', value: 7 },
  ]);
});

test('AIINS-P0-06 趋势读 [{date,satisfiedRate}]，不得退回默认周轴', async () => {
  renderSatisfaction();
  await waitSessionSettled();

  await waitFor(() => {
    expect(lineOption()).toBeTruthy();
  }, WAIT);
  const line = lineOption();
  expect(line.xAxis.data).toEqual(['2026-09-11', '2026-09-12']);
  expect(line.series.find((s) => s.type === 'line').data).toEqual([55.0, 60.0]);
  // 默认周轴不得出现
  expect(line.xAxis.data).not.toContain('周一');
  expect(line.series.find((s) => s.type === 'line').data).not.toHaveLength(0);
});

test('AIINS-P0-06 计数条已移除，不再用计数宽度冒充百分比', async () => {
  const { container } = renderSatisfaction();
  await waitSessionSettled();

  // 原占比条（12/8 占已评 60%/40%）与左侧分布图重复，已移除
  const widths = Array.from(container.querySelectorAll('div'))
    .map((node) => node.style.width)
    .filter((width) => /^\d+(\.\d+)?%$/.test(width || ''));
  expect(widths).not.toContain('60%');
  expect(widths).not.toContain('40%');
  expect(widths).not.toContain('12%');
  expect(widths).not.toContain('8%');
  expect(container.querySelector('.ix-bars')).toBeNull();
});

test('AIINS-P0-06 会话级样本必须带分母（已评 / 共），不得只报满意率', async () => {
  renderSatisfaction();
  await waitSessionSettled();

  const text = screen.getByTestId('satisfaction-session-samples').textContent;
  expect(text).toContain('已评 20');
  expect(text).toContain('共 25');
});

test('AIINS-P0-06 近 7 天回答反馈与当窗指标必须分别标注窗口，不得混成同一时点', async () => {
  renderSatisfaction();
  await waitSessionSettled();

  expect(screen.getByText('回答级 · 近 7 天')).toBeInTheDocument();
  expect(screen.getByText('回答反馈 · 与页头同窗')).toBeInTheDocument();
});
