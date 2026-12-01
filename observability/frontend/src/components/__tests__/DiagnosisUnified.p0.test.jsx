import React from 'react';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, expect, test, vi } from 'vitest';

/**
 * AIINS-P0-07 — 智能诊断不得出现固定诊断值、固定更新时间与固定"实时"状态。
 *
 * 设计 39 §2.4 / §5.1：
 *  - `DiagnosisUnified.jsx:228` 硬编码「更新于 2 分钟前 · 基于近 6h 数据 · 自动扫描 6 个 TAB 指标」；
 *  - `MORE_DIAGNOSIS_SIGNALS`（L456-481）写死「重试 0.9%」「重路由比率 14.2%」「差 7.4%」；
 *  - 四张摘要卡在**所有来源为空**时仍传 sourceStatus='FRESH' ⇒ 徽章显示「实时」。
 * 要求：以上静态/伪造内容全部删除；数据源为空时如实标示不可用/待办。
 *
 * ── P2 收尾（#24）后本 spec 的形态变更 ───────────────────────────────────────
 * 运行态对账确认旧引擎六区块中只有两块仍有真值（优先行动 / 慢会话根因），
 * 其余四块（诊断摘要四卡、三类瓶颈卡、Agent 散点、不满意共性表）已从本 Tab 移除。
 * 因此：
 *  1. 「四卡不得标实时」由**正向**断言（页面上存在徽章且都不是 FRESH）改为
 *     **负向**断言（页面上不得存在任何 `[data-source-status]`）——四卡已不在本页，
 *     再要求「存在且不是 FRESH」会变成永不可能满足的条件；
 *     同时把诚实性契约落到替代者 `diagnosis-summary-meta` 的 data-* 上（不得空转）。
 *  2. 新增三条守卫：停用接口不得再被请求、来源总数必须等于**实际渲染**的来源数、
 *     停用说明必须逐条写明原因（不是悄悄消失）。
 * ──────────────────────────────────────────────────────────────────────────
 */

const mocks = vi.hoisted(() => ({
  fetchInsightsReport: vi.fn(),
  fetchBottlenecks: vi.fn(),
  fetchRootCause: vi.fn(),
  fetchUnsatisfied: vi.fn(),
  fetchInsightsConversion: vi.fn(),
  fetchInsightsActions: vi.fn(),
  fetchAgentPerformance: vi.fn(),
  refreshInsights: vi.fn(),
  // P2-1：本 Tab 现在同时消费统一证据快照，必须一并 mock 掉，
  // 否则会走真实 axios（测试会退化成「看运气」）
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
}));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return { ...actual, ...mocks };
});

vi.mock('../../components/charts/EChart', () => ({
  default: () => <div data-testid="echart-stub" />,
}));

// eslint-disable-next-line import/first
import { InsightSnapshotProvider } from '../../context/InsightSnapshotContext';
// eslint-disable-next-line import/first
import DiagnosisUnified from '../DiagnosisUnified';
// eslint-disable-next-line import/first
import * as cockpit from '../DiagnosisCockpit';

/** 一份「信封完整但无当前异常」的快照：正好对应现场「有值但判不了」的形态 */
const snapshotPayload = (over = {}) => ({
  snapshotId: 'snap-2026-09-14.4-rules-1-24h-1',
  catalogVersion: '2026-09-14.4',
  sourceSha256: 'sha-test',
  ruleVersion: 'aiins-rules-2026-09-17.2',
  generatedAt: '2026-09-17T07:10:00Z',
  window: { range: '24h', from: '2026-09-16T07:10:00Z', to: '2026-09-17T07:10:00Z', step: '5m' },
  coverage: [{ metricId: 'RUN-001', value: 1, queryStatus: 'STALE', ruleStatus: 'STALE_REFERENCE_ONLY' }],
  dataReadiness: {
    coverageNumerator: 1,
    coverageDenominator: 1,
    withValue: 1,
    stale: 1,
    fresh: 0,
    waiting: 0,
    ruleDefined: 0,
  },
  topInsights: [],
  historicalReferences: [],
  dataBacklog: { total: 1, bucketed: 1, autoJudged: 0, buckets: [] },
  tabSummaries: {},
  ...over,
});

/** 四块停用区块所依赖的接口 —— 对账后只能「不再请求」 */
const SUSPENDED_SOURCES = [
  'fetchBottlenecks',
  'fetchUnsatisfied',
  'fetchInsightsConversion',
  'fetchAgentPerformance',
];

function renderTab() {
  return render(
    <MemoryRouter>
      <InsightSnapshotProvider range="24h">
        <DiagnosisUnified />
      </InsightSnapshotProvider>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  Object.values(mocks).forEach((m) => m.mockReset());
  // 所有洞察来源空：引擎可达但无任何可用证据
  mocks.fetchInsightsReport.mockResolvedValue(null);
  mocks.fetchBottlenecks.mockResolvedValue(null);
  mocks.fetchRootCause.mockResolvedValue(null);
  mocks.fetchUnsatisfied.mockResolvedValue(null);
  mocks.fetchInsightsConversion.mockResolvedValue(null);
  mocks.fetchInsightsActions.mockResolvedValue(null);
  mocks.fetchAgentPerformance.mockResolvedValue(null);
  mocks.refreshInsights.mockResolvedValue(null);
  mocks.fetchInsightSnapshot.mockResolvedValue(snapshotPayload());
  mocks.refreshInsightSnapshot.mockResolvedValue({ refreshed: true });
});

test('AIINS-P0-07 所有来源为空时，不出现固定更新时间与"自动扫描 6 个 TAB"文案', async () => {
  renderTab();

  await waitFor(() => {
    expect(screen.getByText('智能诊断摘要')).toBeInTheDocument();
  });

  expect(screen.queryByText(/更新于 2 分钟前/)).not.toBeInTheDocument();
  expect(screen.queryByText(/自动扫描 6 个 TAB/)).not.toBeInTheDocument();
  expect(screen.queryByText(/基于近 6h 数据/)).not.toBeInTheDocument();
});

test('AIINS-P0-07 不出现写死的 0.9% / 14.2% / 7.4% 与「重路由比率」「更多诊断信号」区块', async () => {
  renderTab();

  await waitFor(() => {
    expect(screen.getByText('智能诊断摘要')).toBeInTheDocument();
  });

  expect(screen.queryByText(/0\.9%/)).not.toBeInTheDocument();
  expect(screen.queryByText(/14\.2%/)).not.toBeInTheDocument();
  expect(screen.queryByText(/7\.4%/)).not.toBeInTheDocument();
  expect(screen.queryByText(/重路由比率/)).not.toBeInTheDocument();
  expect(screen.queryByText(/更多诊断信号/)).not.toBeInTheDocument();
  expect(screen.queryByText(/LLM 失败重试率/)).not.toBeInTheDocument();
  expect(screen.queryByText(/转账转化率低于账单/)).not.toBeInTheDocument();
});

/**
 * ★ P2 收尾后的形态：四张摘要卡（唯一携带 `[data-source-status]` 的区块）已从本 Tab 移除，
 *   所以「不得标实时」的最强表达是「这类徽章一个都不该有」——比「有但不为 FRESH」更严。
 *   同时检查替代者：若将来有人把徽章做回来，本断言会立刻红。
 */
test('AIINS-P0-07 数据源全空时不得标「实时」，且已移除的四卡徽章不得回流', async () => {
  const { container } = renderTab();

  await waitFor(() => {
    expect(screen.getByText('智能诊断摘要')).toBeInTheDocument();
  });

  // 四卡已停用 ⇒ 页面上不应存在任何来源状态徽章
  expect(container.querySelectorAll('[data-source-status]')).toHaveLength(0);
  expect(screen.queryByText('实时')).not.toBeInTheDocument();

  // 诚实性契约落到替代者身上：加载结束后必须如实给出「已就绪数」而不是任何伪装
  const meta = screen.getByTestId('diagnosis-summary-meta');
  expect(meta.closest('details')).not.toHaveAttribute('open');
  expect(meta.getAttribute('data-loading')).toBe('0');
  expect(meta.getAttribute('data-ready-sources')).toBe('0');
});

/**
 * ★ 本轮 E2E 截图暴露的补充缺陷（AIINS-P0-07 补）：
 * 摘要条在 `loading === true` 期间就渲染「洞察来源就绪 0/6」——此时六个来源的请求
 * **尚未返回**，`loadedAt` 也为 null。运维看到的「0/6」会被读成「六个来源全挂了」，
 * 而同窗的转化漏斗其实有数据（实测 55 会话）。这正是「还没拿到数」被写成
 * 「确实没有数」——LOADING 与 NO_DATA 必须分开（设计 39 §5.1 / 记忆 §24.2 三态纪律）。
 */
test('AIINS-P0-07 加载期间不得宣称「来源就绪 N/N」，须显式标加载中', async () => {
  // 让所有来源保持 pending：页面稳定停在 LOADING 态
  Object.values(mocks).forEach((m) => m.mockImplementation(() => new Promise(() => {})));

  renderTab();

  await waitFor(() => {
    expect(screen.getByText('智能诊断摘要')).toBeInTheDocument();
  });

  const meta = screen.getByTestId('diagnosis-summary-meta');
  expect(meta.getAttribute('data-loading')).toBe('1');
  // 加载中不得给出「就绪 N/N」这种已定论的数（对任何来源名都成立，不只旧文案）
  expect(meta.textContent).not.toMatch(/来源就绪/);
  expect(meta.textContent).toMatch(/加载中/);
  // 也不得出现「本页加载于」这种完成态时点
  expect(meta.textContent).not.toMatch(/本页加载于/);
});

/**
 * P2-1：受治理判定区确实挂在本 Tab 内，且旧引擎区块被**显式标注**为迁移中。
 * 少了后半条，「两套来源同页呈现」就会退化成读者无从分辨的混合口径。
 */
test('P2-1 受治理判定区已接入本 Tab，且旧引擎区块被显式标注为迁移中', async () => {
  renderTab();

  await waitFor(() => {
    expect(screen.getByTestId('governed-findings')).toBeInTheDocument();
  });
  // 落定后必须带出快照 ID，才能与同窗 API 对账
  await waitFor(() => {
    expect(screen.getByTestId('governed-findings').getAttribute('data-loading')).toBe('0');
  });
  expect(screen.getByTestId('governed-findings').getAttribute('data-snapshot-id'))
    .toBe('snap-2026-09-14.4-rules-1-24h-1');

  const legacy = screen.getByTestId('legacy-engine-notice');
  expect(legacy).toHaveTextContent('不与上方受治理判定混算');
});

/**
 * ★ P2 收尾 #24-a：停用的四块**不能只是不渲染**，还必须不再发请求。
 *   请求一个不渲染的接口会同时造成两件坏事：白等一次网络往返，
 *   以及让「来源就绪 N/N」的分母含一个页面上根本看不见的来源。
 */
test('P2-24 四个已停用旧引擎接口不得再被请求', async () => {
  renderTab();

  await waitFor(() => {
    expect(screen.getByText('智能诊断摘要')).toBeInTheDocument();
  });
  await waitFor(() => {
    expect(screen.getByTestId('diagnosis-summary-meta').getAttribute('data-loading')).toBe('0');
  });

  SUSPENDED_SOURCES.forEach((name) => {
    expect(mocks[name], `${name} 属已停用区块，不应被请求`).not.toHaveBeenCalled();
  });
  // 仍保留的两块必须照样请求，否则「停用」会退化成「整个旧引擎都断了」
  expect(mocks.fetchInsightsReport).toHaveBeenCalled();
  expect(mocks.fetchInsightsActions).toHaveBeenCalled();
});

/**
 * ★ P2 收尾 #24-b：来源总数的分母必须等于**实际渲染**的来源数。
 *   停用四块后若仍写 6，运维会看到「来源就绪 2/6」并据此判断「挂了 4 个」。
 */
test('P2-24 来源总数等于实际渲染的来源数（2），不残留 6', async () => {
  renderTab();

  await waitFor(() => {
    expect(screen.getByTestId('diagnosis-summary-meta').getAttribute('data-loading')).toBe('0');
  });

  const meta = screen.getByTestId('diagnosis-summary-meta');
  expect(meta.getAttribute('data-source-total')).toBe('2');
  expect(meta.textContent).not.toMatch(/\/6/);
  // 必须点明这是「旧引擎」的来源数，避免被读成本页的业务健康结论
  expect(meta.textContent).toMatch(/旧引擎来源就绪/);
  expect(meta.textContent).toMatch(/业务健康判定以上方受治理判定区为准/);
});

/**
 * ★ P2 收尾 #24-c：停用不是「悄悄消失」。
 *   四块必须逐条写明停用原因，其中两条是可被本用例钉住的事实性依据
 *   （`risks` 键根本不存在 / 等待外部源不得生成结论），便于复核与将来恢复。
 */
test('P2-24 停用区块须逐条说明原因（4 条，含「没有 risks 键」与 WAITING_EXTERNAL 依据）', async () => {
  renderTab();

  await waitFor(() => {
    expect(screen.getByText('智能诊断摘要')).toBeInTheDocument();
  });

  const box = screen.getByTestId('legacy-suspended-blocks');
  expect(box.getAttribute('data-count')).toBe('4');
  expect(box.textContent).toMatch(/诊断摘要四卡/);
  expect(box.textContent).toMatch(/没有 risks 键/);
  expect(box.textContent).toMatch(/三类瓶颈卡/);
  expect(box.textContent).toMatch(/WAITING_EXTERNAL/);
  expect(box.textContent).toMatch(/Agent P95 vs 错误率散点/);
  expect(box.textContent).toMatch(/不满意共性表/);
  // 恢复条件也要写明，否则后续无从判断「什么条件下可以装回来」
  expect(box.textContent).toMatch(/恢复/);
});

/**
 * ★ P2 收尾 #24-d：停用必须是**结构性**的，不能只靠「调用方不再 import」。
 *   三个被停用组件（② 三类瓶颈卡 / ④ 不满意共性表 / ⑤ Agent 散点）连同驱动它们的
 *   4 个请求已从 `DiagnosisCockpit.jsx` 删除。若它们只是「留在原文件里不再被引用」，
 *   任何人一次顺手 import 就能把假数据入口挂回页面（上一版 `UnsatisfiedTable`
 *   正是把「529 个会话里绝大多数从未评分」渲染成「不满意率 0%」的那块）。
 */
test('P2-24 三个已停用旧组件连同默认导出已从 DiagnosisCockpit 移除', () => {
  expect(cockpit.BottleneckCards).toBeUndefined();
  expect(cockpit.UnsatisfiedTable).toBeUndefined();
  expect(cockpit.PerfScatter).toBeUndefined();
  expect(cockpit.CATEGORY_CONFIG).toBeUndefined();
  // 默认导出即旧的「驾驶舱整页」，一并移除，防止被当作整页重新挂载
  expect(cockpit.default).toBeUndefined();
  // ★ 同时钉住仍保留的两个：删多了会让本 Tab 的旧引擎区整段消失
  expect(typeof cockpit.ActionList).toBe('function');
  expect(typeof cockpit.SlowSessionTable).toBe('function');
});
