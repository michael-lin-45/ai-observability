import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { InsightCallLedger } from '../../components/InsightDataPanels';
import { setActiveLocale } from '../../i18n/locale';
import { beforeEach, expect, test, vi } from 'vitest';

/**
 * P2-7 — 外部调用 TAB 迁移到统一受治理快照。
 *
 * 这份用例最要紧的一条是**负向的**：旧实现调用 `GET /api/v1/invocations`，运行态实测
 * 返回 10 行 `provenance: "seed"` 的固定演示台账（`crm.getCustomer` 1,820 次等），
 * 与真实运行无关。P0 阶段只做到「seed 不计入汇总 + 默认折叠」，**折叠区仍在页面内**，
 * 读者很容易把它读成「调用级真实台账」。P2 的裁决是**整条路径删掉**：
 *   - `/invocations` 不再被请求（连 DEMO 开关都没有了）；
 *   - seed 的那几个数字在页面任何位置都不得出现；
 *   - 排名位置改为显式等待态，并用**目录里 AGT-016/017/018 的真实状态**说明为什么没有排名。
 */

const mocks = vi.hoisted(() => ({
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
  fetchInvocations: vi.fn(),
}));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchInsightSnapshot: mocks.fetchInsightSnapshot,
    refreshInsightSnapshot: mocks.refreshInsightSnapshot,
    fetchInsightTab: mocks.fetchInsightTab,
    fetchInvocations: mocks.fetchInvocations,
  };
});

vi.mock('../../components/charts/EChart', () => ({
  default: ({ option }) => <div data-testid="trend-axis" data-from={option.xAxis?.min} data-to={option.xAxis?.max} />,
}));

// eslint-disable-next-line import/first
import ExternalCallTab from '../ExternalCallTab';
// eslint-disable-next-line import/first
import { InsightSnapshotProvider } from '../../context/InsightSnapshotContext';
// eslint-disable-next-line import/first
import { SNAP_ID, metricRow, overviewPayload, slicePayload, waitSettled, WAIT } from './insightSliceHarness';

/** 旧的种子台账：它出现的任何一个数字出现在页面上都算失败。 */
const SEED_ALL = [
  { category: 'tool', name: 'crm.getCustomer', calls: 1820, success: 1810, failed: 10, provenance: 'seed' },
  { category: 'tool', name: 'risk.evaluate', calls: 1450, success: 1445, failed: 5, provenance: 'seed' },
  { category: 'tool', name: 'ots.sendCode', calls: 980, success: 975, failed: 5, provenance: 'seed' },
  { category: 'tool', name: 'doc.generateReceipt', calls: 760, success: 758, failed: 2, provenance: 'seed' },
  { category: 'mcp', name: 'MCP:queryBalance', calls: 640, success: 638, failed: 2, provenance: 'seed' },
  { category: 'mcp', name: 'MCP:transfer', calls: 220, success: 218, failed: 2, provenance: 'seed' },
  { category: 'mcp', name: 'MCP:fundDetail', calls: 310, success: 308, failed: 2, provenance: 'seed' },
  { category: 'rag', name: 'rag.retrieve', calls: 1580, success: 1560, failed: 20, provenance: 'seed' },
  { category: 'skill', name: 'skill.transfer', calls: 380, success: 375, failed: 5, provenance: 'seed' },
  { category: 'skill', name: 'skill.recommend', calls: 220, success: 216, failed: 4, provenance: 'seed' },
];

/** seed 台账里出现过的数字（合计、分段合计与单行调用量）—— 一个都不许出现在页面上。 */
const SEED_NUMBERS = ['8,360', '8360', '8,295', '5,010', '1,820', '1,450', '980', '760', '1,580', '640'];

/** 现场 external 切片形状：7 行，REL-016 有值(STALE)，其余 NO_DATA。 */
function externalSlice(snapshotId = SNAP_ID) {
  return slicePayload(
    'external',
    [
      metricRow({ metricId: 'REL-016', displayName: '外部请求总量', unit: '{count}', displayUnit: '次', value: 0, sampleSize: 2 }),
      metricRow({
        metricId: 'REL-005',
        displayName: '外部服务异常报错率',
        unit: '1',
        displayUnit: '%',
        value: null,
        sampleSize: 0,
        queryStatus: 'NO_DATA',
        ruleStatus: 'NO_DATA',
      }),
      metricRow({
        metricId: 'AGT-019',
        displayName: 'Skill 加载/解析失败率',
        unit: '1',
        displayUnit: '%',
        value: null,
        sampleSize: 0,
        queryStatus: 'NO_DATA',
        ruleStatus: 'NO_DATA',
      }),
      metricRow({
        metricId: 'RUN-006',
        displayName: 'RAG 检索耗时',
        unit: 'ms',
        displayUnit: 'ms',
        value: null,
        sampleSize: 0,
        queryStatus: 'NO_DATA',
        ruleStatus: 'NO_DATA',
      }),
      metricRow({
        metricId: 'RUN-007',
        displayName: 'RAG 重排耗时',
        unit: 'ms',
        displayUnit: 'ms',
        value: null,
        sampleSize: 0,
        queryStatus: 'NO_DATA',
        ruleStatus: 'NO_DATA',
      }),
      metricRow({
        metricId: 'RUN-008',
        displayName: 'RAG 生成耗时',
        unit: 'ms',
        displayUnit: 'ms',
        value: null,
        sampleSize: 0,
        queryStatus: 'NO_DATA',
        ruleStatus: 'NO_DATA',
      }),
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
    ],
    snapshotId
  );
}

/** 目录覆盖：AGT-016/017/018 = WAITING_SOURCE（调用级排名缺受治理源）。 */
function coverageWithRankingGap() {
  return [
    {
      metricId: 'AGT-016',
      displayName: 'SKILL 调用次数',
      catalogStatus: 'AVAILABLE',
      queryStatus: 'WAITING_SOURCE',
      ruleStatus: 'SCANNED_UNDEFINED',
      value: null,
      reason: '等待调用级埋点生产者',
      responsibilityDomain: '平台工程',
    },
    {
      metricId: 'AGT-017',
      displayName: 'MCP 调用次数',
      catalogStatus: 'AVAILABLE',
      queryStatus: 'WAITING_SOURCE',
      ruleStatus: 'SCANNED_UNDEFINED',
      value: null,
      reason: '等待调用级埋点生产者',
      responsibilityDomain: '平台工程',
    },
    {
      metricId: 'AGT-018',
      displayName: '工具函数调用次数',
      catalogStatus: 'AVAILABLE',
      queryStatus: 'WAITING_SOURCE',
      ruleStatus: 'SCANNED_UNDEFINED',
      value: null,
      reason: '等待调用级埋点生产者',
      responsibilityDomain: '平台工程',
    },
  ];
}

function renderExternal(coverage = coverageWithRankingGap(), slice = externalSlice(SNAP_ID)) {
  const overview = overviewPayload(SNAP_ID);
  overview.coverage = coverage;
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockResolvedValue(slice);
  return render(
    <InsightSnapshotProvider range="24h">
      <ExternalCallTab />
    </InsightSnapshotProvider>
  );
}

beforeEach(() => {
  setObsDisplayOptions({ showInsightDiagnostics: true });
  mocks.fetchInsightSnapshot.mockReset();
  mocks.refreshInsightSnapshot.mockReset();
  mocks.fetchInsightTab.mockReset();
  mocks.fetchInvocations.mockReset();
  mocks.refreshInsightSnapshot.mockResolvedValue({});
  mocks.fetchInvocations.mockResolvedValue(SEED_ALL);
});

test('RAG 调用依据已归属的执行记录，调用层说明保留未知结果和空态', () => {
  const spring = 'mbank-demo';
  const jiuwen = 'mobile-bank-jiuwen-java';
  const makeCall = (system, name, calls) => ({
    system, kind: 'RAG', name, calls, succeeded: 0, failed: 0, outcomes: 0,
  });

  setActiveLocale('en-US');
  try {
    const { rerender } = render(<InsightCallLedger rows={[
      makeCall(spring, 'RAG:retrieve', 2), makeCall(spring, 'RAG:rerank', 2),
    ]} />);
    const ledger = screen.getByTestId('insight-call-ledger');
    const scopeNote = /Call records are grouped by the system recorded for each execution/;
    const callRow = name => within(ledger).getByText(name, { exact: true }).closest('tr');
    const results = row => within(row).getAllByRole('cell').slice(2, 6).map(cell => cell.textContent.trim());
    expect(within(ledger).getByText(scopeNote)).toHaveTextContent('Shared retrieval stage metrics are shown separately');
    expect(callRow('RAG:retrieve')).toHaveTextContent(spring);
    expect(results(callRow('RAG:retrieve'))).toEqual(['2', '—', '—', '2']);
    expect(results(callRow('RAG:rerank'))).toEqual(['2', '—', '—', '2']);

    fireEvent.click(within(ledger).getByRole('button', { name: 'TOOL', exact: true }));
    expect(within(ledger).queryByText(scopeNote)).not.toBeInTheDocument();
    fireEvent.click(within(ledger).getByRole('button', { name: 'RAG', exact: true }));

    rerender(<InsightCallLedger rows={[makeCall(jiuwen, 'RAG:shared_product_knowledge', 1)]} />);
    expect(within(ledger).getByText(scopeNote)).toBeInTheDocument();
    const caller = callRow('RAG:shared_product_knowledge');
    expect(caller).toHaveTextContent(jiuwen);
    expect(results(caller)).toEqual(['1', '—', '—', '1']);
    expect(within(ledger).queryByText('RAG:retrieve')).not.toBeInTheDocument();
    expect(within(ledger).queryByText('RAG:rerank')).not.toBeInTheDocument();

    rerender(<InsightCallLedger rows={[]} />);
    expect(within(ledger).queryByText(scopeNote)).not.toBeInTheDocument();
    expect(within(ledger).queryByText('RAG:shared_product_knowledge')).not.toBeInTheDocument();
  } finally {
    setActiveLocale('zh-CN');
  }
});

test.each([false, true])('独立区分调用明细未取到与查到零条（已取到 %s）', async receivedCalls => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  const slice = externalSlice();
  renderExternal(undefined, { ...slice, observations: {
    rag: [{ metricId: 'RUN-006', system: 'bank', p95: 100, at: slice.window.to }],
    ...(receivedCalls && { calls: [] }),
  } });
  await waitSettled('external-tab');
  expect(screen.getByTestId('external-rag-observations')).toHaveTextContent('100 ms');

  if (receivedCalls) {
    expect(within(screen.getByTestId('insight-call-ledger')).getByText('已记录调用 0 次')).toBeInTheDocument();
    expect(screen.queryByText('暂未取得调用明细。')).not.toBeInTheDocument();
  } else {
    expect(screen.getByText('暂未取得调用明细。')).toBeInTheDocument();
    expect(screen.queryByTestId('insight-call-ledger')).not.toBeInTheDocument();
  }
});

test.each([
  { label: '同快照缺窗', matches: true, hasWindow: false },
  { label: '异快照自带窗口', matches: false, hasWindow: true },
  { label: '异快照缺窗', matches: false, hasWindow: false },
])('RAG 趋势只使用已确认的查询窗：$label', async ({ matches, hasWindow }) => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  const slice = externalSlice(matches ? SNAP_ID : `${SNAP_ID}-later`);
  const overviewWindow = overviewPayload(SNAP_ID).window;
  const shift = time => new Date(Date.parse(time) + 300000).toISOString();
  const sliceWindow = { ...overviewWindow, from: shift(overviewWindow.from), to: shift(overviewWindow.to) };
  const sampleTimes = [Date.parse(overviewWindow.to) - 600000, Date.parse(overviewWindow.to) - 300000];
  const points = sampleTimes.map((at, index) => ({ at: new Date(at).toISOString(), value: index ? 0.5 : 0 }));
  renderExternal(undefined, { ...slice, window: hasWindow ? sliceWindow : null, observations: { trend: [
    { metricId: 'RUN-006', system: 'bank', points },
    { metricId: 'QLT-011', system: 'bank', points },
  ] } });
  await waitSettled('external-tab');

  expect(Boolean(screen.queryByTestId('external-window-mismatch'))).toBe(!matches);
  const actualWindow = matches ? overviewWindow : hasWindow ? sliceWindow : null;
  for (const title of ['RAG 时延趋势', '检索空结果趋势']) {
    const panel = within(screen.getByText(title, { exact: true }).closest('section'));
    const axis = panel.getByTestId('trend-axis');
    expect(axis).toHaveAttribute('data-from', String(actualWindow ? Date.parse(actualWindow.from) : sampleTimes[0]));
    expect(axis).toHaveAttribute('data-to', String(actualWindow ? Date.parse(actualWindow.to) : sampleTimes[1]));
    const focus = panel.queryByRole('button', { name: '聚焦有采样区间' });
    if (actualWindow) {
      expect(focus).toBeVisible();
      fireEvent.click(focus);
      expect(panel.getByTestId('trend-axis')).toHaveAttribute('data-from', String(sampleTimes[0]));
      expect(panel.getByTestId('trend-axis')).toHaveAttribute('data-to', String(sampleTimes[1]));
    } else {
      expect(focus).not.toBeInTheDocument();
    }
  }
}, 15000);

test('P2-7 彻底不再请求 /invocations（seed 台账整条路径移除）', async () => {
  renderExternal();
  await waitSettled('external-tab');

  expect(mocks.fetchInvocations).not.toHaveBeenCalled();
  expect(mocks.fetchInsightTab.mock.calls[0][0]).toBe('external');
});

test('P2-7 seed 台账的数字在页面上任何位置都不得出现', async () => {
  const { container } = renderExternal();
  await waitSettled('external-tab');

  SEED_NUMBERS.forEach((token) => {
    expect(container.textContent).not.toContain(token);
  });
  expect(screen.queryByText('DEMO')).not.toBeInTheDocument();
  expect(screen.queryByText(/crm\.getCustomer/)).not.toBeInTheDocument();
});

test('P2-7 分来源呈现：外部服务 / RAG 链路 / 检索质量三组各自成组', async () => {
  renderExternal();
  await waitSettled('external-tab');

  expect(screen.getByTestId('external-group-service').getAttribute('data-row-count')).toBe('3');
  expect(screen.getByTestId('external-group-rag').getAttribute('data-row-count')).toBe('3');
  expect(screen.getByTestId('external-group-retrieval').getAttribute('data-row-count')).toBe('1');
});

test.each([false, true])('外部调用默认聚焦调用明细与 RAG 链路，将服务指标合并到概览并隐藏重复的表格（含当窗指标 %s）', async hasFreshMetric => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  const slice = externalSlice();
  const metrics = [metricRow({ metricId: 'REL-016', value: 8,
    queryStatus: 'STALE', ruleStatus: 'STALE_REFERENCE_ONLY' })];
  if (hasFreshMetric) metrics.push(metricRow({ metricId: 'REL-005', value: 0,
    queryStatus: 'FRESH', ruleStatus: 'SCANNED_UNDEFINED', ruleId: null, unit: '1', displayUnit: '%' }));
  renderExternal(undefined, { ...slice, metrics, observations: { calls: [
    { system: 'bank', kind: 'RAG', name: 'rag:retrieve', calls: 3, succeeded: 3, failed: 0, outcomes: 3 },
  ] } });
  await waitSettled('external-tab');

  expect(within(screen.getByTestId('insight-call-ledger')).getByText('已记录调用 3 次')).toBeVisible();
  const overview = screen.getByTestId('external-call-overview');
  expect(Array.from(overview.querySelectorAll('.ix-kpi__value'), el => el.textContent)).toEqual(['3', '3', '0']);
  expect(screen.getByTestId('external-kpis').children).toHaveLength(3);
  expect(screen.queryByTestId('external-group-service')).toBeNull();
  expect(screen.queryByTestId('external-stale-banner')).not.toBeInTheDocument();
});

test('P2-7 四张 KPI 逐项标量纲，请求量与错误率不得共用同一分母', async () => {
  renderExternal();
  await waitSettled('external-tab');

  expect(screen.getByTestId('external-kpi-REL-016').textContent).toContain('计数');
  expect(screen.getByTestId('external-kpi-REL-005').textContent).toContain('错误率');
  expect(screen.getByTestId('external-kpi-AGT-019').textContent).toContain('错误率');
  expect(screen.getByTestId('external-kpi-QLT-011').textContent).toContain('占比');
});

test('P2-7 排名缺源：等待原因取自目录真实状态（WAITING_SOURCE），不是写死文案', async () => {
  renderExternal();
  await waitSettled('external-tab');

  const card = screen.getByTestId('external-ranking-waiting');
  expect(card.textContent).toContain('AGT-016 WAITING_SOURCE');
  expect(card.textContent).toContain('等待调用级埋点生产者');
  expect(card.textContent).toContain('已移除旧的固定 DEMO 台账视图');
});

test('P2-7 目录缺 AGT-016/017/018 时点名「目录没有这一项」，与「这项没数据」区分', async () => {
  renderExternal([]);
  await waitSettled('external-tab');

  expect(screen.getByTestId('external-ranking-waiting').textContent).toContain(
    '目录中未找到 AGT-016 / AGT-017 / AGT-018'
  );
  const missing = screen.getByTestId('external-ranking-missing').textContent;
  expect(missing).toContain('AGT-016');
  expect(missing).toContain('不是「这一项没数据」');
});

test('P2-7 有值行显示 0 而不是「—」（0 是合法观测）', async () => {
  renderExternal();
  await waitSettled('external-tab');

  const card = screen.getByTestId('external-kpi-REL-016');
  expect(card.getAttribute('data-has-value')).toBe('1');
  expect(card.textContent).toContain('0');
});

test('P2-7 无观测点的行必须显示「—」且状态不是「有值」', async () => {
  renderExternal();
  await waitSettled('external-tab');

  const card = screen.getByTestId('external-kpi-REL-005');
  expect(card.getAttribute('data-has-value')).toBe('0');
  expect(card.getAttribute('data-state')).toBe('NO_DATA');
  expect(card.textContent).toContain('—');
});

test('P2-7 加载中 KPI 一律显示「—」，不得先显示 0', async () => {
  const overview = overviewPayload(SNAP_ID);
  overview.coverage = coverageWithRankingGap();
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockReturnValue(new Promise(() => {}));

  render(
    <InsightSnapshotProvider range="24h">
      <ExternalCallTab />
    </InsightSnapshotProvider>
  );

  await waitFor(() => {
    expect(screen.getByTestId('external-tab').getAttribute('data-loading')).toBe('1');
  }, WAIT);
  expect(screen.getByTestId('external-kpi-REL-016').textContent).toContain('—');
});

test('P2-7 取数失败：显式区分「没拿到数」与「本窗没有外部调用」', async () => {
  const overview = overviewPayload(SNAP_ID);
  overview.coverage = coverageWithRankingGap();
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockRejectedValue(new Error('boom'));

  render(
    <InsightSnapshotProvider range="24h">
      <ExternalCallTab />
    </InsightSnapshotProvider>
  );

  await waitFor(() => {
    expect(screen.getByTestId('external-error')).toBeInTheDocument();
  }, WAIT);
  expect(screen.getByTestId('external-error').textContent).toContain(
    '不代表「本窗没有外部调用」'
  );
});

test('P2-7 切片的快照 ID 与页头不一致时给出窗口提示', async () => {
  const overview = overviewPayload(SNAP_ID);
  overview.coverage = coverageWithRankingGap();
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockResolvedValue(externalSlice('snap-other'));

  render(
    <InsightSnapshotProvider range="24h">
      <ExternalCallTab />
    </InsightSnapshotProvider>
  );
  await waitSettled('external-tab');

  expect(screen.getByTestId('external-window-mismatch')).toBeInTheDocument();
});

test('P2-7 判定档只信后端的 ruleDefined；观察项必须明说「不产出判定」', async () => {
  renderExternal();
  await waitSettled('external-tab');

  const readiness = screen.getByTestId('external-readiness');
  expect(readiness.getAttribute('data-verdict')).toBe('none');
  expect(readiness.getAttribute('data-rule-defined')).toBe('0');
  expect(screen.getByTestId('external-verdict').textContent).toContain('没有');
  expect(screen.getByTestId('external-observation-only').textContent).toContain(
    '不产出「正常 / 异常」判定'
  );
});
