import fs from 'node:fs';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';

test('R13-STALE: actual scoped Dashboard and Insight exclude historical samples from current judgement', async ({ page }) => {
  test.setTimeout(180000);
  const evidence = [];
  const pending = [];
  const observations = [];
  page.on('response', response => {
    const url = new URL(response.url());
    if (url.pathname !== '/api/v1/metrics/query/batch') return;
    const scope = response.request().postDataJSON()?.systemKey;
    if (!scope) return;
    pending.push(response.json().then(body => observations.push({ scope, status: response.status(), data: body.data })));
  });
  try {
    await page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded' });
    for (const scope of ['mbank-demo', 'native-jiuwen']) {
      if (!new URL(page.url()).pathname.endsWith('/dashboard')) {
        await page.getByRole('menuitem', { name: /总览大屏/ }).click();
      }
      await page.getByTestId('system-scope-selector').locator('.ant-select-selector').click();
      await page.getByRole('option', { name: scope, exact: true }).click();
      await expect(page.getByTestId('diagnosis-insight-strip')).toHaveAttribute('data-loading', '0', { timeout: 30000 });
      await expect(page.getByTestId('metric-card-skeleton')).toHaveCount(0, { timeout: 30000 });
      await Promise.all(pending);
      const own = observations.filter(row => row.scope === scope);
      expect(own.length).toBeGreaterThan(0);
      expect(own.every(row => row.status === 200)).toBe(true);
      const batch = Object.assign({}, ...own.map(row => row.data));
      const stale = Object.entries(batch).filter(([, result]) => result.status === 'STALE'
        && result.points?.some(point => point.value != null && Number.isFinite(Number(point.value)))).map(([id]) => id);
      const rows = await page.locator('[data-testid^="diagnosis-row-"]').evaluateAll(elements => elements.map(element =>
        element.getAttribute('data-testid').slice('diagnosis-row-'.length)));
      for (const id of rows) expect(batch[id]?.status, `only FRESH may enter actual current summary: ${id}`).toBe('FRESH');
      expect(rows.filter(id => stale.includes(id))).toEqual([]);
      const text = await page.getByTestId('diagnosis-insight-strip').innerText();
      if (stale.length) expect(text).toContain('仅历史参考，不参与当前判定');
      const badges = await page.locator('main [data-source-status="STALE"]').count();
      await page.screenshot({ path: test.info().outputPath(`stale-${scope}-dashboard.png`), fullPage: true, animations: 'disabled' });
      const overviewPromise = page.waitForResponse(response => {
        const url = new URL(response.url());
        return url.pathname === '/api/v1/ai/insights/v2/overview' && url.searchParams.get('systemKey') === scope;
      }, { timeout: 30000 });
      await page.getByRole('menuitem', { name: /AI 洞察/ }).click();
      const response = await overviewPromise;
      expect(response.status()).toBe(200);
      const snapshot = (await response.json()).data;
      await expect(page.getByTestId('governed-findings')).toHaveAttribute('data-loading', '0', { timeout: 30000 });
      await expect(page.getByTestId('governed-findings')).toHaveAttribute('data-snapshot-id', snapshot.snapshotId);
      for (const finding of snapshot.topInsights) expect(finding.evidence?.sourceStatus).toBe('FRESH');
      for (const historical of snapshot.historicalReferences) {
        expect(historical.referenceOnly).toBe(true);
        expect(historical.severity == null).toBe(true);
      }
      evidence.push({ scope, staleMetricIds: stale, staleBadges: badges, currentSummaryMetricIds: rows,
        summaryText: text, snapshotId: snapshot.snapshotId, currentCount: snapshot.topInsights.length,
        historicalCount: snapshot.historicalReferences.length,
        coverage: snapshot.coverage.map(row => ({ metricId: row.metricId, status: row.queryStatus, ruleStatus: row.ruleStatus })) });
      await page.screenshot({ path: test.info().outputPath(`stale-${scope}-insight.png`), fullPage: true, animations: 'disabled' });
    }
    expect(evidence.reduce((count, row) => count + row.staleMetricIds.length, 0),
      'real finite STALE samples required; no vacuous empty-data pass').toBeGreaterThan(0);
  } finally {
    fs.writeFileSync(test.info().outputPath('stale-consistency.json'), JSON.stringify(evidence, null, 2));
  }
});
