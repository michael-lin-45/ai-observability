import { describe, expect, test } from 'vitest';
import { applyMonitorHidden, buildDisplayPlan } from '../../metric-monitor/metricMonitorModel';
import { collectDashboardMetricIds, buildSamples, evaluateCard } from '../evaluateDashboard';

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

test('diagnosis depth card collects two secondary metric ids', () => {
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
  expect(ids).toEqual(['USG-003', 'USG-017', 'BUS-001']);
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
  expect(evaluated.secondary).toEqual([{ label: '周期总量', value: 120 }]);
});

test('monitor hidden filter is independent from cockpit ids', () => {
  const plan = buildDisplayPlan([
    { metricId: 'BUS-007', dimension: 'D6', implementationPriority: 'STANDARD', displayTier: 'NONE' },
    { metricId: 'QLT-003', dimension: 'D5', implementationPriority: 'STANDARD', displayTier: 'NONE' },
  ], 'production');
  const hidden = applyMonitorHidden(plan, ['QLT-003']);
  expect(hidden.visible.map((e) => e.metricId)).toEqual(['BUS-007']);
});
