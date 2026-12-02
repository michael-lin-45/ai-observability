import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, expect, test } from 'vitest';
import { setActiveLocale } from '../../../i18n/locale';
import { collectCockpitScanItems } from '../diagnosisInsight';
import { presentDashboardCard } from '../dashboardPresentation';
import { buildSamples, evaluateCard } from '../evaluateDashboard';

const readPreset = (path) => JSON.parse(readFileSync(resolve(process.cwd(), path), 'utf8'));
const findTtft = (dashboard) => dashboard.zones.flatMap((zone) => zone.cards || [])
  .find((card) => card.id === 'b-ttft');
const defaultCard = findTtft(readPreset('../backend/src/main/resources/display-config/default-dashboard.json'));
const legacyDocument = readPreset('../../test/observability/fixtures/display-config/display-config-v84-1795883242993.json');
const legacyCard = findTtft(legacyDocument.dashboard);
const ttft = { metricId: 'RUN-004', instrument: 'TIMER', semanticType: 'DURATION',
  aggregation: 'P50/P95/P99', unit: 'ms', displayUnit: '毫秒' };
const catalog = [ttft];
const label = {
  'zh-CN': '模型 TTFT（窗口均值）',
  'en-US': 'Model TTFT (window average)',
};
const secondary = {
  'zh-CN': ['末个有样本的 5 分钟桶 P50', '末个有样本的 5 分钟桶 P99'],
  'en-US': ['Latest sampled 5-min bucket P50', 'Latest sampled 5-min bucket P99'],
};

afterEach(() => setActiveLocale('zh-CN'));

function renderValues(card, samples, windowSeconds = 604800) {
  return presentDashboardCard(card, evaluateCard(card, samples, windowSeconds), catalog);
}

test('the shipped preset labels weighted mean and recent-bucket percentiles without changing the slot contract', () => {
  expect(defaultCard.title).toBe(label['en-US']);
  expect(defaultCard.primary).toEqual({ expr: 'RUN-004', label: '', alias: label });
  expect(defaultCard.secondary.map((slot) => [slot.expr, slot.label])).toEqual([
    ['P50(RUN-004)', 'P50'],
    ['P99(RUN-004)', 'P99'],
  ]);
  for (const locale of ['zh-CN', 'en-US']) {
    expect(defaultCard.secondary.map((slot) => slot.alias[locale])).toEqual(secondary[locale]);
  }
});

test.each([
  { name: 'Spring AI', locale: 'zh-CN', sum: 53504, count: 15, lastValue: 2758.3333333333335,
    lastP95: 3829.6791697, lastBucket: '2026-11-26T18:15:00Z', mean: '3566.9', p95: '3829.7' },
  { name: 'Jiuwen Java', locale: 'en-US', sum: 523137536.65990305, count: 109691, lastValue: 839.4389428571429,
    lastP95: 1649.9999999999995, lastBucket: '2026-11-30T01:55:00Z', mean: '4769.2', p95: '1650' },
])('$name archive control distinguishes the weighted mean from the observed bucket P95', ({
  locale, sum, count, lastValue, lastP95, lastBucket, mean, p95,
}) => {
  setActiveLocale(locale);
  const before = JSON.stringify(legacyCard);
  // Compact two-point fixture with the archive total, sample count, and
  // final-bucket value/P95. Earlier points are collapsed for the reducer test.
  const earlierSum = sum - lastValue;
  const points = [
    { timestamp: new Date(Date.parse(lastBucket) - 300000).toISOString(),
      value: earlierSum / (count - 1), sum: earlierSum, count: count - 1 },
    { timestamp: lastBucket, value: lastValue, sum: lastValue, count: 1,
      p50: lastP95 / 2, p95: lastP95, p99: lastP95 * 1.5 },
  ];
  const samples = buildSamples({ 'RUN-004': { status: 'STALE', points } }, null, catalog);
  const legacyView = renderValues(legacyCard, samples);
  expect(legacyView).toMatchObject({ title: label[locale], value: mean, empty: false });
  expect(legacyView.subLines).toHaveLength(2);
  for (const [index, text] of secondary[locale].entries()) {
    expect(legacyView.subLines[index]).toContain(text);
  }
  expect(renderValues(defaultCard, samples)).toEqual(legacyView);
  expect(JSON.stringify(legacyCard)).toBe(before);

  const percentileCard = { ...legacyCard, primary: { ...legacyCard.primary, expr: 'P95(RUN-004)' } };
  expect(renderValues(percentileCard, samples)).toMatchObject({
    title: legacyCard.primary.alias[locale],
    value: p95,
  });
});

test('legacy cards with a changed title, label mode, alias or ID retain their configured presentation', () => {
  const alias = legacyCard.primary.alias;
  const variants = [
    { ...legacyCard, id: 'custom-ttft' },
    { ...legacyCard, title: 'My other title' },
    { ...legacyCard, legacyNamingResolved: true },
    { ...legacyCard, primary: { ...legacyCard.primary, label: 'My source label' } },
    { ...legacyCard, primary: { ...legacyCard.primary, alias: { ...alias, 'en-US': 'My English alias' } } },
  ];
  const samples = { 'RUN-004': { value: 36, p50: 4, p99: 42 } };
  for (const card of variants) {
    expect(renderValues(card, samples).title).toBe(alias['zh-CN']);
  }
  const draftLegacy = { ...legacyCard, title: '我设置的 TTFT 标题',
    primary: { expr: 'RUN-004', label: '我设置的短标签' } };
  expect(renderValues(draftLegacy, samples)).toMatchObject({
    title: '我设置的 TTFT 标题',
    primaryLabel: '我设置的短标签',
  });
  const customZh = { ...legacyCard, primary: { ...legacyCard.primary, alias: { ...alias, 'zh-CN': '我的 TTFT' } } };
  expect(renderValues(customZh, samples).title).toBe('我的 TTFT');
});

test('keeps a customized secondary alias and shares the built-in label projection with diagnostics', () => {
  const card = { ...legacyCard, secondary: [
    { ...legacyCard.secondary[0], alias: { 'zh-CN': '我的中位数', 'en-US': 'My median' } },
    legacyCard.secondary[1],
  ] };
  const samples = { 'RUN-004': { value: 36, p50: 4, p99: 42 } };
  const view = renderValues(card, samples);
  expect(view.title).toBe(label['zh-CN']);
  expect(view.subLines[0]).toContain('我的中位数');
  expect(view.subLines[1]).toContain(secondary['zh-CN'][1]);

  const dashboard = { dashboard: { zones: [{ id: 'B', cards: [card] }] } };
  const rows = collectCockpitScanItems(dashboard, samples, new Map([['RUN-004', ttft]]));
  expect(rows.map(({ expr, label }) => [expr, label])).toEqual([
    ['RUN-004', '模型 TTFT（窗口均值）'],
    ['P50(RUN-004)', '我的中位数'],
    ['P99(RUN-004)', '末个有样本的 5 分钟桶 P99'],
  ]);
});

test('keeps a short-window empty card empty with the corrected caption', () => {
  const samples = buildSamples({ 'RUN-004': { status: 'NO_DATA', points: [] } }, null, catalog);
  expect(renderValues(legacyCard, samples, 86400)).toMatchObject({
    title: label['zh-CN'],
    value: '-',
    empty: true,
  });
});
