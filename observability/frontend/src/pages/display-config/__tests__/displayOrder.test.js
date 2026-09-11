import { describe, expect, test } from 'vitest';
import {
  applyMonitorOrder,
  buildOrderedMonitorTree,
  moduleKey,
  moveItem,
  moveMonitorMetric,
  moveMonitorModule,
} from '../displayOrder';

const CATALOG = [
  { metricId: 'USG-001', dimension: 'D1', dimensionName: '使用', subDimension: '访问', displayName: '访问用户' },
  { metricId: 'USG-002', dimension: 'D1', dimensionName: '使用', subDimension: '访问', displayName: '页面访问' },
  { metricId: 'USG-003', dimension: 'D1', dimensionName: '使用', subDimension: '访问', displayName: '提问次数' },
  { metricId: 'USG-009', dimension: 'D1', dimensionName: '使用', subDimension: '留存', displayName: '七日留存' },
  { metricId: 'RUN-004', dimension: 'D2', dimensionName: '运行', subDimension: '模型', displayName: '首 Token' },
  { metricId: 'RUN-017', dimension: 'D2', dimensionName: '运行', subDimension: '', displayName: '并发数' },
];

describe('moveItem', () => {
  test('moves one item without mutating the source array', () => {
    const source = ['a', 'b', 'c'];

    expect(moveItem(source, 1, -1)).toEqual(['b', 'a', 'c']);
    expect(moveItem(source, 1, 1)).toEqual(['a', 'c', 'b']);
    expect(source).toEqual(['a', 'b', 'c']);
  });

  test('keeps the same array when a move crosses a boundary', () => {
    const source = ['a', 'b'];

    expect(moveItem(source, 0, -1)).toBe(source);
    expect(moveItem(source, 1, 1)).toBe(source);
  });
});

describe('monitor hierarchy ordering', () => {
  test('uses configured module and metric order while appending new catalog entries', () => {
    const monitor = {
      hiddenMetricIds: [],
      moduleOrderByDimension: { D1: ['留存', '已删除模块'] },
      metricOrderByModule: {
        'D1::访问': ['USG-002', 'OLD-001'],
      },
    };

    const tree = buildOrderedMonitorTree(CATALOG, monitor);

    expect(tree.map((dim) => dim.key)).toEqual(['D1', 'D2']);
    expect(tree[0].subs.map((sub) => sub.name)).toEqual(['留存', '访问']);
    expect(tree[0].subs[1].metrics.map((metric) => metric.metricId))
      .toEqual(['USG-002', 'USG-001', 'USG-003']);
    expect(tree[1].subs.map((sub) => sub.name)).toEqual(['模型', '未分组']);
  });

  test('keeps full-catalog order when the working tree is filtered', () => {
    const monitor = {
      moduleOrderByDimension: { D1: ['留存', '访问'] },
      metricOrderByModule: { 'D1::访问': ['USG-003', 'USG-001', 'USG-002'] },
    };
    const working = CATALOG.filter((metric) => ['USG-001', 'USG-003'].includes(metric.metricId));

    const tree = buildOrderedMonitorTree(working, monitor, CATALOG);

    expect(tree[0].subs[0].metrics.map((metric) => metric.metricId))
      .toEqual(['USG-003', 'USG-001']);
  });

  test('moves modules only inside their first-level dimension', () => {
    const monitor = {
      moduleOrderByDimension: { D2: ['模型', '未分组'] },
      metricOrderByModule: {},
    };

    const next = moveMonitorModule(monitor, CATALOG, 'D1', '留存', -1);

    expect(next.moduleOrderByDimension).toEqual({
      D1: ['留存', '访问'],
      D2: ['模型', '未分组'],
    });
  });

  test('moves metrics only inside their compound module', () => {
    const monitor = { moduleOrderByDimension: {}, metricOrderByModule: {} };

    const next = moveMonitorMetric(monitor, CATALOG, 'USG-002', -1);

    expect(moduleKey('D1', '访问')).toBe('D1::访问');
    expect(next.metricOrderByModule).toEqual({
      'D1::访问': ['USG-002', 'USG-001', 'USG-003'],
    });
  });

  test('keeps fixed dimension order and applies custom order to monitor entries', () => {
    const monitor = {
      moduleOrderByDimension: { D1: ['留存', '访问'] },
      metricOrderByModule: { 'D1::访问': ['USG-003', 'USG-001', 'USG-002'] },
    };
    const scrambled = [CATALOG[4], CATALOG[1], CATALOG[3], CATALOG[0], CATALOG[2]];

    expect(applyMonitorOrder(scrambled, monitor, CATALOG).map((metric) => metric.metricId))
      .toEqual(['USG-009', 'USG-003', 'USG-001', 'USG-002', 'RUN-004']);
  });
});
