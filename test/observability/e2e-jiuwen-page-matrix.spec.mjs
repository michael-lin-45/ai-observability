import fs from 'node:fs';
import path from 'node:path';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';

test('R13: native reference, governed window, five pages and seven insight tabs', async ({ page, request }) => {
  test.setTimeout(240000);
  const reference = JSON.parse(fs.readFileSync(path.join(process.env.JIUWEN_NATIVE_REFERENCE_DIR,
    'reconciliation-summary.json'), 'utf8'));
  expect(reference.systemKey).toBe('native-jiuwen');
  expect(reference.bankReceipt).toBe(false);
  const identity = new URLSearchParams({ systemKey: reference.systemKey, producer: reference.producer });
  const sessionResponse = await request.get(`/api/v1/sessions/${reference.sessionId}?${identity}`);
  expect(sessionResponse.status()).toBe(200);
  const session = (await sessionResponse.json()).data;
  expect(session.sessionId).toBe(reference.sessionId);
  const observations = [];
  const pending = [];
  const pageErrors = [];
  page.on('pageerror', (error) => pageErrors.push(error.message));
  page.on('response', (response) => {
    const url = new URL(response.url());
    if (!url.pathname.startsWith('/api/v1/') || response.request().method() === 'OPTIONS') return;
    if (!['/metrics/query/batch', '/ai/insights/v2/overview', '/ai/insights/v2/tabs/', '/sessions', '/traces', '/logs']
      .some((suffix) => url.pathname.includes(suffix))) return;
    const body = response.request().postDataJSON();
    const selected = url.searchParams.get('systemKey') || body?.systemKey || null;
    if (selected !== reference.systemKey) return; // initial authorized-all requests predate selecting the scope
    pending.push(response.json().then((payload) => observations.push({
      path: url.pathname, status: response.status(), systemKey: selected,
      meta: payload.meta, data: payload.data,
    })).catch((error) => observations.push({ path: url.pathname, status: response.status(),
      systemKey: selected, parseError: error.message })));
  });
  await page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded' });
  // Ant Select's visible selected label overlays its readonly search input.
  // Click the same visible selector as a human, not the hidden input or force-click.
  await page.getByTestId('system-scope-selector').locator('.ant-select-selector').click();
  await page.getByRole('option', { name: reference.systemKey, exact: true }).click();
  const surfaces = [['总览大屏', 'dashboard'], ['指标全景', 'catalog'],
    ['会话回放', 'session'], ['链路追踪', 'trace'], ['日志查询', 'logs']];
  const matrix = [];
  for (const [name, route] of surfaces) {
    const endpoint = { catalog: '/metrics/query/batch', session: '/sessions', trace: '/traces', logs: '/logs' }[route];
    const pageResponse = endpoint ? page.waitForResponse((response) => {
      const url = new URL(response.url());
      const selected = url.searchParams.get('systemKey') || response.request().postDataJSON()?.systemKey;
      return url.pathname === `/api/v1${endpoint}` && selected === reference.systemKey;
    }, { timeout: 30000 }) : null;
    await page.getByRole('menuitem', { name: new RegExp(name) }).click();
    await expect(page).toHaveURL(new RegExp(`/obs/${route}(?:[?#]|$)`));
    await expect(page.getByTestId('system-scope-selector')).toContainText(reference.systemKey);
    await expect(page.locator('main')).toBeVisible();
    if (pageResponse) expect((await pageResponse).status(), `${name} actual scoped query`).toBe(200);
    else await expect.poll(() => observations.some((row) => row.path.endsWith('/metrics/query/batch')),
      { timeout: 30000, message: 'actual scoped dashboard batch must settle within the functional query budget' }).toBe(true);
    if (route === 'session') {
      await expect(page.getByRole('row').filter({ hasText: reference.sessionId })).toHaveCount(1);
    }
    if (route === 'catalog') {
      // A previous page's in-flight batch may finish during navigation.
      // Require the actual catalog to render and finish all governed queries.
      await expect(page.getByTestId('metrics-monitor-page')).toBeVisible();
      await expect(page.getByTestId('query-count')).toHaveText('96/96', { timeout: 30000 });
    }
    await page.screenshot({ path: test.info().outputPath(`${route}.png`), fullPage: true });
    matrix.push({ surface: name, scope: reference.systemKey, referenceSession: reference.sessionId,
      scopeUi: 'PASS', businessAttribution: route === 'dashboard' || route === 'catalog'
        ? 'WINDOW_AGGREGATE_NOT_SINGLE_SESSION_VALUE' : 'REFERENCE_EXACT_DETAIL_VERIFIED_BY_NATIVE_RECON' });
  }
  // Snapshot construction can outlive Playwright's default 5s assertion poll.
  // Use the same bounded response budget as the other actual page queries;
  // this is not a performance-SLO pass, and content must still settle below.
  const overviewResponse = page.waitForResponse((response) => {
    const url = new URL(response.url());
    return url.pathname === '/api/v1/ai/insights/v2/overview'
      && url.searchParams.get('systemKey') === reference.systemKey;
  }, { timeout: 30000 });
  await page.getByRole('menuitem', { name: /AI 洞察/ }).click();
  const overview = await overviewResponse;
  expect(overview.status(), 'actual scoped overview response').toBe(200);
  const snapshot = (await overview.json()).data;
  await expect(page.getByTestId('insight-readiness')).toBeVisible();
  await expect(page.getByTestId('insight-readiness')).toHaveAttribute('data-loading', '0', { timeout: 30000 });
  await expect(page.getByTestId('insight-readiness')).toHaveAttribute('data-snapshot-id', snapshot.snapshotId);
  expect(snapshot.appliedSystems).toEqual([reference.systemKey]);
  expect(snapshot.coverage.length).toBe(96);
  const tabs = [['diagnosis','智能诊断'], ['accuracy','准确率分析'], ['perf','Agent 性能'],
    ['token','Token 用量'], ['external','外部调用'], ['funnel','业务转化漏斗'], ['satisfaction','用户满意度']];
  const tabRoots = { diagnosis: 'governed-findings', accuracy: 'accuracy-tab', perf: 'agent-perf-tab',
    token: 'token-cost-tab', external: 'external-tab', funnel: 'funnel-tab', satisfaction: 'satisfaction-tab' };
  for (const [key, label] of tabs) {
    // The last tabs can be partially clipped by the overflow control at 1280px.
    // Use the visible leading icon/label area, not the potentially clipped center.
    await page.getByRole('tab', { name: new RegExp(label) }).click({ position: { x: 10, y: 10 } });
    await expect(page.getByRole('tab', { name: new RegExp(label) })).toHaveAttribute('aria-selected', 'true');
    const result = await request.get(`/api/v1/ai/insights/v2/tabs/${key}`, {
      params: { systemKey: reference.systemKey, range: '24h', snapshotId: snapshot.snapshotId },
    });
    expect(result.status()).toBe(200);
    const slice = (await result.json()).data;
    expect(slice.snapshotId).toBe(snapshot.snapshotId);
    expect(slice.appliedSystems).toEqual([reference.systemKey]);
    expect(slice.window).toEqual(snapshot.window);
    await expect(page.getByTestId(tabRoots[key])).toBeVisible();
    await expect(page.getByTestId(tabRoots[key])).toHaveAttribute('data-loading', '0', { timeout: 30000 });
    await expect(page.getByTestId(tabRoots[key])).toHaveAttribute('data-snapshot-id', snapshot.snapshotId);
    await page.screenshot({ path: test.info().outputPath(`insight-${key}.png`), fullPage: true });
    matrix.push({ surface: label, snapshotId: slice.snapshotId, window: slice.window,
      appliedSystems: slice.appliedSystems, scopeUi: 'PASS', businessAttribution: 'WINDOW_AGGREGATE_NOT_SINGLE_SESSION_VALUE' });
  }
  await Promise.all(pending);
  // Save actual observations before assertions so a failing contract remains auditable.
  fs.writeFileSync(test.info().outputPath('page-matrix.json'), JSON.stringify({ reference, matrix,
    snapshot, observations, pageErrors, nativeMetricDoubleRun: 'NOT_COMPLETED', aclRevocationMatrix: 'NOT_COMPLETED' }, null, 2));
  expect(pageErrors).toEqual([]);
  for (const endpoint of ['/metrics/query/batch', '/sessions', '/traces', '/logs']) {
    expect(observations.some((row) => row.path.endsWith(endpoint)), `actual UI request ${endpoint}`).toBe(true);
  }
  expect(observations.some((row) => row.path.endsWith('/ai/insights/v2/overview'))).toBe(true);
  for (const row of observations) {
    expect(row.status, row.path).toBe(200);
    const applied = row.meta?.applied_systems || row.data?.applied_systems || row.data?.appliedSystems;
    expect(applied, `scope echo ${row.path}`).toEqual([reference.systemKey]);
    if (row.path.includes('/ai/insights/v2/')) {
      expect(row.data.snapshotId, `UI snapshot ${row.path}`).toBe(snapshot.snapshotId);
      expect(row.data.window, `UI window ${row.path}`).toEqual(snapshot.window);
    }
  }
});
