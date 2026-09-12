import { expect, test } from 'vitest';
import { primarySparkSeries, sparkDisplaySeries, windowChangePct } from '../dashboardSpark';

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
