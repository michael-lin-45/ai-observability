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
  { metricId: 'RUN-014', displayName: '周期总Token消耗量', displayUnit: 'Token', semanticType: 'COUNT' },
  { metricId: 'QLT-023', displayName: '有评价回答覆盖率', displayUnit: '%', semanticType: 'RATIO' },
  { metricId: 'BUS-020', displayName: '业务完成率', displayUnit: '%', semanticType: 'RATIO' },
  { metricId: 'BUS-009', displayName: '业务办理启动用户数', displayUnit: '人', semanticType: 'DISTINCT_COUNT' },
  { metricId: 'BUS-012', displayName: '业务跳转转化率', displayUnit: '%', semanticType: 'RATIO' },
  { metricId: 'BUS-017', displayName: '搜索结果卡片点击率', displayUnit: '%', semanticType: 'RATIO' },
  { metricId: 'BUS-018', displayName: '业务引导办理次数', displayUnit: '次', semanticType: 'COUNT' },
];

test('prefers configured short title and secondary labels over catalog full names', () => {
  const presented = presentDashboardCard(
    {
      title: '访问用户量',
      primary: { expr: 'USG-001', label: 'UV' },
      secondary: [{ expr: 'USG-003', label: '提问次数' }],
    },
    { value: 0, secondary: [{ label: '提问次数', value: null }] },
    CATALOG,
  );
  expect(presented.title).toBe('访问用户量');
  expect(presented.hint).toBe('智能体访问用户数 UV');
  expect(presented.subLines.join(' ')).toContain('提问次数');
  expect(presented.subLines.join(' ')).not.toContain('智能体提问次数');
  expect(JSON.stringify(presented)).not.toMatch(/USG-00[13]/);
  expect(presented.metricId).toBeUndefined();
});

test('falls back to catalog display names when title and label are empty', () => {
  const presented = presentDashboardCard(
    {
      title: '',
      primary: { expr: 'USG-001', label: '' },
      secondary: [{ expr: 'USG-003', label: 'USG-003' }],
    },
    { value: 12, secondary: [{ value: 58 }] },
    CATALOG,
  );
  expect(presented.title).toBe('智能体访问用户数 UV');
  expect(presented.subLines.join(' ')).toContain('智能体提问次数');
  expect(JSON.stringify(presented)).not.toMatch(/USG-00[13]/);
});

test('formats AGT-002 ratio 1 as 100 percent', () => {
  const presented = presentDashboardCard(
    {
      title: '运行健康',
      primary: { expr: 'AGT-002', label: 'Agent 执行成功率' },
      secondary: [{ expr: 'REL-005', label: '报错率' }],
    },
    { value: 1, secondary: [{ label: '报错率', value: 0 }] },
    CATALOG,
  );
  expect(presented.title).toBe('运行健康');
  expect(presented.value).toBe('100');
  expect(presented.unit).toBe('%');
  expect(presented.subLines.join(' ')).toMatch(/报错率/);
  expect(presented.subLines.join(' ')).toMatch(/0%/);
  expect(presented.subLines.join(' ')).not.toMatch(/REL-005/);
});

test('percentile card keeps the configured short title', () => {
  const presented = presentDashboardCard(
    { title: '首个可见内容', primary: { expr: 'P95(RUN-003)', label: 'P95' }, secondary: [] },
    { value: 55.4, secondary: [] },
    CATALOG,
  );
  expect(presented.title).toBe('首个可见内容');
  expect(presented.hint).toBe('服务端返回首个可见内容耗时');
});

test('token card uses configured title instead of joining catalog names', () => {
  const presented = presentDashboardCard(
    { title: 'Token 消耗', primary: { expr: 'RUN-014', label: '周期总量' }, secondary: [] },
    { value: 12, secondary: [] },
    CATALOG,
  );
  expect(presented.title).toBe('Token 消耗');
});

test('diagnosis coverage ratio keeps short title and percent scale', () => {
  const presented = presentDashboardCard(
    { title: '用户反馈', primary: { expr: 'QLT-023', label: '有评价回答覆盖率' }, secondary: [] },
    { value: 0.625, secondary: [] },
    CATALOG,
  );
  expect(presented.title).toBe('用户反馈');
  expect(presented.value).toBe('62.5');
  expect(presented.unit).toBe('%');
});

test('business funnel card uses short names and ratio scale', () => {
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
  expect(presented.title).toBe('业务引导办理');
  expect(presented.value).toBe('70');
  expect(presented.subLines).toEqual([
    '· 卡片点击率 15%',
    '· 启动用户数 40人',
  ]);
});

test('puts every secondary metric on its own bullet line instead of joining with a separator', () => {
  const presented = presentDashboardCard(
    {
      title: '提问次数',
      primary: { expr: 'USG-003', label: '提问次数' },
      secondary: [{ expr: 'RUN-011', label: '输入' }, { expr: 'RUN-012', label: '输出' }],
    },
    { value: 58, secondary: [{ label: '输入', value: 1146575 }, { label: '输出', value: 52366 }] },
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

// ── Q4：主指标 label 从"死配置"变成大屏可见的一行文案 ──────────────────────────
// 背景：a-health 卡 primary.expr=AGT-002（Agent 执行成功率）却挂着 label「服务异常报错率」，
// 因为 primary.label 全站不渲染、展示配置页也不给编辑入口，错配长期无人发现。

test('surfaces the primary short label that names the card main number', () => {
  const presented = presentDashboardCard(
    { title: '访问用户量', primary: { expr: 'USG-001', label: 'UV' }, secondary: [] },
    { value: 3, secondary: [] },
    CATALOG,
  );
  expect(presented.primaryLabel).toBe('UV');
});

test('keeps the primary label line empty when unconfigured instead of falling back to the catalog name', () => {
  // a-health 清空 primary.label 后的形状：主数值下方不再多一行，
  // 但副行仍然是"空标签回落目录名"的老口径，两处行为必须分开。
  const presented = presentDashboardCard(
    {
      title: '运行健康',
      primary: { expr: 'AGT-002', label: '' },
      secondary: [{ expr: 'REL-005', label: '' }],
    },
    { value: 1, secondary: [{ value: 0 }] },
    CATALOG,
  );
  expect(presented.primaryLabel).toBe('');
  expect(presented.subLines.join(' ')).toContain('服务异常报错率');
});

test('avoids repeating the card title as the primary label', () => {
  const presented = presentDashboardCard(
    { title: '提问次数', primary: { expr: 'USG-003', label: '提问次数' }, secondary: [] },
    { value: 58, secondary: [] },
    CATALOG,
  );
  expect(presented.primaryLabel).toBe('');
});

test('avoids repeating the catalog title when the card has no short title of its own', () => {
  const presented = presentDashboardCard(
    { title: '', primary: { expr: 'AGT-002', label: 'Agent 执行成功率' }, secondary: [] },
    { value: 1, secondary: [] },
    CATALOG,
  );
  expect(presented.title).toBe('Agent 执行成功率');
  expect(presented.primaryLabel).toBe('');
});

test('drops primary labels that only restate the formula or the metric id', () => {
  const asMetricId = presentDashboardCard(
    { title: '耗时', primary: { expr: 'RUN-003', label: 'RUN-003' }, secondary: [] },
    { value: 1, secondary: [] },
    CATALOG,
  );
  const asPercentileExpr = presentDashboardCard(
    { title: '首个可见内容', primary: { expr: 'P95(RUN-003)', label: 'P95(RUN-003)' }, secondary: [] },
    { value: 1, secondary: [] },
    CATALOG,
  );
  expect(asMetricId.primaryLabel).toBe('');
  expect(asPercentileExpr.primaryLabel).toBe('');
});

test('waiting and not-implemented cards do not render 0; a fresh REL-016 value still shows', () => {
  const waiting = presentDashboardCard(
    { title: '报错率', primary: { expr: 'REL-005' }, secondary: [] },
    { value: 0, status: 'WAITING_SOURCE', secondary: [] },
    CATALOG,
  );
  expect(waiting.value).toBe('-');
  expect(waiting.empty).toBe(true);

  const fresh = presentDashboardCard(
    { title: '有效请求', primary: { expr: 'REL-016' }, secondary: [] },
    { value: 12, status: 'FRESH', secondary: [] },
    CATALOG,
  );
  expect(fresh.empty).toBe(false);
  expect(fresh.value).not.toBe('-');
});
