import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import React from 'react';
import { render, screen } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';

/**
 * AIINS-P0-04 — 漏斗「总进入」不得逐阶段求和（**P2 迁移后的守卫版**）。
 *
 * P0 的现场：原实现 `totalEntered = Σ details[].entered` ⇒ 280（57+57+57+56+53），
 * `overallAbandonRate = 4/280` ⇒ 1.4%，把整体放弃率低报了 5 倍。
 * P0 的修法是把总进入改成「首阶段去重群体」57。
 *
 * P2 的裁决再往前一步（设计 §5.1）：目录里的 BUS-007/008、BUS-017、BUS-009、BUS-012、
 * BUS-002/003 是**各自独立口径**的事件流，并不保证是同一批人 ⇒ **既不能用 280，也不能用 57**
 * —— 57 同样是一个不存在的分母。因此本 Tab 不再画同 cohort 漏斗，
 * 旧接口 `GET /ai/conversion-funnel`（运行态实测全 0 空壳）也不再被调用。
 *
 * 本用例保留 P0 的**缺陷面**作为守卫：无论那个旧接口返回什么（这里刻意喂回现场数据），
 * 页面都不得让 280 / 1.4% 或任何「总进入」口径的数字出现。
 */

const mocks = vi.hoisted(() => ({
  fetchConversionFunnel: vi.fn(),
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
}));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchConversionFunnel: mocks.fetchConversionFunnel,
    fetchInsightSnapshot: mocks.fetchInsightSnapshot,
    refreshInsightSnapshot: mocks.refreshInsightSnapshot,
    fetchInsightTab: mocks.fetchInsightTab,
  };
});

vi.mock('../../components/charts/EChart', () => ({
  default: () => <div data-testid="echart-stub" />,
}));

// eslint-disable-next-line import/first
import FunnelTab from '../FunnelTab';
// eslint-disable-next-line import/first
import { InsightSnapshotProvider } from '../../context/InsightSnapshotContext';
// eslint-disable-next-line import/first
import { SNAP_ID, metricRow, overviewPayload, slicePayload, waitSettled } from './insightSliceHarness';

/** 现场的五阶段漏斗：三阶段名单交集后逐级收敛（合计 entered = 280，首阶段 = 57）。 */
const FUNNEL = {
  stages: [
    { name: '访问会话', value: 57 },
    { name: '提示问触发', value: 57 },
    { name: '搜索结果卡', value: 57 },
    { name: '业务办理启动', value: 56 },
    { name: '业务跳转', value: 53 },
  ],
  details: [
    { stage: '访问会话', entered: 57, completed: 57, abandoned: 0, conversionRate: '100%', abandonRate: '0.0%' },
    { stage: '提示问触发', entered: 57, completed: 57, abandoned: 0, conversionRate: '100%', abandonRate: '0.0%' },
    { stage: '搜索结果卡', entered: 57, completed: 56, abandoned: 1, conversionRate: '98.2%', abandonRate: '1.8%' },
    { stage: '业务办理启动', entered: 56, completed: 53, abandoned: 3, conversionRate: '94.6%', abandonRate: '5.4%' },
    { stage: '业务跳转', entered: 53, completed: 53, abandoned: 0, conversionRate: '100%', abandonRate: '0.0%' },
  ],
  abandonPie: [],
  churnProfile: {},
};

beforeEach(() => {
  setObsDisplayOptions({ showInsightDiagnostics: true });
  mocks.fetchConversionFunnel.mockReset();
  mocks.fetchInsightSnapshot.mockReset();
  mocks.refreshInsightSnapshot.mockReset();
  mocks.fetchInsightTab.mockReset();

  mocks.refreshInsightSnapshot.mockResolvedValue({});
  mocks.fetchConversionFunnel.mockResolvedValue(FUNNEL);
  mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload(SNAP_ID));
  mocks.fetchInsightTab.mockResolvedValue(
    slicePayload('funnel', [
      metricRow({ metricId: 'BUS-007', displayName: '提示问触发次数', value: 0 }),
      metricRow({ metricId: 'BUS-017', displayName: '搜索结果卡曝光次数', value: 0 }),
      metricRow({ metricId: 'BUS-009', displayName: '办理启动次数', value: null, queryStatus: 'NO_DATA', ruleStatus: 'NO_DATA' }),
      metricRow({ metricId: 'BUS-012', displayName: '业务跳转次数', value: null, queryStatus: 'NO_DATA', ruleStatus: 'NO_DATA' }),
    ])
  );
});

test('AIINS-P0-04 旧接口返回什么都不影响本页：280 与 1.4% 都不得出现', async () => {
  const { container } = render(
    <InsightSnapshotProvider range="24h">
      <FunnelTab />
    </InsightSnapshotProvider>
  );
  await waitSettled('funnel-tab');

  expect(mocks.fetchConversionFunnel).not.toHaveBeenCalled();
  expect(container.textContent).not.toContain('280');
  expect(container.textContent).not.toContain('1.4%');
});

test('AIINS-P0-04 首阶段去重值 57 也不得被当成「总进入」（它同样是未成立的分母）', async () => {
  render(
    <InsightSnapshotProvider range="24h">
      <FunnelTab />
    </InsightSnapshotProvider>
  );
  await waitSettled('funnel-tab');

  expect(screen.queryByText('总进入')).not.toBeInTheDocument();
  expect(screen.queryByText('总放弃')).not.toBeInTheDocument();
  expect(screen.queryByText('整体放弃率')).not.toBeInTheDocument();
});

test('AIINS-P0-04 旧 ECharts 漏斗（一直是空壳）不再出现，改为并列线索 + 显式等待', async () => {
  render(
    <InsightSnapshotProvider range="24h">
      <FunnelTab />
    </InsightSnapshotProvider>
  );
  await waitSettled('funnel-tab');

  expect(screen.queryByTestId('echart-stub')).not.toBeInTheDocument();
  expect(screen.getByTestId('funnel-lineage-table')).toBeInTheDocument();
  expect(screen.getByTestId('funnel-contract-gaps').getAttribute('data-count')).toBe('3');
});
