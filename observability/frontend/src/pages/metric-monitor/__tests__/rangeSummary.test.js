import { expect, test } from 'vitest';
import { readRangeSummary } from '../rangeSummary';

const expected = { from: '2026-11-06T17:05:00Z', to: '2026-11-07T17:35:00Z', systemKey: 'mobile-bank-jiuwen-java' };
export const sample = { schemaVersion: 1, state: 'AVAILABLE', reason: 'RECEIVED_INTERVALS', ...expected, value: 2236.493775, count: 4, sum: 8945.9751, sourceUpdatedAt: '2026-11-07T17:05:23Z', freshnessSeconds: 1797, dataStatus: 'STALE', source: 'sql-range-summary-v1', unit: 'ms', aggregation: 'RANGE_MEAN_OVER_RECEIVED_SAMPLES', satisfiesCatalogAggregation: false, label: '整范围可复算样本数' };
test('valid versioned ms summary preserves received count and stale clock', () => { expect(readRangeSummary(sample, expected)).toEqual(sample); });
test('missing extension and disabled extension have distinct diagnoses', () => {
  expect(readRangeSummary(undefined, expected).state).toBe('NOT_PROVIDED');
  expect(readRangeSummary({ ...sample, state: 'NOT_ENABLED', reason: 'NOT_ENABLED', value: null, count: null, sum: null, sourceUpdatedAt: null, freshnessSeconds: -1, dataStatus: null }, expected).state).toBe('NOT_ENABLED');
});
test('unknown version and invalid shape are separate refusals', () => { expect(readRangeSummary({ ...sample, schemaVersion: 2 }, expected).state).toBe('UNSUPPORTED_VERSION');expect(readRangeSummary({ ...sample, future: 'x' }, expected).state).toBe('INVALID_EXTENSION'); });
test.each([{ unit: 's' }, { unit: null }, { aggregation: 'P95' }, { satisfiesCatalogAggregation: true }, { count: .5 }, { count: 2 ** 53 }, { sum: NaN }, { value: 1 }, { dataStatus: 'NO_DATA' }, { reason: 'invented' }])('rejects invalid unit or numeric/semantic contract %j', change => { expect(readRangeSummary({ ...sample, ...change }, expected).state).toBe('INVALID_EXTENSION'); });
test('foreign systems and ranges cannot borrow a summary', () => { expect(readRangeSummary(sample, { ...expected, systemKey: null }).state).toBe('INVALID_EXTENSION');expect(readRangeSummary(sample, { ...expected, to: '2026-11-07T17:40:00Z' }).state).toBe('INVALID_EXTENSION'); });
test('valid no-data and genuine zero remain distinct', () => {
  const s = { ...sample, value: null, count: 0, sum: 0, state: 'NO_DATA', reason: 'ZERO_SAMPLES' };
  expect(readRangeSummary(s, expected).value).toBeNull();expect(readRangeSummary({ ...sample, value: 0, sum: 0 }, expected).value).toBe(0);
});
