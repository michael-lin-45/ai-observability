// Real governed catalog/batch and visible monitor health counts; no metric fixture or business response mock.
import assert from 'node:assert/strict';
import { readFileSync, mkdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { chromium, expect } from '@playwright/test';
import { toMetricView } from '../../observability/frontend/src/pages/metric-monitor/metricMonitorModel.js';

const out = resolve(process.argv[2]); mkdirSync(out, { recursive: true });
const base = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const system = 'mobile-bank-jiuwen-java';
const account = readFileSync(resolve('tmp/test/jiuwen-manual-durable/accounts.local.txt'), 'utf8').split(/\r?\n/)
  .map(line => line.trim().split(/\s{2,}|\t/)).find(row => row[0] === 'jiuwen-admin' && row[1] === 'SUPER_ADMIN');
assert.ok(account?.[2]);
const browser = await chromium.launch({ headless: true });
const result = { pass: false, systemKey: system, readOnly: true, metricFixtureUsed: false };
try {
  const page = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
  page.setDefaultTimeout(45000);
  await page.goto(base + '/dashboard', { waitUntil: 'domcontentloaded' });
  await page.getByLabel('用户名').fill('jiuwen-admin'); await page.getByLabel('密码', { exact: true }).fill(account[2]);
  const login = page.waitForResponse(response => response.url().endsWith('/api/v1/auth/login') && response.request().method() === 'POST');
  await page.getByRole('button', { name: '登录', exact: true }).click(); assert.equal((await login).status(), 200);
  await expect(page).not.toHaveURL(/\/login/);
  await page.getByTestId('system-scope-selector').locator('.ant-select-selector').click();
  await page.getByText(system, { exact: true }).last().click();
  const catalogPending = page.waitForResponse(response => response.url().includes('/api/v1/metrics/catalog') && response.status() === 200);
  const batchPending = page.waitForResponse(response => {
    if (!response.url().endsWith('/api/v1/metrics/query/batch') || response.request().method() !== 'POST') return false;
    const body = response.request().postDataJSON(); return body.systemKey === system && body.metricIds?.length > 50;
  });
  await page.getByRole('menuitem', { name: 'line-chart 指标全景', exact: true }).click();
  const catalogBody = await (await catalogPending).json();
  const batchResponse = await batchPending; assert.equal(batchResponse.status(), 200);
  const batchBody = await batchResponse.json();
  const catalog = catalogBody.data.metrics ?? catalogBody.data;
  const batch = batchBody.data.results ?? batchBody.data;
  assert.ok(Array.isArray(catalog) && catalog.length > 50);
  const views = catalog.map(entry => toMetricView(entry, batch[entry.metricId]));
  const waiting = views.filter(view => view.classification.dataState.startsWith('WAITING_'));
  Object.assign(result, { catalogCount: catalog.length, waitingCount: waiting.length,
    waitingIds: waiting.map(view => view.entry.metricId) });
  assert.ok(waiting.length > 0, 'Actual waiting-source metrics must be present');
  for (const view of waiting) {
    assert.equal(view.classification.includeInHealth, false);
    assert.equal(view.classification.thresholdState, 'UNKNOWN');
    assert.equal(view.current, null);
  }
  await page.getByText('全量字典', { exact: true }).click();
  const allTiles = page.getByTestId('metric-tile');
  await expect.poll(() => allTiles.count(), { timeout: 30000 }).toBeGreaterThan(0);
  const sourceCardIds = [];
  for (let index = 0; index < await allTiles.count(); index++) {
    const tile = allTiles.nth(index); const metricId = (await tile.getAttribute('aria-label')).split(' ')[1];
    const view = views.find(item => item.entry.metricId === metricId); assert.ok(view, 'Visible tile must have a real catalog identity');
    const text = (await tile.getByTestId('metric-value').innerText()).trim();
    if (view.current === null) assert.ok(['—','-','--'].includes(text), 'Missing value cannot become zero');
    sourceCardIds.push(metricId);
  }
  await page.screenshot({ path: resolve(out, 'scoped-catalog-cards.png'), fullPage: true });
  await page.getByTestId('data-chip-WAITING').click();
  if (await page.getByTestId('governance-toggle').isVisible()) await page.getByTestId('governance-toggle').click();
  await expect(page.getByTestId('data-chip-WAITING')).toContainText(String(waiting.length));
  const expectedHealth = Object.fromEntries(['OK','WARN','RISK'].map(key => [key,
    views.filter(view => view.classification.includeInHealth && view.classification.thresholdState === key).length]));
  for (const [key, count] of Object.entries(expectedHealth)) {
    const chip = await page.getByTestId('threshold-chip-' + key).innerText();
    assert.equal(Number(chip.trim().split(/\s+/).at(-1)), count);
  }
  const tiles = page.getByTestId('metric-tile');
  Object.assign(result, { monitorDisplayCount: await page.getByTestId('display-count').innerText(),
    monitorHitCount: await page.getByTestId('hit-count').innerText(), visibleTileCount: await tiles.count(),
    waitingChip: await page.getByTestId('data-chip-WAITING').innerText() });
  await page.screenshot({ path: resolve(out, 'waiting-before-assert.png'), fullPage: true });
  // Shared display configuration may intentionally hide every waiting metric.
  // Never change that configuration or sign the waiting-card case using an empty page.
  const visibleIds = await tiles.evaluateAll(nodes => nodes.map(node => node.getAttribute('aria-label')?.split(' ')[1]));
  const waitingCardCoverageComplete = waiting.length > 0 && visibleIds.length === waiting.length
    && waiting.every(view => visibleIds.includes(view.entry.metricId));
  const visible = [];
  for (let index = 0; index < await tiles.count(); index++) {
    const tile = tiles.nth(index); const label = await tile.getAttribute('aria-label');
    const metricId = label.split(' ')[1];
    assert.ok(waiting.some(view => view.entry.metricId === metricId));
    const value = (await tile.getByTestId('metric-value').innerText()).trim();
    assert.ok(['—','-','--'].includes(value), 'Missing metric cannot render numeric zero');
    assert.ok(!/正常/.test(await tile.innerText())); visible.push({ metricId, value });
  }
  await page.screenshot({ path: resolve(out, 'waiting-metrics.png'), fullPage: true });
  Object.assign(result, { pass: true, catalogCount: catalog.length, waitingCount: waiting.length,
    healthCounts: expectedHealth, waitingInHealth: 0, visibleWaitingMetrics: visible,
    everyWaitingValueMissing: visible.length > 0, sourceCardIds,
    waitingCardCoverageComplete, caseVerdicts: { SCT01MetricLeg: 'PASS', EVT13: waitingCardCoverageComplete ? 'PASS' : 'NOT_RUN' },
    waitingCardGate: waitingCardCoverageComplete ? null : 'Shared display configuration hides all waiting cards; requires owned configuration window',
    catalogVersion: catalogBody.data.catalogVersion ?? null });
} finally {
  await browser.close(); writeFileSync(resolve(out, 'result.json'), JSON.stringify(result, null, 2));
}
assert.ok(result.pass);console.log('Real scoped catalog/batch and waiting metric cards/health counts verified.');
