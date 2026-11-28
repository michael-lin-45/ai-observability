import { afterEach, expect, test } from 'vitest';
import { setActiveLocale } from './locale';
import { buildDiagnosisInsight } from '../pages/display-config/diagnosisInsight';
import { presentDashboardCard } from '../pages/display-config/dashboardPresentation';
import { normalizeDisplayUnit } from '../pages/metric-monitor/metricMonitorModel';

afterEach(() => setActiveLocale('zh-CN'));

test('a newly added card translates its system placeholder and answer unit without changing custom layout or text', () => {
  setActiveLocale('en-US');
  const added = Object.freeze({ id: 'user-created-card-123', title: '新卡片', primary: { expr: 'QLT-023' }, secondary: [] });
  expect(presentDashboardCard(added, { value: 0 }, []).title).toBe('New card');
  expect(normalizeDisplayUnit('条回答')).toBe('answers');
  expect(presentDashboardCard({ ...added, title: '我自定义的标题' }, { value: 0 }, []).title).toBe('我自定义的标题');
  expect(added.title).toBe('新卡片');
});
const entry = Object.freeze({ metricId: 'USG-001', displayName: '智能体访问用户数 UV', displayUnit: '人',
  targetStatus: 'WAITING_SOURCE', warningThreshold: '', riskThreshold: '', direction: '↑越高越好' });
const card = Object.freeze({ id: 'a-dau', title: '访问用户量', primary: { expr: 'USG-001', label: 'UV' }, secondary: [] });
const config = Object.freeze({ dashboard: { zones: [{ id: 'A', kind: 'kpi', name: '系统健康', cards: [card] }] } });

test('system dashboard card labels localize but custom titles remain verbatim', () => {
  setActiveLocale('en-US');
  expect(presentDashboardCard(card, { value: 12 }, [entry])).toMatchObject({ title: 'Visitors', value: '12', unit: 'users' });
  expect(presentDashboardCard({ ...card, title: '我维护的卡片' }, { value: 12 }, [entry]).title).toBe('我维护的卡片');
  expect(card.title).toBe('访问用户量');
});

test('operator-selected metric names translate on arbitrary card IDs using the same standard count presentation', () => {
  setActiveLocale('en-US');
  const rag = { id: 'c-empty-rag', title: 'RAG检索空结果占比', primary: { expr: 'QLT-011' }, secondary: [] };
  const refusal = { id: 'operator-card-456', title: '兜底拒答触发率', primary: { expr: 'QLT-027' }, secondary: [] };
  const feedback = { id: 'c-feedback', title: '点踩数', primary: { expr: 'QLT-022', label: '' },
    secondary: [{ expr: 'QLT-021', label: '点赞数' }] };
  const before = JSON.stringify([rag, refusal, feedback]);
  const catalog = [
    { metricId: 'QLT-021', displayName: '答案点赞数', displayUnit: '条回答', semanticType: 'COUNT' },
    { metricId: 'QLT-022', displayName: '答案点踩数', displayUnit: '条回答', semanticType: 'COUNT' },
  ];
  expect(presentDashboardCard(rag, { value: 0 }, []).title).toBe('RAG empty retrieval rate');
  expect(presentDashboardCard(refusal, { value: 0 }, []).title).toBe('Fallback refusal rate');
  const view = presentDashboardCard(feedback, { value: 2, secondary: [{ value: 1 }] }, catalog);
  expect(view).toMatchObject({ title: 'Negative ratings', value: '2', unit: 'answers', primaryLabel: '' });
  expect(view.subLines[0]).toContain('Positive ratings');
  expect(view.subLines[0]).toContain('1');
  expect(presentDashboardCard({ ...feedback, title: '我的专属名称' }, { value: 2 }, catalog).title).toBe('我的专属名称');
  expect(JSON.stringify([rag, refusal, feedback])).toBe(before);
});

test('a fresh diagnosis renders English reasons with the same state, counts and source data', () => {
  const args = { config, samples: { 'USG-001': { value: 12, status: 'FRESH' } }, catalogEntries: [entry], windowLabel: '近 24h' };
  setActiveLocale('zh-CN');
  const zh = buildDiagnosisInsight(args);
  setActiveLocale('en-US');
  const en = buildDiagnosisInsight(args);
  expect(en.headline).toBe('Diagnosis cannot yet be assessed');
  expect(en.detail).toContain('Pending target baselines: 1');
  expect(en.detail).not.toMatch(/[\u3400-\u9fff]/);
  expect(en.state).toBe(zh.state);
  expect(en.reasons).toEqual(zh.reasons);
  expect(en.rows).toEqual(zh.rows);
  expect(config.dashboard.zones[0].name).toBe('系统健康');
});
