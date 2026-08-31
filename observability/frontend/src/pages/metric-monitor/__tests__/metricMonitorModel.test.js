import { describe, expect, test } from 'vitest';
import {
  classifyMetric,
  rangeToQuery,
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
  expect(rangeToQuery('24h', NOW)).toEqual({
    from: '2026-08-29T03:00:00.000Z',
    to: '2026-08-30T03:00:00.000Z',
    step: '5m',
  });
  expect(() => rangeToQuery('7d', NOW)).toThrow(/range/i);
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
});
