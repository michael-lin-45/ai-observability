import { describe, expect, test } from 'vitest';
import { applyMonitorHidden, buildDisplayPlan } from '../../metric-monitor/metricMonitorModel';
import { collectDashboardMetricIds, buildSamples, evaluateCard, dashboardCardSourceStatus, resolveDashboardMetricId } from '../evaluateDashboard';

test('cockpit default expressions collect catalog ids and skip cockpit alias', () => {
  const ids = collectDashboardMetricIds({
    dashboard: {
      zones: [{
        id: 'D',
        kind: 'kpi',
        cards: [{
          id: 'd-complete',
          primary: { expr: 'COCKPIT.BUSINESS_COMPLETION' },
          secondary: [{ expr: 'BUS-007' }],
        }],
      }],
    },
  });
  expect(ids).toEqual(['BUS-020', 'BUS-007']);
});

test('hidden cockpit zone is kept in config but skipped from metric collection', () => {
  const ids = collectDashboardMetricIds({
    dashboard: {
      zones: [
        {
          id: 'D',
          kind: 'kpi',
          cards: [{ id: 'd-complete', primary: { expr: 'BUS-007' } }],
        },
        {
          id: 'E',
          kind: 'kpi',
          hidden: true,
          cards: [{ id: 'e-vec', primary: { expr: 'RUN-006' } }],
        },
      ],
    },
  });
  expect(ids).toEqual(['BUS-007']);
});

test('buildSamples does not require realtime and skips empty batch', () => {
  const samples = buildSamples({
    'AGT-001': { status: 'FRESH', points: [{ value: 3 }] },
    'USG-009': { status: 'WAITING_SOURCE', points: [] },
  }, null);
  expect(samples['AGT-001'].value).toBe(3);
  expect(samples['USG-009']).toMatchObject({ value: null, status: 'WAITING_SOURCE' });
  expect(samples['COCKPIT.BUSINESS_COMPLETION']).toBeUndefined();
});

test('dashboard feedback ratios and disjoint session buckets keep their own range semantics', () => {
  // REL-003 is a disjoint bucket ratio; QLT-031 and BUS-021 are selected-period cumulative ratios (Topic 87 P3).
  const samples = buildSamples({
    'QLT-031': { status: 'FRESH', source: 'answer-feedback', points: [
      { timestamp: '2026-12-03T13:05:00Z', value: 1, count: 1 },
      { timestamp: '2026-12-03T13:10:00Z', value: 0.5, count: 2 },
    ] },
    'REL-003': { status: 'FRESH', source: 'disjoint-bucket', points: [
      { timestamp: '2026-12-03T13:05:00Z', value: 1, count: 1 },
      { timestamp: '2026-12-03T13:10:00Z', value: 0.25, count: 4 },
    ] },
  }, null, ['QLT-031', 'REL-003'].map(metricId => ({ metricId, instrument: 'DERIVED', semanticType: 'RATIO' })));

  expect(samples['QLT-031'].value).toBe(0.5);
  expect(samples['REL-003'].value).toBe(0.4);
});

test('maps the business completion cockpit alias to BUS-020 and preserves external wait state', () => {
  const samples = buildSamples({
    'BUS-020': { status: 'WAITING_EXTERNAL', points: [] },
  }, null, [{ metricId: 'BUS-020', instrument: 'DERIVED', semanticType: 'RATIO' }]);

  expect(samples['COCKPIT.BUSINESS_COMPLETION'])
    .toMatchObject({ value: null, status: 'WAITING_EXTERNAL' });
  const evaluated = evaluateCard(
    { primary: { expr: 'COCKPIT.BUSINESS_COMPLETION' }, secondary: [] },
    samples,
    86400,
  );
  expect(evaluated.value).toBeNull();
  expect(evaluated.status).toBe('WAITING_EXTERNAL');
});

test('diagnosis zone is not scanned for cockpit metric ids', () => {
  const ids = collectDashboardMetricIds({
    dashboard: {
      zones: [{
        id: 'diagnosis',
        kind: 'diagnosis',
        cards: [{
          id: 'diag-depth',
          primary: { expr: 'USG-003' },
          secondary: [{ expr: 'USG-017' }, { expr: 'BUS-001' }],
        }],
      }],
    },
  });
  expect(ids).toEqual([]);
});

test('token cost shows RUN-024 per-turn average with RUN-014 period total', () => {
  const samples = buildSamples({
    'RUN-014': { status: 'FRESH', points: [{ value: 120 }] },
    'RUN-024': { status: 'FRESH', points: [{ value: 12 }] },
  }, null, [
    { metricId: 'RUN-014', instrument: 'DERIVED', semanticType: 'DERIVED', displayUnit: 'Token' },
    { metricId: 'RUN-024', instrument: 'DERIVED', semanticType: 'DERIVED', displayUnit: 'Token/轮' },
  ]);
  const evaluated = evaluateCard({
    primary: { expr: 'RUN-024', label: '单轮均耗' },
    secondary: [{ expr: 'RUN-014', label: '周期总量' }],
  }, samples, 300);
  expect(evaluated.value).toBe(12);
  expect(evaluated.secondary).toEqual([{ label: '周期总量', value: 120, status: null }]);
});

test('dashboard samples use the same selected-range semantics as metric panorama', () => {
  const samples = buildSamples({
    'RUN-014': {
      status: 'FRESH',
      points: [
        { timestamp: '2026-08-30T02:50:00.000Z', value: 2 },
        { timestamp: '2026-08-30T02:55:00.000Z', value: 3 },
        { timestamp: '2026-08-30T03:00:00.000Z', value: 0 },
      ],
    },
    'REL-001': {
      status: 'FRESH',
      points: [
        { timestamp: '2026-08-30T02:50:00.000Z', value: 0.2 },
        { timestamp: '2026-08-30T02:55:00.000Z', value: 0.5 },
        { timestamp: '2026-08-30T03:00:00.000Z', value: 0 },
      ],
    },
  }, null, [
    { metricId: 'RUN-014', instrument: 'DERIVED', semanticType: 'DERIVED', aggregation: 'Sum' },
    { metricId: 'REL-001', instrument: 'DERIVED', semanticType: 'RATE', aggregation: 'Max/P95' },
  ]);

  expect(samples['RUN-014']).toMatchObject({ value: 5, status: 'FRESH' });
  expect(samples['REL-001']).toMatchObject({ value: 0.5, status: 'FRESH' });
});

test('empty primary sample is NO_DATA rather than unavailable', () => {
  const samples = buildSamples({
    'REL-005': { status: 'NO_DATA', points: [] },
  }, null, [{ metricId: 'REL-005', instrument: 'DERIVED', semanticType: 'RATIO' }]);
  const evaluated = evaluateCard(
    { primary: { expr: 'REL-005' }, secondary: [] },
    samples,
    300,
  );
  expect(evaluated.value).toBeNull();
  expect(evaluated.status).toBe('NO_DATA');
  expect(dashboardCardSourceStatus({ primary: { expr: 'REL-005' } }, samples, null, 'missing sample: REL-005'))
    .toBe('NO_DATA');
});

test('dashboard resolves alias expressions to the batch metric identity for curves', () => {
  expect(resolveDashboardMetricId('COCKPIT.BUSINESS_COMPLETION')).toBe('BUS-020');
  expect(resolveDashboardMetricId('P95(RUN-003)')).toBe('RUN-003');
  expect(resolveDashboardMetricId('RUN-011 + RUN-012')).toBeNull();
});

test('finite primary value keeps STALE source status instead of claiming realtime', () => {
  const samples = buildSamples({
    'AGT-002': { status: 'STALE', points: [{ timestamp: '2026-09-14T02:00:00Z', value: 0.75 }] },
  }, null, [{ metricId: 'AGT-002', instrument: 'GAUGE', semanticType: 'RATIO' }]);
  const evaluated = evaluateCard(
    { primary: { expr: 'AGT-002' }, secondary: [] },
    samples,
    3600,
  );

  expect(evaluated.value).toBe(0.75);
  expect(evaluated.status).toBe('STALE');
  expect(dashboardCardSourceStatus(
    { primary: { expr: 'AGT-002' } },
    samples,
    evaluated.value,
    null,
  )).toBe('STALE');
});

test('dashboard alias carries the underlying BUS-020 freshness badge', () => {
  const samples = buildSamples({
    'BUS-020': { status: 'STALE', points: [{ timestamp: '2026-09-14T02:00:00Z', value: 0.4 }] },
  }, null, [{ metricId: 'BUS-020', instrument: 'GAUGE', semanticType: 'RATIO' }]);
  const evaluated = evaluateCard(
    { primary: { expr: 'COCKPIT.BUSINESS_COMPLETION' }, secondary: [] },
    samples,
    3600,
  );

  expect(evaluated.value).toBe(0.4);
  expect(evaluated.status).toBe('STALE');
});

test('monitor hidden filter is independent from cockpit ids', () => {
  const plan = buildDisplayPlan([
    { metricId: 'BUS-007', dimension: 'D6', implementationPriority: 'STANDARD', displayTier: 'NONE' },
    { metricId: 'QLT-003', dimension: 'D5', implementationPriority: 'STANDARD', displayTier: 'NONE' },
  ], 'production');
  const hidden = applyMonitorHidden(plan, ['QLT-003']);
  expect(hidden.visible.map((e) => e.metricId)).toEqual(['BUS-007']);
});
