import fs from 'node:fs';
import { test, expect } from '@playwright/test';
import { csrfHeader, absoluteAppUrl } from './auth.setup.mjs';

// Deliberately NOT the authenticatedAdmin fixture: it opens Dashboard and
// would warm the exact metric queries this experiment is meant to measure.
test('R12-COLD: new application and empty browser, full authorized 96-metric seven-tab insight', async ({ browser }) => {
  test.setTimeout(240000);
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL });
  const evidence = { kind: 'APPLICATION_AND_BROWSER_COLD', physicalDiskCold: 'NOT_CONTROLLED',
    metricCacheMode: 'DISABLED_BY_OWNED_MANUAL_STACK', querySource: 'SQL',
    productionSlo: 'NOT_SIGNED', scope: 'AUTHORIZED_ALL', range: '24h', samples: [], tabs: [] };
  const base = '/api/v1/ai/insights/v2';
  const counters = async () => {
    const response = await context.request.get(`${base}/cache`);
    expect(response.status()).toBe(200);
    return (await response.json()).data;
  };
  try {
    expect(process.env.JIUWEN_COLD_STACK_STARTED_AT).toBeTruthy();
    evidence.stackStartedAt = process.env.JIUWEN_COLD_STACK_STARTED_AT;
    const login = await context.request.post('/api/v1/auth/login', {
      form: { username: process.env.OBS_E2E_ADMIN_USERNAME, password: process.env.OBS_E2E_ADMIN_PASSWORD },
      headers: await csrfHeader(context.request),
    });
    expect(login.status(), 'in-memory API login, without Dashboard navigation').toBe(200);
    evidence.before = await counters();
    expect(evidence.before.scanCount, 'cold probe must be the first snapshot builder').toBe(0);
    const page = await context.newPage();
    const starts = new Map();
    const failures = [];
    page.on('pageerror', error => failures.push(error.message));
    page.on('request', request => starts.set(request, performance.now()));
    const responsePromise = page.waitForResponse(response => new URL(response.url()).pathname === `${base}/overview`,
      { timeout: 30000 });
    const started = performance.now();
    await page.goto(absoluteAppUrl('/insight'), { waitUntil: 'domcontentloaded' });
    const response = await responsePromise;
    evidence.firstHttpMs = Math.round(performance.now() - starts.get(response.request()));
    expect(response.status()).toBe(200);
    const snapshot = (await response.json()).data;
    evidence.snapshotId = snapshot.snapshotId;
    evidence.window = snapshot.window;
    evidence.appliedSystems = snapshot.appliedSystems;
    evidence.coverage = snapshot.coverage.map(row => ({ metricId: row.metricId, source: row.source,
      queryStatus: row.queryStatus }));
    expect(snapshot.coverage).toHaveLength(96);
    expect(new URL(response.url()).searchParams.get('systemKey')).toBeNull();
    expect(snapshot.appliedSystems.length).toBeGreaterThan(0);
    expect(snapshot.coverage.filter(row => row.source === 'redis-cache'), 'no hidden metric-cache warm start').toEqual([]);
    await expect(page.getByTestId('insight-readiness')).toHaveAttribute('data-loading', '0', { timeout: 30000 });
    await expect(page.getByTestId('insight-readiness')).toHaveAttribute('data-snapshot-id', snapshot.snapshotId);
    evidence.firstDomMs = Math.round(performance.now() - started);
    evidence.afterFirst = await counters();
    expect(evidence.afterFirst.scanCount).toBe(1);
    const tabs = [['diagnosis', '智能诊断', 'governed-findings'], ['accuracy', '准确率分析', 'accuracy-tab'],
      ['perf', 'Agent 性能', 'agent-perf-tab'], ['token', 'Token 用量', 'token-cost-tab'],
      ['external', '外部调用', 'external-tab'], ['funnel', '业务转化漏斗', 'funnel-tab'],
      ['satisfaction', '用户满意度', 'satisfaction-tab']];
    for (const [key, name, root] of tabs) {
      const tabStart = performance.now();
      await page.getByRole('tab', { name: new RegExp(name) }).click({ position: { x: 10, y: 10 } });
      await expect(page.getByTestId(root)).toHaveAttribute('data-loading', '0', { timeout: 30000 });
      await expect(page.getByTestId(root)).toHaveAttribute('data-snapshot-id', snapshot.snapshotId);
      evidence.tabs.push({ key, domMs: Math.round(performance.now() - tabStart), snapshotId: snapshot.snapshotId });
    }
    evidence.sevenTabsTotalMs = Math.round(performance.now() - started);
    evidence.browserResources = await page.evaluate(() => performance.getEntriesByType('resource')
      .filter(entry => ['script', 'link'].includes(entry.initiatorType)).map(entry => ({
        path: new URL(entry.name).pathname, durationMs: Math.round(entry.duration), transferSize: entry.transferSize,
      })));
    expect(evidence.browserResources.length).toBeGreaterThan(0);
    for (let round = 0; round < 2; round += 1) {
      const warmStart = performance.now();
      const warm = await context.request.get(`${base}/overview`, { params: { range: '24h' }, timeout: 30000 });
      expect(warm.status()).toBe(200);
      const data = (await warm.json()).data;
      expect(data.coverage).toHaveLength(96);
      const sameWindow = JSON.stringify(snapshot.window) === JSON.stringify(data.window);
      if (sameWindow) expect(data.snapshotId).toBe(snapshot.snapshotId);
      evidence.samples.push({ kind: sameWindow ? 'SNAPSHOT_HOT' : 'WINDOW_ROLLOVER',
        round, elapsedMs: Math.round(performance.now() - warmStart), snapshotId: data.snapshotId });
    }
    const refreshHeaders = await csrfHeader(context.request);
    const refreshStart = performance.now();
    const refresh = await context.request.post(`${base}/refresh?range=24h`, { headers: refreshHeaders, timeout: 30000 });
    expect(refresh.status()).toBe(200);
    const rebuilt = (await refresh.json()).data;
    expect(rebuilt.coverage).toHaveLength(96);
    evidence.samples.push({ kind: 'SNAPSHOT_REBUILD_METRIC_CACHE_UNCONTROLLED',
      elapsedMs: Math.round(performance.now() - refreshStart), snapshotId: rebuilt.snapshotId,
      metricRedisHits: rebuilt.coverage.filter(row => row.source === 'redis-cache').length });
    evidence.after = await counters();
    expect(failures).toEqual([]);
    await page.screenshot({ path: test.info().outputPath('cold-insight-seven-tabs.png'), fullPage: true, animations: 'disabled' });
  } finally {
    fs.writeFileSync(test.info().outputPath('cold-insight.json'), JSON.stringify(evidence, null, 2));
    await context.close();
  }
});
