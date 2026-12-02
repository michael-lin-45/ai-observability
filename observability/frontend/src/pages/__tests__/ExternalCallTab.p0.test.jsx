import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import React from 'react';
import { render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';

/**
 * AIINS-P0-03 — 外部调用不得把固定 seed 台账当当前真实调用（**P2 迁移后的守卫版**）。
 *
 * P0 的现场：`GET /invocations` 的 10 行全部来自 `InvocationRecordService.seed()`
 * （合计 8,360 次、成功 8,295、失败 65），与真实运行无关。P0 的修法是加 `provenance`
 * 契约字段、seed 不计入汇总、默认折叠到 DEMO 区。
 *
 * P2 的裁决（设计 §5.1 / §6 第 3 步）：本 Tab 的排名位改为显式等待态，
 * **不再呈现 seed 台账** —— 因为仓内并不存在「独立 DEMO 模式」这个开关，
 * 「默认折叠的 DEMO 区」在缺开关时仍会被读者当成调用级真实台账。
 * 因此 `GET /invocations` 在本 Tab 里**连请求都不发**。
 *
 * 本文件保留 P0 的**缺陷面**作守卫：把 seed 台账喂给 mock，页面任何位置都不得出现它的数字。
 * 同时保留 `ToolCallTab` 的既有 P0 断言（该组件当前已不在 Tab 路由上，
 * 是否删除待裁决 —— 见设计 §8，故其守卫先行保留）。
 */

const mocks = vi.hoisted(() => ({
  fetchInvocations: vi.fn(),
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
}));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchInvocations: mocks.fetchInvocations,
    fetchInsightSnapshot: mocks.fetchInsightSnapshot,
    refreshInsightSnapshot: mocks.refreshInsightSnapshot,
    fetchInsightTab: mocks.fetchInsightTab,
  };
});

// eslint-disable-next-line import/first
import ExternalCallTab from '../ExternalCallTab';
// eslint-disable-next-line import/first
import ToolCallTab from '../ToolCallTab';
// eslint-disable-next-line import/first
import { InsightSnapshotProvider } from '../../context/InsightSnapshotContext';
// eslint-disable-next-line import/first
import { SNAP_ID, metricRow, overviewPayload, slicePayload, waitSettled, WAIT } from './insightSliceHarness';

/** seed 十行中「全部」段的合计（对齐 InvocationRecordService.seed() 现场值） */
const SEED_ALL = [
  { category: 'tool', name: 'crm.getCustomer', calls: 1820, success: 1810, failed: 10, avgLatencyMs: 120, p95LatencyMs: 340, errorRate: 0.5, provenance: 'seed' },
  { category: 'tool', name: 'risk.evaluate', calls: 1450, success: 1445, failed: 5, avgLatencyMs: 210, p95LatencyMs: 520, errorRate: 0.3, provenance: 'seed' },
  { category: 'tool', name: 'ots.sendCode', calls: 980, success: 975, failed: 5, avgLatencyMs: 90, p95LatencyMs: 220, errorRate: 0.5, provenance: 'seed' },
  { category: 'tool', name: 'doc.generateReceipt', calls: 760, success: 758, failed: 2, avgLatencyMs: 320, p95LatencyMs: 800, errorRate: 0.3, provenance: 'seed' },
  { category: 'mcp', name: 'MCP:queryBalance', calls: 640, success: 638, failed: 2, avgLatencyMs: 150, p95LatencyMs: 400, errorRate: 0.3, provenance: 'seed' },
  { category: 'mcp', name: 'MCP:transfer', calls: 220, success: 218, failed: 2, avgLatencyMs: 260, p95LatencyMs: 700, errorRate: 0.9, provenance: 'seed' },
  { category: 'mcp', name: 'MCP:fundDetail', calls: 310, success: 308, failed: 2, avgLatencyMs: 180, p95LatencyMs: 460, errorRate: 0.6, provenance: 'seed' },
  { category: 'rag', name: 'rag.retrieve', calls: 1580, success: 1560, failed: 20, avgLatencyMs: 430, p95LatencyMs: 1200, errorRate: 1.3, provenance: 'seed' },
  { category: 'skill', name: 'skill.transfer', calls: 380, success: 375, failed: 5, avgLatencyMs: 300, p95LatencyMs: 900, errorRate: 1.3, provenance: 'seed' },
  { category: 'skill', name: 'skill.recommend', calls: 220, success: 216, failed: 4, avgLatencyMs: 280, p95LatencyMs: 760, errorRate: 1.8, provenance: 'seed' },
];

const SEED_TOOL = SEED_ALL.filter((row) => row.category === 'tool');

function renderExternal() {
  mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload(SNAP_ID));
  mocks.fetchInsightTab.mockResolvedValue(
    slicePayload('external', [
      metricRow({ metricId: 'REL-016', displayName: '外部请求总量', unit: '{count}', displayUnit: '次', value: 0, sampleSize: 2 }),
      metricRow({ metricId: 'REL-005', displayName: '外部服务异常报错率', unit: '1', displayUnit: '%', value: null, sampleSize: 0, queryStatus: 'NO_DATA', ruleStatus: 'NO_DATA' }),
      metricRow({ metricId: 'RUN-006', displayName: 'RAG 检索耗时', unit: 'ms', displayUnit: 'ms', value: null, sampleSize: 0, queryStatus: 'NO_DATA', ruleStatus: 'NO_DATA' }),
      metricRow({ metricId: 'QLT-011', displayName: '检索空结果占比', unit: '1', displayUnit: '%', value: null, sampleSize: 0, queryStatus: 'NO_DATA', ruleStatus: 'NO_DATA' }),
    ])
  );
  return render(
    <InsightSnapshotProvider range="24h">
      <ExternalCallTab />
    </InsightSnapshotProvider>
  );
}

beforeEach(() => {
  setObsDisplayOptions({ showInsightDiagnostics: true });
  mocks.fetchInvocations.mockReset();
  mocks.fetchInsightSnapshot.mockReset();
  mocks.refreshInsightSnapshot.mockReset();
  mocks.fetchInsightTab.mockReset();
  mocks.refreshInsightSnapshot.mockResolvedValue({});
  mocks.fetchInvocations.mockResolvedValue(SEED_ALL);
});

test('AIINS-P0-03 seed 台账不得作为当前调用出现：8,360 / 8,295 / 65 一律不得在页面上', async () => {
  const { container } = renderExternal();
  await waitSettled('external-tab');

  // ★ 数据门禁：先等受治理切片落定（`data-loading` 归 0），再做负向断言。
  //   否则断言会先于 mock promise 落定执行，负向断言恒真 ⇒ 变成时序运气。
  expect(mocks.fetchInvocations).not.toHaveBeenCalled();
  expect(container.textContent).not.toContain('8,360');
  expect(container.textContent).not.toContain('8,295');
  expect(container.textContent).not.toContain('crm.getCustomer');
});

test('AIINS-P0-03 本 Tab 连「总调用」这张 seed 汇总卡都不再存在（排名位改显式等待）', async () => {
  renderExternal();
  await waitSettled('external-tab');

  expect(screen.queryByText('总调用')).not.toBeInTheDocument();
  expect(screen.queryByText('成功率')).not.toBeInTheDocument();
  expect(screen.getByTestId('external-ranking-waiting')).toBeInTheDocument();
});

test('AIINS-P0-03 即使接口返回 live 与 seed 混合，本 Tab 也不消费它（不引入第二个来源）', async () => {
  mocks.fetchInvocations.mockResolvedValue([
    { category: 'tool', name: 'crm.getCustomer', calls: 100, success: 99, failed: 1, provenance: 'live' },
    ...SEED_ALL,
  ]);

  const { container } = renderExternal();
  await waitSettled('external-tab');

  expect(container.textContent).not.toContain('8,460');
  expect(container.textContent).not.toContain('crm.getCustomer');
  expect(mocks.fetchInvocations).not.toHaveBeenCalled();
});

test('AIINS-P0-03 工具函数段（ToolCallTab，当前不在 Tab 路由上）：seed 合计不得作为当前总调用展示', async () => {
  mocks.fetchInvocations.mockResolvedValue(SEED_TOOL);

  render(<ToolCallTab />);

  // ★ 同前：以数据依赖的缺源说明条为落定判据
  await screen.findByText(/待接入|尚未接入|无真实调用明细/);

  // seed tool 段合计 = 1820+1450+980+760 = 5,010
  expect(screen.queryByText('5,010')).not.toBeInTheDocument();
  await waitFor(() => {
    expect(screen.queryByText('1,820')).not.toBeInTheDocument();
  }, WAIT);
});
