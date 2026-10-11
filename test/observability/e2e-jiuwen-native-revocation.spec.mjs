import fs from 'node:fs';
import path from 'node:path';
import { test, expect, createE2EUser, grantSystemScope, revokeSystemScope, loginAs, postJson } from './auth.setup.mjs';

const surfaces = [
  ['总览大屏', 'dashboard', '/metrics/query/batch'], ['指标全景', 'catalog', '/metrics/query/batch'],
  ['会话回放', 'session', '/sessions'], ['链路追踪', 'trace', '/traces'],
  ['日志查询', 'logs', '/logs'], ['AI 洞察', 'insight', '/ai/insights/v2/overview'],
];
const queryScope = (response) => new URL(response.url()).searchParams.get('systemKey')
  || response.request().postDataJSON()?.systemKey;
const choose = async (page, key) => {
  await page.getByTestId('system-scope-selector').locator('.ant-select-selector').click();
  await page.getByRole('option', { name: key, exact: true }).click();
};

for (const [label, route, endpoint] of surfaces) {
  test(`R13-NATIVE-REVOKE: ${label} rejects revoked native data until explicit reselection`, async ({ browser, request }) => {
    test.setTimeout(150000);
    const reference = JSON.parse(fs.readFileSync(path.join(process.env.JIUWEN_NATIVE_REFERENCE_DIR,
      'reconciliation-summary.json'), 'utf8'));
    expect(reference.platformFactCount).toBe(2);
    expect(reference.bankReceipt).toBe(false);
    const sourceSystem = reference.systemKey;
    const otherSystem = 'mbank-demo';
    expect(sourceSystem).not.toBe(otherSystem);
    const account = await createE2EUser(request, { role: 'VIEWER', prefix: `native-revoke-${route}` });
    expect(account.response.ok()).toBe(true);
    const user = (await account.response.json()).data;
    for (const key of [sourceSystem, otherSystem]) expect((await grantSystemScope(request, user.id, key)).ok()).toBe(true);
    const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
    const page = await context.newPage();
    const pageErrors = [];
    page.on('pageerror', error => pageErrors.push(error.message));
    const denials = [];
    let observingBlockedScope = false;
    const blockedUiQueries = [];
    const queryEvents = [];
    page.on('request', query => {
      const url = new URL(query.url());
      if (url.pathname === `/api/v1${endpoint}`) queryEvents.push({ phase: 'request',
        at: Date.now(), path: url.pathname, systemKey: url.searchParams.get('systemKey') || query.postDataJSON()?.systemKey });
      if (observingBlockedScope && ['/metrics/query', '/sessions', '/traces', '/logs', '/ai/insights/v2/overview', '/ai/insights/v2/tabs/']
        .some(resource => url.pathname.startsWith(`/api/v1${resource}`))) blockedUiQueries.push(url.pathname);
    });
    page.on('response', result => {
      if (new URL(result.url()).pathname === `/api/v1${endpoint}`) queryEvents.push({
        phase: 'response', at: Date.now(), path: new URL(result.url()).pathname,
        systemKey: queryScope(result), http: result.status() });
    });
    page.on('requestfailed', query => {
      const url = new URL(query.url());
      if (url.pathname === `/api/v1${endpoint}`) queryEvents.push({ phase: 'failed',
        at: Date.now(), path: url.pathname, systemKey: url.searchParams.get('systemKey') || query.postDataJSON()?.systemKey });
    });
    try {
      await loginAs(page, account.username, account.password);
      await page.getByRole('menuitem', { name: new RegExp(label) }).click();
      const loaded = page.waitForResponse(response => new URL(response.url()).pathname === `/api/v1${endpoint}`
        && queryScope(response) === sourceSystem, { timeout: 30000 });
      await choose(page, sourceSystem);
      const response = await loaded;
      expect(response.status()).toBe(200);
      const payload = await response.json();
      expect(payload.meta?.applied_systems || payload.data?.applied_systems || payload.data?.appliedSystems).toEqual([sourceSystem]);
      if (route === 'dashboard') {
        await expect(page.getByTestId('metric-card-skeleton')).toHaveCount(0, { timeout: 30000 });
        await expect(page.locator('main')).not.toContainText('加载中', { timeout: 30000 });
      }
      if (route === 'catalog') await expect(page.getByTestId('query-count')).toHaveText('96/96', { timeout: 30000 });
      if (route === 'session') await expect(page.getByRole('row').filter({ hasText: reference.sessionId })).toHaveCount(1);
      if (route === 'insight') {
        for (const [tabLabel, root] of [['智能诊断', 'governed-findings'], ['准确率分析', 'accuracy-tab'],
          ['Agent 性能', 'agent-perf-tab'], ['Token 用量', 'token-cost-tab'], ['外部调用', 'external-tab'],
          ['业务转化漏斗', 'funnel-tab'], ['用户满意度', 'satisfaction-tab']]) {
          await page.getByRole('tab', { name: new RegExp(tabLabel) }).click({ position: { x: 10, y: 10 } });
          await expect(page.getByTestId(root)).toHaveAttribute('data-loading', '0', { timeout: 30000 });
          await expect(page.getByTestId(root)).toHaveAttribute('data-snapshot-id', payload.data.snapshotId);
        }
      }
      expect((await revokeSystemScope(request, user.id, sourceSystem)).ok()).toBe(true);
      await page.evaluate(() => window.dispatchEvent(new Event('focus')));
      await expect(page.getByTestId('system-scope-warning')).toBeVisible();
      await expect(page.locator('main')).toContainText('当前选中的系统已不在授权范围内');
      await expect(page.getByTestId('system-scope-selector').locator('.ant-select-selection-item')).toHaveCount(0);
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(page.locator('main')).not.toContainText(reference.sessionId);
      await expect(page.locator('main')).not.toContainText(reference.traceId);
      if (route === 'dashboard' || route === 'catalog') {
        await expect(page.locator('main [data-source-status="FRESH"], main [data-source-status="STALE"]')).toHaveCount(0);
      }
      if (route === 'catalog') await expect(page.getByTestId('metric-value').filter({ hasText: /\d/ })).toHaveCount(0);
      if (route === 'insight') await expect(page.locator(`main [data-snapshot-id="${payload.data.snapshotId}"]`)).toHaveCount(0);
      observingBlockedScope = true;
      const blockedObservationStarted = Date.now();
      for (const resource of ['/sessions', '/traces', '/logs', '/ai/insights/v2/overview']) {
        const denied = await context.request.get(`/api/v1${resource}?systemKey=${sourceSystem}`);
        denials.push({ resource, status: denied.status() });
        expect(denied.status()).toBe(403);
      }
      const now = new Date();
      const batch = await postJson(context.request, '/api/v1/metrics/query/batch', { systemKey: sourceSystem,
        metricIds: ['RUN-001'], from: new Date(now.getTime() - 3600000).toISOString(), to: now.toISOString(), step: '5m' });
      expect(batch.status()).toBe(403);
      const identity = new URLSearchParams({ systemKey: sourceSystem, producer: reference.producer });
      const detail = await context.request.get(`/api/v1/sessions/${reference.sessionId}?${identity}`);
      expect(detail.status()).toBe(404);
      if (route === 'insight') {
        const old = await context.request.get(`/api/v1/ai/insights/v2/tabs/diagnosis?systemKey=${sourceSystem}&snapshotId=${payload.data.snapshotId}`);
        expect([403, 404]).toContain(old.status());
      }
      await page.screenshot({ path: test.info().outputPath(`native-revoked-${route}.png`), fullPage: true, animations: 'disabled' });
      expect(blockedUiQueries, 'no browser business query while selection is invalid').toEqual([]);
      const blockedObservationMs = Date.now() - blockedObservationStarted;
      observingBlockedScope = false;
      const resumed = page.waitForResponse(result => new URL(result.url()).pathname === `/api/v1${endpoint}`
        && queryScope(result) === otherSystem, { timeout: 30000 });
      await choose(page, otherSystem);
      const after = await resumed;
      expect(after.status()).toBe(200);
      const afterPayload = await after.json();
      expect(afterPayload.meta?.applied_systems || afterPayload.data?.applied_systems || afterPayload.data?.appliedSystems).toEqual([otherSystem]);
      expect(pageErrors).toEqual([]);
      fs.writeFileSync(test.info().outputPath('native-revocation.json'), JSON.stringify({
        surface: label, referenceSession: reference.sessionId, sourceSystem, otherSystem, denials,
        revokedBatch: batch.status(), revokedExactDetail: detail.status(), requiresExplicitReselection: true,
        resumedStatus: after.status(), pageErrors, blockedUiQueries, blockedObservationMs,
        productionIdentity: 'NOT_SIGNED',
      }, null, 2));
    } finally {
      // Keep actual test-user evidence before closing its page; the default
      // admin fixture's automatic screenshot is not this failing surface.
      fs.writeFileSync(test.info().outputPath('scope-query-timing.json'), JSON.stringify({ surface: label, queryEvents, pageErrors }, null, 2));
      if (test.info().status !== test.info().expectedStatus) {
        await page.screenshot({ path: test.info().outputPath(`failed-actual-${route}.png`), fullPage: true, animations: 'disabled' }).catch(() => {});
      }
      await context.close();
    }
  });
}
