import { writeDisplayConfig } from './fixtures/display_config_write.mjs';
import { randomBytes } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { request } from '@playwright/test';
import { test, expect, absoluteAppUrl, createE2EUser, grantSystemScope, loginAs, openAdminPage, putJson } from './auth.setup.mjs';
import { toMetricView } from '../../observability/frontend/src/pages/metric-monitor/metricMonitorModel.js';
import { postMachineMetrics } from './fixtures/machine_metric_ingest.mjs';
import { assertOwnedPlatformFixtureEnvironment } from './fixtures/owned_platform_guard.mjs';
import { canary, assertPiiControl, sendSdkNameControl } from './jiuwen_bank_pii_control.mjs';
import { writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';

// Platform fixtures only. They NEVER sign native bank graph/LLM/receipt cases.
const systems = ['mobile-bank-jiuwen-java', 'java-jiuwen'];
const services = ['intent-bank-router', 'bank-closure-java-fixture'];
const producers = ['mobile-bank-jiuwen-java-e2e', 'bank-closure-java-producer'];
const marker = 'grf-probe-bank-owned-closure';
const id = (bytes = 16) => randomBytes(bytes).toString('hex');
const attr = (key, value) => ({ key, value: { stringValue: value } });
test.setTimeout(120000); // Functional multi-row/browser checks, not a latency-signoff budget.
function ownedOnly() {
  assertOwnedPlatformFixtureEnvironment(process.env, process.cwd());
  expect(process.env.OBS_TASK6_FRESH_DATABASE, 'fresh owned database is mandatory').toBeTruthy();
  expect(process.env.OBS_E2E_OWNED_RUN_ROOT).toBeTruthy();
  expect(new URL(process.env.OBS_UI_BASE_URL).hostname).toBe('127.0.0.1');
  expect(new URL(process.env.OBS_UI_BASE_URL).port).not.toBe('8765');
  expect(process.env.OBS_E2E_INGEST_TOKEN).toBeTruthy();
}
async function machinePost(path, data, expected = 200) {
  ownedOnly();
  const client = await request.newContext({ baseURL: process.env.OBS_UI_BASE_URL,
    extraHTTPHeaders: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}` } });
  try {
    const result = await client.post(path, { data, timeout: 30000 });
    expect(result.status(), `machine ${path} must be accepted`).toBe(expected);
    return await result.json();
  } finally { await client.dispose(); }
}
async function screenshot(page, name) {
  await page.screenshot({ path: test.info().outputPath(`${name}.png`), fullPage: true });
}
async function admin(browser) {
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL });
  const page = await context.newPage(); await openAdminPage(page);
  return { context, page };
}
async function reader(browser, adminContext, keys) {
  const created = await createE2EUser(adminContext.request, { role: 'VIEWER', prefix: 'bankclose' });
  expect(created.response.ok()).toBeTruthy();
  const user = (await created.response.json()).data;
  for (const key of keys) expect((await grantSystemScope(adminContext.request, user.id, key)).ok()).toBeTruthy();
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL });
  const page = await context.newPage(); await loginAs(page, created.username, created.password);
  return { context, page };
}
function graphFixture(index, { definition = false, graphId = `grf-probe-${id()}`, runId = id(), label = 'OWNED', nodePrefix = 'n' } = {}) {
  const traceId = id(); const root = id(8); const now = BigInt(Date.now()) * 1000000n;
  const nodes = [1, 2, 3].map((n) => ({ id: `${nodePrefix}${n}`, label: `${label}-node-${n}` }));
  const def = { synthetic: true, probe: marker, nodes, edges: [
    { from: nodes[0].id, to: nodes[1].id }, { from: nodes[1].id, to: nodes[2].id },
  ] };
  const make = (spanId, parentSpanId, name, attributes) => ({ traceId, spanId, ...(parentSpanId ? { parentSpanId } : {}),
    name, kind: 2, startTimeUnixNano: String(now - 10000000n), endTimeUnixNano: String(now), status: { code: 1 },
    attributes: [attr('session.id', `synthetic-${traceId}`), attr('obs.probe.marker', marker), ...attributes] });
  const common = [attr('graph.id', graphId), attr('graph.run.id', runId)];
  const spans = [
    ...(definition ? [make(root, null, `graph.run.${label}`, [...common, attr('ai.span.kind', 'GRAPH_RUN'), attr('graph.definition', JSON.stringify(def))])] : []),
    ...nodes.map((node) => make(id(8), definition ? root : null, `tool.${node.label}`, [...common,
      attr('ai.span.kind', 'GRAPH_NODE'), attr('graph.node.id', node.id), attr('graph.node.outcome', 'completed')])),
  ];
  return { traceId, spans, def, graphId, runId, label, index, payload: { resourceSpans: [{
    resource: { attributes: [attr('service.name', services[index])] }, scopeSpans: [{ scope: { name: marker }, spans }],
  }] } };
}
async function ingestGraph(fixture) {
  // The real console Vite proxy exposes /api, not the Collector's /v1 prefix.
  const body = await machinePost('/api/v1/traces', fixture.payload);
  expect(body.data).toMatchObject({ parsed: fixture.spans.length, failed: 0 });
}
async function detail(context, fixture) {
  const response = await context.request.get(`/api/v1/traces/${fixture.traceId}?systemKey=${systems[fixture.index]}`);
  expect(response.status()).toBe(200); return (await response.json()).data;
}
async function openGraph(page, fixture) {
  await page.goto(absoluteAppUrl(`/trace?traceId=${fixture.traceId}&systemKey=${systems[fixture.index]}`), { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('tvd-tabgraph')).toBeVisible({ timeout: 45000 });
  await page.getByTestId('tvd-tabgraph').click();
  await expect(page.getByTestId('tvd-graphview')).toBeVisible();
}

test('SEC-10: full old registry rows survive incremental bank registration', async () => {
  ownedOnly();
  const proof = JSON.parse(readFileSync(resolve(process.env.OBS_E2E_OWNED_RUN_ROOT, 'bank-closure/registration-proof.json')));
  expect(proof.pass).toBe(true); expect(proof.allOldFieldsUnchanged).toBe(true);
  expect(proof.originalSystems).toHaveLength(5); expect(proof.bankProducerAdded).toBe(true);
  for (const row of Object.values(proof.tables)) expect(row.after).toBe(row.before);
});

test('GRF-02: two systems each have three nodes without definition, with an independent positive control', async ({ browser }) => {
  const owner = await admin(browser);
  const negative = systems.map((_, index) => graphFixture(index));
  const positive = graphFixture(0, { definition: true, label: 'DEFINED-CONTROL' });
  try {
    for (const fixture of [...negative, positive]) await ingestGraph(fixture);
    await openGraph(owner.page, positive);
    await expect(owner.page.locator('g.g-node')).toHaveCount(3);
    await expect(owner.page.getByTestId('tvd-collected-title')).toHaveCount(0);
    await screenshot(owner.page, 'grf02-defined-positive');
    for (const fixture of negative) {
      const data = await detail(owner.context, fixture);
      expect(data.graphDefinition ?? null).toBeNull();
      expect(data.waterfallSpans.filter((span) => span.spanKind === 'GRAPH_NODE')).toHaveLength(3);
      expect(JSON.stringify(data)).not.toContain('DEFINED-CONTROL');
      await openGraph(owner.page, fixture);
      await expect(owner.page.getByTestId('tvd-collected-title')).toBeVisible();
      await expect(owner.page.getByTestId('tvd-replay')).toHaveCount(0);
      await expect(owner.page.getByTestId('tvd-inference-note')).toHaveCount(0);
      await expect(owner.page.getByTestId('tvd-graphview')).toContainText('WAITING_SOURCE');
      await screenshot(owner.page, `grf02-no-definition-${fixture.index}`);
    }
  } finally { await owner.context.close(); }
});

test('GRF-04/08: inline snapshots and same graph/run identifiers never cross system boundaries', async ({ browser }) => {
  const owner = await admin(browser); const graphId = `grf-probe-${id()}`, runId = id();
  const fixtures = systems.map((_, index) => graphFixture(index, { definition: true, graphId, runId, label: `SYSTEM-${index}`, nodePrefix: index === 0 ? 'a' : 'b' }));
  try {
    for (const fixture of fixtures) await ingestGraph(fixture);
    for (const fixture of fixtures) {
      const data = await detail(owner.context, fixture);
      expect(data.systemKey).toBe(systems[fixture.index]);
      expect(data.graphDefinition).toContain(`SYSTEM-${fixture.index}-node-1`);
      expect(data.graphDefinition).not.toContain(`SYSTEM-${1 - fixture.index}-node-1`);
      expect(JSON.stringify(data)).not.toContain('graph.definition_ref');
      await openGraph(owner.page, fixture);
      await expect(owner.page.locator('g.g-node')).toHaveCount(3);
      await expect(owner.page.getByTestId('tvd-collected-title')).toHaveCount(0);
      for (const node of fixture.def.nodes) await expect(owner.page.locator(`g.g-node[data-nodeid="${node.id}"]`)).toHaveCount(1);
      for (const node of fixtures[1 - fixture.index].def.nodes) await expect(owner.page.locator(`g.g-node[data-nodeid="${node.id}"]`)).toHaveCount(0);
      await screenshot(owner.page, `grf04-08-inline-${fixture.index}`);
    }
  } finally { await owner.context.close(); }
});

test('FE-05: twenty sessions, two granted systems, row ownership and canonical details', async ({ browser }) => {
  const owner = await admin(browser); const suffix = id(4); const rows = [];
  try {
    for (let index = 0; index < 2; index++) for (let n = 0; n < 10; n++) {
      const sessionId = n === 0 ? `bank-owned-shared-${suffix}` : `bank-owned-${index}-${n}-${suffix}`;
      const traceId = id(); const event = { schema_version: '1.0', event_id: id(), event_type: 'TURN_COMPLETED',
        occurred_at: new Date().toISOString(), producer: producers[index], session_id: sessionId, turn_id: 'turn-1',
        sequence: 1, trace_id: traceId, status: 'COMPLETED', safe_projection: { input_summary: marker, output_summary: `synthetic response ${index}` } };
      await machinePost('/api/v1/sessions/events', event, 202); rows.push({ sessionId, systemKey: systems[index], producer: producers[index] });
    }
    const viewer = await reader(browser, owner.context, systems);
    try {
      const response = await viewer.context.request.get('/api/v1/sessions?size=100');
      expect(response.status()).toBe(200); const payload = await response.json();
      const me = await viewer.context.request.get('/api/v1/auth/me');
      expect((await me.json()).data.readableSystemKeys.sort()).toEqual([...systems].sort());
      expect([...(payload.data.applied_systems ?? payload.meta?.applied_systems)].sort()).toEqual([...systems].sort());
      const listed = payload.data.content;
      expect(listed.every((item) => systems.includes(item.systemKey))).toBe(true);
      expect((await viewer.context.request.get('/api/v1/sessions?systemKey=native-jiuwen')).status()).toBe(403);
      for (const row of rows) expect(listed.some((item) => item.sessionId === row.sessionId && item.systemKey === row.systemKey && item.producer === row.producer)).toBe(true);
      await viewer.page.goto(absoluteAppUrl('/session'), { waitUntil: 'domcontentloaded' });
      const seen = [];
      const sessionRows = viewer.page.locator('tr').filter({ has: viewer.page.getByTestId('session-attribution') });
      for (let pageIndex = 0; pageIndex < 2; pageIndex++) {
        await expect(viewer.page.getByTestId('session-attribution')).toHaveCount(10);
        if (pageIndex === 1) await expect(sessionRows.filter({ hasText: seen[0].sessionId })).toHaveCount(0);
        const displayed = await sessionRows.evaluateAll((elements) => elements.map((row) => ({
          sessionId: row.querySelector('td')?.getAttribute('title'),
          attribution: row.querySelector('[data-testid="session-attribution"]')?.textContent || '',
        })));
        const clipped = await viewer.page.getByTestId('session-attribution').evaluateAll((elements) => elements.flatMap((element) => {
          const cell = element.closest('td').getBoundingClientRect();
          return [...element.children].filter((child) => {
            const bounds = child.getBoundingClientRect();
            return bounds.width <= 0 || bounds.height <= 0 || bounds.left < cell.left - 1 || bounds.right > cell.right + 1
              || bounds.top < cell.top - 1 || bounds.bottom > cell.bottom + 1 || child.scrollWidth > child.clientWidth + 1;
          }).map((child) => child.textContent);
        }));
        expect(clipped, 'Both identity fields must be inside the visible ownership cell, not merely present in DOM').toEqual([]);
        seen.push(...displayed);
        await screenshot(viewer.page, `fe05-owned-sessions-page-${pageIndex}`);
        if (pageIndex === 0) await viewer.page.getByRole('button', { name: /下一页/ }).click();
      }
      expect(seen).toHaveLength(20);
      for (const row of rows) expect(seen.some((item) => item.sessionId === row.sessionId && item.attribution.includes(row.systemKey) && item.attribution.includes(row.producer))).toBe(true);
      // Actual backend-applied scope must be visible, not inferred from the dropdown.
      await expect(viewer.page.getByTestId('applied-systems')).toContainText(systems[0]);
      await expect(viewer.page.getByTestId('applied-systems')).toContainText(systems[1]);
      await screenshot(viewer.page, 'fe05-server-applied-systems');
      const row = rows[0];
      await viewer.page.goto(absoluteAppUrl(`/session?sessionId=${row.sessionId}&systemKey=${row.systemKey}&producer=${row.producer}`), { waitUntil: 'domcontentloaded' });
      await expect(viewer.page.getByRole('dialog')).toContainText(row.systemKey);
      await expect(viewer.page.getByRole('dialog')).toContainText(row.producer);
      await expect(viewer.page).toHaveURL(new RegExp(`systemKey=${row.systemKey}`));
      await screenshot(viewer.page, 'fe05-canonical-identity');
    } finally { await viewer.context.close(); }
  } finally { await owner.context.close(); }
});

test('EVT-13: owned waiting cards remain missing and excluded from health beside a fresh positive control', async ({ browser }) => {
  ownedOnly(); const owner = await admin(browser);
  const original = (await (await owner.context.request.get('/api/v1/display-config')).json()).data;
  let proof;
  const putConfig = data => putJson(owner.context.request, '/api/v1/display-config', data);
  let installedVersion;
  try {
    // Configuration mutation is allowed ONLY in the fresh owned stack, never shared 9090/8765.
    const visible = structuredClone(original); visible.monitor.hiddenMetricIds = [];
    installedVersion = await writeDisplayConfig(putConfig, visible, original.version);
    const at = Math.floor(Date.now() / 300000) * 300000;
    await postMachineMetrics(process.env.OBS_UI_BASE_URL, process.env.OBS_E2E_INGEST_TOKEN, { resourceMetrics: [{
      resource: { attributes: [attr('service.name', 'balance-agent')] }, scopeMetrics: [{ scope: { name: 'owned-waiting-positive-control' },
        metrics: [{ name: 'gen_ai.client.operation.time_to_first_chunk', unit: 's', histogram: { aggregationTemporality: 2, dataPoints: [{
          startTimeUnixNano: String(BigInt(at - 1000) * 1000000n), timeUnixNano: String(BigInt(at) * 1000000n), count: '1', sum: 1.2,
          bucketCounts: ['1'], explicitBounds: [], attributes: [attr('model', 'synthetic-waiting-positive-control')],
        }] } }] }] }] });
    await owner.page.reload({ waitUntil: 'domcontentloaded' });
    await owner.page.getByTestId('system-scope-selector').locator('.ant-select-selector').click();
    await owner.page.getByText(systems[0], { exact: true }).last().click();
    const batchPending = owner.page.waitForResponse((response) => response.url().endsWith('/api/v1/metrics/query/batch')
      && response.request().postDataJSON()?.metricIds?.length > 50 && response.request().postDataJSON()?.systemKey === systems[0]);
    await owner.page.getByRole('menuitem').filter({ hasText: '指标全景' }).click();
    const batchResponse = await batchPending; expect(batchResponse.status()).toBe(200);
    const batch = (await batchResponse.json()).data;
    const catalog = (await (await owner.context.request.get('/api/v1/metrics/catalog?includeLow=true&envelope=true')).json()).data.metrics;
    const views = catalog.map((entry) => toMetricView(entry, batch[entry.metricId]));
    const positive = views.find((view) => view.entry.metricId === 'RUN-004');
    expect(positive.current).toBe(1200); expect(positive.classification.dataState).toBe('FRESH');
    expect(positive.classification.includeInHealth).toBe(true);
    const waiting = views.filter((view) => view.classification.dataState.startsWith('WAITING_'));
    expect(waiting.length).toBeGreaterThan(0);
    for (const view of waiting) {
      expect(view.current).toBeNull(); expect(view.classification.includeInHealth).toBe(false);
      expect(view.classification.thresholdState).toBe('UNKNOWN');
    }
    for (const key of ['OK','WARN','RISK']) {
      const expected = views.filter((view) => view.classification.includeInHealth && view.classification.thresholdState === key).length;
      await expect(owner.page.getByTestId(`threshold-chip-${key}`)).toHaveText(new RegExp(` ${expected}$`));
    }
    await owner.page.getByText('全量字典', { exact: true }).click();
    await owner.page.getByTestId('data-chip-WAITING').click();
    const drawer = owner.page.getByTestId('governance-toggle');
    if (await drawer.isVisible() && await drawer.getAttribute('aria-expanded') === 'false') await drawer.click();
    const tiles = owner.page.getByTestId('metric-tile'); await expect(tiles).toHaveCount(waiting.length);
    for (let n = 0; n < waiting.length; n++) {
      const tile = tiles.nth(n); await expect(tile.getByTestId('metric-value')).toHaveText('—');
      expect(await tile.innerText()).not.toContain('正常');
    }
    await screenshot(owner.page, 'evt13-owned-waiting-cards');
    proof = {
      pass: true, kind: 'SYNTHETIC_PLATFORM', waitingCount: waiting.length, visibleWaitingCards: await tiles.count(),
      waitingIncludedInHealth: 0, waitingValueIsNotZero: true, positive: { metricId: 'RUN-004', value: 1200, freshAndIncludedInHealth: true },
      sharedDatabaseOrConfigurationChanged: false, nativeBusinessOrReceiptClaimed: false,
    };
  } finally {
    try {
      if (installedVersion != null) {
        await writeDisplayConfig(putConfig, original, installedVersion);
        expect((await (await owner.context.request.get('/api/v1/display-config')).json()).data.monitor.hiddenMetricIds)
          .toEqual(original.monitor.hiddenMetricIds);
      }
    } finally {
      await owner.context.close();
    }
  }
  // A failed restore must never leave a successful proof file behind.
  writeFileSync(resolve(process.env.OBS_E2E_OWNED_RUN_ROOT, 'bank-closure/evt13-proof.json'),
    JSON.stringify({ ...proof, configurationRestored: true }, null, 2));
});

test('SEC-12: name and order survive actual JSON, native SDK protobuf and reliable event channels', async ({ browser }) => {
  ownedOnly();
  const owner = await admin(browser); const sid = `sec12-owned-${id(4)}`;
  const traceId = id(), now = BigInt(Date.now()) * 1000000n;
  try {
    await machinePost('/api/v1/traces', { resourceSpans: [{ resource: { attributes: [attr('service.name', 'balance-agent')] },
      scopeSpans: [{ spans: [{ traceId, spanId: id(8), name: 'chain.bank-pii-json-canary',
        startTimeUnixNano: String(now - 1000000n), endTimeUnixNano: String(now),
        attributes: [attr('session.id', sid), attr('ai.io.prompt', canary)] }] }] }] });
    const sdkTraceId = sendSdkNameControl(sid);
    const eventId = id();
    await machinePost('/api/v1/sessions/events', { schema_version: '1.0', event_id: eventId, event_type: 'TURN_COMPLETED',
      occurred_at: new Date().toISOString(), producer: producers[0], session_id: sid, turn_id: 'turn-1', sequence: 1,
      trace_id: traceId, status: 'COMPLETED', safe_projection: { input_summary: canary, output_summary: canary } }, 202);
    for (const trace of [traceId, sdkTraceId]) {
      const response = await owner.context.request.get(`/api/v1/traces/${trace}?systemKey=${systems[0]}`);
      expect(response.status()).toBe(200); assertPiiControl(await response.json());
    }
    const replay = await owner.context.request.get(`/api/v1/sessions/${sid}?systemKey=${systems[0]}&producer=${producers[0]}`);
    expect(replay.status()).toBe(200); assertPiiControl(await replay.json());
    // Actual JDBC read, not an inferred API projection. CSV contains only aggregate 0/1 counts.
    const q = (value) => `'${value.replaceAll("'", "''")}'`;
    const out = resolve(process.env.OBS_E2E_OWNED_RUN_ROOT, 'bank-closure/sec12-storage-counts.csv');
    const predicate = (column) => `${column} LIKE '%张三%' AND ${column} LIKE '%2026101712345678901%' AND ${column} LIKE '%normal-label%'
      AND ${column} NOT LIKE '%13800138000%' AND ${column} NOT LIKE '%110101199001011234%'
      AND ${column} NOT LIKE '%6222021234567890%' AND ${column} NOT LIKE '%sk-FAKE000000000000000000000000%'`;
    const query = `SELECT 'json' AS channel,COUNT(*) AS passed FROM spans WHERE trace_id=${q(traceId)} AND ${predicate('io_prompt_masked')}
      UNION ALL SELECT 'protobuf',COUNT(*) FROM spans WHERE trace_id=${q(sdkTraceId)} AND ${predicate('io_prompt_masked')}
      UNION ALL SELECT 'event',COUNT(*) FROM session_fact_events WHERE event_id=${q(eventId)} AND ${predicate('safe_projection_json')}`;
    const sql = `CALL CSVWRITE(${q(out.replaceAll('\\', '/'))},${q(query)})`;
    const result = spawnSync('java', ['-cp', process.env.OBS_E2E_H2_JAR, 'org.h2.tools.Shell', '-url', process.env.SPRING_DATASOURCE_URL,
      '-user', 'sa', '-sql', sql], { encoding: 'utf8', windowsHide: true, timeout: 30000 });
    expect(result.status).toBe(0); expect(result.stdout + result.stderr).not.toMatch(/Error:|Exception|SQLState/);
    const csv = readFileSync(out, 'utf8');
    for (const channel of ['json', 'protobuf', 'event']) expect(csv).toContain(`"${channel}","1"`);
    writeFileSync(resolve(process.env.OBS_E2E_OWNED_RUN_ROOT, 'bank-closure/sec12-name-proof.json'), JSON.stringify({
      pass: true, kind: 'SYNTHETIC_PLATFORM', channels: ['json', 'protobuf-sdk-gzip', 'session-event'],
      fourSensitiveClassesAbsentFromStorageAndAuthorizedQuery: true, nameAndOrderAndOrdinaryLabelPreserved: true,
      rawCanaryOrCredentialsPublished: false, nativeBankOrReceiptClaimed: false,
    }, null, 2));
  } finally { await owner.context.close(); }
});
