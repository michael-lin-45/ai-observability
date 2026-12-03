import { expect, test } from 'vitest';
import { formatDeltaSemantic, toMetricView } from '../metricMonitorModel';
import retained from '../../__tests__/fixtures/run005-d39.json';

const entry = {
  metricId: 'RUN-005', status: 'AVAILABLE', semanticType: 'DURATION',
  instrument: 'TIMER', unit: 'ms', displayUnit: 'ms',
};

test('one retained STALE bucket has no independent trend baseline', () => {
  const view = toMetricView(entry, retained.data['RUN-005']);
  expect(view.points).toHaveLength(1);
  expect(view.current).toBe(1.9);
  expect(view.classification.dataState).toBe('STALE');
  expect(view.classification.thresholdState).toBe('UNKNOWN');
  expect(view.deltaPct).toBeNull();
  expect(formatDeltaSemantic(view.deltaPct, view.direction).text).toBe('无前值');
});

test.each([
  ['percentage calculation', [0.1, 1e306]],
  ['bucket rounding', [1, 1e308]],
])('overflow in %s leaves finite buckets and FRESH data intact', (_label, values) => {
  const result = structuredClone(retained.data['RUN-005']);
  result.status = 'FRESH';
  result.points = values.map((value, index) => ({
    ...result.points[0], timestamp: new Date(Date.UTC(2026, 10, 7, 6, index * 5)).toISOString(),
    value, count: 1, sum: value,
  }));

  const view = toMetricView(entry, result);

  expect(view.points.map(point => point.value)).toEqual(values);
  expect(Number.isFinite(view.current)).toBe(true);
  expect(view.classification.dataState).toBe('FRESH');
  expect(view.deltaPct).toBeNull();
  expect(formatDeltaSemantic(view.deltaPct, view.direction).text).toBe('无前值');
});

test.each([
  ['one zero', [0], null],
  ['two genuine equal buckets', [2, 2], 0],
  ['a genuine fall to zero', [2, 0], -100],
  ['only zero baselines', [0, 0], null],
  ['leading zero then sole nonzero bucket', [0, 2], null],
  ['first nonzero precedes latest', [0, 2, 4], 100],
  ['no observations', [], null],
])('%s keeps the existing bucket comparison contract', (_label, values, expected) => {
  const result = structuredClone(retained.data['RUN-005']);
  result.points = values.map((value, index) => ({
    ...result.points[0], timestamp: new Date(Date.UTC(2026, 10, 7, 6, index * 5)).toISOString(),
    value, sum: value * 2,
  }));
  const view = toMetricView(entry, result);
  expect(view.points).toHaveLength(values.length);
  expect(view.deltaPct).toBe(expected);
});
