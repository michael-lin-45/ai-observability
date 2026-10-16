import fs from 'node:fs';
import path from 'node:path';
import { test, expect, absoluteAppUrl, appPath } from './auth.setup.mjs';

async function layoutGeometry(page) {
  return page.evaluate(() => {
    const bounds = (element) => {
      const rect = element?.getBoundingClientRect();
      return rect ? { left: rect.left, right: rect.right, width: rect.width } : null;
    };
    return { viewportWidth: innerWidth, documentWidth: document.documentElement.scrollWidth,
      scrollX, main: bounds(document.querySelector('main')), sidebar: bounds(document.querySelector('aside')),
      findings: bounds(document.querySelector('[data-testid="governed-findings"]')),
      envelope: bounds(document.querySelector('[data-testid="governed-envelope"]')) };
  });
}

async function assertReadableDiagnosis(page, width) {
  await page.setViewportSize({ width, height: 900 });
  // Both the fixed sidebar and content transition must settle. Waiting only
  // for main.left can capture a still-expanded sidebar at the narrow breakpoint.
  const sidebarWidth = width >= 992 ? 200 : 72;
  await expect.poll(async () => {
    const geometry = await layoutGeometry(page);
    return geometry.main?.left === sidebarWidth && geometry.sidebar?.right === sidebarWidth;
  }, { timeout: 10000, message: 'actual sidebar/content geometry must converge' }).toBe(true);
  const geometry = await layoutGeometry(page);
  expect(geometry.scrollX).toBe(0);
  expect(geometry.documentWidth).toBeLessThanOrEqual(width);
  for (const region of ['findings', 'envelope']) {
    expect(geometry[region], region).not.toBeNull();
    expect(geometry[region].left, `${region} must not sit behind fixed menu`).toBeGreaterThanOrEqual(geometry.sidebar.right);
    expect(geometry[region].right, `${region} must fit viewport`).toBeLessThanOrEqual(width);
  }
  await page.screenshot({ path: test.info().outputPath(`diagnosis-${width}-viewport.png`), animations: 'disabled' });
  await page.screenshot({ path: test.info().outputPath(`diagnosis-${width}-full.png`), fullPage: true, animations: 'disabled' });
  return geometry;
}

test('R13: native reference, governed window, five pages and seven insight tabs', async ({ page, request }) => {
  test.setTimeout(240000);
  await page.setViewportSize({ width: 1280, height: 900 });
  const reference = JSON.parse(fs.readFileSync(path.join(process.env.JIUWEN_NATIVE_REFERENCE_DIR,
    'reconciliation-summary.json'), 'utf8'));
  expect(reference.systemKey).toBe(process.env.JIUWEN_PAGE_REFERENCE_SYSTEM || 'native-jiuwen');
  expect(reference.bankReceipt).toBe(false);
  const identity = new URLSearchParams({ systemKey: reference.systemKey, producer: reference.producer });
  const sessionResponse = await request.get(`/api/v1/sessions/${reference.sessionId}?${identity}`);
  expect(sessionResponse.status()).toBe(200);
  const session = (await sessionResponse.json()).data;
  expect(session.sessionId).toBe(reference.sessionId);
  const displayResponse = await request.get('/api/v1/display-config');
  expect(displayResponse.status()).toBe(200);
  const display = (await displayResponse.json()).data;
  const configuredCards = (display.dashboard?.zones || []).filter(zone => !zone.hidden && zone.kind !== 'diagnosis')
    .reduce((count, zone) => count + (zone.cards || []).length, 0);
  expect(configuredCards, 'empty dashboard configuration cannot prove loaded cards').toBeGreaterThan(0);
  const observations = [];
  const pending = [];
  const pageErrors = [];
  const requestStarts = new Map();
  page.on('request', (query) => requestStarts.set(query, Date.now()));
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
      responseMs: Date.now() - requestStarts.get(response.request()),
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
    await expect(page).toHaveURL(new RegExp(`${appPath(`/${route}`).replace('/', '\\/')}(?:[?#]|$)`));
    await expect(page.getByTestId('system-scope-selector')).toContainText(reference.systemKey);
    await expect(page.locator('main')).toBeVisible();
    if (pageResponse) expect((await pageResponse).status(), `${name} actual scoped query`).toBe(200);
    else await expect.poll(() => observations.some((row) => row.path.endsWith('/metrics/query/batch')),
      { timeout: 30000, message: 'actual scoped dashboard batch must settle within the functional query budget' }).toBe(true);
    if (route === 'session') {
      await expect(page.getByRole('row').filter({ hasText: reference.sessionId })).toHaveCount(1);
    }
    if (route === 'dashboard') {
      await expect(page.getByTestId('metric-card-skeleton')).toHaveCount(0, { timeout: 30000 });
      await expect(page.locator('main')).not.toContainText('加载中', { timeout: 30000 });
      await expect(page.locator('main')).not.toContainText('正在加载展示配置', { timeout: 30000 });
      await expect(page.locator('main [data-source-status]')).toHaveCount(configuredCards, { timeout: 30000 });
    }
    if (route === 'catalog') {
      // A previous page's in-flight batch may finish during navigation.
      // Require the actual catalog to render and finish all governed queries.
      await expect(page.getByTestId('metrics-monitor-page')).toBeVisible();
      await expect(page.getByTestId('query-count')).toHaveText('96/96', { timeout: 30000 });
    }
    await page.screenshot({ path: test.info().outputPath(`${route}.png`), fullPage: true, animations: 'disabled' });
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
  const overviewClickAt = Date.now();
  await page.getByRole('menuitem', { name: /AI 洞察/ }).click();
  const overview = await overviewResponse;
  expect(overview.status(), 'actual scoped overview response').toBe(200);
  const snapshot = (await overview.json()).data;
  await expect(page.getByTestId('insight-readiness')).toBeVisible();
  await expect(page.getByTestId('insight-readiness')).toHaveAttribute('data-loading', '0', { timeout: 30000 });
  await expect(page.getByTestId('insight-readiness')).toHaveAttribute('data-snapshot-id', snapshot.snapshotId);
  expect(snapshot.appliedSystems).toEqual([reference.systemKey]);
  expect(snapshot.coverage.length).toBe(96);
  const overviewDomMs = Date.now() - overviewClickAt;
  const diagnosisLayouts = [];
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
    if (key === 'diagnosis') {
      diagnosisLayouts.push(await assertReadableDiagnosis(page, 1280));
      diagnosisLayouts.push(await assertReadableDiagnosis(page, 900));
      await assertReadableDiagnosis(page, 1280);
    }
    await page.screenshot({ path: test.info().outputPath(`insight-${key}.png`), fullPage: true, animations: 'disabled' });
    matrix.push({ surface: label, snapshotId: slice.snapshotId, window: slice.window,
      appliedSystems: slice.appliedSystems, scopeUi: 'PASS', businessAttribution: 'WINDOW_AGGREGATE_NOT_SINGLE_SESSION_VALUE' });
  }
  await Promise.all(pending);
  // Save actual observations before assertions so a failing contract remains auditable.
  fs.writeFileSync(test.info().outputPath('page-matrix.json'), JSON.stringify({ reference, matrix,
    snapshot, observations, pageErrors, diagnosisLayouts, overviewDomMs, configuredCards,
    performanceSlo: 'NOT_SIGNED', nativeMetricDoubleRun: 'NOT_COMPLETED', aclRevocationMatrix: 'NOT_COMPLETED' }, null, 2));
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
