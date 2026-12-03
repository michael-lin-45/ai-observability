import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import React from 'react';
import { render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';

/**
 * P2-3 — Token TAB 迁移到统一受治理快照。
 *
 * 这些用例钉的是**诚实性**，不是实现细节：
 *   - 本 Tab 的数据只能来自 v2 快照切片；旧的 `GET /ai/token-cost`（读恒空表 `metrics_agg`）
 *     必须**不再被调用**，也不得把无源金额呈现成「成本」；
 *   - 加载中不得显示任何「已完成」结论或 0；
 *   - `value === null` 一律显示 `—`，绝不因 `Number(null) === 0` 变成 0；而 `value === 0`
 *     必须照实显示 0（它是合法观测）；
 *   - 四个 KPI 必须逐项标出量纲（Token / Token/轮），不得拼成同一分母；
 *   - **逐行数据点时刻（I-42）**：`ageSeconds` 是源级基准（同窗所有行相同），
 *     本行「数据取自几点」只能用 `pointAgeSeconds`；没有真实观测点时显式说未知，不得回退；
 *   - 模型切片只收当前确有 `model` 标签的行，并点明「切片值不是总量」；
 *   - Token 的 4 条规则全是观察项 ⇒ 必须明说「不产出正常/异常判定」，不得让读者读成「都正常」；
 *   - 全部行超出新鲜度 SLA 时必须在横幅级说明「仅作历史参考」。
 */

const mocks = vi.hoisted(() => ({
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
  fetchTokenCost: vi.fn(),
}));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchInsightSnapshot: mocks.fetchInsightSnapshot,
    refreshInsightSnapshot: mocks.refreshInsightSnapshot,
    fetchInsightTab: mocks.fetchInsightTab,
    fetchTokenCost: mocks.fetchTokenCost,
  };
});

vi.mock('../../components/charts/EChart', () => ({
  default: ({ option }) => <div data-testid="echart-window"
    data-from={option.xAxis?.min} data-to={option.xAxis?.max} />,
}));

// eslint-disable-next-line import/first
import TokenCostTab from '../TokenCostTab';
// eslint-disable-next-line import/first
import { InsightSnapshotProvider } from '../../context/InsightSnapshotContext';

const SNAP_ID = 'snap-2026-09-14.8-aiins-rules-2026-09-17.2-24h-1789633200';

function overviewPayload(snapshotId = SNAP_ID) {
  return {
    snapshotId,
    window: { range: '24h', from: '2026-09-16T16:00:00Z', to: '2026-09-17T16:00:00Z' },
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

/**
 * ★ 源级与逐行两套时刻的**现场实测值**（I-42 的证据原样搬进 mock）：
 *   同一次查询里 4 行的 `ageSeconds` 完全相同（70,697s ⇒ 19.6 小时前），
 *   但各行真实末点并不相同 —— RUN-011 末点 18:45、RUN-024 末点 16:10。
 *   若页面拿 `ageSeconds` 描述本行时刻，对 RUN-024 会**低报 2.6 小时**。
 */
const SHARED_SOURCE_AGE = 70697; // 19.6 小时前 —— 全行共享，不是「本行时刻」
const ROW_POINT_AGE_MAIN = 66900; // 18.6 小时前 —— RUN-011/012/014 的末点
const ROW_POINT_AGE_SLOW = 76200; // ★ 21.2 小时前 —— RUN-024 的末点（比源级更旧）

/** 一行受治理指标切片（默认形状取自现场 token 切片：全部 STALE）。 */
function metricRow(overrides = {}) {
  return {
    metricId: 'RUN-011',
    displayName: '周期总输入 Token 量',
    statistic: 'LAST_VALUE',
    statisticWindow: '5m',
    unit: '{token}',
    displayUnit: 'Token',
    value: 12345,
    sampleSize: 69,
    sliceCount: 1,
    scope: { model: 'qwen3-14b', modality: 'text', 'gen_ai.token.type': 'input' },
    ageSeconds: SHARED_SOURCE_AGE,
    pointAgeSeconds: ROW_POINT_AGE_MAIN,
    latestPointAt: '2026-09-16T10:50:00Z',
    sourceUpdatedAt: '2026-09-16T18:43:00Z',
    catalogStatus: 'AVAILABLE',
    queryStatus: 'STALE',
    thresholdStatus: 'UNKNOWN',
    thresholdPhrase: null,
    ruleStatus: 'STALE_REFERENCE_ONLY',
    ruleId: 'RULE-RUN-011-OBS',
    responsibilityDomain: '平台工程/模型平台',
    ...overrides,
  };
}

/**
 * 现场形状的 token 切片：4 行，全部 STALE、全部 `thresholdStatus=UNKNOWN`（观察项）。
 * 只有 RUN-011/RUN-012 带 `model` 标签；`dataReadiness.ruleDefined=0`（目录未给阈值）。
 */
function tokenSlice(snapshotId = SNAP_ID) {
  return {
    snapshotId,
    tabKey: 'token',
    window: { range: '24h', from: '2026-09-16T16:00:00Z', to: '2026-09-17T16:00:00Z' },
    catalogVersion: '2026-09-14.8',
    ruleVersion: 'aiins-rules-2026-09-17.2',
    generatedAt: '2026-09-17T16:00:00Z',
    dataReadiness: { withValue: 3, ruleDefined: 0, waiting: 0 },
    metrics: [
      metricRow(),
      metricRow({
        metricId: 'RUN-012',
        displayName: '周期总输出 Token 量',
        // ★ 0 是合法观测，不是「没拿到」
        value: 0,
        scope: { model: 'qwen3-14b', modality: 'text', 'gen_ai.token.type': 'output' },
        ruleId: 'RULE-RUN-012-OBS',
      }),
      metricRow({
        metricId: 'RUN-014',
        displayName: '周期总 Token 消耗',
        unit: '{token}',
        displayUnit: 'Token',
        value: 12345,
        scope: {},
        source: 'sql-derived:RUN-011,RUN-012',
        ruleId: 'RULE-RUN-014-OBS',
      }),
      metricRow({
        metricId: 'RUN-024',
        displayName: '单轮交互平均 Token 消耗',
        unit: '{token}',
        displayUnit: 'Token',
        value: 3556,
        sampleSize: 2,
        scope: {},
        // ★ 同一份快照里它与其它行 ageSeconds 相同，但末点更旧 —— I-42 的核心反例
        pointAgeSeconds: ROW_POINT_AGE_SLOW,
        latestPointAt: '2026-09-16T08:10:00Z',
        source: 'sql-derived:RUN-014,REL-016',
        ruleId: 'RULE-RUN-024-OBS',
      }),
    ],
    topInsights: [],
    historicalReferences: [],
    dataBacklog: { total: 96, bucketed: 96, autoJudged: 0, unclassified: 0, buckets: [] },
  };
}

function renderTab() {
  return render(
    <InsightSnapshotProvider range="24h">
      <TokenCostTab />
    </InsightSnapshotProvider>
  );
}

/** 等只读挂点落定：`data-loading` 未归 0 时读数会把「还没到」当成「确实没有」。 */
async function waitSettled() {
  await waitFor(() => {
    expect(screen.getByTestId('token-cost-tab').getAttribute('data-loading')).toBe('0');
  }, { timeout: 6000 });
}

beforeEach(() => {
  setObsDisplayOptions({ showInsightDiagnostics: true });
  mocks.fetchInsightSnapshot.mockReset();
  mocks.refreshInsightSnapshot.mockReset();
  mocks.fetchInsightTab.mockReset();
  mocks.fetchTokenCost.mockReset();
  mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload());
  mocks.fetchInsightTab.mockResolvedValue(tokenSlice());
  mocks.refreshInsightSnapshot.mockResolvedValue({ refreshed: true });
  mocks.fetchTokenCost.mockResolvedValue({});
});

test('加载中不得出现任何「已完成」结论，也不得把未取到的值显示成 0', async () => {
  let release;
  mocks.fetchInsightSnapshot.mockImplementation(
    () => new Promise((resolve) => { release = () => resolve(overviewPayload()); })
  );

  renderTab();

  expect(screen.getByTestId('token-cost-tab').getAttribute('data-loading')).toBe('1');
  for (const id of ['RUN-011', 'RUN-012', 'RUN-014', 'RUN-024']) {
    const card = screen.getByTestId(`token-kpi-${id}`);
    expect(card.getAttribute('data-has-value')).toBe('0');
    expect(card.textContent).toContain('状态 加载中');
  }
  // ★ 否定断言前先证页面已渲染（I-36 教训：否定断言恒真＝真空通过）：
  //   加载中切片是空集合，计数挂点必须为**空串**（不是 0）——「还没到」不得被编造成 0。
  const readinessDuringLoad = screen.getByTestId('token-readiness');
  expect(readinessDuringLoad.getAttribute('data-slice')).toBe('');
  expect(readinessDuringLoad.getAttribute('data-with-value')).toBe('');
  expect(readinessDuringLoad.textContent).toContain('切片'); // 正面锚点：这一块确实渲染了
  expect(readinessDuringLoad.getAttribute('data-verdict')).toBe('pending');
  // 「还没到」不得被写成「本窗可自动判定 0 项」这类结论（I-40）
  expect(readinessDuringLoad.textContent).not.toContain('本窗可自动判定');
  expect(readinessDuringLoad.textContent).toContain('不给出任何判定');

  release();
  await waitSettled();
});

test('落定后暴露同窗快照身份与切片计数', async () => {
  renderTab();
  await waitSettled();

  const root = screen.getByTestId('token-cost-tab');
  expect(root.getAttribute('data-snapshot-id')).toBe(SNAP_ID);
  expect(root.getAttribute('data-metric-count')).toBe('4');
  // 4 行都有 ruleId ⇒ 全部进受治理分母
  expect(root.getAttribute('data-rule-metric-count')).toBe('4');
  // 只有 RUN-011/RUN-012 带 model 标签
  expect(root.getAttribute('data-model-slice-count')).toBe('2');
  expect(screen.getByTestId('token-envelope').textContent).toContain(SNAP_ID);
  expect(screen.getByTestId('token-envelope').textContent).toContain('aiins-rules-2026-09-17.2');
});

test('Token 趋势使用返回切片的窗口，保留摘要窗口之前的边缘样本', async () => {
  const slice = tokenSlice(`${SNAP_ID}-previous`);
  const window = { ...slice.window, from: '2026-09-16T15:55:00Z', to: '2026-09-17T15:55:00Z' };
  mocks.fetchInsightTab.mockResolvedValue({ ...slice, window, observations: { trend: [{
    metricId: 'RUN-011', system: 'bank', points: [
      { at: '2026-09-16T15:55:00Z', value: 80 },
      { at: '2026-09-16T16:00:00Z', value: 120 },
    ],
  }] } });

  renderTab();
  await waitSettled();

  const chart = within(screen.getByTestId('insight-token-trend')).getByTestId('echart-window');
  expect(chart).toHaveAttribute('data-from', String(Date.parse(window.from)));
  expect(chart).toHaveAttribute('data-to', String(Date.parse(window.to)));
});

test('扫过但无规则的指标不得计入受治理分母，且必须单独点名', async () => {
  // ★ I-39：判据写成 `ruleId || ruleStatus` 会把 SCANNED_UNDEFINED 多算进来，
  //   让「受治理 5 项」与「自动判定 0 项」并列出现，读者会读成「都治理好了、只是没触发」。
  mocks.fetchInsightTab.mockResolvedValue({
    ...tokenSlice(),
    metrics: [
      ...tokenSlice().metrics,
      metricRow({ metricId: 'RUN-017', ruleId: null, ruleStatus: 'SCANNED_UNDEFINED', scope: {} }),
    ],
  });

  renderTab();
  await waitSettled();

  const root = screen.getByTestId('token-cost-tab');
  expect(root.getAttribute('data-metric-count')).toBe('5');
  expect(root.getAttribute('data-rule-metric-count')).toBe('4');
  const unruled = screen.getByTestId('token-unruled');
  expect(unruled.textContent).toContain('RUN-017');
  expect(unruled.textContent).toContain('未计入上面的受治理分母');
});

test('四个 KPI 逐项标量纲，绝不拼成同一分母', async () => {
  renderTab();
  await waitSettled();

  const specs = {
    'RUN-011': 'Token',
    'RUN-012': 'Token',
    'RUN-014': 'Token',
    // ★ 单轮平均值与周期总量的分母不同（轮 vs 窗），必须分开标
    'RUN-024': 'Token/轮',
  };
  for (const [metricId, kindLabel] of Object.entries(specs)) {
    const card = screen.getByTestId(`token-kpi-${metricId}`);
    expect(card.textContent, `${metricId} 缺量纲标签`).toContain(kindLabel);
    expect(card.textContent).toContain(metricId);
  }
  // RUN-024 若被标成「Token」，读者会把 3556 与周期总量放一起比
  expect(screen.getByTestId('token-kpi-RUN-024').textContent).toContain('Token/轮');
});

test('0 是合法观测（照实显示 0），没拿到时才显示「—」', async () => {
  renderTab();
  await waitSettled();

  // RUN-012 的输出量确实是 0 ⇒ 必须显示 0，不能显示「—」
  const zero = screen.getByTestId('token-kpi-RUN-012');
  expect(zero.getAttribute('data-has-value')).toBe('1');
  const value = zero.querySelector('.ix-kpi__value');
  expect(value.firstElementChild).toHaveTextContent(/^0$/);
  expect(value.querySelector('.ix-kpi__unit')).toHaveTextContent(/^Token$/);
  expect(zero.textContent).toContain('0Token');
  expect(zero.textContent).not.toContain('—');
});

test('没拿到值的行显示「—」，不得因 Number(null) === 0 变成 0', async () => {
  mocks.fetchInsightTab.mockResolvedValue({
    ...tokenSlice(),
    metrics: tokenSlice().metrics.map((row) =>
      row.metricId === 'RUN-024' ? { ...row, value: null, pointAgeSeconds: null, latestPointAt: null } : row
    ),
  });

  renderTab();
  await waitSettled();

  const card = screen.getByTestId('token-kpi-RUN-024');
  expect(card.getAttribute('data-has-value')).toBe('0');
  expect(card.textContent).toContain('—');
  expect(card.querySelector('.ix-kpi__unit')).not.toBeInTheDocument();
  expect(card.textContent).not.toContain('0Token/轮');
});

test('★ 逐行数据点时刻必须用 pointAgeSeconds，不得被源级 ageSeconds 冒充（I-42）', async () => {
  renderTab();
  await waitSettled();

  // 四行 ageSeconds 完全相同（源级），但 data-point-age-seconds 必须逐行取自 pointAgeSeconds
  const main = screen.getByTestId('token-kpi-RUN-011');
  const slow = screen.getByTestId('token-kpi-RUN-024');
  expect(main.getAttribute('data-point-age-seconds')).toBe(String(ROW_POINT_AGE_MAIN));
  expect(slow.getAttribute('data-point-age-seconds')).toBe(String(ROW_POINT_AGE_SLOW));

  // ★ 本用例的核心：源级相同时，逐行时刻必须**不同**（这是 RED/GREEN 的判别点）
  expect(main.getAttribute('data-point-age-seconds')).not.toBe(
    slow.getAttribute('data-point-age-seconds')
  );

  // 21.2 小时（73,200s ÷ 3600 = 21.2）而不是 19.6 小时（70,697s ÷ 3600 = 19.6）
  expect(slow.textContent).toContain('数据点 21.2 小时前');
  expect(slow.textContent, '不得用源级年龄低报陈旧度').not.toContain('19.6 小时前');
  expect(main.textContent).toContain('数据点 18.6 小时前');
});

test('★ 没有真实观测点时显式说「数据点时刻未知」，不得回退成源级年龄', async () => {
  // 只有空闲心跳（count=0、无值）⇒ 没有真实观测点，后端给 pointAgeSeconds=null
  mocks.fetchInsightTab.mockResolvedValue({
    ...tokenSlice(),
    metrics: tokenSlice().metrics.map((row) =>
      row.metricId === 'RUN-014' ? { ...row, pointAgeSeconds: null, latestPointAt: null } : row
    ),
  });

  renderTab();
  await waitSettled();

  const card = screen.getByTestId('token-kpi-RUN-014');
  // ★ 这里曾实得 '0'：适配层写成 `Number.isFinite(Number(x)) ? … : null`，而
  //   `Number(null) === 0` ⇒ `null` 被静默变成 0，卡片会显示「数据点 0 秒前」＝「刚刚」。
  //   必须原样保留 null（I-43）。
  expect(card.getAttribute('data-point-age-seconds')).toBe('');
  expect(card.textContent).toContain('数据点时刻未知');
  expect(card.textContent, '不得把「没有观测点」渲染成「刚刚」').not.toContain('0 秒前');
  // ★ 回退成源级年龄就是「拿源什么时候被写过」冒充「本行的数是什么时候的」
  expect(card.textContent, '不得回退成源级年龄').not.toContain('19.6 小时前');
});

test('★ 源级时刻缺失时不得把「源从没被写过」渲染成「0 秒前／刚刚」（I-43）', async () => {
  // 后端在 `sourceUpdatedAt == null` 时给 `ageSeconds = null`；
  // 同类的 `Number(null) === 0` 写法会把它变成「0 秒前」，即「刚刚更新过」。
  mocks.fetchInsightTab.mockResolvedValue({
    ...tokenSlice(),
    metrics: tokenSlice().metrics.map((row) =>
      row.metricId === 'RUN-011' ? { ...row, ageSeconds: null, sourceUpdatedAt: null } : row
    ),
  });

  renderTab();
  await waitSettled();

  const card = screen.getByTestId('token-kpi-RUN-011');
  expect(card.textContent).not.toContain('0 秒前');
  // 数据点时刻仍来自逐行 pointAgeSeconds，不受源级缺失影响
  expect(card.getAttribute('data-point-age-seconds')).toBe(String(ROW_POINT_AGE_MAIN));
});

test('★ 缺失字段不得渲染成字面量 null（I-45，E2E 实测咬出）', async () => {
  // 后端对「当窗无观测点」的行给 `statistic` / `statisticWindow` 为 null。
  // E2E 实测（2026-09-17）：`RUN-024` 卡片渲染出 `RUN-024 · null（5m） · 样本 0` ——
  // 字面量 `null` 直接漏进用户可见文本。同文件的明细表列与 `statisticWindow` 都已兜底，
  // 唯独 `statistic` 漏了。
  mocks.fetchInsightTab.mockResolvedValue({
    ...tokenSlice(),
    metrics: tokenSlice().metrics.map((row) =>
      row.metricId === 'RUN-024'
        ? {
            ...row,
            statistic: null,
            statisticWindow: null,
            value: null,
            queryStatus: 'NO_DATA',
            pointAgeSeconds: null,
            latestPointAt: null,
          }
        : row
    ),
  });

  renderTab();
  await waitSettled();

  const card = screen.getByTestId('token-kpi-RUN-024');
  expect(card.textContent, '卡片不得出现字面量 null').not.toContain('null');
  expect(card.textContent).toContain('—（—）');
  // 无值行由状态列表达，不得写成 0 或「有值」
  expect(card.getAttribute('data-has-value')).toBe('0');
  expect(card.textContent).toContain('当窗无观测点');
});

test('模型切片不得当总量：只收带 model 的行，并点明切片值不是总量', async () => {
  renderTab();
  await waitSettled();

  const matrix = screen.getByTestId('token-model-matrix');
  // 1 个模型（4 行里只有 RUN-011/RUN-012 带 model，且同属 qwen3-14b）
  expect(matrix.getAttribute('data-row-count')).toBe('1');
  expect(matrix.textContent).toContain('不是全模型总量');
  expect(matrix.textContent).toContain('全模型总量见 RUN-014');

  // 未带 model 的行单列点名，且**不得**出现在矩阵里（否则就是把总体值复制给每个模型）
  const unsliced = screen.getByTestId('token-unsliced-model');
  expect(unsliced.getAttribute('data-count')).toBe('2');
  expect(unsliced.textContent).toContain('RUN-014');
  expect(unsliced.textContent).toContain('RUN-024');

  const table = screen.getByTestId('token-table-model');
  expect(table.getAttribute('data-row-count')).toBe('1');
  expect(within(table).getByTestId('token-model-slice').textContent).toContain('qwen3-14b');
  expect(within(table).queryByText(/RUN-024/)).toBeNull();
});

/**
 * ★ I-63 回归守卫 —— 无 `model` 标签时**不得兜底造出「假模型」行**。
 *
 * 这段分支此前没有任何用例覆盖，于是缺陷存活了下来：实现给无标签行留了一个
 * `（未带 model 标签）` 分组，矩阵里就出现一行「不是模型的模型」。
 * 而运行态**正是这个分支**（现场 `RUN-011/012` 的 `scope = {}`，六类标签一个都没有），
 * 所以页面上一直摆着一行假切片。要靠用例把这类「没标签也要有个位置」的兜底冲动钉住。
 */
test('无 model 标签时矩阵必须为空，不得兜底造出「假模型」行（I-63）', async () => {
  mocks.fetchInsightTab.mockResolvedValue({
    ...tokenSlice(),
    metrics: tokenSlice().metrics.map((row) =>
      row.metricId === 'RUN-011' || row.metricId === 'RUN-012' ? { ...row, scope: {} } : row,
    ),
  });

  renderTab();
  await waitSettled();

  const matrix = screen.getByTestId('token-model-matrix');
  // 0 个模型 —— 不是「1 个名叫（未带 model 标签）的模型」
  expect(matrix.getAttribute('data-row-count')).toBe('0');
  expect(within(matrix).queryByTestId('token-model-slice')).toBeNull();
  expect(screen.queryByTestId('token-table-model')).toBeNull();
  // 矩阵本体都不该渲染，更不该出现「假模型」这个名字
  expect(matrix.textContent).not.toContain('未带 model 标签）');
  expect(screen.queryByText('（未带 model 标签）')).toBeNull();

  // 空态必须说清「是这一窗没带标签，不是没采集」，并点名是哪几项
  const empty = screen.getByTestId('token-model-matrix-empty');
  expect(empty.textContent).toContain('RUN-011');
  expect(empty.textContent).toContain('RUN-012');
  expect(empty.textContent).toContain('不是「没采集」');

  // 无标签行单列点名 —— 信息不能因为不进矩阵就丢失
  const unsliced = screen.getByTestId('token-unsliced-model');
  expect(unsliced.getAttribute('data-count')).toBe('4');
  expect(unsliced.textContent).toContain('RUN-011');
  expect(unsliced.textContent).toContain('RUN-012');
});

test('模型切片每格带该行自己的数据点时刻（I-42）', async () => {
  renderTab();
  await waitSettled();

  const table = screen.getByTestId('token-table-model');
  // 输入格来自 RUN-011（末点较新）⇒ 18.6 小时前；这一列必须能各自标注
  expect(within(table).getAllByText('18.6 小时前').length).toBeGreaterThan(0);
});

test('观察项必须显式说「不产出正常/异常判定」，不得让读者读成「都正常」', async () => {
  renderTab();
  await waitSettled();

  const readiness = screen.getByTestId('token-readiness');
  expect(readiness.getAttribute('data-rule-defined')).toBe('0');
  // 4 行全部有值（RUN-012 的 0 也算有值）—— 与 `dataReadiness.withValue` 是两种口径：
  //   卡片上的数是**本 Tab 切片自算的**，不用快照级汇总值。
  expect(readiness.getAttribute('data-with-value')).toBe('4');
  // 观察项：目录未定义阈值 ⇒ 本 Tab 天然不出判定，这与「判定为 0 项」不是一回事
  const note = screen.getByTestId('token-observation-only');
  expect(note.textContent).toContain('不产出');
  expect(note.textContent).toContain('观察项');
  expect(note.textContent).toContain('判定');
  expect(readiness.getAttribute('data-verdict')).toBe('none');
  expect(readiness.textContent).toContain('本窗没有任何可形成当前结论的判定');
  // ★ I-61：计数走结构化挂点（4 行全为观察项），不在用例里断言措辞
  expect(readiness.getAttribute('data-slice')).toBe('4');
  expect(readiness.getAttribute('data-observation-only')).toBe('4');
  expect(readiness.getAttribute('data-gap')).toBe('0');
  // ★ 判据是「不得输出肯定式判定」，不是「文本不含『正常』二字」——
  //   后者会被本段自己的反宣称句命中而误红（否定断言被子串污染的老坑，I-36 同族）。
  expect(readiness.textContent).not.toContain('本窗可自动判定');
  for (const phrase of ['判定为', '运行正常', '系统健康', '一切正常', '状态：正常']) {
    expect(readiness.textContent, `不得输出肯定式判定：${phrase}`).not.toContain(phrase);
  }
});

test('全部行超出新鲜度 SLA 时必须在横幅级说明「仅作历史参考」', async () => {
  renderTab();
  await waitSettled();

  expect(screen.getByTestId('token-cost-tab').getAttribute('data-all-stale')).toBe('1');
  const banner = screen.getByTestId('token-stale-banner');
  expect(banner.textContent).toContain('仅作历史参考');
  expect(banner.textContent).toContain('不是当前时刻的用量');
});

test('缺数据合同的项显式等待，不画替代图', async () => {
  renderTab();
  await waitSettled();

  const byIntent = screen.getByTestId('token-intent-waiting');
  expect(byIntent.textContent).toContain('等待数据合同');
  // 本窗没有 intent 标签点 ⇒ 如实说明缺什么，不得暗中改称「模型拆解」充数
  expect(byIntent.textContent).toContain('intent');
  expect(byIntent.textContent).toContain('不暗中改称');

  const cost = screen.getByTestId('token-cost-waiting');
  expect(cost.textContent).toContain('等待数据合同');
  expect(cost.textContent).toContain('价格表');
  expect(cost.textContent).toContain('不用估算值代替');
});

test('★ 不得再调用读恒空表的旧接口，也不得呈现无源金额', async () => {
  renderTab();
  await waitSettled();

  // 旧 `GET /ai/token-cost` 读 `metrics_agg`（legacy-dual-write=false ⇒ 恒 0 行），
  // 三种 type 全部返回空壳：不报错、code 0、页面显示「暂无数据」—— 静默空。
  expect(mocks.fetchTokenCost).not.toHaveBeenCalled();

  const root = screen.getByTestId('token-cost-tab');
  // 无价格表合同 ⇒ 不得出现任何金额；出现 `¥` 就说明有估算值被冒充成了成本
  expect(root.textContent).not.toContain('¥');
  expect(root.textContent).not.toContain('成本拆解');
});

test('越阈但已过期的项只作历史参考，绝不冒充当前告警', async () => {
  mocks.fetchInsightTab.mockResolvedValue({
    ...tokenSlice(),
    historicalReferences: [
      {
        referenceId: 'AIINS-REF-RUN-024',
        metricId: 'RUN-024',
        displayName: '单轮交互平均 Token 消耗',
        referenceOnly: true,
        referenceSeverity: 'MEDIUM',
        thresholdStatus: 'RISK',
        ageText: '21.2 小时前',
        ageSeconds: ROW_POINT_AGE_SLOW,
        conclusion: '【仅历史参考】单轮交互平均 Token 消耗达 3556，高于目录阈值。该结论基于最新点已超出新鲜度 SLA，不构成当前告警。',
        ownerDomain: '平台工程/模型平台',
      },
    ],
  });

  renderTab();
  await waitSettled();

  const section = screen.getByTestId('token-references');
  expect(section.getAttribute('data-count')).toBe('1');
  expect(screen.getByTestId('token-reference-warning').textContent).toContain('不得作为当前告警');

  const row = screen.getByTestId('token-reference-RUN-024');
  expect(row.getAttribute('data-reference-only')).toBe('1');
  expect(row.textContent).toContain('仅历史参考');
  // 参考行的时间由后端按逐行最新点算（I-42），前端不自行推算
  expect(row.textContent).toContain('21.2 小时前');
  for (const verdict of ['当前严重度', 'HIGH']) {
    expect(row.textContent, `参考行不得出现当前告警语义：${verdict}`).not.toContain(verdict);
  }
  // 回归守卫：JSX 里写 Markdown 的 `**` 会被原样渲染成星号（I-32）
  expect(section.textContent).not.toContain('**');
  expect(section.textContent).not.toContain('`');
});

test('取数失败必须说「没拿到数」，不得说成「Token 用量确实为 0」', async () => {
  mocks.fetchInsightTab.mockRejectedValue(new Error('boom'));

  renderTab();
  await waitSettled();

  const alert = screen.getByTestId('token-error');
  expect(alert.textContent).toContain('Token 用量未取到数据');
  expect(alert.textContent).toContain('不代表');
  // ★ antd Button 会在两个汉字之间插空格、把子节点拆开 ⇒ 按 role 取按钮后再归一空白
  expect(within(alert).getByRole('button').textContent.replace(/\s/g, '')).toBe('重试');
  // 表格不得渲染出「0 项」这类结论
  expect(screen.getByTestId('token-model-matrix').getAttribute('data-row-count')).toBe('0');
  expect(screen.getByTestId('token-model-matrix-empty')).toBeTruthy();
});
