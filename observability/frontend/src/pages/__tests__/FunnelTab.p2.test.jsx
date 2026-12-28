import { InsightIncompleteReplies } from '../../components/InsightDataPanels';
import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import React from 'react';
import { act, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import { getActiveLocale, setActiveLocale } from '../../i18n/locale';

/**
 * P2-5 — 业务转化漏斗 TAB 迁移到统一受治理快照。
 *
 * 这一份钉的是「**口径**」，而不是画得好不好看：
 *   - 数据只能来自 v2 快照切片；旧的 `GET /ai/conversion-funnel`（运行态实测全 0 空壳）
 *     必须**不再被调用**；
 *   - 目录里的 BUS-007/008、BUS-017、BUS-009、BUS-012、BUS-002/003 是**各自独立口径**的事件流，
 *     不保证是同一批人 ⇒ 页面把它们作**并列线索**呈现，**不给「总进入」、不做逐阶段求和**。
 *     这正是 AIINS-P0-04 的结论再往前一步：P0 只是把 280 改成 57，P2 的裁决是
 *     「没有 cohort 合同就不给总进入」—— 因为 57 同样是一个不存在的分母；
 *   - BUS-020（外部真实办结）是 `WAITING_EXTERNAL` ⇒ 等待原因必须来自**目录真实状态**，
 *     不得写死；也不得用会话 completed 冒充交易办结；
 *   - 两块需要合同才能画的图位显式等待，不用替代图填充。
 */

const mocks = vi.hoisted(() => ({
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
  fetchConversionFunnel: vi.fn(),
  captureChartOption: vi.fn(),
}));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchInsightSnapshot: mocks.fetchInsightSnapshot,
    refreshInsightSnapshot: mocks.refreshInsightSnapshot,
    fetchInsightTab: mocks.fetchInsightTab,
    fetchConversionFunnel: mocks.fetchConversionFunnel,
  };
});

vi.mock('../../components/charts/EChart', () => ({
  default: ({ option }) => {
    mocks.captureChartOption(option);
    return <div data-testid="echart-stub" />;
  },
}));

// eslint-disable-next-line import/first
import FunnelTab from '../FunnelTab';
// eslint-disable-next-line import/first
import { InsightSnapshotProvider } from '../../context/InsightSnapshotContext';
// eslint-disable-next-line import/first
import { SNAP_ID, metricRow, overviewPayload, slicePayload, waitSettled, WAIT } from './insightSliceHarness';

/** 现场 funnel 切片形状：10 行，BUS-007/008/017、USG-006/014/015 有值(STALE、值 0)，其余 NO_DATA。 */
function funnelSlice(snapshotId = SNAP_ID) {
  return slicePayload(
    'funnel',
    [
      metricRow({ metricId: 'BUS-007', displayName: '提示问触发次数', value: 0, sampleSize: 3 }),
      metricRow({ metricId: 'BUS-008', displayName: '提示问命中商户次数', value: 0, sampleSize: 3 }),
      metricRow({ metricId: 'BUS-017', displayName: '搜索结果卡曝光次数', value: 0, sampleSize: 3 }),
      metricRow({ metricId: 'USG-006', displayName: '用户激活数', value: 0, sampleSize: 3 }),
      metricRow({ metricId: 'USG-014', displayName: '用户任务完成数', value: 0, sampleSize: 3 }),
      metricRow({ metricId: 'USG-015', displayName: '用户关键动作数', value: 0, sampleSize: 3 }),
      metricRow({
        metricId: 'BUS-009',
        displayName: '办理启动次数',
        value: null,
        sampleSize: 0,
        queryStatus: 'NO_DATA',
        ruleStatus: 'NO_OBSERVATION',
      }),
      metricRow({
        metricId: 'BUS-012',
        displayName: '业务跳转次数',
        value: null,
        sampleSize: 0,
        queryStatus: 'NO_DATA',
        ruleStatus: 'NO_OBSERVATION',
      }),
      metricRow({
        metricId: 'BUS-002',
        displayName: '业务成功数',
        value: null,
        sampleSize: 0,
        queryStatus: 'NO_DATA',
        ruleStatus: 'NO_OBSERVATION',
      }),
      metricRow({
        metricId: 'BUS-003',
        displayName: '转兜底次数',
        value: null,
        sampleSize: 0,
        queryStatus: 'NO_DATA',
        ruleStatus: 'NO_OBSERVATION',
      }),
    ],
    snapshotId
  );
}

/** 目录覆盖：BUS-020 的真实状态（`WAITING_EXTERNAL`）—— 等待卡文案必须读它。 */
function coverageWithBus020() {
  return [
    {
      metricId: 'BUS-020',
      displayName: '外部真实办结率',
      catalogStatus: 'AVAILABLE',
      queryStatus: 'WAITING_EXTERNAL',
      ruleStatus: 'SCANNED_UNDEFINED',
      value: null,
      unit: '1',
      displayUnit: '%',
      sampleSize: 0,
      sliceCount: 0,
      thresholdStatus: 'UNKNOWN',
      reason: '等待外部系统回传办结真值',
      responsibilityDomain: '业务研发',
    },
  ];
}

function renderFunnel(snapshotId = SNAP_ID, coverage = coverageWithBus020(), observations) {
  const overview = overviewPayload(snapshotId);
  overview.coverage = coverage;
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockResolvedValue({ ...funnelSlice(snapshotId), observations });
  return render(
    <InsightSnapshotProvider range="24h">
      <FunnelTab />
    </InsightSnapshotProvider>
  );
}

beforeEach(() => {
  setObsDisplayOptions({ showInsightDiagnostics: true });
  mocks.fetchInsightSnapshot.mockReset();
  mocks.refreshInsightSnapshot.mockReset();
  mocks.fetchInsightTab.mockReset();
  mocks.fetchConversionFunnel.mockReset();
  mocks.refreshInsightSnapshot.mockResolvedValue({});
  mocks.fetchConversionFunnel.mockResolvedValue({});
});

test('真实会话分布和已校验回执始终可见，诊断开关只增减技术说明', async () => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  renderFunnel(SNAP_ID, coverageWithBus020(), {
    cohort: [{ system: 'visible', entered: 4, withTurn: 3, withResponse: 2, completed: 1 }],
    incompleteReplies: {
      entered: 4, sessions: 3, intents: [{ key: 'TRANSFER', count: 3 }],
      statuses: [{ key: 'WAITING_USER', count: 3 }], rounds: [{ key: '2', count: 3 }],
    },
    demoReceipts: [{ key: 'DEMO_QUERY_RESULT', count: 2 }],
  });
  await waitSettled('funnel-tab');

  expect(screen.queryByTestId('insight-incomplete-replies')).toBeNull();
  const cohort = within(screen.getByTestId('insight-session-cohort'));
  expect(cohort.queryByText('会话进展明细')).toBeNull();
  expect(cohort.getByTestId('insight-session-funnel')).toBeInTheDocument();
  const cards = within(screen.getByTestId('business-overview'));
  const pair = cards.getByTestId('business-kpi-BUS-007').parentElement;
  expect(pair).toContainElement(cards.getByTestId('business-kpi-BUS-008'));
  expect(pair.previousElementSibling).toContainElement(cards.getByTestId('business-kpi-USG-006'));
  expect(within(screen.getByTestId('insight-demo-receipts')).getByText('查询回执')).toBeInTheDocument();
  expect(screen.queryByTestId('funnel-settle-waiting')).not.toBeInTheDocument();
  act(() => setObsDisplayOptions({ showInsightDiagnostics: true }));
  const sessionDetails = within(cohort.getByRole('table', { name: '会话进展明细' }));
  expect(sessionDetails.getByRole('row', { name: /进入会话.*4/ })).toBeInTheDocument();
  expect(sessionDetails.queryByRole('button')).toBeNull();
  expect(screen.queryByTestId('insight-incomplete-replies')).toBeNull();
  expect(screen.getByTestId('insight-demo-receipts')).toBeInTheDocument();
  expect(screen.getByTestId('funnel-settle-waiting')).toBeInTheDocument();
});

test('未完成回复画像区分同名末轮意图并保留各自次数', async () => {
  render(<InsightIncompleteReplies profile={{      entered: 8, sessions: 6,
      intents: [{ key: 'CHAT', count: 3 }, { key: 'CHITCHAT', count: 2 }, { key: 'UNRECORDED', count: 1 }],
      statuses: [{ key: 'WAITING_USER', count: 6 }],
      rounds: [{ key: '1', count: 6 }],
  }} />);
  const profile = within(screen.getByTestId('insight-incomplete-replies'));
  expect(profile.getByRole('progressbar', { name: '闲聊 · CHAT' })).toHaveAttribute('value', '3');
  expect(profile.getByRole('progressbar', { name: '闲聊 · CHITCHAT' })).toHaveAttribute('value', '2');
  expect(profile.getByRole('progressbar', { name: '未记录' })).toHaveAttribute('value', '1');
});

test('P2-5 不再调用旧漏斗接口（运行态全 0 空壳），只消费 v2 切片', async () => {
  renderFunnel();
  await waitSettled('funnel-tab');

  expect(mocks.fetchInsightTab).toHaveBeenCalled();
  expect(mocks.fetchInsightTab.mock.calls[0][0]).toBe('funnel');
  expect(mocks.fetchConversionFunnel).not.toHaveBeenCalled();
});

test('页面访问用次数和占比概览，已识别访客保留在明细', async () => {
  renderFunnel(SNAP_ID, coverageWithBus020(), { traffic: [
    { system: 'bank-a', page: 'wealth', visits: 3, knownVisitors: 2 },
    { system: 'bank-b', page: 'wealth', visits: 1, knownVisitors: null },
    { system: 'bank-a', page: 'chat', visits: 1, knownVisitors: 1 },
  ] });
  await waitSettled('funnel-tab');
  const traffic = screen.getByTestId('insight-traffic');
  expect(within(traffic).getByText('共 5 次访问')).toBeInTheDocument();
  expect(traffic.querySelector('.ix-evidence-count')).toHaveTextContent(/理财.*4.*80%/);
  expect(traffic.querySelector('details')).not.toHaveAttribute('open');
  expect(traffic.querySelector('thead th:last-child')).toHaveTextContent('可识别访客');
});

test.each([
  ['零个进入会话', { cohort: [] }, '该时段记录到 0 个进入会话。', false],
  ['未取得会话数据', {}, '暂未取得会话进展数据。', true],
])('页面访问与会话进展独立呈现：%s', async (_label, observations, message, waiting) => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  renderFunnel(SNAP_ID, coverageWithBus020(), {
    ...observations,
    traffic: [{ system: 'bank-a', page: 'wealth', visits: 3, knownVisitors: 2 }],
  });
  await waitSettled('funnel-tab');

  expect(screen.getByTestId('insight-traffic')).toHaveTextContent('共 3 次访问');
  expect(screen.getByTestId('insight-session-cohort-status')).toHaveTextContent(message);
  expect(screen.queryByTestId('insight-session-cohort')).not.toBeInTheDocument();

  act(() => setObsDisplayOptions({ showInsightDiagnostics: true }));
  for (const id of ['funnel-cohort-waiting']) {
    expect(Boolean(screen.queryByTestId(id))).toBe(waiting);
  }
});

test.each([
  [{ impressions: 0, clicks: 0, succeeded: 0 }, '所选时段记录到 0 次可关联的产品曝光。'],
  [undefined, '暂未取得产品购买数据。'],
])('产品购买漏斗区分零次曝光与未取得数据 %o', async (wealthPurchase, expectedMessage) => {
  renderFunnel(SNAP_ID, coverageWithBus020(), { wealthPurchase });
  await waitSettled('funnel-tab');
  const purchase = within(screen.getByTestId('insight-wealth-purchase'));
  expect(purchase.getByText(expectedMessage)).toBeInTheDocument();
  expect(purchase.queryByTestId('insight-purchase-funnel-chart')).not.toBeInTheDocument();
  expect(purchase.queryByTestId('insight-product-purchase-nearby')).not.toBeInTheDocument();
});

test('零次曝光时指出最近 24 小时内确有产品曝光及其时间', async () => {
  renderFunnel(SNAP_ID, coverageWithBus020(), {
    wealthPurchase: { impressions: 0, clicks: 0, succeeded: 0 },
    wealthPurchaseNearby: { hours: 24, impressions: 5, clicks: 2, succeeded: 0, lastImpressionAt: '2026-12-13T12:03:52Z' },
  });
  await waitSettled('funnel-tab');
  const purchase = within(screen.getByTestId('insight-wealth-purchase'));
  const nearby = purchase.getByTestId('insight-product-purchase-nearby');
  expect(nearby).toHaveTextContent('最近 24 小时内有 5 个推荐轮次记录到产品曝光');
  // 最近一次曝光按北京时间说明，读者才能对上自己操作的时刻。
  expect(nearby).toHaveTextContent('20:03');
  expect(purchase.queryByTestId('insight-purchase-funnel-chart')).not.toBeInTheDocument();
});

test('产品购买漏斗只呈现三步、模拟受理标注与轮次去重说明', async () => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  renderFunnel(SNAP_ID, coverageWithBus020(), {
    // 一轮推荐 3 个产品、买成 1 个 => 1/1/1 的轮次口径；这里用 4/2/1 校验三步呈现。
    wealthPurchase: { impressions: 4, clicks: 2, succeeded: 1 },
  });
  await waitSettled('funnel-tab');
  const purchase = within(screen.getByTestId('insight-wealth-purchase'));

  expect(purchase.getByText('产品购买漏斗')).toBeInTheDocument();
  expect(purchase.queryByText('产品购买明细')).toBeNull();
  expect(purchase.getByTestId('insight-purchase-funnel-chart')).toBeInTheDocument();
  act(() => setObsDisplayOptions({ showInsightDiagnostics: true }));
  const details = within(purchase.getByRole('table', { name: '产品购买明细' }));
  expect(details.getByRole('row', { name: /产品曝光.*4/ })).toBeInTheDocument();
  expect(details.getByRole('row', { name: /点击购买.*2.*50%/ })).toBeInTheDocument();
  expect(details.getByRole('row', { name: /购买成功.*1.*50%/ })).toBeInTheDocument();

  // 旧口径的两组重复台阶、「等待交易系统回传」与 Demo 模拟受理横幅不再出现。
  expect(purchase.queryByText('进入购买流程')).not.toBeInTheDocument();
  expect(purchase.queryByText('实际成交')).not.toBeInTheDocument();
  expect(purchase.queryByText(/等待交易系统回传/)).not.toBeInTheDocument();
  expect(purchase.queryByTestId('insight-product-purchase-demo')).not.toBeInTheDocument();

  const purchaseOption = mocks.captureChartOption.mock.calls.map(([option]) => option)
    .find(option => option.baseOption?.series[0].data[0].name === '产品曝光');
  const retentionOption = mocks.captureChartOption.mock.calls.map(([option]) => option)
    .filter(option => (option?.xAxis?.data || []).includes('产品曝光') && (option?.xAxis?.data || []).includes('购买成功')).at(-1);
  expect(retentionOption.series[0].name).toBe('各环节转化留存率');
  expect(retentionOption.xAxis.data).toEqual(['产品曝光', '点击购买', '购买成功']);
  expect(retentionOption.series[0].data.map(d => d.value)).toEqual([100, 50, 25]);

  const purchaseChart = purchaseOption.baseOption.series[0];
  expect(purchaseChart.label.formatter(purchaseChart.data[0])).toBe('产品曝光 · 4');
  expect(purchaseChart.data.at(-2).value).toBe(1);
});

test('会话进展右侧采用各环节转化留存率柱状图', async () => {
  renderFunnel(SNAP_ID, coverageWithBus020(), {
    cohort: [{ system: 'bank', entered: 8, withTurn: 8, withResponse: 8, completed: 7 }],
  });
  await waitSettled('funnel-tab');
  const retentionOption = mocks.captureChartOption.mock.calls.map(([option]) => option)
    .filter(option => (option?.xAxis?.data || []).includes('进入会话') && (option?.xAxis?.data || []).includes('回复已完成')).at(-1);
  expect(retentionOption.series[0].name).toBe('各环节转化留存率');
  expect(retentionOption.xAxis.data).toEqual(['进入会话', '产生对话', '有回复记录', '回复已完成']);
  expect(retentionOption.series[0].data.map(d => d.value)).toEqual([100, 100, 100, 87.5]);
});

test('英文漏斗把数字放在可截断的阶段名称前面', async () => {
  const previousLocale = getActiveLocale();
  setActiveLocale('en-US');
  try {
    renderFunnel(SNAP_ID, coverageWithBus020(), {
      wealthPurchase: { impressions: 3600, clicks: 2400, succeeded: 1056 },
    });
    await waitSettled('funnel-tab');

    const option = mocks.captureChartOption.mock.calls.map(([entry]) => entry)
      .find(entry => entry.baseOption?.series[0].data[0].name === 'Product impressions');
    const { data, label } = option.baseOption.series[0];
    expect(data.slice(0, 3).map(label.formatter)).toEqual([
      '3,600 · Product impressions', '2,400 · Purchase clicks', '1,056 · Purchase success',
    ]);
  } finally {
    setActiveLocale(previousLocale);
  }
});

test('P2-5 逐阶段求和 280 与错误口径 4/280 得到的 1.4% 都不得出现', async () => {
  const { container } = renderFunnel();
  await waitSettled('funnel-tab');

  expect(container.textContent).not.toContain('280');
  expect(container.textContent).not.toContain('1.4%');
});

test('P2-5 不再出现「总进入 / 总放弃 / 整体放弃率」三张卡（无 cohort 合同即不给总进入）', async () => {
  renderFunnel();
  await waitSettled('funnel-tab');

  // 旧实现的三个量都建立在「同一批人逐级收敛」这一未成立的假设上
  expect(screen.queryByText('总进入')).not.toBeInTheDocument();
  expect(screen.queryByText('总放弃')).not.toBeInTheDocument();
  expect(screen.queryByText('整体放弃率')).not.toBeInTheDocument();
});

test('P2-5 各环节作并列线索呈现，去除完成率和中断率，并明说不是同一批人、不求和', async () => {
  const { container } = renderFunnel();
  await waitSettled('funnel-tab');

  const table = screen.getByTestId('funnel-lineage-table');
  expect(table.getAttribute('data-row-count')).toBe('8');
  expect(screen.queryByTestId('business-kpi-USG-014')).toBeNull();
  expect(screen.queryByTestId('business-kpi-USG-015')).toBeNull();
  // 文案里有 <b> 包裹，逐节点断言会被标签拆开，故整体看容器文本
  expect(container.textContent).toContain('同一批人逐级收敛');
  expect(container.textContent).toContain('不给出总转化率，也不把各行数值相加');
});

test('P2-5 两块需要合同才能画的图位显式等待，不用替代图填充', async () => {
  renderFunnel();
  await waitSettled('funnel-tab');

  const gaps = screen.getByTestId('funnel-contract-gaps');
  expect(gaps.getAttribute('data-count')).toBe('2');
  expect(screen.getByTestId('funnel-cohort-waiting')).toBeInTheDocument();
  expect(screen.getByTestId('funnel-settle-waiting')).toBeInTheDocument();
  expect(screen.queryByTestId('funnel-churn-waiting')).toBeNull();
  // 旧实现画的 ECharts 漏斗（运行态一直是空壳）不得再出现
  expect(screen.queryByTestId('echart-stub')).not.toBeInTheDocument();
});

test('P2-5 BUS-020 的等待原因取自目录真实状态，不是写死文案', async () => {
  renderFunnel();
  await waitSettled('funnel-tab');

  const card = screen.getByTestId('funnel-settle-waiting');
  expect(card.textContent).toContain('WAITING_EXTERNAL');
  expect(card.textContent).toContain('等待外部系统回传办结真值');
});

test('同窗收到外部办结率时展示观测值，保留实测的零', async () => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  const [row] = coverageWithBus020();
  renderFunnel(SNAP_ID, [{ ...row, queryStatus: 'FRESH', value: 0, sampleSize: 4 }]);
  await waitSettled('funnel-tab');
  expect(screen.getByTestId('funnel-external-settlements')).toHaveTextContent('0%');
  expect(screen.queryByTestId('funnel-settle-waiting')).not.toBeInTheDocument();
  expect(screen.queryByText('所选时段暂无会话进展数据')).not.toBeInTheDocument();
});

test('P2-5 BUS-020 若不在目录覆盖里，必须说「目录未找到」而不是编一个状态', async () => {
  renderFunnel(SNAP_ID, []);
  await waitSettled('funnel-tab');

  expect(screen.getByTestId('funnel-settle-waiting').textContent).toContain(
    '目录中未找到 BUS-020'
  );
});

test('P2-5 全部行超出新鲜度 SLA 时给横幅，说明不得据此判定漏斗断点', async () => {
  renderFunnel();
  await waitSettled('funnel-tab');

  // 现场 6 行有值全是 STALE_REFERENCE_ONLY，另 4 行 NO_DATA ⇒ 并非全 STALE
  expect(screen.getByTestId('funnel-tab').getAttribute('data-all-stale')).toBe('0');
  expect(screen.queryByTestId('funnel-stale-banner')).not.toBeInTheDocument();
});

test.each([false, true])('历史提示只跟随环节指标表，独立的会话与购买漏斗仍显示（诊断 %s）', async diagnostics => {
  setObsDisplayOptions({ showInsightDiagnostics: diagnostics });
  const rows = funnelSlice().metrics.map((row) =>
    row.value == null
      ? { ...row, value: 0, queryStatus: 'STALE', ruleStatus: 'STALE_REFERENCE_ONLY' }
      : row
  );
  const overview = overviewPayload(SNAP_ID);
  overview.coverage = coverageWithBus020();
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockResolvedValue({ ...slicePayload('funnel', rows), observations: {
    cohort: [{ system: 'bank', entered: 12, withTurn: 10, withResponse: 9, completed: 8 }],
    wealthPurchase: { impressions: 11, clicks: 8, succeeded: 5 },
  } });

  render(
    <InsightSnapshotProvider range="24h">
      <FunnelTab />
    </InsightSnapshotProvider>
  );
  await waitFor(() => {
    expect(screen.getByTestId('funnel-tab').getAttribute('data-loading')).toBe('0');
  }, WAIT);

  expect(screen.getByTestId('funnel-tab').getAttribute('data-all-stale')).toBe('1');
  if (diagnostics) {
    const warning = screen.getByTestId('funnel-stale-banner');
    expect(warning).toHaveTextContent('环节指标的历史观测仅供参考');
    expect(warning.closest('.ix-card')).toContainElement(screen.getByTestId('funnel-lineage-table'));
  } else {
    expect(screen.queryByTestId('funnel-lineage-table')).toBeNull();
    expect(screen.getByTestId('business-overview')).toHaveTextContent('历史参考');
  }
  expect(screen.getByTestId('insight-session-cohort')).toBeVisible();
  expect(screen.getByTestId('insight-wealth-purchase')).toBeVisible();
});

test('P2-5 本窗口径摘要：判定档为 none（有值但无可产出结论的规则）', async () => {
  renderFunnel();
  await waitSettled('funnel-tab');

  const readiness = screen.getByTestId('funnel-readiness');
  // ★ 现场 6 行有值全是 STALE_REFERENCE_ONLY ⇒ 后端的可判定规则数为 0。
  //   这正是不许前端「数带 ruleId 的行数」的原因：那会得出「可自动判定 10 项」的假结论。
  expect(readiness.getAttribute('data-verdict')).toBe('none');
  expect(readiness.getAttribute('data-with-value')).toBe('6');
  expect(readiness.getAttribute('data-rule-defined')).toBe('0');
  expect(screen.getByTestId('funnel-verdict').textContent).toContain('没有');
});

test('P2-5 判定档只信后端的 ruleDefined：切片报 2 条可判定时必须照实显示 auto', async () => {
  const overview = overviewPayload(SNAP_ID);
  overview.coverage = coverageWithBus020();
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockResolvedValue(slicePayload('funnel', funnelSlice().metrics, SNAP_ID, 2));

  render(
    <InsightSnapshotProvider range="24h">
      <FunnelTab />
    </InsightSnapshotProvider>
  );
  await waitSettled('funnel-tab');

  const readiness = screen.getByTestId('funnel-readiness');
  expect(readiness.getAttribute('data-verdict')).toBe('auto');
  expect(readiness.getAttribute('data-rule-defined')).toBe('2');
  expect(screen.getByTestId('funnel-verdict').textContent).toContain('可自动判定 2 项');
});

test('P2-5 摘要里的信封带出快照 ID 与目录/规则版本，便于跨页对账', async () => {
  renderFunnel();
  await waitSettled('funnel-tab');

  const envelope = screen.getByTestId('funnel-envelope').textContent;
  expect(envelope).toContain(SNAP_ID);
  expect(envelope).toContain('2026-09-14.8');
  expect(envelope).toContain('aiins-rules-2026-09-17.2');
});

test('P2-5 取数失败：显式区分「没拿到数」与「本窗没有转化」', async () => {
  const overview = overviewPayload(SNAP_ID);
  overview.coverage = coverageWithBus020();
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockRejectedValue(new Error('boom'));

  render(
    <InsightSnapshotProvider range="24h">
      <FunnelTab />
    </InsightSnapshotProvider>
  );

  await waitFor(() => {
    expect(screen.getByTestId('funnel-error')).toBeInTheDocument();
  }, WAIT);
  expect(screen.getByTestId('funnel-error').textContent).toContain(
    '不代表「本窗没有转化发生」'
  );
});

test('P2-5 切片与页头快照 ID 不一致时给窗口提示，不静默混用两套数据', async () => {
  const overview = overviewPayload(SNAP_ID);
  overview.coverage = coverageWithBus020();
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockResolvedValue(funnelSlice('snap-other-window'));

  render(
    <InsightSnapshotProvider range="24h">
      <FunnelTab />
    </InsightSnapshotProvider>
  );

  await waitFor(() => {
    expect(screen.getByTestId('funnel-tab').getAttribute('data-loading')).toBe('0');
  }, WAIT);
  expect(screen.getByTestId('funnel-window-mismatch')).toBeInTheDocument();
});

test('P2-5 加载中不显示任何「有值」结论（LOADING 与 NO_DATA 必须分开）', async () => {
  const overview = overviewPayload(SNAP_ID);
  overview.coverage = coverageWithBus020();
  mocks.fetchInsightSnapshot.mockResolvedValue(overview);
  mocks.fetchInsightTab.mockReturnValue(new Promise(() => {}));

  render(
    <InsightSnapshotProvider range="24h">
      <FunnelTab />
    </InsightSnapshotProvider>
  );

  await waitFor(() => {
    expect(screen.getByTestId('funnel-tab').getAttribute('data-loading')).toBe('1');
  }, WAIT);
  const readiness = screen.getByTestId('funnel-readiness');
  // 加载中 attr 为空串，不是 0 —— 否则「还没到」会被读成「确实是 0」
  expect(readiness.getAttribute('data-with-value')).toBe('');
  expect(screen.getByTestId('funnel-verdict').textContent).toContain('尚未取到');
});
