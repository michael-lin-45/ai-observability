import { describe, expect, test } from 'vitest';
import { applyMonitorHidden, buildDisplayPlan } from '../../metric-monitor/metricMonitorModel';
import { collectDashboardMetricIds } from '../evaluateDashboard';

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

test('monitor hidden filter is independent from cockpit ids', () => {
  const plan = buildDisplayPlan([
    { metricId: 'BUS-007', dimension: 'D6', implementationPriority: 'STANDARD', displayTier: 'NONE' },
    { metricId: 'QLT-003', dimension: 'D5', implementationPriority: 'STANDARD', displayTier: 'NONE' },
  ], 'production');
  const hidden = applyMonitorHidden(plan, ['QLT-003']);
  expect(hidden.visible.map((e) => e.metricId)).toEqual(['BUS-007']);
});
