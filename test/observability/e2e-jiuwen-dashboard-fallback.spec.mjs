import { writeDisplayConfig } from './fixtures/display_config_write.mjs';
import fs from 'node:fs';
import { execFileSync } from 'node:child_process';
import { test, expect } from './legacy.auth.setup.mjs';

// Literal pinned inventory, not the current implementation computing its oracle.
const IDS = ['AGT-002', 'BUS-001', 'BUS-009', 'BUS-012', 'BUS-017', 'BUS-018',
  'QLT-011', 'QLT-021', 'QLT-022', 'QLT-023', 'REL-001', 'REL-005', 'REL-016',
  'RUN-003', 'RUN-004', 'RUN-006', 'RUN-007', 'RUN-014', 'RUN-024', 'USG-001', 'USG-003'];
const idsIn = value => [...new Set(JSON.stringify(value).match(/\b[A-Z]{3}-\d{3}\b/g) || [])].sort();

test('TC-UI-06: all 21 pinned IDs retain global fallback and real dashboard consumers in both Jiuwen scopes', async ({ page, request }, testInfo) => {
  test.setTimeout(120000);
  const file = 'observability/backend/src/main/java/com/observability/display/DefaultDisplayConfigFactory.java';
  const baseline = execFileSync('git', ['show', '83abd394:' + file], { encoding: 'utf8' });
  expect([...new Set(baseline.match(/[A-Z]{3}-\d{3}/g))].sort()).toEqual(IDS);
  expect(fs.readFileSync(file, 'utf8').replaceAll('\r\n', '\n')).toBe(baseline.replaceAll('\r\n', '\n'));
  const response = await request.get('/api/v1/display-config');
  expect(response.status()).toBe(200);
  const original = (await response.json()).data;
  const cp = process.env.JIUWEN_DEFAULT_FACTORY_CLASSPATH;
  expect(cp, 'explicit validated classes required, no synthetic config builder').toBeTruthy();
  const globalFixture = JSON.parse(execFileSync('java', ['-Dfile.encoding=UTF-8', '-cp', cp,
    'test/observability/fixtures/DashboardDefaultProbe.java'], { encoding: 'utf8', timeout: 30000 }));
  expect(idsIn(globalFixture.dashboard)).toEqual(IDS);
  const factoryTitles = globalFixture.dashboard.zones.flatMap(z => z.cards || []).map(c => c.title);
  for (const title of ['访问用户量', '请求负载', '运行健康', '模型 TTFT']) expect(factoryTitles).toContain(title);
  expect(JSON.stringify(globalFixture)).not.toContain('\uFFFD');
  // Do not downgrade a v2 deployment for a historical v1 fixture.
  expect(original.schemaVersion).toBe(globalFixture.schemaVersion);
  const putConfig = data => request.put('/api/v1/display-config', { data });
  const installedVersion = await writeDisplayConfig(putConfig, globalFixture, original.version);
  try {
  const global = (await (await request.get('/api/v1/display-config')).json()).data;
  expect(idsIn(global.dashboard)).toEqual(IDS);
  const cards = global.dashboard.zones.filter(z => !z.hidden && z.kind !== 'diagnosis').flatMap(z => z.cards || []);
  const matrix = IDS.map(id => ({ id, consumers: cards.filter(c => idsIn(c).includes(id)).map(c => ({ id: c.id, title: c.title })) }));
  for (const row of matrix) expect(row.consumers.length, row.id + ' must have a visible configured consumer').toBeGreaterThan(0);
  const results = [];
  for (const systemKey of [null, 'native-jiuwen', 'java-jiuwen']) {
    const scoped = await request.get('/api/v1/display-config', systemKey ? { params: { systemKey } } : {});
    expect(scoped.status()).toBe(200);
    const config = (await scoped.json()).data;
    expect(config).toEqual(global);
    for (const row of matrix) expect(idsIn(config.dashboard), row.id + ' fallback').toContain(row.id);
    const batchPromise = page.waitForResponse(r => {
      if (new URL(r.url()).pathname !== '/api/v1/metrics/query/batch' || r.request().method() !== 'POST') return false;
      const query = r.request().postDataJSON();
      return (query.systemKey || null) === systemKey && IDS.every(id => query.metricIds?.includes(id));
    }, { timeout: 60000 });
    if (!systemKey) await page.goto(process.env.OBS_UI_BASE_URL + '/dashboard', { waitUntil: 'domcontentloaded' });
    else {
      await page.getByTestId('system-scope-selector').locator('.ant-select-selector').click();
      await page.getByRole('option', { name: systemKey, exact: true }).click();
    }
    const batchResponse = await batchPromise;
    expect(batchResponse.ok()).toBeTruthy();
    const body = await batchResponse.json();
    for (const id of IDS) expect(Object.hasOwn(body.data, id), id + ' batch disposition').toBe(true);
    await expect(page.getByTestId('metric-card-skeleton')).toHaveCount(0, { timeout: 30000 });
    await expect(page.locator('main [data-source-status]')).toHaveCount(cards.length, { timeout: 30000 });
    for (const card of cards) if (card.title) await expect(page.getByText(card.title, { exact: true }).first()).toBeVisible();
    results.push({ systemKey: systemKey || 'AUTHORIZED_SET', ids: IDS, renderedCards: cards.length, configurationEqualsGlobal: true });
    await page.screenshot({ path: testInfo.outputPath('dashboard-' + (systemKey || 'all') + '.png'), fullPage: true });
  }
  fs.writeFileSync(testInfo.outputPath('ui06-21-id-matrix.json'), JSON.stringify({ baselineCommit: '92afed9', splitBaselineCommit: '83abd394',
    criterion: 'User approved actual complete 21-ID inventory; 19 was historical prose error', matrix, results,
    priorCustomInventory: idsIn(original.dashboard), fixtureOrigin: 'Actual DefaultDisplayConfigFactory from fresh validated classes',
    boundary: 'Owned-copy configuration fixture; original restored in finally; not equal business values across systems' }, null, 2));
  } finally {
    await writeDisplayConfig(putConfig, original, installedVersion);
    const actual = (await (await request.get('/api/v1/display-config')).json()).data;
    expect(actual.dashboard).toEqual(original.dashboard);
    expect(actual.monitor).toEqual(original.monitor);
  }
});
