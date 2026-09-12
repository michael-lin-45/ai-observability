import { expect, test } from 'vitest';
import { buildDiagnosisInsight } from '../diagnosisInsight';

const CATALOG = [
  {
    metricId: 'RUN-003', displayName: '首个可见内容耗时', displayUnit: '毫秒', unit: 'ms',
    targetStatus: 'ACTIVE', warningThreshold: '800', riskThreshold: '1500', direction: '↓越低越好',
  },
  {
    metricId: 'QLT-011', displayName: '无有效检索结果占比', displayUnit: '%', semanticType: 'RATIO',
    targetStatus: 'ACTIVE', warningThreshold: '5%', riskThreshold: '8%', direction: '↓越低越好',
  },
  {
    metricId: 'USG-001', displayName: '智能体访问用户数 UV', displayUnit: '人',
    targetStatus: 'WAITING_SOURCE', warningThreshold: '', riskThreshold: '',
  },
  {
    metricId: 'REL-005', displayName: '服务异常报错率', displayUnit: '%', semanticType: 'RATIO',
    targetStatus: 'ACTIVE', warningThreshold: '1%', riskThreshold: '2%', direction: '↓越低越好',
  },
];

const CONFIG = {
  dashboard: {
    zones: [
      {
        id: 'diagnosis', kind: 'diagnosis', name: '诊断摘要',
        cards: [{ id: 'diag-perf', title: '性能瓶颈', primary: { expr: 'P95(RUN-003)' } }],
      },
      {
        id: 'A', kind: 'kpi', name: '系统健康',
        cards: [
          { id: 'a-uv', title: '访问用户量', primary: { expr: 'USG-001' }, secondary: [] },
          { id: 'a-health', title: '运行健康', primary: { expr: 'REL-005' }, secondary: [] },
        ],
      },
      {
        id: 'B', kind: 'kpi', name: 'AI 性能',
        cards: [{
          id: 'b-first',
          title: '首个可见内容',
          primary: { expr: 'P95(RUN-003)', label: 'P95' },
          secondary: [],
        }],
      },
      {
        id: 'C', kind: 'kpi', name: '语义质量',
        cards: [{ id: 'c-empty', title: '检索空结果', primary: { expr: 'QLT-011' }, secondary: [] }],
      },
    ],
  },
};

test('gray bar when cockpit metrics have no active SLO pair', () => {
  const insight = buildDiagnosisInsight({
    config: {
      dashboard: {
        zones: [{
          id: 'A', kind: 'kpi', name: '系统健康',
          cards: [{ id: 'a-uv', title: '访问用户量', primary: { expr: 'USG-001' }, secondary: [] }],
        }],
      },
    },
    samples: { 'USG-001': { value: 12, status: 'FRESH' } },
    catalogEntries: CATALOG,
  });
  expect(insight.state).toBe('unjudgable');
  expect(insight.headline).toMatch(/暂不可判定/);
  expect(insight.rows).toEqual([]);
});

test('green bar when every judged cockpit metric is ok', () => {
  const insight = buildDiagnosisInsight({
    config: CONFIG,
    samples: {
      'USG-001': { value: 12, status: 'FRESH' },
      'REL-005': { value: 0.002, status: 'FRESH' },
      'RUN-003': { value: 400, p95: 500, status: 'FRESH' },
      'QLT-011': { value: 0.01, status: 'FRESH' },
    },
    catalogEntries: CATALOG,
  });
  expect(insight.state).toBe('ok');
  expect(insight.headline).toMatch(/未发现超阈值/);
});

test('lists current A-E breaches only, risk first, max five rows', () => {
  const insight = buildDiagnosisInsight({
    config: CONFIG,
    samples: {
      'USG-001': { value: 12, status: 'FRESH' },
      'REL-005': { value: 0.03, status: 'FRESH' },
      'RUN-003': { value: 400, p95: 1600, status: 'FRESH' },
      'QLT-011': { value: 0.061, status: 'FRESH' },
    },
    catalogEntries: CATALOG,
  });
  expect(insight.state).toBe('breach');
  expect(insight.severity).toBe('RISK');
  expect(insight.rows.map((row) => row.metricId)).toEqual(['REL-005', 'RUN-003', 'QLT-011']);
  expect(insight.rows[1].label).toBe('首个可见内容');
  expect(insight.headline).not.toMatch(/理财咨询/);
  expect(insight.rows.some((row) => row.metricId === 'USG-001')).toBe(false);
});
