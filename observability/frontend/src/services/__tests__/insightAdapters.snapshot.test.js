import { describe, it, expect } from 'vitest';
import {
  formatMetricValue,
  isWaitingStatus,
  normalizeInsightSnapshot,
  summarizeCoverage,
  summarizeDataBacklog,
  toCoverageRows,
  describeMetricState,
} from '../insightAdapters';

it('keeps stale values distinct from fresh values and missing points', () => {
  expect(describeMetricState({ queryStatus: 'STALE', hasValue: true })).toBe('历史参考');
  expect(describeMetricState({ queryStatus: 'STALE', hasValue: false })).toBe('过期（无值）');
  expect(describeMetricState({ queryStatus: 'FRESH', hasValue: true })).toBe('有值');
  expect(describeMetricState({ queryStatus: 'NO_DATA', hasValue: false })).toBe('当窗无观测点');
  expect(describeMetricState({ queryStatus: 'WAITING_SOURCE', isWaiting: true })).toBe('等待来源');
  expect(describeMetricState({ queryStatus: 'WAITING_EXTERNAL', isWaiting: true })).toBe('等待外部依赖');
});

/**
 * v2 快照归一层用例（设计 39 §6 P1）。
 *
 * 钉住的都是「会静默产生假数据」的三类口径：
 *   1. 无值 ≠ 0（`Number(null) === 0` 陷阱）；
 *   2. 比值型只能乘一次 100；
 *   3. 等待/无点行不得被过滤掉，覆盖率分母不得剔除等待项。
 */
describe('formatMetricValue', () => {
  it('无值显示为 — ，合法 0 显示为 0（两者不可混淆）', () => {
    expect(formatMetricValue(null, '1', '%')).toBe('—');
    expect(formatMetricValue(undefined, '次', undefined)).toBe('—');
    expect(formatMetricValue(0, '1', '%')).toBe('0%');
    expect(formatMetricValue(0, '次', '次')).toBe('0次');
  });

  it('比值型受治理值是分数，只乘一次 100', () => {
    // REL-005：unit=1 / displayUnit=% ⇒ 0.012 是 1.2%，不是 120%
    expect(formatMetricValue(0.012, '1', '%')).toBe('1.2%');
    // 已经是百分数单位的，不再乘
    expect(formatMetricValue(1.2, '%', '%')).toBe('1.2%');
  });

  it('非 % 展示单位按千分位 + 单位拼接', () => {
    expect(formatMetricValue(54000, 'ms', '毫秒')).toBe('54,000毫秒');
    expect(formatMetricValue(1234567, '1', '次')).toBe('1,234,567次');
  });

  it('NaN / Infinity 视同无值', () => {
    expect(formatMetricValue(NaN, '1', '%')).toBe('—');
    expect(formatMetricValue(Infinity, '1', '%')).toBe('—');
  });
});

describe('isWaitingStatus', () => {
  it('只认 WAITING_ 前缀', () => {
    expect(isWaitingStatus('WAITING_EXTERNAL')).toBe(true);
    expect(isWaitingStatus('WAITING_SOURCE')).toBe(true);
    expect(isWaitingStatus('NO_DATA')).toBe(false);
    expect(isWaitingStatus(null)).toBe(false);
  });
});

describe('normalizeInsightSnapshot', () => {
  const healthy = {
    snapshotId: 'snap-1',
    window: { range: '6h', step: '5m' },
    catalogVersion: '2026-09-14.8',
    sourceSha256: '7ab7fb43',
    ruleVersion: 'aiins-rules-2026-09-17.2',
    generatedAt: '2026-09-17T06:00:00Z',
    coverage: [{ metricId: 'RUN-001', queryStatus: 'STALE', value: 1200 }],
    dataReadiness: { coverageNumerator: 1, coverageDenominator: 1 },
    topInsights: [],
    // ★ P2-1 起这两个分区是硬契约：服务端撰写的「仅历史参考」与「数据待办」，
    //   浏览器侧推不出来，缺了就必须在 notices 里显式说，不得静默容忍（I-29）。
    historicalReferences: [],
    dataBacklog: { total: 1, bucketed: 1, autoJudged: 0, unclassified: 0, buckets: [] },
    tabSummaries: { diagnosis: { ruleCount: 1 } },
  };

  it('完整信封 ⇒ ok=true 且无 notice', () => {
    const result = normalizeInsightSnapshot(healthy);
    expect(result.ok).toBe(true);
    expect(result.notices).toEqual([]);
    expect(result.catalogVersion).toBe('2026-09-14.8');
    expect(result.coverage).toHaveLength(1);
  });

  it('覆盖不完整必须出 notice，不得照常渲染', () => {
    const result = normalizeInsightSnapshot({
      ...healthy,
      dataReadiness: { coverageNumerator: 44, coverageDenominator: 96 },
    });
    expect(result.ok).toBe(false);
    expect(result.notices.join(' ')).toContain('44/96');
  });

  it('缺版本字段必须逐项提示', () => {
    const result = normalizeInsightSnapshot({ ...healthy, catalogVersion: null, ruleVersion: null });
    expect(result.ok).toBe(false);
    expect(result.notices.join(' ')).toContain('catalogVersion');
    expect(result.notices.join(' ')).toContain('ruleVersion');
  });

  it('空载荷不抛异常，按空快照返回', () => {
    const result = normalizeInsightSnapshot(null);
    expect(result.coverage).toEqual([]);
    expect(result.ok).toBe(false);
    expect(result.notices.length).toBeGreaterThan(0);
  });

  it('缺 P2-1 两个分区（historicalReferences / dataBacklog）必须逐项出 notice', () => {
    const noRefs = { ...healthy };
    delete noRefs.historicalReferences;
    const r1 = normalizeInsightSnapshot(noRefs);
    expect(r1.ok).toBe(false);
    expect(r1.notices.join(' ')).toContain('historicalReferences');

    const noBacklog = { ...healthy };
    delete noBacklog.dataBacklog;
    const r2 = normalizeInsightSnapshot(noBacklog);
    expect(r2.ok).toBe(false);
    expect(r2.notices.join(' ')).toContain('dataBacklog');
  });

  it('空数组算「已返回」：空 ≠ 缺失，不得误报', () => {
    const result = normalizeInsightSnapshot({
      ...healthy,
      historicalReferences: [],
      dataBacklog: { total: 0, buckets: [] },
    });
    expect(result.notices.join(' ')).not.toContain('historicalReferences');
    expect(result.notices.join(' ')).not.toContain('dataBacklog');
    expect(result.ok).toBe(true);
  });
});

describe('summarizeCoverage', () => {
  const coverage = [
    { metricId: 'A', queryStatus: 'FRESH', value: 0, ruleStatus: 'DEFINED' },
    { metricId: 'B', queryStatus: 'STALE', value: 1200, ruleStatus: 'STALE_REFERENCE_ONLY' },
    { metricId: 'C', queryStatus: 'NO_DATA', value: null, ruleStatus: 'NO_DATA' },
    { metricId: 'D', queryStatus: 'WAITING_EXTERNAL', value: null, ruleStatus: 'WAITING' },
    { metricId: 'E', queryStatus: 'UNAVAILABLE', value: null, ruleStatus: 'UNAVAILABLE' },
    { metricId: 'F', queryStatus: 'FRESH', value: 300, ruleStatus: 'SAMPLE_BELOW_MINIMUM' },
  ];

  it('withValue 把合法 0 计为有值，null 不计', () => {
    const s = summarizeCoverage(coverage);
    expect(s.total).toBe(6);
    expect(s.withValue).toBe(3); // A(0) + B + F
  });

  it('等待态单独计数，不从分母里剔除', () => {
    const s = summarizeCoverage(coverage);
    expect(s.waiting).toBe(1);
    expect(s.total).toBe(coverage.length);
  });

  it('逐状态计数互不串味', () => {
    const s = summarizeCoverage(coverage);
    expect(s.fresh).toBe(2);
    expect(s.stale).toBe(1);
    expect(s.noData).toBe(1);
    expect(s.unavailable).toBe(1);
    expect(s.defined).toBe(1);
    expect(s.sampleBelowMinimum).toBe(1);
  });
});

describe('toCoverageRows', () => {
  it('保留无值行（等待/无点/失败都不得被过滤）', () => {
    const rows = toCoverageRows([
      { metricId: 'A', queryStatus: 'FRESH', value: 0, unit: '1', displayUnit: '%' },
      { metricId: 'B', queryStatus: 'WAITING_EXTERNAL', value: null },
      { metricId: 'C', queryStatus: 'NO_DATA', value: null },
      { metricId: 'D', queryStatus: 'UNAVAILABLE', value: null },
    ]);
    expect(rows).toHaveLength(4);
    expect(rows[0].valueText).toBe('0%');
    expect(rows[0].value).toBe(0);
    expect(rows.slice(1).every((r) => r.value === null && r.valueText === '—')).toBe(true);
  });

  it('缺字段行不抛异常', () => {
    const rows = toCoverageRows([{ metricId: 'X' }]);
    expect(rows[0].value).toBeNull();
    expect(rows[0].thresholdStatus).toBe('UNKNOWN');
    // ★ 注意：这里 `sliceCount` 期望 0 是**该函数的显式契约**（`row.sliceCount ?? 0`），
    //   不是 I-43 那类疏漏 —— 目录里存在的度量行没有样本时，「0 个样本」就是事实。
    //   同一文件里 `toMetricRows` 对同名字段走 `optionalNumber`（缺 ⇒ null），差别在于
    //   那一侧渲染层自带 `?? '—'` 兜底、意图是「缺就说缺」。两处口径不同但**各自有据**，
    //   改动任一前先确认它对渲染层意味着什么。
    expect(rows[0].sliceCount).toBe(0);
  });
});

describe('summarizeDataBacklog', () => {
  /**
   * ★ 钉住「桶计数缺失不得被伪造成 0」（I-43 收口，2026-09-17）。
   *
   * 原先该字段写作 `Number.isFinite(Number(bucket.count)) ? … : 0`，而**同一个返回对象**里
   * `total`/`bucketed` 用的是「缺 ⇒ null」—— 同一份清单两种缺失约定（I-35 同族）。
   * 更实际的风险：下游 `BacklogTable` 用 `count > 0` 决定是否显示该桶，
   * 把「后端没说这个桶有几个」讲成「这个桶是空的」，会把真实缺口静默吞掉。
   * 改走 `optionalNumber` 后下游过滤行为不变（`null > 0` 与 `0 > 0` 同为假），
   * 但 `rows` 里保留了真相供对账 —— 这是本用例要守住的东西。
   */
  it('桶缺 count 时保留 null，不得伪造成 0（与 total/bucketed 同约定）', () => {
    const result = summarizeDataBacklog({
      buckets: [
        { bucket: 'noRule', label: '无判定规则', count: 3, metricIds: ['A'] },
        { bucket: 'noData', label: '无数据', metricIds: ['B'] },        // 缺 count
      ],
    });

    expect(result.rows).toHaveLength(2);
    expect(result.rows[0].count).toBe(3);
    // ★ 关键断言：缺 count 必须是 null，不能是 0
    expect(result.rows[1].count).toBeNull();
    expect(result.rows[1].count).not.toBe(0);
    // 下游可见集合仍然只含有计数的桶（两条路径结果一致，说明本次改动不改变呈现）
    expect(result.nonEmptyRows).toHaveLength(1);
    expect(result.nonEmptyRows[0].count).toBe(3);
  });

  it('整份 dataBacklog 缺失时返回 null，不伪造「全部为 0」的待办', () => {
    expect(summarizeDataBacklog(null)).toBeNull();
    expect(summarizeDataBacklog(undefined)).toBeNull();
  });
});
