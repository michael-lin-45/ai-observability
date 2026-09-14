import { expect, test } from 'vitest';
import {
  presentDashboardDelta,
  presentWindowChange,
  primarySparkSeries,
  sparkDisplaySeries,
  windowChangePct,
} from '../dashboardSpark';

test('P95 spark uses the percentile field rather than timer mean', () => {
  const series = primarySparkSeries('P95(RUN-003)', {
    points: [
      { timestamp: '2026-09-12T00:00:00Z', value: 400, p95: 800 },
      { timestamp: '2026-09-12T00:05:00Z', value: 420, p95: 1100 },
    ],
  });
  expect(series).toEqual([800, 1100]);
  expect(windowChangePct(series)).toBeCloseTo(37.5);
});

test('P95 spark aggregates same-timestamp timer dimensions like the card value', () => {
  const entry = {
    metricId: 'RUN-003',
    instrument: 'TIMER',
    semanticType: 'DURATION',
    aggregation: 'P50/P95',
  };
  const series = primarySparkSeries('P95(RUN-003)', {
    status: 'FRESH',
    points: [
      { timestamp: '2026-09-12T00:00:00Z', p95: 100, count: 1, sum: 100, tags: { model: 'a' } },
      { timestamp: '2026-09-12T00:00:00Z', p95: 300, count: 3, sum: 900, tags: { model: 'b' } },
      { timestamp: '2026-09-12T00:05:00Z', p95: 200, count: 2, sum: 400, tags: { model: 'a' } },
      { timestamp: '2026-09-12T00:05:00Z', p95: 400, count: 2, sum: 800, tags: { model: 'b' } },
    ],
  }, entry);

  expect(series).toEqual([250, 300]);
});

test('token window change uses bucket endpoints not window sum minus first bucket', () => {
  const entry = { metricId: 'RUN-014', instrument: 'COUNTER', semanticType: 'COUNT', displayUnit: 'Token' };
  const result = {
    status: 'FRESH',
    points: [
      { timestamp: '2026-09-12T00:00:00Z', value: 10 },
      { timestamp: '2026-09-12T00:05:00Z', value: 20 },
      { timestamp: '2026-09-12T00:10:00Z', value: 30 },
    ],
  };
  const series = sparkDisplaySeries('RUN-014', result, entry);
  expect(series).toEqual([10, 20, 30]);
  expect(windowChangePct(series)).toBeCloseTo(200);
  expect(windowChangePct(series)).not.toBeCloseTo(((10 + 20 + 30) - 10) / 10 * 100);
});

test('composite formulas do not invent spark points', () => {
  expect(primarySparkSeries('RUN-011 + RUN-012', {
    points: [{ timestamp: '2026-09-12T00:00:00Z', value: 1 }],
  })).toEqual([]);
});

// ============================================================
// 百分位序列：空桶不得漏成 0（0913 修复 Number(null) === 0）
// ============================================================

test('★ 百分位序列剔除空桶，而不是把 null 隐式转成 0', () => {
  // 真实形态：TIMER 类指标的空桶长 { value:null, count:0, sum:0, p95:null }。
  // 旧实现 `.map((p) => Number(p[field])).filter(isFinite)` 里 Number(null) === 0，
  // 于是 57/71 个空桶全变成 0，把曲线拉平、把末点钉死在 0。
  const series = primarySparkSeries('P95(RUN-003)', {
    points: [
      { timestamp: '2026-09-12T00:00:00Z', value: null, count: 0, sum: 0, p95: null },
      { timestamp: '2026-09-12T00:05:00Z', value: 200, count: 1, sum: 200, p95: 300 },
      { timestamp: '2026-09-12T00:10:00Z', value: null, count: 0, sum: 0, p95: null },
      { timestamp: '2026-09-12T00:15:00Z', value: 400, count: 1, sum: 400, p95: 500 },
    ],
  });
  expect(series).toEqual([300, 500]);
  expect(series).not.toContain(0);
  // 空桶不再充当尾点 ⇒ 变化率不再被 0 拖成假的 -100%
  expect(windowChangePct(series)).toBeCloseTo(66.6667, 3);
});

test('百分位序列的首末点都落在真实样本上（真实值为 0 仍应保留）', () => {
  const series = sparkDisplaySeries('P95(RUN-004)', {
    points: [
      { timestamp: '2026-09-12T00:00:00Z', p95: null },
      { timestamp: '2026-09-12T00:05:00Z', p95: 1000 },
      { timestamp: '2026-09-12T00:10:00Z', p95: null },
      { timestamp: '2026-09-12T00:15:00Z', p95: 1500 },
      { timestamp: '2026-09-12T00:20:00Z', p95: null },
    ],
  }, { metricId: 'RUN-004', unit: 'ms', displayUnit: '毫秒' });
  expect(series).toEqual([1000, 1500]);
});

// ============================================================
// 窗口变化率：基准取「首个非零值」（0913 修复）
// ============================================================

test('首点为空桶(0)时仍能算出变化率 —— 基准落在首个非零值上', () => {
  // 真实形态：REL-016 的 6h/5m 窗口 72 点里 56 个是空桶，前 8 个全 0。
  // 旧口径 `if (first === 0) return null` 会让整卡放弃标注（实测 4 张卡全栽在这里）。
  const series = [0, 0, 0, 0, 10, 20, 30];
  expect(windowChangePct(series)).toBeCloseTo(200);
  expect(presentWindowChange(series, { direction: '越高越好' }).text).toBe('↑ 200.0%');
});

test('首个非零值不是第一个元素时，基准仍是它（不是首点）', () => {
  // 若错用首点做基准会得到 Infinity/-Infinity，这里必须落在 5 上。
  expect(windowChangePct([0, 0, 5, 6])).toBeCloseTo(20);
});

test('整段全 0 时返回 null —— 没有可比基准', () => {
  expect(windowChangePct([0, 0, 0, 0])).toBeNull();
  expect(presentWindowChange([0, 0, 0, 0], { direction: '越高越好' }).text).toBeNull();
});

test('有效点少于 2 个时返回 null', () => {
  expect(windowChangePct([7])).toBeNull();
  expect(windowChangePct([])).toBeNull();
  expect(windowChangePct(null)).toBeNull();
});

test('末点保持原样：末尾归零是真实信号，不得被跳过（保护 QLT-011 的 -100%）', () => {
  // QLT-011「无有效检索结果占比」真实从 50 降到 0，应报 -100%；
  // 若为了绕开"末桶为空"而跳过尾部 0，就会把这个真实改善抹掉。
  expect(windowChangePct([50, 50, 25, 0])).toBeCloseTo(-100);
});

// ============================================================
// 同源门禁：主数值取不到时不得展示 delta（0913 修复）
// ============================================================

test('★ 主数值为空(empty)时不展示 delta —— 否则会用混算口径标出主数值没给的变化率', () => {
  // 真实形态：RUN-006 被判 MULTI_DIMENSION ⇒ 主数值为空、不画曲线，
  // 但 toMetricView 不查维度数、把 2 个维度按时间戳混算 ⇒ 旧代码标出 ↑15.0%。
  const series = [89.5, 95, 102.9];
  const entry = { direction: '越低越好' };

  // 门禁打开（主数值为空）：必须收掉
  expect(presentDashboardDelta(series, entry, { empty: true })).toEqual({
    text: null, deltaUp: null, note: null,
  });

  // 门禁关闭（主数值正常）：与 presentWindowChange 完全一致，不改变既有行为
  expect(presentDashboardDelta(series, entry, { empty: false }))
    .toEqual(presentWindowChange(series, entry));
  expect(presentDashboardDelta(series, entry, { empty: false }).text).toBe('↑ 15.0%');
});

test('同源门禁缺省不开（不传 empty 等同于 false），避免静默改变行为', () => {
  expect(presentDashboardDelta([10, 20]).text).toBe('↑ 100.0%');
});
