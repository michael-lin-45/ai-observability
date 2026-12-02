import { describe, expect, test } from 'vitest';
import {
  LIVE_STATUSES,
  WAITING_PREFIX,
  filterMonitorMetrics,
  applyMonitorBulk,
} from '../monitorVisibility';

const CATALOG = [
  { metricId: 'USG-001', displayName: 'UV', dimension: 'D1', subDimension: '访问', status: 'AVAILABLE' },
  { metricId: 'USG-007', displayName: '渗透率', dimension: 'D1', subDimension: '访问', status: 'WAITING_EXTERNAL' },
  { metricId: 'QLT-003', displayName: '意图准确率', dimension: 'D5', subDimension: '意图', status: 'WAITING_EVALUATION' },
  { metricId: 'RUN-024', displayName: '某源', dimension: 'D2', subDimension: '容量', status: 'WAITING_SOURCE' },
  { metricId: 'BUS-001', displayName: '转人工', dimension: 'D6', subDimension: '转人工', status: 'AVAILABLE' },
  { metricId: 'REL-X', displayName: '代理', dimension: 'D4', subDimension: '模型', status: 'PROXY' },
];

describe('filterMonitorMetrics', () => {
  test('dimension and live-status pills narrow the working set', () => {
    const d1 = filterMonitorMetrics(CATALOG, { dimensions: ['D1'] });
    expect(d1.map((m) => m.metricId)).toEqual(['USG-001', 'USG-007']);

    const live = filterMonitorMetrics(CATALOG, { statuses: ['live'] });
    expect(live.map((m) => m.metricId)).toEqual(['USG-001', 'BUS-001', 'REL-X']);

    const evalOnly = filterMonitorMetrics(CATALOG, { statuses: ['WAITING_EVALUATION'] });
    expect(evalOnly.map((m) => m.metricId)).toEqual(['QLT-003']);
  });

  test('matches either selected value within each facet and intersects facets', () => {
    const rows = filterMonitorMetrics(CATALOG, {
      dimensions: ['D1', 'D2'], statuses: ['WAITING_SOURCE', 'WAITING_EXTERNAL'],
    });
    expect(rows.map((metric) => metric.metricId)).toEqual(['USG-007', 'RUN-024']);
  });

  test('search matches id and name', () => {
    const hit = filterMonitorMetrics(CATALOG, { q: '转人' });
    expect(hit.map((m) => m.metricId)).toEqual(['BUS-001']);
  });
});

describe('applyMonitorBulk', () => {
  test('show/hide acts on the current page-view ids only', () => {
    const filtered = filterMonitorMetrics(CATALOG, { dimensions: ['D1'] });
    const shown = applyMonitorBulk(['USG-007', 'QLT-003'], filtered, 'show');
    expect(shown).toEqual(['QLT-003']);

    const hidden = applyMonitorBulk([], filtered, 'hide');
    expect(hidden.sort()).toEqual(['USG-001', 'USG-007']);
  });

  test('hide-wait after hide-all restores non-waiting rows in the current view', () => {
    const filtered = filterMonitorMetrics(CATALOG);
    const allHidden = applyMonitorBulk([], filtered, 'hide');
    expect(allHidden.sort()).toEqual(['BUS-001', 'QLT-003', 'REL-X', 'RUN-024', 'USG-001', 'USG-007']);

    const next = applyMonitorBulk(allHidden, filtered, 'hide-wait');
    expect(next.sort()).toEqual(['QLT-003', 'RUN-024']);
    expect(next).not.toContain('USG-001');
    expect(next).not.toContain('USG-007');
    expect(LIVE_STATUSES.has('PROXY')).toBe(true);
    expect(WAITING_PREFIX).toBe('WAITING_');
  });

  test('hide-unavailable after hide-all restores rows that are not external/unavailable', () => {
    const filtered = filterMonitorMetrics(CATALOG);
    const allHidden = applyMonitorBulk([], filtered, 'hide');
    const next = applyMonitorBulk(allHidden, filtered, 'hide-unavailable');
    expect(next).toEqual(['USG-007']);
  });
});
