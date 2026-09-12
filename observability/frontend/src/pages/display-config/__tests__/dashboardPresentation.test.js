import { expect, test } from 'vitest';
import { presentDashboardCard } from '../dashboardPresentation';

const CATALOG = [
  { metricId: 'USG-001', displayName: '智能体访问用户数 UV', displayUnit: '人', semanticType: 'DISTINCT_COUNT' },
  { metricId: 'USG-003', displayName: '智能体提问次数', displayUnit: '次', semanticType: 'COUNT' },
  { metricId: 'AGT-002', displayName: 'Agent 执行成功率', displayUnit: '%', semanticType: 'RATIO' },
  { metricId: 'REL-005', displayName: '服务异常报错率', displayUnit: '%', semanticType: 'RATIO' },
  { metricId: 'RUN-003', displayName: '服务端返回首个可见内容耗时', displayUnit: '毫秒', semanticType: 'DURATION', unit: 'ms' },
  { metricId: 'RUN-011', displayName: '周期总输入Token 量', displayUnit: 'Token', semanticType: 'COUNT' },
  { metricId: 'RUN-012', displayName: '周期总输出Token 量', displayUnit: 'Token', semanticType: 'COUNT' },
  { metricId: 'QLT-023', displayName: '有评价回答覆盖率', displayUnit: '%', semanticType: 'RATIO' },
  { metricId: 'BUS-020', displayName: '业务完成率', displayUnit: '%', semanticType: 'RATIO' },
  { metricId: 'BUS-009', displayName: '业务办理启动用户数', displayUnit: '人', semanticType: 'DISTINCT_COUNT' },
  { metricId: 'BUS-012', displayName: '业务跳转转化率', displayUnit: '%', semanticType: 'RATIO' },
  { metricId: 'BUS-017', displayName: '搜索结果卡片点击率', displayUnit: '%', semanticType: 'RATIO' },
  { metricId: 'BUS-018', displayName: '业务引导办理次数', displayUnit: '次', semanticType: 'COUNT' },
];

test('uses catalog display names instead of demo titles, labels, or metric ids', () => {
  const presented = presentDashboardCard(
    {
      title: '访问用户量',
      primary: { expr: 'USG-001', label: 'UV' },
      secondary: [{ expr: 'USG-003', label: '提问次数' }],
    },
    { value: 0, secondary: [{ label: '提问次数', value: null }] },
    CATALOG,
  );
  expect(presented.title).toBe('智能体访问用户数 UV');
  expect(presented.subLines.join(' ')).toContain('智能体提问次数');
  expect(presented.subLines[0]).not.toBe('提问次数 —');
  expect(presented.subLines.join(' ')).not.toContain('访问用户量');
  expect(JSON.stringify(presented)).not.toMatch(/USG-00[13]/);
  expect(presented.title).not.toBe('访问用户量');
  expect(presented.metricId).toBeUndefined();
});

test('formats AGT-002 ratio 1 as 100 percent', () => {
  const presented = presentDashboardCard(
    {
      title: '运行健康',
      primary: { expr: 'AGT-002', label: 'Agent 执行成功率' },
      secondary: [{ expr: 'REL-005', label: 'REL-005' }],
    },
    { value: 1, secondary: [{ label: 'REL-005', value: 0 }] },
    CATALOG,
  );
  expect(presented.title).toBe('Agent 执行成功率');
  expect(presented.value).toBe('100');
  expect(presented.unit).toBe('%');
  expect(presented.subLines.join(' ')).toMatch(/服务异常报错率/);
  expect(presented.subLines.join(' ')).toMatch(/0%/);
  expect(presented.subLines.join(' ')).not.toMatch(/REL-005/);
});

test('percentile formula still uses the underlying catalog name', () => {
  const presented = presentDashboardCard(
    { title: '首个可见内容', primary: { expr: 'P95(RUN-003)', label: 'P95' }, secondary: [] },
    { value: 55.4, secondary: [] },
    CATALOG,
  );
  expect(presented.title).toBe('服务端返回首个可见内容耗时');
});

test('joins composite token formulas with catalog names', () => {
  const presented = presentDashboardCard(
    { title: 'Token 消耗', primary: { expr: 'RUN-011 + RUN-012', label: '输入+输出' }, secondary: [] },
    { value: 12, secondary: [] },
    CATALOG,
  );
  expect(presented.title).toBe('周期总输入Token 量 + 周期总输出Token 量');
});

test('diagnosis coverage ratio uses catalog name and percent scale', () => {
  const presented = presentDashboardCard(
    { title: '用户反馈', primary: { expr: 'QLT-023', label: '有评价回答覆盖率' }, secondary: [] },
    { value: 0.625, secondary: [] },
    CATALOG,
  );
  expect(presented.title).toBe('有评价回答覆盖率');
  expect(presented.value).toBe('62.5');
  expect(presented.unit).toBe('%');
});

test('business funnel card uses the governed catalog names and ratio scale', () => {
  const presented = presentDashboardCard(
    {
      title: '业务引导办理',
      primary: { expr: 'BUS-018', label: '办理启动次数' },
      secondary: [
        { expr: 'BUS-017', label: '卡片点击率' },
        { expr: 'BUS-009', label: '启动用户数' },
      ],
    },
    { value: 70, secondary: [{ value: 0.15 }, { value: 40 }] },
    CATALOG,
  );
  expect(presented.title).toBe('业务引导办理次数');
  expect(presented.value).toBe('70');
  expect(presented.subLines).toEqual([
    '· 搜索结果卡片点击率 15%',
    '· 业务办理启动用户数 40人',
  ]);
});

test('puts every secondary metric on its own bullet line instead of joining with a separator', () => {
  const presented = presentDashboardCard(
    {
      title: '提问次数',
      primary: { expr: 'USG-003', label: '提问次数' },
      secondary: [{ expr: 'RUN-011', label: 'a' }, { expr: 'RUN-012', label: 'b' }],
    },
    { value: 58, secondary: [{ label: 'a', value: 1146575 }, { label: 'b', value: 52366 }] },
    CATALOG,
  );
  expect(presented.subLines).toHaveLength(2);
  expect(presented.subLines[0].startsWith('· ')).toBe(true);
  expect(presented.subLines[1].startsWith('· ')).toBe(true);
  expect(presented.subLines.some((line) => line.includes(' · '))).toBe(false);
});

test('normalizes the millisecond display unit to ms in both value and sub lines', () => {
  const presented = presentDashboardCard(
    {
      title: '耗时',
      primary: { expr: 'RUN-003', label: '首个可见内容' },
      secondary: [{ expr: 'RUN-003', label: 'P95' }],
    },
    { value: 791.9, secondary: [{ label: 'P95', value: 604 }] },
    CATALOG,
  );
  expect(presented.unit).toBe('ms');
  expect(presented.subLines[0]).toContain('604ms');
  expect(presented.subLines.join(' ')).not.toContain('毫秒');
});
