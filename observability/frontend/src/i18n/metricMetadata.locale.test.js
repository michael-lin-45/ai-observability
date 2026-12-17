import { afterEach, expect, test } from 'vitest';
import { catalogDisplayName, presentDashboardCard } from '../pages/display-config/dashboardPresentation';
import { formatDeltaSemantic, normalizeDisplayUnit } from '../pages/metric-monitor/metricMonitorModel';
import { setActiveLocale } from './locale';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { dimensionLabel, subDimensionLabel, metricPresentationResources } from './metricPresentation';
import * as display from './metricPresentation';

afterEach(() => setActiveLocale('zh-CN'));
const entries = Object.freeze([
  Object.freeze({ metricId: 'USG-008', displayName: '首次访问新客数', dimension: 'D1', subDimension: '访问与激活', displayUnit: '人' }),
  Object.freeze({ metricId: 'USG-016', displayName: '统计周期内人均访问次数', dimension: 'D1', subDimension: '会话与留存', displayUnit: '次/人' }),
  Object.freeze({ metricId: 'QLT-031', displayName: '已评价回答点赞占比' }),
  Object.freeze({ metricId: 'BUS-021', displayName: '终态会话评分覆盖率' }),
]);

test('actual catalog IDs render English names without changing the source entries', () => {
  setActiveLocale('en-US');
  expect(catalogDisplayName('USG-008', entries)).toBe('First-time visitors');
  expect(catalogDisplayName('USG-016', entries)).toBe('Visits per user');
  expect(catalogDisplayName('QLT-031', entries)).toBe('Like rate among rated answers');
  expect(catalogDisplayName('BUS-021', entries)).toBe('Session rating coverage');
  expect(entries[0].displayName).toBe('首次访问新客数');
  expect(entries[0].dimension).toBe('D1');
  setActiveLocale('zh-CN');
  expect(catalogDisplayName('USG-008', entries)).toBe('首次访问新客数');
});

test('custom names remain verbatim even when a system metric ID is reused', () => {
  setActiveLocale('en-US');
  expect(catalogDisplayName('USG-008', [{ ...entries[0], displayName: '我维护的专属名称' }])).toBe('我维护的专属名称');
});

test('unknown operator labels that match object property names remain plain text', () => {
  setActiveLocale('en-US');
  for (const title of ['constructor', 'toString', '__proto__']) {
    expect(presentDashboardCard({ id: 'custom-card', title, primary: { expr: 'USG-001' } }, { value: 2 }, []).title).toBe(title);
    expect(subDimensionLabel(title)).toBe(title);
    expect(normalizeDisplayUnit(title)).toBe(title);
  }
});

test('display units and missing previous value localize without changing numeric classification inputs', () => {
  setActiveLocale('en-US');
  expect(normalizeDisplayUnit('次/人')).toBe('events/user');
  expect(normalizeDisplayUnit('人')).toBe('users');
  expect(formatDeltaSemantic(null, 'up')).toEqual({ text: 'No previous value', color: 'rgba(0,0,0,.45)', good: null });
  expect(presentDashboardCard({ primary: { expr: 'USG-016' } }, { value: 2.5 }, entries).value).toBe('2.5');
});

test('the complete governed catalog has English metric names and both dimension levels', () => {
  const yaml = readFileSync(resolve('../backend/src/main/resources/observability/metric-catalog-v1.yaml'), 'utf8');
  const ids = [...yaml.matchAll(/^  - id: "([A-Z]+-\d+)"/gm)].map(match => match[1]);
  expect(ids.length).toBeGreaterThan(0);
  expect(Object.keys(metricPresentationResources.metrics).sort()).toEqual([...ids].sort());
  for (const id of ids) {
    const row = metricPresentationResources.metrics[id];
    for (const key of ['displayNameEn', 'dimensionNameEn', 'subDimensionEn']) {
      expect(row[key]).toBeTruthy();
      expect(row[key]).not.toMatch(/[\u3400-\u9fff]/);
    }
  }
  setActiveLocale('en-US');
  expect(dimensionLabel('D1')).toBe('Usage and interaction');
  expect(subDimensionLabel('访问与激活')).toBe('Visits and activation');
  expect(subDimensionLabel('用户自定义维度')).toBe('用户自定义维度');
  const units = [...yaml.matchAll(/^    display_unit: "([^"]*)"/gm)].map(match => match[1]);
  for (const unit of units) expect(normalizeDisplayUnit(unit)).not.toMatch(/[\u3400-\u9fff]/);
});

test('all system definitions and responsible domains have guarded English projections', () => {
  setActiveLocale('en-US');
  for (const [metricId, row] of Object.entries(metricPresentationResources.metrics)) {
    expect(row.definitionEn).toBeTruthy();
    expect(row.responsibilityDomainEn).toBeTruthy();
    expect(row.dataSourceEn).toBeTruthy();
    expect(row.implementationMethodEn).toBeTruthy();
    expect(row.definitionEn).not.toMatch(/[\u3400-\u9fff]/);
    const entry = Object.freeze({ metricId, definition: row.definitionZh, responsibilityDomain: row.responsibilityDomainZh });
    expect(display.metricDefinition(entry)).toBe(row.definitionEn);
    expect(display.metricResponsibilityDomain(entry)).toBe(row.responsibilityDomainEn);
    expect(display.metricDefinition({ ...entry, definition: '自定义说明' })).toBe('自定义说明');
  }
});
