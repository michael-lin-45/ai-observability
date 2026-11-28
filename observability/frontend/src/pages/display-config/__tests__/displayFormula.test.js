import { describe, expect, test } from 'vitest';
import { collectMetricIds, evaluateFormula, lastSample } from '../displayFormula';

describe('displayFormula', () => {
  test('sums catalog ids and reads P95', () => {
    expect(evaluateFormula('RUN-011 + RUN-012', {
      'RUN-011': { value: 10 },
      'RUN-012': { value: 5 },
    }, 10)).toBe(15);
    expect(evaluateFormula('P95(RUN-003)', {
      'RUN-003': { p50: 100, p95: 200, p99: 400 },
    }, 60)).toBe(200);
    expect(collectMetricIds('COCKPIT.BUSINESS_COMPLETION')).toEqual(['COCKPIT.BUSINESS_COMPLETION']);
  });

  test('rejects unknown identifiers', () => {
    expect(() => collectMetricIds('DROP TABLE')).toThrow(/unknown identifier/i);
  });

  test('lastSample maps value onto p95 when histogram fields are absent', () => {
    const sample = lastSample({
      points: [{ timestamp: '2026-09-04T00:00:00Z', value: 180 }],
    });
    expect(sample.value).toBe(180);
    expect(sample.p95).toBe(180);
    expect(evaluateFormula('P95(RUN-003)', { 'RUN-003': sample }, 60)).toBe(180);
  });

  test('unknown percentile function cannot pass save-time collection', () => {
    expect(() => collectMetricIds('UNKNOWN(RUN-003)')).toThrow(/function/);
  });
});
