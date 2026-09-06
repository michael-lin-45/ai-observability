import { describe, expect, test } from 'vitest';
import { applyMonitorHidden, buildDisplayPlan } from '../../metric-monitor/metricMonitorModel';
import { collectDashboardMetricIds, buildSamples } from '../evaluateDashboard';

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
  expect(ids).toEqual(['BUS-007']);
});

test('buildSamples does not require realtime and skips empty batch', () => {
  const samples = buildSamples({
    'AGT-001': { status: 'FRESH', points: [{ value: 3 }] },
    'USG-009': { status: 'WAITING_SOURCE', points: [] },
  }, null);
  expect(samples['AGT-001'].value).toBe(3);
  expect(samples['USG-009']).toBeUndefined();
  expect(samples['COCKPIT.BUSINESS_COMPLETION']).toBeUndefined();
});

test('monitor hidden filter is independent from cockpit ids', () => {
  const plan = buildDisplayPlan([
    { metricId: 'BUS-007', dimension: 'D6', implementationPriority: 'STANDARD', displayTier: 'NONE' },
    { metricId: 'QLT-003', dimension: 'D5', implementationPriority: 'STANDARD', displayTier: 'NONE' },
  ], 'production');
  const hidden = applyMonitorHidden(plan, ['QLT-003']);
  expect(hidden.visible.map((e) => e.metricId)).toEqual(['BUS-007']);
});
