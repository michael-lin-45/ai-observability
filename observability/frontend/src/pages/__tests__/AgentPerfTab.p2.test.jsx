import InsightLatencyPanels from '../../components/InsightLatencyPanels';
import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';

/**
 * P2-2 — Agent 性能 TAB 迁移到统一受治理快照。
 *
 * 这些用例钉的是**诚实性**，不是实现细节：
 *   - 切片必须自证与页头**同一份快照**（`snapshotId` 相等），否则不得落定；
 *   - 加载中不得显示任何「已完成」结论或 0；
 *   - `value === null` 一律显示「—」，绝不因 `Number(null) === 0` 变成 0；
 *   - 四个 KPI 必须逐项标出量纲（计数/时延/并发/错误率），不得拼成同一分母；
 *   - 明细表只收**当前确有该维度切片**的指标，不把总体值复制到每个 Agent/模型；
 *   - 分布图在缺少可合并分布合同时必须显式等待，不得用点级 P95 伪造箱子；
 *   - 越阈但已过期的项只作历史参考，绝不出现「当前严重度」。
 */

const mocks = vi.hoisted(() => ({
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
  performance: vi.fn(),
}));

vi.mock('../../hooks/useInsightPerformance', () => ({ default: (...args) => mocks.performance(...args) }));
vi.mock('../../components/charts/EChart', () => ({ default: () => <div data-testid="echart-stub" /> }));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchInsightSnapshot: mocks.fetchInsightSnapshot,
    refreshInsightSnapshot: mocks.refreshInsightSnapshot,
    fetchInsightTab: mocks.fetchInsightTab,
  };
});

// eslint-disable-next-line import/first
import AgentPerfTab from '../AgentPerfTab';
// eslint-disable-next-line import/first
import { InsightSnapshotProvider } from '../../context/InsightSnapshotContext';
import { AuthContext } from '../../security/AuthContext';

const SNAP_ID = 'snap-2026-09-14.8-aiins-rules-2026-09-17.2-24h-1789633200';
const SNAP_WINDOW = { range: '24h', from: '2026-09-16T16:00:00Z', to: '2026-09-17T16:00:00Z', step: '5m' };

function overviewPayload(snapshotId = SNAP_ID) {
  return {
    snapshotId,
    window: SNAP_WINDOW,
    catalogVersion: '2026-09-14.8',
    sourceSha256: 'sha',
    ruleVersion: 'aiins-rules-2026-09-17.2',
    generatedAt: '2026-09-17T16:00:00Z',
    coverage: [],
    dataReadiness: { withValue: 44, ruleDefined: 0, waiting: 52 },
    topInsights: [],
    historicalReferences: [],
    dataBacklog: { total: 96, bucketed: 96, autoJudged: 0, unclassified: 0, buckets: [] },
    tabSummaries: {},
  };
}

/** 一行受治理指标切片（默认是 STALE：现场 24h 窗的真实状态）。 */
function metricRow(overrides = {}) {
  return {
    metricId: 'RUN-001',
    displayName: '客户端端到端响应耗时分布',
    statistic: 'P95',
    statisticWindow: '5m',
    unit: 'ms',
    displayUnit: '毫秒',
    value: 23999.999999999985,
    sampleSize: 12,
    sliceCount: 1,
    scope: { agent_id: 'bankAssistant', modality: 'text' },
    ageSeconds: 59018,
    sourceUpdatedAt: '2026-09-16T16:08:40.173Z',
    catalogStatus: 'AVAILABLE',
    queryStatus: 'STALE',
    thresholdStatus: 'RISK',
    thresholdNote: '目录阈值 LTE 预警=3000 风险=5000；已按 unit=ms 归一到与受治理值同量纲',
    thresholdPhrase: '预警=3000 风险=5000',
    ruleStatus: 'STALE_REFERENCE_ONLY',
    ruleId: 'RULE-RUN-001-P95',
    responsibilityDomain: '平台工程/模型平台',
    ...overrides,
  };
}

/** 现场形状的切片：7 行，其中 6 行有规则；只有 RUN-001 带 agent_id、RUN-004/011 带 model。 */
function perfSlice(snapshotId = SNAP_ID) {
  return {
    snapshotId,
    tabKey: 'perf',
    window: SNAP_WINDOW,
    catalogVersion: '2026-09-14.8',
    ruleVersion: 'aiins-rules-2026-09-17.2',
    generatedAt: '2026-09-17T16:00:00Z',
    dataReadiness: { withValue: 7, ruleDefined: 0, waiting: 0 },
    metrics: [
      // ★ 故意留 null：证明「没拿到值」显示「—」而不是 0
      metricRow({ metricId: 'AGT-001', displayName: 'Agent 执行次数', statistic: 'LAST_VALUE', unit: '1', displayUnit: '次', value: null, scope: {}, ruleId: 'RULE-AGT-001-COUNT', thresholdStatus: 'UNKNOWN', thresholdPhrase: null }),
      metricRow({ metricId: 'RUN-002', displayName: '单轮交互全链路平均耗时', statistic: 'LAST_VALUE', value: 4859.25, scope: { result: 'completed' }, ruleId: 'RULE-RUN-002-OBS' }),
      metricRow({ metricId: 'RUN-017', displayName: 'Agent 运行并发数', statistic: 'LAST_VALUE', unit: '1', displayUnit: '个', value: 0, scope: {}, ruleId: null, ruleStatus: 'SCANNED_UNDEFINED' }),
      metricRow({ metricId: 'REL-005', displayName: '服务异常报错率', statistic: 'LAST_VALUE', unit: '1', displayUnit: '%', value: 0, scope: {}, ruleId: 'RULE-REL-005-RATE' }),
      metricRow(),
      metricRow({ metricId: 'RUN-004', displayName: '模型首 Token 延迟 TTFT', value: 2344.3363145499993, scope: { model: 'qwen3-14b', modality: 'text' }, ruleId: 'RULE-RUN-004-P95' }),
      metricRow({ metricId: 'RUN-011', displayName: '周期总输入 Token 量', statistic: 'LAST_VALUE', unit: '{token}', displayUnit: 'Token', value: 0, scope: { modality: 'text', model: 'qwen3-14b', 'gen_ai.token.type': 'input' }, ruleId: 'RULE-RUN-011-OBS' }),
    ],
    topInsights: [],
    historicalReferences: [
      {
        referenceId: 'AIINS-REF-RUN-003-P95',
        metricId: 'RUN-003',
        displayName: '服务端返回首个可见内容耗时',
        referenceOnly: true,
        referenceSeverity: 'MEDIUM',
        thresholdStatus: 'RISK',
        ageText: '16.4 小时前',
        ageSeconds: 58998,
        conclusion: '【仅历史参考】服务端返回首个可见内容耗时 P95 达 21188.51 毫秒，高于目录阈值（预警=5000 风险=10000）。该结论基于最新点已超出新鲜度 SLA，不构成当前告警。',
        recommendedAction: '先恢复该指标的受治理产出，恢复后再据新点重新判定。',
        ownerDomain: '平台工程/模型平台',
      },
    ],
    dataBacklog: { total: 96, bucketed: 96, autoJudged: 0, unclassified: 0, buckets: [] },
  };
}

function renderTab() {
  return render(
    <InsightSnapshotProvider range="24h">
      <AgentPerfTab />
    </InsightSnapshotProvider>
  );
}

/** 等只读挂点落定：`data-loading` 未归 0 时读数会把「还没到」当成「确实没有」。 */
async function waitSettled() {
  await waitFor(() => {
    expect(screen.getByTestId('agent-perf-tab').getAttribute('data-loading')).toBe('0');
  }, { timeout: 5000 }); // Same asynchronous convergence budget as the sibling insight-slice harness.
}

beforeEach(() => {
  setObsDisplayOptions({ showInsightDiagnostics: true });
  mocks.fetchInsightSnapshot.mockReset();
  mocks.refreshInsightSnapshot.mockReset();
  mocks.fetchInsightTab.mockReset();
  mocks.performance.mockReset().mockReturnValue({ rows: [] });
  mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload());
  mocks.fetchInsightTab.mockResolvedValue(perfSlice());
  mocks.refreshInsightSnapshot.mockResolvedValue({ refreshed: true });
});

test('加载中不得出现任何「已完成」结论，也不得把未取到的值显示成 0', async () => {
  let release;
  mocks.fetchInsightSnapshot.mockImplementation(
    () => new Promise((resolve) => { release = () => resolve(overviewPayload()); })
  );

  renderTab();

  expect(screen.getByTestId('agent-perf-tab').getAttribute('data-loading')).toBe('1');
  // KPI 一律「—」：0 是合法观测，不能与「还没到」混为一谈（I-16）
  for (const id of ['AGT-001', 'RUN-002', 'RUN-017', 'REL-005']) {
    const card = screen.getByTestId(`perf-kpi-${id}`);
    expect(card.getAttribute('data-has-value')).toBe('0');
    expect(card.textContent).toContain('状态 加载中');
  }
  // ★ 否定断言前先证页面已渲染（I-36 教训：否定断言恒真＝真空通过）：
  //   加载中切片是空集合，计数挂点必须为**空串**（不是 0）——「还没到」不得被编造成 0。
  const readinessDuringLoad = screen.getByTestId('perf-readiness');
  expect(readinessDuringLoad.getAttribute('data-slice')).toBe('');
  expect(readinessDuringLoad.getAttribute('data-with-value')).toBe('');
  expect(readinessDuringLoad.textContent).toContain('切片'); // 正面锚点：这一块确实渲染了
  expect(readinessDuringLoad.textContent).toContain('不给出任何判定');
  // 「还没到」不得被渲染成任何判定档：加载中 ruleDefined=0，很容易被写成「本窗可自动判定 0 项」
  expect(readinessDuringLoad.getAttribute('data-verdict')).toBe('pending');
  expect(readinessDuringLoad.textContent).not.toContain('本窗可自动判定');

  release();
  await waitSettled();
});

test.each([false, true])('维度请求失败后可单独重试（诊断开关 %s）', async diagnostics => {
  setObsDisplayOptions({ showInsightDiagnostics: diagnostics });
  mocks.performance.mockImplementation((window, _dimension, [, retry]) => ({ rows: [], error: !!window && retry === 0 }));
  renderTab();
  await waitSettled();

  const warning = screen.getByTestId('perf-dimension-error');
  expect(warning).toHaveTextContent('维度数据加载失败');
  expect(within(warning.closest('section')).queryByText('所选时段暂无数据')).not.toBeInTheDocument();
  expect(screen.getByTestId('perf-kpis')).toBeInTheDocument();
  const overviewCalls = mocks.fetchInsightSnapshot.mock.calls.length;
  const sliceCalls = mocks.fetchInsightTab.mock.calls.length;

  fireEvent.click(within(warning).getByRole('button', { name: '重试加载维度数据' }));
  expect(mocks.performance).toHaveBeenLastCalledWith(SNAP_WINDOW, 'agent', [expect.any(Number), 1]);
  expect(screen.queryByTestId('perf-dimension-error')).not.toBeInTheDocument();
  expect(mocks.fetchInsightSnapshot).toHaveBeenCalledTimes(overviewCalls);
  expect(mocks.fetchInsightTab).toHaveBeenCalledTimes(sliceCalls);
});

test('切片与页头跨过窗口边界时，先推进共享快照让二者收敛，不误报不一致', async () => {
  const NEXT_ID = 'snap-2026-09-14.8-aiins-rules-2026-09-17.2-24h-1789633500';
  // 页头先进新窗，切片在同一窗 ⇒ 二者应收敛到同一 ID
  mocks.fetchInsightSnapshot
    .mockResolvedValueOnce(overviewPayload(SNAP_ID))
    .mockResolvedValue(overviewPayload(NEXT_ID));
  mocks.fetchInsightTab.mockResolvedValue(perfSlice(NEXT_ID));

  renderTab();
  await waitSettled();

  expect(screen.getByTestId('agent-perf-tab').getAttribute('data-snapshot-id')).toBe(NEXT_ID);
  expect(screen.queryByTestId('perf-window-mismatch')).toBeNull();
  expect(mocks.fetchInsightSnapshot.mock.calls.length).toBeGreaterThan(1);
});

test('同一快照内的顶栏刷新也重新查询维度数据', async () => {
  renderTab();
  await waitSettled();
  const originalVersion = mocks.performance.mock.lastCall[2][0];
  const initialSliceReads = mocks.fetchInsightTab.mock.calls.length;

  fireEvent(window, new Event('global-refresh'));
  await waitFor(() => {
    const [window, dimension, [readVersion, retry]] = mocks.performance.mock.lastCall;
    expect(window).toEqual(SNAP_WINDOW);
    expect(dimension).toBe('agent');
    expect(readVersion).toBeGreaterThan(originalVersion);
    expect(retry).toBe(0);
  });
  expect(mocks.fetchInsightTab.mock.calls.length).toBeGreaterThan(initialSliceReads);
});

test('收敛不了时如实标出「不在同一时间窗」，不得永久停在加载中', async () => {
  // 页头始终停在旧窗、切片始终是新窗：3 次重对齐后必须落定并说明，而不是一直转圈
  const window = { ...SNAP_WINDOW, from: '2026-09-16T16:05:00Z', to: '2026-09-17T16:05:00Z' };
  mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload(SNAP_ID));
  mocks.fetchInsightTab.mockResolvedValue({
    ...perfSlice('snap-…-24h-1789633500'), window, observations: { latency: [] },
  });
  mocks.performance.mockImplementation((queryWindow, dimension) => {
    if (!queryWindow) return { rows: [] };
    const expected = queryWindow.from === window.from && queryWindow.to === window.to;
    const group = dimension === 'agent' ? 'agent' : 'model';
    return {
      rows: [{ [group]: expected ? 'system-a/slice-group' : 'system-a/overview-group', calls: 3 }],
      pairedTimingRows: [{ [group]: expected ? 'system-a/slice-group' : 'system-a/overview-group',
        pairedSamples: 1, pairedTtftP50: expected ? 37 : 999, tpotP50: 5 }],
    };
  });

  renderTab();

  await waitFor(
    () => {
      expect(screen.getByTestId('agent-perf-tab').getAttribute('data-loading')).toBe('0');
    },
    { timeout: 5000 }
  );
  const banner = screen.getByTestId('perf-window-mismatch');
  expect(banner.textContent).toContain('不在同一时间窗');
  // 这是「窗口错位」不是「取数失败」：不得报成加载失败
  expect(screen.queryByTestId('perf-error')).toBeNull();
  expect(mocks.fetchInsightSnapshot.mock.calls.length).toBeGreaterThan(1);
  expect(within(screen.getByTestId('perf-latency-panels')).getAllByText('37 ms').length).toBeGreaterThan(0);
  fireEvent.click(screen.getByRole('button', { name: 'LLM 维度' }));
  const models = screen.getByRole('combobox', { name: '按模型筛选' });
  expect(within(models).getByRole('option', { name: 'slice-group' })).toBeInTheDocument();
  expect(within(screen.getByTestId('perf-latency-panels')).getAllByText('37 ms').length).toBeGreaterThan(0);
  const queries = mocks.performance.mock.calls.filter(([selectedWindow]) => selectedWindow);
  expect([...new Set(queries.map(([, dimension]) => dimension))]).toEqual(['agent', 'llm']);
  expect(queries.every(([selectedWindow]) => selectedWindow === window)).toBe(true);
});

test('落定后暴露同窗快照身份，并给出覆盖与可判定性', async () => {
  renderTab();
  await waitSettled();

  const root = screen.getByTestId('agent-perf-tab');
  expect(root.getAttribute('data-snapshot-id')).toBe(SNAP_ID);
  expect(root.getAttribute('data-metric-count')).toBe('7');
  // ★ RUN-017 的 ruleStatus 是 SCANNED_UNDEFINED（扫过但无规则）⇒ 不得计入「受治理规则指标」。
  //   I-39：判据写成 `ruleId || ruleStatus` 会把它多算进来，让「受治理 7 项」与「自动判定 0 项」
  //   并列出现，读者会读成「都治理好了、只是没触发」，而事实是这一项连规则都没有。
  expect(root.getAttribute('data-rule-metric-count')).toBe('6');
  expect(screen.getByTestId('perf-unruled').textContent).toContain('RUN-017');
  expect(screen.getByTestId('perf-envelope').textContent).toContain(SNAP_ID);
  expect(screen.getByTestId('perf-envelope').textContent).toContain('aiins-rules-2026-09-17.2');
});

test('四个 KPI 逐项标量纲，绝不拼成同一分母', async () => {
  renderTab();
  await waitSettled();

  const specs = {
    'AGT-001': '计数',
    'RUN-002': '时延',
    'RUN-017': '并发',
    'REL-005': '错误率',
  };
  for (const [metricId, kindLabel] of Object.entries(specs)) {
    const card = screen.getByTestId(`perf-kpi-${metricId}`);
    expect(card.textContent, `${metricId} 缺量纲标签`).toContain(kindLabel);
    expect(card.textContent).toContain(metricId);
  }
  // 有值的照实显示（比值型 0 → 0%，不是「—」）
  expect(screen.getByTestId('perf-kpi-REL-005').textContent).toContain('0%');
  // 没拿到值的显示「—」，且不得出现 0 或「0 次」
  const agt001 = screen.getByTestId('perf-kpi-AGT-001');
  expect(agt001.getAttribute('data-has-value')).toBe('0');
  expect(agt001.textContent).toContain('—');
  expect(agt001.textContent).not.toContain('0 次');
});

test('有值但自动判定为 0 时必须说「判不了」，不得说成「正常」', async () => {
  renderTab();
  await waitSettled();

  const readiness = screen.getByTestId('perf-readiness');
  expect(readiness.getAttribute('data-rule-defined')).toBe('0');
  // 7 行里：RUN-017 无规则（不计入分母）、AGT-001 有规则但 value=null ⇒ 受治理 6 项中有值 5 项。
  //   原期望 7 是把「切片行数」当成了「可取值项数」，属测试自身缺陷。
  expect(readiness.getAttribute('data-with-value')).toBe('5');
  // ★ I-61：计数改用**结构化挂点**比对，不再做「本窗切片 7 项」这类文案子串断言 ——
  //   措辞一改就假红，而它想验的其实是数值。
  expect(readiness.getAttribute('data-slice')).toBe('7');
  expect(readiness.textContent).toContain('本窗没有任何可形成当前结论的判定');
  expect(readiness.textContent).toContain('有值不等于能出当前结论');
  // ★ 判据是「不得输出肯定式判定」，**不是**「文本不含『正常』二字」：
  //   后者会被本段自己的反宣称句命中而误红 —— 否定断言被子串污染的老坑（I-36 同族），
  //   这次污染源就是新加的文案本身（「不生成「正常」或「异常」判断」里的「正常」）。
  //   修法是换判据类型：结构化挂点 `data-verdict` + 收窄到肯定式表述。
  expect(readiness.getAttribute('data-verdict')).toBe('none');
  for (const phrase of ['判定为', '运行正常', '系统健康', '一切正常', '状态：正常']) {
    expect(readiness.textContent, `不得输出肯定式判定：${phrase}`).not.toContain(phrase);
  }
});

test('Agent 维度只收带 agent_id 的行，绝不把总体值复制给每个 Agent', async () => {
  renderTab();
  await waitSettled();

  const table = screen.getByTestId('perf-table-agent');
  expect(table.getAttribute('data-column')).toBe('agent_id');
  expect(table.getAttribute('data-row-count')).toBe('1');
  // ★ 用精确挂点，不用文本子串：本表「切片」列同样含 `agent_id=bankAssistant`，
  //   按文本取会命中两个节点（子串匹配被同页文案污染的老坑）。
  expect(within(table).getAllByTestId('perf-agent-slice')).toHaveLength(1);
  expect(within(table).getByTestId('perf-agent-slice').textContent).toContain('bankAssistant');
  // 未带该切片的指标单列，且点名 ID；不得在表里出现（否则就是把总体值复制成 Agent 值）
  const unsliced = screen.getByTestId('perf-unsliced-agent');
  expect(unsliced.getAttribute('data-count')).toBe('6');
  expect(unsliced.textContent).toContain('RUN-002');
  expect(unsliced.textContent).toContain('不复制到各');
});

test('切到 LLM 维度后只收带 model 的行', async () => {
  renderTab();
  await waitSettled();

  // ★ 用 fireEvent（内部自动包 act），不用裸 .click()：裸 click 触发的 setState 不在 act 内，
  //   vitest 会打 `not wrapped in act(...)` 警告；静默警告会掩盖将来的真实问题。
  fireEvent.click(screen.getByTestId('perf-dim-llm'));

  await waitFor(() => {
    expect(screen.getByTestId('perf-table-llm').getAttribute('data-row-count')).toBe('2');
  });
  expect(screen.getByTestId('perf-table-llm').getAttribute('data-column')).toBe('model');
  expect(within(screen.getByTestId('perf-table-llm')).getAllByText(/qwen3-14b/).length).toBeGreaterThan(0);
  expect(screen.getByTestId('perf-unsliced-llm').getAttribute('data-count')).toBe('5');
});

test('模型下钻按模型过滤明细，各指标保留其切片、统计量、时间与样本', async () => {
  const payload = perfSlice();
  payload.window = { ...SNAP_WINDOW, from: '2026-09-17T00:00:00+08:00', to: '2026-09-18T00:00:00+08:00' };
  const ttft = metricRow({
    metricId: 'RUN-004', value: 250, queryStatus: 'FRESH', sampleSize: 32,
    scope: { model: 'model-a', system_key: 'system-a' }, latestPointAt: '2026-09-17T16:00:00Z',
  });
  const duration = metricRow({
    metricId: 'RUN-005', statistic: 'LAST_VALUE', value: 800, sampleSize: 8,
    scope: { model: 'model-a', system_key: 'system-a' }, latestPointAt: '2026-09-17T15:55:00Z',
  });
  payload.sliceMetrics = [
    ttft, duration,
    { ...ttft, value: 360, scope: { model: 'model-a', system_key: 'system-b' } },
    { ...ttft, value: 999, scope: { model: 'model-b' } },
    { ...duration, value: 777, scope: {} },
    { ...duration, scope: { model: ' ' } },
  ];
  payload.observations = { latency: [
    { metricId: 'RUN-004', scope: { model: 'model-a' }, system: 'system-a', p95: 250 },
    { metricId: 'RUN-004', scope: { model: 'model-b' }, system: 'system-a', p95: 999 },
  ] };
  mocks.performance.mockImplementation((_, dimension) => dimension === 'llm' ? {
    kpis: { totalCalls: 11 },
    rows: [
      { model: 'system-a/model-a', calls: 3, latencyP95: 350, latencySampleCount: 2, pairedSamples: 1 },
      { model: 'system-a/model-b', calls: 8, latencyP95: 999, latencySampleCount: 8, pairedSamples: 2 },
    ],
  } : { rows: [] });
  mocks.fetchInsightTab.mockResolvedValue(payload);
  renderTab();
  await waitSettled();
  const dimension = screen.getByRole('button', { name: 'LLM 维度' });
  fireEvent.click(dimension);
  expect(dimension).toHaveAttribute('aria-pressed', 'true');
  const models = screen.getByRole('combobox', { name: '按模型筛选' });
  expect(within(models).getAllByRole('option').map((option) => option.value)).toEqual(['', 'model-a', 'model-b']);
  const table = screen.getByTestId('perf-table-llm');
  expect(table).toHaveAttribute('data-row-count', '4');

  fireEvent.change(models, { target: { value: 'model-a' } });
  expect(table).toHaveAttribute('data-row-count', '3');
  expect(screen.getByText('全部模型汇总')).toBeInTheDocument();
  expect(screen.getByTestId('insight-perf-dimension-summary')).toHaveTextContent('11');
  const main = screen.getByRole('row', { name: /model-a.*350 ms.*2 个时延样本/ });
  expect(main).toBeInTheDocument();
  expect(screen.queryByRole('row', { name: /model-b.*999 ms.*8 个时延样本/ })).not.toBeInTheDocument();
  const latency = within(screen.getByTestId('perf-latency-panels'));
  expect(latency.getByText('所选时段 · 24h')).toBeInTheDocument();
  expect(latency.queryByText('最近指标观测')).not.toBeInTheDocument();
  expect(latency.getByText('system-a/model-a')).toBeInTheDocument();
  expect(latency.queryByText('system-a/model-b')).not.toBeInTheDocument();
  const firstChunk = screen.getByTestId('perf-model-RUN-004');
  expect(firstChunk).toHaveTextContent('250 msP95 · 5m');
  expect(firstChunk).toHaveTextContent('360 msP95 · 5m');
  expect(firstChunk).toHaveTextContent('system_key=system-b');
  expect(firstChunk).toHaveTextContent('样本 32');
  expect(firstChunk).toHaveTextContent('2026-09-17T16:00:00Z');
  const call = screen.getByTestId('perf-model-RUN-005');
  expect(call).toHaveTextContent('800 msLAST_VALUE · 5m');
  expect(call).toHaveTextContent('历史参考');
  expect(call).toHaveTextContent('样本 8');
  expect(call).toHaveTextContent('2026-09-17T15:55:00Z');
  for (const [id, evidence] of [['RUN-004', firstChunk], ['RUN-005', call]]) {
    const link = new URL(within(evidence).getByRole('link').href);
    expect(link.pathname).toBe('/catalog');
    expect(Object.fromEntries(link.searchParams)).toEqual({
      metricId: id,
      evidenceFrom: '2026-09-16T16:00:00.000Z',
      evidenceTo: '2026-09-17T16:00:00.000Z',
      evidenceStep: '5m',
    });
  }

  fireEvent.change(models, { target: { value: 'model-b' } });
  expect(table).toHaveAttribute('data-row-count', '1');
  expect(firstChunk).toHaveTextContent('999 ms');
  expect(call).toHaveTextContent('本窗没有该模型的指标切片');
  expect(call).not.toHaveTextContent('777');
  expect(within(call).queryByRole('link')).toBeNull();

  fireEvent.change(models, { target: { value: '' } });
  expect(table).toHaveAttribute('data-row-count', '4');
  expect(screen.queryByTestId('perf-model-RUN-004')).toBeNull();
  expect(mocks.fetchInsightTab).toHaveBeenCalledTimes(1);
});

test('默认关闭诊断详情时，LLM 维度仍可按模型查看指标并下钻同窗', async () => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  const payload = perfSlice();
  payload.metrics = payload.metrics.map(row => row.metricId === 'RUN-004'
    ? { ...row, scope: { ...row.scope, system_key: 'system-a', streaming: 'true' }, latestPointAt: '2026-09-17T08:00:00Z' }
    : row);
  mocks.fetchInsightTab.mockResolvedValue(payload);
  renderTab();
  await waitSettled();

  fireEvent.click(screen.getByRole('button', { name: 'LLM 维度' }));
  fireEvent.change(screen.getByRole('combobox', { name: '按模型筛选' }), { target: { value: 'qwen3-14b' } });

  const evidence = screen.getByTestId('perf-model-RUN-004');
  expect(evidence).toHaveTextContent('system-a · 流式');
  expect(evidence).not.toHaveTextContent(/RUN-004|system_key=|streaming=true/);
  expect(evidence.querySelector('time')).toHaveTextContent('2026/09/17 16:00:00');
  expect(evidence.querySelector('time')).toHaveAttribute('datetime', '2026-09-17T08:00:00Z');
  const link = new URL(within(evidence).getByRole('link').href);
  expect(link.pathname).toBe('/catalog');
  expect(Object.fromEntries(link.searchParams)).toEqual({
    metricId: 'RUN-004',
    evidenceFrom: '2026-09-16T16:00:00.000Z',
    evidenceTo: '2026-09-17T16:00:00.000Z',
    evidenceStep: '5m',
  });
  expect(screen.queryByTestId('perf-table-llm')).toBeNull();
});

test.each([null, { ...SNAP_WINDOW, step: '1h' }])('证据窗缺失或无效时保留模型证据并隐藏全景链接 (%j)', async (window) => {
  mocks.fetchInsightTab.mockResolvedValue({ ...perfSlice(), window });
  renderTab();
  await waitSettled();
  fireEvent.click(screen.getByRole('button', { name: 'LLM 维度' }));
  fireEvent.change(screen.getByRole('combobox', { name: '按模型筛选' }), { target: { value: 'qwen3-14b' } });
  const evidence = screen.getByTestId('perf-model-RUN-004');
  expect(evidence).toHaveTextContent('P95 · 5m');
  expect(within(evidence).queryByRole('link')).toBeNull();
  expect(mocks.performance).toHaveBeenLastCalledWith(window ?? SNAP_WINDOW, 'llm', expect.any(Array));
});

test('洞察只读账号没有指标全景权限时，仍可看模型证据且不显示全景链接', async () => {
  render(
    <AuthContext.Provider value={{ hasPermission: (permission) => permission === 'OBS_INSIGHT_READ' }}>
      <InsightSnapshotProvider range="24h">
        <AgentPerfTab />
      </InsightSnapshotProvider>
    </AuthContext.Provider>
  );
  await waitSettled();
  fireEvent.click(screen.getByRole('button', { name: 'LLM 维度' }));
  fireEvent.change(screen.getByRole('combobox', { name: '按模型筛选' }), { target: { value: 'qwen3-14b' } });
  const evidence = screen.getByTestId('perf-model-RUN-004');
  expect(evidence).toHaveTextContent('历史参考');
  expect(evidence).toHaveTextContent('观测时刻未知');
  expect(within(evidence).queryByRole('link')).toBeNull();
});

test('缺少可合并分布合同时，两张分布图显式等待，不得伪造 P25/P75', async () => {
  renderTab();
  await waitSettled();

  const box = screen.getByTestId('perf-boxplot-waiting');
  const scatter = screen.getByTestId('perf-scatter-waiting');
  expect(box.textContent).toContain('等待数据合同');
  expect(box.textContent).toContain('没有 P25/P75');
  expect(scatter.textContent).toContain('配对样本');

  // 回归守卫：这些措辞曾在无分布来源时把读者带向「盒子=P25~P75」（设计 §5.1 注）
  const rootText = screen.getByTestId('agent-perf-tab').textContent;
  expect(rootText).not.toContain('盒子 = P25');
  expect(rootText).not.toContain('须线顶端');
});

test('越阈但已过期的项只作历史参考，绝不冒充当前告警', async () => {
  renderTab();
  await waitSettled();

  const section = screen.getByTestId('perf-references');
  expect(section.getAttribute('data-count')).toBe('1');
  expect(screen.getByTestId('perf-reference-warning').textContent).toContain('不得作为当前告警');
  expect(screen.getByTestId('perf-reference-warning').textContent).toContain('不得据此处置');

  const row = screen.getByTestId('perf-reference-RUN-003');
  expect(row.getAttribute('data-reference-only')).toBe('1');
  expect(row.textContent).toContain('仅历史参考');
  expect(row.textContent).toContain('不构成当前告警');
  for (const verdict of ['当前严重度', 'HIGH']) {
    expect(row.textContent, `参考行不得出现当前告警语义：${verdict}`).not.toContain(verdict);
  }
  // 回归守卫：JSX 里写 Markdown 的 `**` 会被原样渲染成星号（I-32）
  expect(row.textContent).not.toContain('**');
  expect(row.textContent).not.toContain('`');
});

test('取数失败必须说「没拿到数」，不得说成「确实没有数」', async () => {
  mocks.fetchInsightTab.mockRejectedValue(new Error('boom'));

  renderTab();
  await waitSettled();

  const alert = screen.getByTestId('perf-error');
  expect(alert.textContent).toContain('Agent 性能未取到数据');
  expect(alert.textContent).toContain('不代表');
  // ★ antd Button 会在两个汉字之间插空格、把子节点拆开 ⇒ textContent 是「重 试」，
  //   直接子串匹配必红；按 role 取按钮后再归一空白。
  expect(within(alert).getByRole('button').textContent.replace(/\s/g, '')).toBe('重试');
  // 表格不得渲染出「0 项」这类结论
  expect(screen.getByTestId('perf-table-agent').getAttribute('data-row-count')).toBe('0');
  expect(mocks.performance.mock.calls.every(([window]) => window == null)).toBe(true);
});

test('TTFT 延迟分布使用所选时段样本，并按与配对表一致的系统/模型格式显示', async () => {
  mocks.fetchInsightTab.mockResolvedValue(perfSlice());
  mocks.performance.mockImplementation((_, dimension) => dimension === 'agent' ? {
    rows: [
      { agent: 'system-a/agent-a', pairedSamples: 2, pairedTtftP50: 100, pairedTtftP95: 150, pairedTtftP99: 180, tpotP50: 4 },
    ],
  } : {
    rows: [],
    pairedTimingRows: [
      { model: 'system-a/model-a', pairedSamples: 2, pairedTtftP50: 120, pairedTtftP95: 200, pairedTtftP99: 240, tpotP50: 5 },
      { model: 'system-a/model-b', pairedSamples: 1, pairedTtftP50: 220, tpotP50: 6 },
    ],
  });

  renderTab();
  await waitSettled();

  const panel = within(screen.getByTestId('perf-latency-panels'));
  expect(panel.getByText('所选时段 · 24h')).toBeInTheDocument();
  expect(panel.queryByText('最近指标观测')).not.toBeInTheDocument();
  const latencyGroup = name => panel.getAllByText(name).map(el => el.closest('.ix-latency-group')).find(Boolean);
  const agentGroup = latencyGroup('system-a/agent-a');
  expect(within(agentGroup).getByText('100 ms')).toBeInTheDocument();
  expect(within(agentGroup).getByText('180 ms')).toBeInTheDocument();

  fireEvent.click(screen.getByRole('button', { name: 'LLM 维度' }));
  const first = latencyGroup('system-a/model-a');
  expect(within(first).getByText('120 ms')).toBeInTheDocument();
  expect(within(first).getByText('200 ms')).toBeInTheDocument();
  expect(within(first).getByText('240 ms')).toBeInTheDocument();
  expect(panel.getAllByText('system-a/model-b').length).toBeGreaterThan(0);
});

test('维度明细明确区分 Span 错误率和概览的生命周期计数', async () => {
  renderTab();
  await waitSettled();
  expect(screen.getByTestId('perf-error-rate-source')).toHaveTextContent(/Span.*ERROR.*REL-018.*失败和开始计数/);
});

test('维度明细标明平均耗时只基于部分调用，区分实测零和未计时', async () => {
  mocks.performance.mockReturnValue({ rows: [
    { agent: 'bank/partial', calls: 10, totalLatency: 250, latencyP95: 280, latencySampleCount: 2 },
    { agent: 'bank/full', calls: 4, totalLatency: 0, latencyP95: 0, latencySampleCount: 4 },
    { agent: 'bank/missing', calls: 3, totalLatency: null, latencyP95: null, latencySampleCount: 0 },
  ] });
  renderTab();
  await waitSettled();

  const averageCell = name => within(screen.getByRole('row', { name: new RegExp(name) })).getAllByRole('cell')[2];
  expect(averageCell('partial')).toHaveTextContent('250 ms已计时 2/10 次');
  expect(averageCell('full')).toHaveTextContent(/^0 ms$/);
  expect(averageCell('missing')).toHaveTextContent(/^—$/);
});

test('TTFT 在各系统模型间独立显示，模型筛选保持精确', async () => {
  mocks.fetchInsightTab.mockResolvedValue(perfSlice());
  mocks.performance.mockImplementation((_, dimension) => dimension === 'agent' ? {
    rows: [
      { agent: 'bank-a/Router', pairedSamples: 1, pairedTtftP50: 100, tpotP50: 4 },
      { agent: 'bank-b/Other', pairedSamples: 1, pairedTtftP50: 270, tpotP50: 4 },
    ],
  } : {
    rows: [],
    pairedTimingRows: [
      { model: 'bank-a/qwen3-14b', pairedSamples: 1, pairedTtftP50: 100, tpotP50: 4 },
      { model: 'bank-b/other', pairedSamples: 1, pairedTtftP50: 270, tpotP50: 4 },
    ],
  });
  renderTab();
  await waitSettled();

  const panel = within(screen.getByTestId('perf-latency-panels'));
  expect(panel.getAllByText('100 ms').length).toBeGreaterThan(0);
  expect(panel.getAllByText('270 ms').length).toBeGreaterThan(0);
  expect(panel.getAllByText('bank-a/Router').length).toBeGreaterThan(0);
  expect(panel.getAllByText('bank-b/Other').length).toBeGreaterThan(0);

  fireEvent.click(screen.getByRole('button', { name: 'LLM 维度' }));
  expect(panel.getAllByText('270 ms').length).toBeGreaterThan(0);
  fireEvent.change(screen.getByRole('combobox', { name: '按模型筛选' }), { target: { value: 'qwen3-14b' } });
  expect(panel.getAllByText('100 ms').length).toBeGreaterThan(0);
  expect(panel.queryAllByText('270 ms')).toHaveLength(0);
  expect(panel.queryAllByText('bank-b/other')).toHaveLength(0);
});

test('独立配对样本仅进入配对面板，保持通用模型选择并区分 0 和缺值', async () => {
  const payload = perfSlice();
  payload.observations = { latency: [] };
  mocks.fetchInsightTab.mockResolvedValue(payload);
  mocks.performance.mockImplementation((_, dimension) => dimension === 'llm' ? {
    rows: [],
    kpis: { totalCalls: 13 },
    pairedTimingRows: [
      { model: 'system-a/provider/timing-only', pairedSamples: 2, pairedTtftP50: 0, tpotP50: null },
      { model: 'system-a/another-timing-only', pairedSamples: 1, pairedTtftP50: null, tpotP50: 0 },
    ],
  } : { rows: [], pairedTimingRows: [
    { agent: 'system-a/only-timing-agent', pairedSamples: 1, pairedTtftP50: 27, tpotP50: 3 },
  ] });

  renderTab();
  await waitSettled();
  expect(within(screen.getByTestId('perf-latency-panels')).getAllByText('system-a/only-timing-agent').length).toBeGreaterThan(0);
  fireEvent.click(screen.getByRole('button', { name: 'LLM 维度' }));
  const topSelector = screen.getByRole('combobox', { name: '按模型筛选' });
  expect(within(topSelector).getAllByRole('option').map(option => option.value)).toEqual(['', 'qwen3-14b']);
  const summary = screen.getByTestId('insight-perf-dimension-summary');
  expect(summary).toHaveTextContent('13');
  expect(summary.querySelectorAll('dt')).toHaveLength(3);
  expect(summary).not.toHaveTextContent('Token');
  const panel = screen.getByTestId('perf-latency-panels');
  const timing = within(panel);
  const first = timing.getByRole('row', { name: /system-a\/provider\/timing-only/ });
  const second = timing.getByRole('row', { name: /system-a\/another-timing-only/ });
  expect(within(first).getAllByRole('cell').map(cell => cell.textContent)).toEqual([
    'system-a/provider/timing-only', '0 ms', '—', '2',
  ]);
  expect(within(second).getAllByRole('cell').map(cell => cell.textContent)).toEqual([
    'system-a/another-timing-only', '—', '0 ms/token', '1',
  ]);
  expect(within(screen.getByTestId('agent-perf-tab')).getAllByText('system-a/provider/timing-only')).toHaveLength(2);

  fireEvent.change(topSelector, { target: { value: 'qwen3-14b' } });
  expect(timing.queryByText('system-a/provider/timing-only')).not.toBeInTheDocument();
  expect(timing.getByText('所选时段暂无可配对的流式样本')).toBeInTheDocument();
  expect(summary).toHaveTextContent('13');
  expect(summary.querySelectorAll('dt')).toHaveLength(3);
  expect(summary).not.toHaveTextContent('Token');
});

test.each([
  { label: '专用字段有样本', dedicated: [{ model: 'system-a/model-a', pairedSamples: 2, pairedTtftP50: 0, tpotP50: null }],
    expected: ['system-a/model-a', '0 ms', '—', '2'] },
  { label: '省略专用字段时取旧行', dedicated: undefined,
    expected: ['system-a/model-a', '57 ms', '6 ms/token', '3'] },
  { label: '专用字段显式为空时不回退旧行', dedicated: [], expected: null },
  { label: '旧行显式记录零样本', dedicated: undefined, legacyCount: 0, expected: null },
])('旧切片没有 observations 仍按配对协议展示：$label', async ({ dedicated, expected, legacyCount = 3 }) => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  mocks.fetchInsightTab.mockResolvedValue({ ...perfSlice(), window: null });
  mocks.performance.mockImplementation((window, dimension) => window && dimension === 'llm' ? {
    rows: [{ model: 'system-a/model-a', calls: 3, pairedSamples: legacyCount, pairedTtftP50: 57, tpotP50: 6 }],
    pairedTimingRows: dedicated,
  } : { rows: [] });

  renderTab();
  await waitSettled();
  fireEvent.click(screen.getByRole('button', { name: 'LLM 维度' }));
  const cards = within(screen.getByTestId('perf-latency-panels'));
  expect(screen.queryByTestId('perf-scatter-waiting')).not.toBeInTheDocument();
  if (expected) {
    expect(cards.queryByText('所选时段暂无 TTFT 数据')).not.toBeInTheDocument();
    const row = cards.getByRole('row', { name: /system-a\/model-a/ });
    expect(within(row).getAllByRole('cell').map(cell => cell.textContent)).toEqual(expected);
  } else {
    expect(cards.getByText('所选时段暂无 TTFT 数据')).toBeInTheDocument();
    expect(cards.queryByRole('row', { name: /system-a\/model-a/ })).not.toBeInTheDocument();
    expect(cards.getByText('所选时段暂无可配对的流式样本')).toBeInTheDocument();
  }
});

test('配对面板按选定的完整模型名称过滤独立样本', async () => {
  const payload = perfSlice();
  const row = metricRow({ metricId: 'RUN-004', value: 125, scope: { model: 'vendor/shared' } });
  payload.sliceMetrics = [row];
  payload.observations = { latency: [] };
  mocks.fetchInsightTab.mockResolvedValue(payload);
  mocks.performance.mockImplementation((_, dimension) => dimension === 'llm' ? {
    rows: [],
    pairedTimingRows: [
      { model: 'system-a/vendor/shared', pairedSamples: 2, pairedTtftP50: 120, tpotP50: 6 },
      { model: 'system-b/vendor/shared', pairedSamples: 1, pairedTtftP50: 100, tpotP50: 4 },
      { model: 'system-a/shared', pairedSamples: 5, pairedTtftP50: 170, tpotP50: 8 },
    ],
  } : { rows: [] });

  renderTab();
  await waitSettled();
  fireEvent.click(screen.getByRole('button', { name: 'LLM 维度' }));
  fireEvent.change(screen.getByRole('combobox', { name: '按模型筛选' }), { target: { value: 'vendor/shared' } });
  const timing = within(screen.getByTestId('perf-latency-panels'));
  expect(timing.getAllByText('system-a/vendor/shared').length).toBeGreaterThan(0);
  expect(timing.getAllByText('system-b/vendor/shared').length).toBeGreaterThan(0);
  expect(timing.queryByText('system-a/shared')).not.toBeInTheDocument();
});

test('有首文本但没有有效输出用量时仅显示 TTFT，不能补造 TPOT', () => {
  render(<InsightLatencyPanels dimension="agent" performance={{ rows: [
    { agent: 'system-a/stream', streamTtftSamples: 2, streamTtftP50: 225, pairedSamples: 0 },
  ] }} />);
  expect(screen.getByText('225 ms')).toBeInTheDocument();
  expect(screen.getByText('所选时段暂无可配对的流式样本')).toBeInTheDocument();
});
