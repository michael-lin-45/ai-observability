import { afterEach, expect, test } from 'vitest';
import { presentDashboardCard } from '../dashboardPresentation';
import { dashboardZoneName } from '../../../i18n/metricPresentation';
import { setActiveLocale } from '../../../i18n/locale';
import { collectCockpitScanItems } from '../diagnosisInsight';
import { filterPickerCatalog, hasNamingConflict, prepareDisplayDraft, validateCard, visibleLetters } from '../displayConfigModel';

afterEach(() => setActiveLocale('zh-CN'));
const catalog = [{ metricId: 'USG-001', displayName: '智能体访问用户数 UV', displayUnit: '人' },
  { metricId: 'USG-003', displayName: '智能体提问次数', displayUnit: '次' }];
const card = { title: '旧标题', primary: { expr: 'USG-001', label: '旧标签', alias: { 'zh-CN': '中文别名', 'en-US': 'My visitors' } },
  secondary: [{ expr: 'USG-003', label: '旧副标签', alias: { 'zh-CN': '中文副名', 'en-US': 'My questions' } }] };

test('v2 presentation uses the matching alias instead of preserved legacy title and label', () => {
  setActiveLocale('en-US');
  const result = presentDashboardCard(card, { value: 5, secondary: [{ value: 2 }] }, catalog);
  expect(result.title).toBe('My visitors');
  expect(result.primaryLabel).toBe('');
  expect(result.subLines).toEqual(['· My questions 2 events']);
});

test('blank English alias falls back to English catalog, never Chinese or legacy labels', () => {
  setActiveLocale('en-US');
  const result = presentDashboardCard({ ...card, primary: { ...card.primary, alias: { 'zh-CN': '中文', 'en-US': '' } } }, { value: 0 }, catalog);
  expect(result.title).toBe('Agent visitors (UV)');
  expect(result.primaryLabel).toBe('');
});

test('configured bilingual group names override built in translations independently', () => {
  setActiveLocale('en-US');
  expect(dashboardZoneName({ id: 'A', name: '系统健康', nameI18n: { 'zh-CN': '我的分组', 'en-US': 'My group' } })).toBe('My group');
});

test('diagnosis rows use configured v2 aliases without changing scan IDs or values', () => {
  setActiveLocale('en-US');
  const rows = collectCockpitScanItems({ dashboard: { zones: [{ id: 'A', name: 'Legacy', kind: 'kpi', cards: [card] }] } },
    { 'USG-001': { value: 5 }, 'USG-003': { value: 2 } }, new Map(catalog.map((entry) => [entry.metricId, entry])));
  expect(rows.map((row) => [row.metricId, row.label])).toEqual([['USG-001', 'My visitors'], ['USG-003', 'My questions']]);
});

test('upgrade is local and preserves legacy conflict, formulas, hidden slots and monitor ordering', () => {
  const original = { schemaVersion: 1, version: 7, dashboard: { zones: [{ id: 'A', kind: 'kpi', name: '系统健康', hidden: true,
    cards: [{ ...card, primary: { expr: 'P95(USG-001)', label: '旧主标签' } }] }] }, monitor: { hiddenMetricIds: ['USG-003'] } };
  const before = JSON.stringify(original);
  const draft = prepareDisplayDraft(original);
  expect(JSON.stringify(original)).toBe(before);
  expect(draft.dashboard.zones[0].cards[0].primary.expr).toBe('P95(USG-001)');
  expect(draft.dashboard.zones[0].cards[0].primary.label).toBe('旧主标签');
  expect(draft.dashboard.zones[0].hidden).toBe(true);
  expect(draft.monitor).toEqual({ hiddenMetricIds: ['USG-003'] });
  expect(hasNamingConflict(draft.dashboard.zones[0].cards[0])).toBe(true);
});

test('letters are derived from visible order, including after Z, without modifying stable IDs', () => {
  const zones = [{ id: 'diagnosis', kind: 'diagnosis' }, { id: 'old-C', hidden: true }, { id: 'old-D' }];
  expect(visibleLetters(zones)).toEqual({ 'old-D': 'A' });
  expect(zones[2].id).toBe('old-D');
  expect(visibleLetters(Array.from({ length: 27 }, (_, id) => ({ id })))[26]).toBe('AA');
});

test('filter matches English and validates full formulas rather than deduplicating inner metric IDs', () => {
  expect(filterPickerCatalog(catalog, { query: 'visitors' }).map((entry) => entry.metricId)).toEqual(['USG-001']);
  const sample = { primary: { expr: 'P95(USG-001)' }, secondary: [{ expr: 'P50(USG-001)' }] };
  expect(validateCard(sample, catalog)).toBe('');
  expect(validateCard({ ...sample, secondary: [{ expr: 'P95( USG-001 )' }] }, catalog)).toContain('重复');
  expect(validateCard({ ...sample, secondary: [{ expr: 'USG-999' }] }, catalog)).toContain('未知');
  expect(validateCard({ ...sample, primary: { expr: 'UNKNOWN(USG-001)' } }, catalog)).toContain('无效');
});
