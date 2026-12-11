import { expect, test } from 'vitest';
import { metricEvidenceWindow } from './metricDisplayWindow';

const from = '2026-12-02T14:35:00Z';

test.each(['2026-12-02T14:40:00Z', '2026-12-02T14:45:00Z', '2026-12-03T14:35:00Z'])(
  'preserves a bounded, aligned evidence range ending %s',
  (to) => {
    expect(metricEvidenceWindow({ from, to, step: '5m' })).toEqual({
      from: new Date(from).toISOString(), to: new Date(to).toISOString(), step: '5m',
    });
  },
);

test.each([
  [from, '5m'],
  ['2026-12-02T14:30:00Z', '5m'],
  ['2026-12-02T14:46:00Z', '5m'],
  ['2027-03-04T14:35:00Z', '5m'],
  ['2026-12-02T14:45:00Z', '1m'],
  ['invalid', '5m'],
])('rejects invalid or unsupported evidence ending %s at %s', (to, step) => {
  expect(metricEvidenceWindow({ from, to, step })).toBeNull();
});
