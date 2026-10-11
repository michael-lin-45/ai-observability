import { expect, test } from 'vitest';
import { buildDiagnosisInsight, collectCockpitScanItems } from '../diagnosisInsight';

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
  {
    metricId: 'USG-002', displayName: '智能体页面访问次数 PV', displayUnit: '次',
    targetStatus: 'WAITING_SOURCE', warningThreshold: '', riskThreshold: '', direction: '↑越高越好',
  },
  {
    metricId: 'REL-016', displayName: '接口总请求量', displayUnit: '次',
    targetStatus: 'UNSET', warningThreshold: '', riskThreshold: '', direction: '仅观察',
  },
  {
    metricId: 'BUS-018', displayName: '业务引导办理次数', displayUnit: '次',
    targetStatus: 'ACTIVE', warningThreshold: '', riskThreshold: '', direction: '仅观察',
  },
  {
    metricId: 'REL-001', displayName: '周期峰值TPS', displayUnit: 'req/s',
    targetStatus: 'ACTIVE', warningThreshold: '', riskThreshold: '', direction: '目标区间',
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

function singleZoneConfig(cards) {
  return {
    dashboard: {
      zones: [{ id: 'A', kind: 'kpi', name: '系统健康', cards }],
    },
  };
}

test.each([0.001, 0.5])('STALE value %s remains historical and never becomes current OK or risk', value => {
  const insight = buildDiagnosisInsight({ config: singleZoneConfig([
    { id: 'old', primary: { expr: 'REL-005' }, secondary: [] },
  ]), samples: { 'REL-005': { value, status: 'STALE' } }, catalogEntries: CATALOG });
  expect(insight.state).toBe('unjudgable');
  expect(insight.rows).toEqual([]);
  expect(insight.reasons).toEqual({ STALE_REFERENCE_ONLY: 1 });
  expect(insight.detail).toContain('仅历史参考');
});

test.each(['STALE', 'UNAVAILABLE', 'NO_DATA', 'WAITING_SOURCE'])('primary %s cannot taint a FRESH secondary judgement', status => {
  const scanned = collectCockpitScanItems(singleZoneConfig([
    { id: 'mixed', primary: { expr: 'REL-005' }, secondary: [{ expr: 'QLT-011' }] },
  ]), { 'REL-005': { value: 0.5, status }, 'QLT-011': { value: 0.5, status: 'FRESH' } },
  new Map(CATALOG.map(entry => [entry.metricId, entry])));
  expect(scanned.find(row => row.metricId === 'REL-005').status).toBe('UNKNOWN');
  expect(scanned.find(row => row.metricId === 'QLT-011').status).toBe('RISK');
});

test('fresh primary cannot make stale secondary a current alert', () => {
  const insight = buildDiagnosisInsight({ config: singleZoneConfig([
    { id: 'mixed', primary: { expr: 'REL-005' }, secondary: [{ expr: 'QLT-011' }] },
  ]), samples: { 'REL-005': { value: 0.001, status: 'FRESH' },
    'QLT-011': { value: 0.5, status: 'STALE' } }, catalogEntries: CATALOG });
  expect(insight.state).toBe('ok');
  expect(insight.rows).toEqual([]);
  expect(insight.headline).not.toContain('运行正常');
  expect(insight.detail).toContain('仅历史参考');
});

test('mixed freshness does not declare an unobserved zone healthy', () => {
  const insight = buildDiagnosisInsight({ config: CONFIG, samples: {
    'REL-005': { value: 0.001, status: 'FRESH' },
    'RUN-003': { value: 1800, p95: 1800, status: 'STALE' },
    'QLT-011': { value: 0.5, status: 'STALE' },
  }, catalogEntries: CATALOG });
  expect(insight.state).toBe('ok');
  expect(insight.headline).toContain('可判定');
  expect(insight.headline).not.toContain('运行正常');
  expect(insight.detail).toContain('2 项仅历史参考');
});

test('gray bar when cockpit metrics have no active SLO pair', () => {
  const insight = buildDiagnosisInsight({
    config: singleZoneConfig([
      { id: 'a-uv', title: '访问用户量', primary: { expr: 'USG-001' }, secondary: [] },
    ]),
    samples: { 'USG-001': { value: 12, status: 'FRESH' } },
    catalogEntries: CATALOG,
  });
  expect(insight.state).toBe('unjudgable');
  expect(insight.headline).toMatch(/暂不可判定/);
  expect(insight.rows).toEqual([]);
  expect(insight.reasons).toEqual({ NO_TARGET: 1 });
  expect(insight.detail).toMatch(/1 项目标基线待定/);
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
  expect(insight.headline).not.toMatch(/A–E|A-E/);
  expect(insight.headline).toMatch(/系统健康、AI 性能、语义质量/);
});

test('lists current breaches only, risk first, max five rows', () => {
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
  expect(insight.rows[1].label).toBe('首个可见内容（P95）');
  expect(insight.headline).not.toMatch(/理财咨询/);
  expect(insight.rows.some((row) => row.metricId === 'USG-001')).toBe(false);
});

test('keeps the window label out of the headline so the header owns it', () => {
  const insight = buildDiagnosisInsight({
    config: singleZoneConfig([
      { id: 'a-uv', title: '访问用户量', primary: { expr: 'USG-001' }, secondary: [] },
    ]),
    samples: { 'USG-001': { value: 12, status: 'FRESH' } },
    catalogEntries: CATALOG,
    windowLabel: '近 6h',
  });
  expect(insight.windowLabel).toBe('近 6h');
  expect(insight.headline).not.toMatch(/近 6h/);
  expect(insight.detail).not.toMatch(/不显示 DEMO 件数/);
});

test('observe-only metrics are unjudgable by design, not pending thresholds', () => {
  const insight = buildDiagnosisInsight({
    config: singleZoneConfig([
      { id: 'a-req', title: '接口总请求量', primary: { expr: 'REL-016' }, secondary: [] },
    ]),
    samples: { 'REL-016': { value: 1200, status: 'FRESH' } },
    catalogEntries: CATALOG,
  });
  expect(insight.state).toBe('unjudgable');
  expect(insight.reasons).toEqual({ OBSERVE_ONLY: 1 });
  expect(insight.detail).toMatch(/观察项/);
  expect(insight.detail).not.toMatch(/补齐后可自动列出/);
});

test('observe-only wins over an active target baseline that still lacks numbers', () => {
  const insight = buildDiagnosisInsight({
    config: singleZoneConfig([
      { id: 'a-guide', title: '业务引导办理', primary: { expr: 'BUS-018' }, secondary: [] },
    ]),
    samples: { 'BUS-018': { value: 240, status: 'FRESH' } },
    catalogEntries: CATALOG,
  });
  expect(insight.state).toBe('unjudgable');
  expect(insight.reasons).toEqual({ OBSERVE_ONLY: 1 });
});

test('target-band metrics report the missing two-sided interval', () => {
  const insight = buildDiagnosisInsight({
    config: singleZoneConfig([
      { id: 'a-tps', title: '周期峰值TPS', primary: { expr: 'REL-001' }, secondary: [] },
    ]),
    samples: { 'REL-001': { value: 180, status: 'FRESH' } },
    catalogEntries: CATALOG,
  });
  expect(insight.state).toBe('unjudgable');
  expect(insight.reasons).toEqual({ BAND: 1 });
  expect(insight.detail).toMatch(/双边区间/);
  expect(insight.detail).not.toMatch(/补齐后可自动列出/);
});

test('breaks unjudged metrics down by reason and counts pending ones', () => {
  const insight = buildDiagnosisInsight({
    config: singleZoneConfig([
      { id: 'a-pv', title: '页面访问量', primary: { expr: 'USG-002' }, secondary: [] },
      { id: 'a-uv', title: '访问用户量', primary: { expr: 'USG-001' }, secondary: [] },
      { id: 'a-req', title: '接口总请求量', primary: { expr: 'REL-016' }, secondary: [] },
      { id: 'a-guide', title: '业务引导办理', primary: { expr: 'BUS-018' }, secondary: [] },
      { id: 'a-tps', title: '周期峰值TPS', primary: { expr: 'REL-001' }, secondary: [] },
    ]),
    samples: {},
    catalogEntries: CATALOG,
  });
  expect(insight.state).toBe('unjudgable');
  expect(insight.reasons).toEqual({ NO_TARGET: 2, OBSERVE_ONLY: 2, BAND: 1 });
  expect(insight.detail).toMatch(/共 5 项未参与判定/);
  expect(insight.detail).toMatch(/2 项目标基线待定/);
  expect(insight.detail).toMatch(/2 项观察项，不做阈值判定/);
  expect(insight.detail).toMatch(/1 项需双边区间阈值，暂不支持判定/);
  expect(insight.detail).toMatch(/其中 2 项补齐后可自动列出超标项/);
});

test('percentile rows use the card primary short name, not a bare P99', () => {
  const insight = buildDiagnosisInsight({
    config: singleZoneConfig([{
      id: 'b-first',
      title: '首个可见内容',
      primary: { expr: 'P95(RUN-003)', label: 'P95' },
      secondary: [
        { expr: 'P50(RUN-003)', label: 'P50' },
        { expr: 'P99(RUN-003)', label: 'P99' },
      ],
    }]),
    samples: {
      'RUN-003': { value: 400, p50: 1610, p95: 1771, p99: 1786, status: 'FRESH' },
    },
    catalogEntries: CATALOG,
  });
  expect(insight.rows.map((row) => row.label).sort()).toEqual([
    '首个可见内容（P50）',
    '首个可见内容（P95）',
    '首个可见内容（P99）',
  ]);
  expect(insight.rows.some((row) => row.label === 'P99' || row.label === 'P50')).toBe(false);
});

test('strips an existing percentile suffix on the card title before composing', () => {
  const insight = buildDiagnosisInsight({
    config: singleZoneConfig([{
      id: 'b-ttft',
      title: '模型 TTFT（P95）',
      primary: { expr: 'P95(RUN-003)' },
      secondary: [{ expr: 'P99(RUN-003)', label: 'P99' }],
    }]),
    samples: {
      'RUN-003': { value: 400, p95: 1771, p99: 1786, status: 'FRESH' },
    },
    catalogEntries: CATALOG,
  });
  expect(insight.rows.map((row) => row.label).sort()).toEqual([
    '模型 TTFT（P95）',
    '模型 TTFT（P99）',
  ]);
});

test('non-percentile secondary keeps its own short name', () => {
  const config = singleZoneConfig([{
    id: 'd-guide',
    title: '业务引导办理',
    primary: { expr: 'BUS-018' },
    secondary: [{ expr: 'REL-005', label: '业务办理启动用户数' }],
  }]);
  const items = collectCockpitScanItems(config, {
    'BUS-018': { value: 5, status: 'FRESH' },
    'REL-005': { value: 0.03, status: 'FRESH' },
  }, new Map(CATALOG.map((entry) => [entry.metricId, entry])));
  expect(items.map((item) => item.label)).toEqual(['业务引导办理', '业务办理启动用户数']);
});
