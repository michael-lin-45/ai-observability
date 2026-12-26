import { describe, expect, test } from 'vitest';
import {
  applyMonitorHidden,
  buildDisplayPlan,
  classifyMetric,
  dataBucketFor,
  formatChartNumber,
  pointValue,
  rangeToQuery,
  roundChartNumber,
  reduceMetricResult,
  toDisplayValue,
  toMetricView,
} from '../metricMonitorModel';

const NOW = new Date('2026-08-30T03:00:00.000Z');

const availableEntry = {
  metricId: 'BUS-003',
  status: 'AVAILABLE',
  displayUnit: '%',
  targetStatus: 'ACTIVE',
};

test('builds exact governed query ranges', () => {
  expect(rangeToQuery('30m', NOW)).toEqual({
    from: '2026-08-30T02:30:00.000Z',
    to: '2026-08-30T03:00:00.000Z',
    step: '5m',
  });
  expect(rangeToQuery('24h', NOW)).toEqual({
    from: '2026-08-29T03:00:00.000Z',
    to: '2026-08-30T03:00:00.000Z',
    step: '5m',
  });
  expect(rangeToQuery('7d', NOW)).toEqual({
    from: '2026-08-23T03:00:00.000Z',
    to: '2026-08-30T03:00:00.000Z',
    step: '1h',
  });
  expect(rangeToQuery('30d', NOW)).toEqual({
    from: '2026-08-01T00:00:00.000Z',
    to: '2026-08-31T00:00:00.000Z',
    step: '1d',
  });
  expect(rangeToQuery('90d', NOW)).toEqual({
    from: '2026-06-02T00:00:00.000Z',
    to: '2026-08-31T00:00:00.000Z',
    step: '1d',
  });
  expect(() => rangeToQuery('14d', NOW)).toThrow(/range/i);
});

test('includes the open five-minute bucket so a just-recorded event is queryable', () => {
  const unaligned = new Date('2026-08-30T03:04:37.123Z');

  expect(rangeToQuery('1h', unaligned)).toEqual({
    from: '2026-08-30T02:05:00.000Z',
    to: '2026-08-30T03:05:00.000Z',
    step: '5m',
  });
});

test('keeps data availability independent from threshold health', () => {
  const classified = classifyMetric(availableEntry, {
    status: 'NO_DATA',
    thresholdStatus: 'OK',
    points: [],
  });

  expect(classified).toEqual({
    dataState: 'NO_DATA',
    thresholdState: 'UNKNOWN',
    includeInHealth: false,
  });
});

test('reduces selected-range counter points instead of using the last 5m bucket', () => {
  const sample = reduceMetricResult(
    { metricId: 'USG-002', instrument: 'COUNTER', semanticType: 'COUNT', aggregation: 'Sum' },
    {
      status: 'FRESH',
      points: [
        { timestamp: '2026-08-30T02:50:00.000Z', value: 4 },
        { timestamp: '2026-08-30T02:55:00.000Z', value: 6 },
        { timestamp: '2026-08-30T03:00:00.000Z', value: 2 },
      ],
    },
  );
  expect(sample).toMatchObject({ value: 12, status: 'FRESH' });
});

test.each(['QLT-023', 'QLT-031'])('uses the final cumulative feedback ratio for %s', (metricId) => {
  const entry = { metricId, instrument: 'DERIVED', semanticType: 'RATIO', displayUnit: '%' };
  const result = {
    status: 'FRESH',
    source: 'answer-feedback',
    points: [
      { timestamp: '2026-12-03T13:05:00Z', value: 1, count: 1 },
      { timestamp: '2026-12-03T13:10:00Z', value: 0.5, count: 2 },
    ],
  };

  expect(reduceMetricResult(entry, result)).toMatchObject({ value: 0.5, status: 'FRESH' });
  expect(toMetricView(entry, result)).toMatchObject({ current: 50, points: [{ value: 100 }, { value: 50 }] });
});

test('does not sum distinct-count samples across the selected range', () => {
  const sample = reduceMetricResult(
    {
      metricId: 'USG-001',
      instrument: 'DERIVED',
      semanticType: 'DISTINCT_COUNT',
      aggregation: 'Distinct Count',
      displayUnit: '人',
    },
    {
      status: 'FRESH',
      points: [
        { timestamp: '2026-08-30T02:50:00.000Z', value: 1 },
        { timestamp: '2026-08-30T02:55:00.000Z', value: 2 },
        { timestamp: '2026-08-30T03:00:00.000Z', value: 3 },
      ],
    },
  );

  expect(sample).toMatchObject({ value: 3, status: 'FRESH' });
});

test('honors an explicit distinct aggregation even when the instrument is a counter', () => {
  const sample = reduceMetricResult(
    {
      metricId: 'BUS-018',
      instrument: 'COUNTER',
      semanticType: 'COUNT',
      aggregation: 'Distinct Count',
      displayUnit: '次',
    },
    {
      status: 'FRESH',
      points: [
        { timestamp: '2026-08-30T02:55:00.000Z', value: 2 },
        { timestamp: '2026-08-30T03:00:00.000Z', value: 3 },
      ],
    },
  );

  expect(sample).toMatchObject({ value: 3, status: 'FRESH' });
});

test('uses the selected-range aggregation for derived Sum and Max cards', () => {
  const sum = toMetricView(
    {
      metricId: 'RUN-014',
      instrument: 'DERIVED',
      semanticType: 'DERIVED',
      aggregation: 'Sum',
      displayUnit: 'Token',
    },
    {
      status: 'FRESH',
      points: [
        { timestamp: '2026-08-30T02:50:00.000Z', value: 2 },
        { timestamp: '2026-08-30T02:55:00.000Z', value: 3 },
        { timestamp: '2026-08-30T03:00:00.000Z', value: 0 },
      ],
    },
  );
  const max = toMetricView(
    {
      metricId: 'REL-001',
      instrument: 'DERIVED',
      semanticType: 'RATE',
      aggregation: 'Max/P95',
      displayUnit: 'req/s',
    },
    {
      status: 'FRESH',
      points: [
        { timestamp: '2026-08-30T02:50:00.000Z', value: 0.2 },
        { timestamp: '2026-08-30T02:55:00.000Z', value: 0.5 },
        { timestamp: '2026-08-30T03:00:00.000Z', value: 0 },
      ],
    },
  );

  expect(sum.current).toBe(5);
  expect(max.current).toBe(0.5);
});

test('reduces timers by weighted mean while keeping latest percentile fields', () => {
  const sample = reduceMetricResult(
    { metricId: 'RUN-005', instrument: 'TIMER', semanticType: 'DURATION', aggregation: 'P50/P95' },
    {
      status: 'FRESH',
      points: [
        { timestamp: '2026-08-30T02:55:00.000Z', value: 100, count: 1, sum: 100, p95: 150 },
        { timestamp: '2026-08-30T03:00:00.000Z', value: 300, count: 3, sum: 900, p95: 350 },
      ],
    },
  );
  expect(sample).toMatchObject({ value: 250, p95: 350, status: 'FRESH' });
});

test('timer P95 uses the latest bucket even if an older model series exists in the range', () => {
  const sample = reduceMetricResult(
    { metricId: 'RUN-004', instrument: 'TIMER', semanticType: 'DURATION', aggregation: 'P50/P95' },
    {
      status: 'FRESH',
      points: [
        {
          timestamp: '2026-08-30T02:50:00.000Z',
          value: 400,
          count: 2,
          sum: 800,
          p95: 500,
          tags: { model: 'qwen3.5-27b', modality: 'text' },
        },
        {
          timestamp: '2026-08-30T03:00:00.000Z',
          value: 600,
          count: 4,
          sum: 2400,
          p95: 1181,
          tags: { model: 'qwen3-30b-a3b-instruct-2507', modality: 'text' },
        },
      ],
    },
  );
  expect(sample.status).toBe('FRESH');
  expect(sample.p95).toBe(1181);
  expect(sample.value).toBeCloseTo(3200 / 6);
});

test('timer P95 still resolves when two models share the latest timestamp', () => {
  const sample = reduceMetricResult(
    { metricId: 'RUN-004', instrument: 'TIMER', semanticType: 'DURATION', aggregation: 'P50/P95' },
    {
      status: 'FRESH',
      points: [
        {
          timestamp: '2026-08-30T03:00:00.000Z',
          value: 400,
          count: 2,
          sum: 800,
          p95: 500,
          tags: { model: 'qwen3.5-27b', modality: 'text' },
        },
        {
          timestamp: '2026-08-30T03:00:00.000Z',
          value: 600,
          count: 4,
          sum: 2400,
          p95: 1181,
          tags: { model: 'qwen3-30b-a3b-instruct-2507', modality: 'text' },
        },
      ],
    },
  );
  expect(sample.status).toBe('FRESH');
  expect(sample.p95).toBeCloseTo((500 * 2 + 1181 * 4) / 6);
  expect(sample.value).toBeCloseTo(3200 / 6);
});

test('does not select one gauge dimension as an overall dashboard value', () => {
  const sample = reduceMetricResult(
    { metricId: 'USG-007', instrument: 'GAUGE', semanticType: 'RATIO' },
    {
      status: 'FRESH',
      points: [
        { timestamp: NOW.toISOString(), value: 0.2, tags: { channel: 'app' } },
        { timestamp: NOW.toISOString(), value: 0.4, tags: { channel: 'web' } },
      ],
    },
  );
  expect(sample).toEqual({ value: null, status: 'MULTI_DIMENSION' });
});

const cohortRatio = { metricId: 'AGT-002', semanticType: 'RATIO', instrument: 'DERIVED', displayUnit: '%' };
const springRatio = { timestamp: NOW.toISOString(), value: 0.75, count: 4, system_key: 'mbank-demo' };

test('shows the reporting system when another authorized system has no coverage', () => {
  const result = {
    status: 'NO_DATA',
    source: 'scoped-derived',
    source_states: { 'mbank-demo': 'FRESH', 'mobile-bank-jiuwen-java': 'NO_DATA' },
    points: [springRatio],
  };
  expect(reduceMetricResult(cohortRatio, result)).toMatchObject({ value: 0.75, status: 'FRESH' });
  expect(toMetricView(cohortRatio, result)).toMatchObject({
    current: 75, requiresSystemSelection: false,
    classification: { dataState: 'FRESH', includeInHealth: false },
  });
});

test('weights ratios from authorized systems into one summary', () => {
  const result = {
    status: 'FRESH',
    thresholdStatus: 'OK',
    source_states: { 'mbank-demo': 'FRESH', 'mobile-bank-jiuwen-java': 'FRESH' },
    points: [springRatio, {
      timestamp: '2026-08-30T03:05:00.000Z', value: 1, count: 1,
      tags: { system_key: 'mobile-bank-jiuwen-java' },
    }],
  };
  expect(reduceMetricResult(cohortRatio, result)).toMatchObject({ value: 0.8, status: 'FRESH' });
  expect(toMetricView(cohortRatio, result)).toMatchObject({
    current: 80, requiresSystemSelection: false,
    classification: { dataState: 'FRESH' },
  });
  expect(toMetricView(cohortRatio, result).points).toHaveLength(2);
});

test('keeps a count visible when authorized systems are separate series', () => {
  const entry = { metricId: 'AGT-001', semanticType: 'COUNT', instrument: 'COUNTER', aggregation: 'Sum', displayUnit: '次' };
  const result = {
    status: 'FRESH',
    source_states: { 'mbank-demo': 'FRESH', 'mobile-bank-jiuwen-java': 'FRESH' },
    points: [
      { timestamp: NOW.toISOString(), value: 3, tags: { system_key: 'mbank-demo' } },
      { timestamp: NOW.toISOString(), value: 2, tags: { system_key: 'mobile-bank-jiuwen-java' } },
    ],
  };
  expect(reduceMetricResult(entry, result)).toMatchObject({ value: 5, status: 'FRESH' });
  expect(toMetricView(entry, result).requiresDimensionSelection).toBe(false);
});

test('adds per-system distinct counts when the only split is the authorized system', () => {
  const entry = { metricId: 'USG-001', semanticType: 'DISTINCT_COUNT', aggregation: 'Distinct', displayUnit: '人' };
  const result = {
    status: 'FRESH',
    source_states: { 'mbank-demo': 'FRESH', 'mobile-bank-jiuwen-java': 'FRESH' },
    points: [
      { timestamp: NOW.toISOString(), value: 4, tags: { system_key: 'mbank-demo' } },
      { timestamp: NOW.toISOString(), value: 1, tags: { system_key: 'mobile-bank-jiuwen-java' } },
    ],
  };
  expect(reduceMetricResult(entry, result)).toMatchObject({ value: 5, status: 'FRESH' });
});

test('does not add BUS-017 ratios across authorized systems', () => {
  const entry = {
    metricId: 'BUS-017', semanticType: 'RATIO', instrument: 'DERIVED',
    aggregation: 'Distinct Exposure Ratio', displayUnit: '%',
  };
  const result = {
    status: 'FRESH',
    source_states: { 'mbank-demo': 'FRESH', 'mobile-bank-jiuwen-java': 'FRESH' },
    points: [
      { timestamp: NOW.toISOString(), value: 0.5, count: 2, tags: { system_key: 'mbank-demo' } },
      { timestamp: NOW.toISOString(), value: 1, count: 2, tags: { system_key: 'mobile-bank-jiuwen-java' } },
    ],
  };
  expect(reduceMetricResult(entry, result)).toMatchObject({ value: 0.75, status: 'FRESH' });
  expect(toMetricView(entry, result)).toMatchObject({ current: 75, requiresSystemSelection: false });
});

test('weights a business ratio across authorized systems by its denominator', () => {
  // REL-003 is a true disjoint bucket ratio (unlike BUS-008 which is a selected-period cumulative ratio under Topic 87 P3).
  const entry = { metricId: 'REL-003', semanticType: 'RATIO', aggregation: 'Ratio', displayUnit: '%' };
  const result = {
    status: 'FRESH',
    source_states: { 'mbank-demo': 'FRESH', 'mobile-bank-jiuwen-java': 'FRESH' },
    points: [
      { timestamp: '2026-08-30T02:55:00.000Z', value: 0.5, count: 4, tags: { system_key: 'mbank-demo' } },
      { timestamp: '2026-08-30T02:55:00.000Z', value: 1, count: 1, tags: { system_key: 'mobile-bank-jiuwen-java' } },
      { timestamp: NOW.toISOString(), value: 0.25, count: 4, tags: { system_key: 'mbank-demo' } },
      { timestamp: NOW.toISOString(), value: 1, count: 4, tags: { system_key: 'mobile-bank-jiuwen-java' } },
    ],
  };
  // 区间加权（2026-12-14 重申）：窗口内全部桶按分母加权 = (0.5×4 + 1×1 + 0.25×4 + 1×4) / 13，
  // 不再只取末桶（末桶加权是 0.625）。
  expect(reduceMetricResult(entry, result)).toMatchObject({ status: 'FRESH' });
  expect(reduceMetricResult(entry, result).value).toBeCloseTo(8 / 13, 12);
  expect(toMetricView(entry, result).requiresSystemSelection).toBe(false);
});

test('weights a disjoint bucket ratio over the whole range for a single system', () => {
  // REL-003 is a true disjoint bucket ratio (unlike BUS-021 which is a selected-period cumulative ratio under Topic 87 P3).
  const entry = { metricId: 'REL-003', semanticType: 'RATIO', aggregation: 'Ratio', displayUnit: '%' };
  const result = {
    status: 'FRESH',
    points: [
      { timestamp: '2026-12-13T13:05:00Z', value: 1, count: 1 },
      { timestamp: '2026-12-13T13:10:00Z', value: 0.25, count: 4 },
    ],
  };
  // (1×1 + 0.25×4) / 5 = 0.4；末桶是 0.25。
  expect(reduceMetricResult(entry, result)).toEqual({ value: 0.4, p50: null, p95: null, p99: null, status: 'FRESH' });
  expect(toMetricView(entry, result)).toMatchObject({ current: 40, valueLabel: '窗口加权比率' });
});

test('keeps the last point and its label for cumulative feedback ratios and ratios without denominators', () => {
  const cumulative = { metricId: 'QLT-031', semanticType: 'RATIO', instrument: 'DERIVED', displayUnit: '%' };
  expect(reduceMetricResult(cumulative, {
    status: 'FRESH',
    points: [
      { timestamp: '2026-12-13T13:05:00Z', value: 1, count: 1 },
      { timestamp: '2026-12-13T13:10:00Z', value: 0.5, count: 2 },
    ],
  }).value).toBe(0.5);
  const unweighted = { metricId: 'BUS-008', semanticType: 'RATIO', aggregation: 'Ratio', displayUnit: '%' };
  const result = {
    status: 'FRESH',
    points: [
      { timestamp: '2026-12-13T13:05:00Z', value: 0.8 },
      { timestamp: '2026-12-13T13:10:00Z', value: 0.3 },
    ],
  };
  expect(reduceMetricResult(unweighted, result).value).toBe(0.3);
  expect(toMetricView(unweighted, result).valueLabel).toBe('当前值');
});

test('keeps an all-systems peak when one authorized system has no samples', () => {
  const entry = {
    metricId: 'REL-001', instrument: 'DERIVED', semanticType: 'RATE',
    aggregation: 'Max/P95', displayUnit: 'req/s',
  };
  const result = {
    status: 'NO_DATA',
    source_states: { 'mbank-demo': 'FRESH', 'mobile-bank-jiuwen-java': 'NO_DATA' },
    points: [
      { timestamp: NOW.toISOString(), value: 0.2, system_key: 'mbank-demo' },
      { timestamp: NOW.toISOString(), value: 0.5, system_key: 'mobile-bank-jiuwen-java' },
    ],
  };
  expect(reduceMetricResult(entry, result)).toMatchObject({ value: 0.5, status: 'FRESH' });
  expect(toMetricView(entry, result)).toMatchObject({
    current: 0.5, requiresSystemSelection: false,
    classification: { dataState: 'FRESH' },
  });
});

test('averages token-per-turn across authorized systems by turn count', () => {
  const entry = {
    metricId: 'RUN-024', semanticType: 'DERIVED', instrument: 'DERIVED',
    aggregation: 'Ratio', displayUnit: 'Token/轮',
  };
  const result = {
    status: 'NO_DATA',
    source_states: { 'mbank-demo': 'FRESH', 'mobile-bank-jiuwen-java': 'NO_DATA' },
    points: [
      { timestamp: NOW.toISOString(), value: 100, count: 4, system_key: 'mbank-demo' },
      { timestamp: '2026-08-30T03:05:00.000Z', value: 20, count: 1, tags: { system_key: 'mobile-bank-jiuwen-java' } },
    ],
  };
  expect(reduceMetricResult(entry, result)).toMatchObject({ value: 84, status: 'FRESH' });
  expect(toMetricView(entry, result)).toMatchObject({
    current: 84, requiresSystemSelection: false,
    classification: { dataState: 'FRESH' },
  });
});

test('preserves a genuine single-system zero and an untagged aggregate', () => {
  const single = { status: 'FRESH', source_states: { 'mbank-demo': 'FRESH' }, points: [{ ...springRatio, value: 0 }] };
  expect(toMetricView(cohortRatio, single)).toMatchObject({ current: 0, points: [{ value: 0 }] });
  const aggregate = {
    status: 'FRESH', source_states: { 'mbank-demo': 'FRESH', 'mobile-bank-jiuwen-java': 'FRESH' },
    points: [{ timestamp: NOW.toISOString(), value: 0.8 }],
  };
  expect(toMetricView(cohortRatio, aggregate)).toMatchObject({ current: 80, points: [{ value: 80 }] });
});

// 2026-12-13 裁决：「无数据」按查询范围判定——全部系统看任一系统有无有效数值，单系统看该系统自身。
describe('NO_DATA by query scope', () => {
  const single = { status: 'NO_DATA', source_states: { 'mbank-demo': 'FRESH' }, points: [springRatio] };

  test('a single system reported as NO_DATA stays empty even when points are retained', () => {
    expect(reduceMetricResult(cohortRatio, single)).toEqual({ value: null, status: 'NO_DATA' });
    expect(toMetricView(cohortRatio, single)).toMatchObject({
      current: null,
      points: [],
      classification: { dataState: 'NO_DATA', includeInHealth: false },
    });
    expect(toMetricView(cohortRatio, single).presentation.label).toBe('暂无数据');
  });

  test('an explicit all-systems query keeps a system that reported in the period', () => {
    const all = { ...single, querySystemKey: null };
    expect(reduceMetricResult(cohortRatio, all)).toMatchObject({ value: 0.75, status: 'FRESH' });
    expect(toMetricView(cohortRatio, all)).toMatchObject({
      current: 75,
      points: [{ value: 75 }],
      classification: { dataState: 'FRESH' },
    });
  });

  test('an explicit single-system query does not borrow the all-systems promotion', () => {
    const scoped = {
      status: 'NO_DATA',
      source_states: { 'mbank-demo': 'FRESH', 'mobile-bank-jiuwen-java': 'NO_DATA' },
      points: [springRatio],
      querySystemKey: 'mbank-demo',
    };
    expect(reduceMetricResult(cohortRatio, scoped)).toEqual({ value: null, status: 'NO_DATA' });
    expect(toMetricView(cohortRatio, scoped)).toMatchObject({ current: null, points: [] });
  });

  test('all systems stay NO_DATA when no system has a valid value in the period', () => {
    const all = {
      status: 'NO_DATA',
      source_states: { 'mbank-demo': 'NO_DATA', 'mobile-bank-jiuwen-java': 'NO_DATA' },
      points: [],
      querySystemKey: null,
    };
    expect(toMetricView(cohortRatio, all).classification.dataState).toBe('NO_DATA');
  });
});

test('uses catalog waiting state before a query result exists', () => {
  expect(classifyMetric({ status: 'WAITING_EVALUATION' }, undefined).dataState)
    .toBe('WAITING_EVALUATION');
  expect(classifyMetric({ status: 'WAITING_EXTERNAL' }, undefined).dataState)
    .toBe('WAITING_EXTERNAL');
});

test('accepts backend threshold state only for fresh finite values', () => {
  const classified = classifyMetric(availableEntry, {
    status: 'FRESH',
    thresholdStatus: 'WARN',
    points: [{ timestamp: NOW.toISOString(), value: 0.013 }],
  });

  expect(classified).toEqual({
    dataState: 'FRESH',
    thresholdState: 'WARN',
    includeInHealth: true,
  });
});

describe('display conversion', () => {
  test('converts canonical fractions to percent only from catalog display unit', () => {
    expect(toDisplayValue(0.013, availableEntry)).toBe(1.3);
    expect(toDisplayValue(0.013, { ...availableEntry, displayUnit: '1' })).toBe(0.013);
    expect(toDisplayValue(null, availableEntry)).toBeNull();
  });

  test('fails closed when a percentage result is outside the canonical fraction range', () => {
    const invalidResult = {
      status: 'FRESH',
      thresholdStatus: 'RISK',
      points: [{ timestamp: NOW.toISOString(), value: 1.3333, tags: {} }],
    };

    expect(toDisplayValue(1.3333, availableEntry)).toBeNull();
    expect(reduceMetricResult(availableEntry, invalidResult))
      .toEqual({ value: null, status: 'NO_DATA' });

    const view = toMetricView(availableEntry, invalidResult);
    expect(view.current).toBeNull();
    expect(view.points).toEqual([]);
    expect(view.classification.dataState).toBe('NO_DATA');
    expect(view.presentation.label).toBe('暂无数据');
  });

  test('keeps later valid percentage points when an older point is invalid', () => {
    const mixedResult = {
      status: 'FRESH',
      points: [
        { timestamp: '2026-08-30T02:55:00.000Z', value: 1.3333, tags: {} },
        { timestamp: '2026-08-30T03:00:00.000Z', value: 1, tags: {} },
      ],
    };

    expect(reduceMetricResult(availableEntry, mixedResult)).toMatchObject({
      value: 1,
      status: 'FRESH',
    });
    const view = toMetricView(availableEntry, mixedResult);
    expect(view.current).toBe(100);
    expect(view.points).toHaveLength(1);
    expect(view.classification.dataState).toBe('FRESH');
  });

  test('never chooses an arbitrary ratio when multiple business dimensions exist', () => {
    const view = toMetricView(availableEntry, {
      status: 'FRESH',
      thresholdStatus: 'UNKNOWN',
      points: [
        { timestamp: NOW.toISOString(), value: 0.01, tags: { channel: 'app' } },
        { timestamp: NOW.toISOString(), value: 0.03, tags: { channel: 'web' } },
      ],
    });

    expect(view.current).toBeNull();
    expect(view.requiresDimensionSelection).toBe(true);
    expect(view.presentation.label).toBe('2 个维度序列');
  });

  test('keeps staggered dimension buckets out of the headline, trend and threshold health', () => {
    const entry = { ...availableEntry, instrument: 'GAUGE', semanticType: 'RATIO' };
    const result = {
      status: 'FRESH',
      thresholdStatus: 'RISK',
      points: [
        { timestamp: '2026-08-30T02:55:00.000Z', value: 0.004, tags: { channel: 'app' } },
        { timestamp: NOW.toISOString(), value: 0.005, tags: { channel: 'web' } },
      ],
    };

    expect(reduceMetricResult(entry, result)).toEqual({ value: null, status: 'MULTI_DIMENSION' });
    expect(toMetricView(entry, result)).toMatchObject({
      current: null,
      points: [],
      deltaPct: null,
      requiresDimensionSelection: true,
      requiresSystemSelection: false,
      seriesCount: 2,
      classification: { dataState: 'FRESH', thresholdState: 'UNKNOWN', includeInHealth: false },
      presentation: { kind: 'multi', label: '2 个维度序列' },
    });
    expect(toMetricView(entry, { ...result, status: 'STALE' })).toMatchObject({
      current: null,
      points: [],
      classification: { dataState: 'STALE', thresholdState: 'UNKNOWN', includeInHealth: false },
    });

    expect(toMetricView(entry, { ...result, points: [result.points[1]] })).toMatchObject({
      current: 0.5,
      points: [{ value: 0.5 }],
      requiresDimensionSelection: false,
      classification: { dataState: 'FRESH', thresholdState: 'RISK', includeInHealth: true },
    });
  });

  test('does not stitch staggered P95-only timer dimensions into one trend', () => {
    const entry = { ...availableEntry, instrument: 'TIMER', semanticType: 'DURATION', displayUnit: 'ms', aggregation: 'P50/P95' };
    const result = {
      status: 'FRESH',
      thresholdStatus: 'RISK',
      points: [
        { timestamp: '2026-08-30T02:55:00.000Z', p95: 100, tags: { model: 'a' } },
        { timestamp: NOW.toISOString(), p95: 900, tags: { model: 'b' } },
      ],
    };
    expect(reduceMetricResult(entry, result)).toEqual({ value: null, status: 'MULTI_DIMENSION' });
    expect(toMetricView(entry, result)).toMatchObject({
      current: null,
      points: [],
      deltaPct: null,
      requiresDimensionSelection: true,
      classification: { dataState: 'FRESH', thresholdState: 'UNKNOWN', includeInHealth: false },
    });

    const oneModel = result.points.map(point => ({ ...point, tags: { model: 'a' } }));
    expect(toMetricView(entry, { ...result, points: oneModel })).toMatchObject({
      current: 900,
      points: [{ value: 100 }, { value: 900 }],
      deltaPct: 800,
      requiresDimensionSelection: false,
    });
  });

  test('keeps weighted timer mean and trend when staggered buckets have comparable values', () => {
    const entry = { ...availableEntry, instrument: 'TIMER', semanticType: 'DURATION', displayUnit: 'ms', aggregation: 'P50/P95' };
    const result = {
      status: 'FRESH',
      thresholdStatus: 'OK',
      points: [
        { timestamp: '2026-08-30T02:55:00.000Z', value: 100, count: 1, sum: 100, tags: { model: 'a' } },
        { timestamp: NOW.toISOString(), value: 900, count: 3, sum: 2700, tags: { model: 'b' } },
      ],
    };
    expect(toMetricView(entry, result)).toMatchObject({
      current: 700,
      points: [{ value: 100 }, { value: 900 }],
      deltaPct: 800,
      requiresDimensionSelection: false,
      classification: { dataState: 'FRESH', thresholdState: 'OK', includeInHealth: true },
    });
  });

test('sums compatible counter dimensions into one card value', () => {
    const view = toMetricView({ ...availableEntry, instrument: 'COUNTER', semanticType: 'COUNT', displayUnit: '次' }, {
      status: 'FRESH',
      thresholdStatus: 'UNKNOWN',
      points: [
        { timestamp: NOW.toISOString(), value: 2, tags: { channel: 'app' } },
        { timestamp: NOW.toISOString(), value: 3, tags: { channel: 'web' } },
      ],
    });

    expect(view.current).toBe(5);
  expect(view.requiresDimensionSelection).toBe(false);
});

test('monitor current for a counter represents the selected range, not the last bucket', () => {
  const view = toMetricView(
    { ...availableEntry, instrument: 'COUNTER', semanticType: 'COUNT', displayUnit: '次' },
    {
      status: 'FRESH',
      thresholdStatus: 'UNKNOWN',
      points: [
        { timestamp: '2026-08-30T02:50:00.000Z', value: 4, tags: {} },
        { timestamp: '2026-08-30T02:55:00.000Z', value: 6, tags: {} },
        { timestamp: '2026-08-30T03:00:00.000Z', value: 2, tags: {} },
      ],
    },
  );
  expect(view.current).toBe(12);
  expect(view.points.at(-1).value).toBe(2);
});

  test('treats empty histogram buckets (null value/p95/p50, count=0, sum=0) as no sample', () => {
    const emptyBucket = {
      timestamp: '2026-09-02T12:14:54.805Z',
      value: null,
      p50: null,
      p95: null,
      p99: null,
      count: 0.0,
      sum: 0.0,
      tags: { result: 'completed' },
    };

    expect(pointValue(emptyBucket)).toBeNull();
  });

  test('rounds COUNT increase artifacts to whole times', () => {
    const view = toMetricView(
      {
        metricId: 'AGT-001',
        status: 'AVAILABLE',
        semanticType: 'COUNT',
        instrument: 'COUNTER',
        displayUnit: '次',
      },
      {
        status: 'FRESH',
        thresholdStatus: 'UNKNOWN',
        points: [
          { timestamp: '2026-09-03T09:17:04.000Z', value: 1.0526315789473684, tags: {} },
        ],
      },
    );

    expect(view.current).toBe(1);
    expect(view.digits).toBe(0);
    expect(formatChartNumber(view.current, view.digits)).toBe('1');
  });

  test('treats 人/次/个 gauges as whole numbers even when semantic type is not COUNT', () => {
    const view = toMetricView(
      {
        metricId: 'RUN-017',
        status: 'AVAILABLE',
        semanticType: 'GAUGE',
        instrument: 'GAUGE',
        displayUnit: '个',
      },
      {
        status: 'FRESH',
        thresholdStatus: 'UNKNOWN',
        points: [{ timestamp: NOW.toISOString(), value: 1.72, tags: {} }],
      },
    );
    expect(view.digits).toBe(0);
    expect(view.current).toBe(2);
    expect(formatChartNumber(view.current, view.digits)).toBe('2');

    const people = toMetricView(
      {
        metricId: 'USG-001',
        status: 'AVAILABLE',
        semanticType: 'COUNT',
        instrument: 'COUNTER',
        displayUnit: '人',
      },
      {
        status: 'FRESH',
        thresholdStatus: 'UNKNOWN',
        points: [{ timestamp: NOW.toISOString(), value: 3.04, tags: {} }],
      },
    );
    expect(people.digits).toBe(0);
    expect(formatChartNumber(people.current, people.digits)).toBe('3');
  });

  test('keeps rate units such as 次/人 on two decimal places', () => {
    const view = toMetricView(
      {
        metricId: 'USG-016',
        status: 'AVAILABLE',
        semanticType: 'RATIO',
        instrument: 'GAUGE',
        displayUnit: '次/人',
      },
      {
        status: 'FRESH',
        thresholdStatus: 'UNKNOWN',
        points: [{ timestamp: NOW.toISOString(), value: 1.256, tags: {} }],
      },
    );
    expect(view.digits).toBe(2);
    expect(view.current).toBe(1.26);
  });

  test('caps non-count trend values at two decimal places', () => {
    expect(roundChartNumber(4356.591234, 2)).toBe(4356.59);
    expect(formatChartNumber(4356.591234, 8)).toBe('4356.59');
    const view = toMetricView(
      {
        metricId: 'RUN-024',
        status: 'AVAILABLE',
        semanticType: 'DERIVED',
        instrument: 'DERIVED',
        displayUnit: 'Token/轮',
      },
      {
        status: 'FRESH',
        thresholdStatus: 'UNKNOWN',
        points: [{ timestamp: NOW.toISOString(), value: 4356.591234, tags: {} }],
      },
    );
    expect(view.current).toBe(4356.59);
    expect(view.digits).toBe(2);
  });

  test('uses the selected-range weighted timer value when trailing buckets are empty', () => {
    const view = toMetricView(
      { ...availableEntry, instrument: 'TIMER', displayUnit: '毫秒' },
      {
        status: 'FRESH',
        thresholdStatus: 'UNKNOWN',
        points: [
          { timestamp: '2026-09-02T12:04:54.805Z', value: 5891, count: 1, sum: 5891, tags: {} },
          { timestamp: '2026-09-02T12:09:54.805Z', value: 3601.5, count: 2, sum: 7203, tags: {} },
          { timestamp: '2026-09-02T12:14:54.805Z', value: null, p50: null, p95: null, p99: null, count: 0.0, sum: 0.0, tags: {} },
          { timestamp: '2026-09-02T12:19:54.805Z', value: null, p50: null, p95: null, p99: null, count: 0.0, sum: 0.0, tags: {} },
        ],
      },
    );

    expect(view.points.map((point) => point.timestamp)).toEqual([
      '2026-09-02T12:04:54.805Z',
      '2026-09-02T12:09:54.805Z',
    ]);
    expect(view.current).toBe(4364.67);
    expect(view.deltaPct).not.toBe(-100);
  });

  // ★ 0919 全景审核 PANO-1/PANO-2 回归守卫（设计 39 §8 I-74）。
  test('compares bucket against bucket for in-window trend, not range total against first bucket', () => {
    const view = toMetricView(
      {
        metricId: 'USG-005',
        status: 'AVAILABLE',
        semanticType: 'COUNT',
        instrument: 'COUNTER',
        displayUnit: '次',
      },
      {
        status: 'FRESH',
        thresholdStatus: 'UNKNOWN',
        points: [
          { timestamp: '2026-09-02T12:00:00.000Z', value: 100, tags: {} },
          { timestamp: '2026-09-02T12:05:00.000Z', value: 200, tags: {} },
          { timestamp: '2026-09-02T12:10:00.000Z', value: 300, tags: {} },
        ],
      },
    );
    // 窗口合计（current）仍是求和 600，但「窗内趋势」必须取末桶 vs 首个非零桶：
    // 旧实现 (600-100)/100 = +500%，把 24h 总量与 5m 桶比，环比虚高数倍。
    expect(view.current).toBe(600);
    expect(view.deltaPct).toBeCloseTo(200, 6);
    // PANO-2：窗口聚合值不得再统一叫「当前值」，求和口径必须标「窗口合计」。
    expect(view.valueLabel).toBe('窗口合计');
  });

  test('labels the window aggregate by its aggregation kind', () => {
    const latest = {
      metricId: 'RUN-021',
      status: 'AVAILABLE',
      semanticType: 'GAUGE',
      instrument: 'GAUGE',
      displayUnit: '个',
    };
    const result = {
      status: 'FRESH',
      thresholdStatus: 'UNKNOWN',
      points: [{ timestamp: NOW.toISOString(), value: 1.5, tags: {} }],
    };
    expect(toMetricView(latest, result).valueLabel).toBe('当前值');
    expect(toMetricView(
      { ...latest, aggregation: '窗口峰值 max' },
      result,
    ).valueLabel).toBe('窗口峰值');
    expect(toMetricView(
      { ...latest, semanticType: 'DISTINCT_COUNT' },
      result,
    ).valueLabel).toBe('窗口去重数');
  });

  test('labels BUS-017 as a ratio even when it uses deduplicated exposure counts', () => {
    const entry = {
      metricId: 'BUS-017',
      status: 'AVAILABLE',
      semanticType: 'RATIO',
      instrument: 'DERIVED',
      unit: '1',
      displayUnit: '%',
      aggregation: 'Distinct Exposure Ratio',
    };
    const result = {
      status: 'FRESH',
      points: [{ timestamp: NOW.toISOString(), value: 0.25 }],
    };

    expect(toMetricView(entry, result)).toMatchObject({ current: 25, unit: '%', valueLabel: '当前值' });
  });

  test('keeps stale data in its own bucket instead of merging into empty', () => {
    // PANO-6：后端把 STALE 与 NO_DATA 分开下发，前端分桶统计也不得合并
    //（「查产出链路」与「查是否无活动」是两种运维动作，见设计 §4.2）。
    expect(dataBucketFor('STALE')).toBe('STALE');
    expect(dataBucketFor('NO_DATA')).toBe('EMPTY');
    expect(dataBucketFor('FRESH')).toBe('FRESH');
    expect(dataBucketFor('WAITING_SOURCE')).toBe('WAITING');
    expect(dataBucketFor('UNAVAILABLE')).toBe('UNAVAILABLE');
  });
});

describe('display plan tiers', () => {
  const plainEntry = (metricId, { dimension = 'D1', implementationPriority = 'STANDARD' } = {}) => ({
    metricId,
    dimension,
    implementationPriority,
    displayTier: 'NONE',
  });
  const d7Entry = (metricId, displayTier) => ({
    metricId,
    dimension: 'D7',
    implementationPriority: 'STANDARD',
    displayTier,
  });

  test('production view hides LOW entries outside D7', () => {
    const plan = buildDisplayPlan(
      [plainEntry('USG-002'), plainEntry('USG-014', { implementationPriority: 'LOW' })],
      'production',
    );
    expect(plan.visible.map((entry) => entry.metricId)).toEqual(['USG-002']);
    expect(plan.governanceDrawer).toEqual([]);
  });

  test('production view applies the D7 8/3/4/1 tiers', () => {
    const entries = [
      d7Entry('GOV-001', 'TOP_KPI'),
      d7Entry('GOV-002', 'TOP_KPI'),
      d7Entry('GOV-009', 'RISK_CHILD'),
      d7Entry('GOV-004', 'GOVERNANCE_DRAWER'),
      d7Entry('GOV-003', 'GOVERNANCE_DRAWER'),
      d7Entry('GOV-015', 'DERIVED_HIDDEN'),
    ];
    const plan = buildDisplayPlan(entries, 'production');
    expect(plan.visible.map((entry) => entry.metricId))
      .toEqual(['GOV-001', 'GOV-002', 'GOV-009']);
    expect(plan.governanceDrawer.map((entry) => entry.metricId))
      .toEqual(['GOV-004', 'GOV-003']);
  });

  test('full view exposes LOW and derived hidden while grouping governance drawer', () => {
    const entries = [
      plainEntry('USG-002'),
      plainEntry('USG-014', { implementationPriority: 'LOW' }),
      d7Entry('GOV-001', 'TOP_KPI'),
      d7Entry('GOV-004', 'GOVERNANCE_DRAWER'),
      d7Entry('GOV-015', 'DERIVED_HIDDEN'),
    ];
    const plan = buildDisplayPlan(entries, 'full');
    expect(plan.visible.map((entry) => entry.metricId))
      .toEqual(['USG-002', 'USG-014', 'GOV-001', 'GOV-015']);
    expect(plan.governanceDrawer.map((entry) => entry.metricId)).toEqual(['GOV-004']);
  });

  test('unknown D7 display tier fails instead of silently disappearing', () => {
    expect(() => buildDisplayPlan([d7Entry('GOV-X', 'NONE')], 'production')).toThrow(/GOV-X/);
    expect(() => buildDisplayPlan([d7Entry('GOV-Y', 'SURPRISE')], 'full')).toThrow(/GOV-Y/);
  });

  test('never mutates the catalog entries', () => {
    const entries = Object.freeze([
      Object.freeze(plainEntry('USG-002')),
      Object.freeze(d7Entry('GOV-004', 'GOVERNANCE_DRAWER')),
    ]);
    expect(() => buildDisplayPlan(entries, 'production')).not.toThrow();
  });

  test('rejects an unknown view mode', () => {
    expect(() => buildDisplayPlan([plainEntry('USG-002')], 'surprise')).toThrow(/view mode/i);
  });

  test('display-config hidden ids are removed from visible and drawer lists', () => {
    const plan = buildDisplayPlan(
      [plainEntry('USG-002'), d7Entry('GOV-004', 'GOVERNANCE_DRAWER')],
      'production',
    );
    const hidden = applyMonitorHidden(plan, ['USG-002', 'GOV-004']);
    expect(hidden.visible).toEqual([]);
    expect(hidden.governanceDrawer).toEqual([]);
  });
});

test.each(['USG-006', 'USG-014', 'USG-015', 'USG-016', 'USG-017', 'BUS-003', 'BUS-008', 'QLT-027'])(
  'uses the final business-event period observation for %s', (metricId) => {
    const entry = { metricId, semanticType: 'RATIO', aggregation: 'Ratio', displayUnit: '%' };
    const result = { status: 'FRESH', source: 'business-event', points: [
      { timestamp: '2026-12-24T14:20:00Z', value: 5 / 40, count: 40 },
      { timestamp: '2026-12-24T14:15:00Z', value: 3 / 14, count: 14 },
    ] };
    expect(toMetricView(entry, result)).toMatchObject({ current: 12.5, valueLabel: '当前值' });
    result.points.push({ timestamp: '2026-12-24T14:15:00Z', value: 0.5, count: 2, systemKey: 'b' });
    expect(reduceMetricResult(entry, result).value).toBeCloseTo(6 / 42, 12);
  },
);
