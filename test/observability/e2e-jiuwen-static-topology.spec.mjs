import fs from 'node:fs';
import { randomBytes } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

// Explicit synthetic platform contracts. Native Swarm/Java runs are verified separately.
const systemKey = 'native-jiuwen';
const id = n => randomBytes(n).toString('hex');
const attr = (key, value) => ({ key, value: { stringValue: value } });
async function machine(path, data, expected = 200) {
  let response;
  try {
    response = await fetch(new URL(path, process.env.OBS_UI_BASE_URL), { method: 'POST',
      headers: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}`, 'Content-Type': 'application/json' },
      body: JSON.stringify(data), signal: AbortSignal.timeout(20000) });
  } catch { throw new Error('Static graph transport failed; credentials omitted'); }
  expect(response.status).toBe(expected);
  return response.json();
}
function stored(traceId, graphId) {
  if (!/^[a-f0-9]{32}$/.test(traceId) || !/^static-contract-[a-f0-9]+$/.test(graphId)) throw new Error('Unsafe fixture identity');
  const sql = `SELECT span_id,system_key,attributes FROM spans WHERE trace_id='${traceId}' ORDER BY span_id`;
  const out = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql', sql, '-list'], { encoding: 'utf8' });
  expect(out).not.toMatch(/^Error:/m);
  return parseH2List(out, { requireEventId: false });
}
async function fixture(mode = 'bound') {
  expect(process.env.OBS_E2E_INGEST_TOKEN, 'runtime-only machine token required').toBeTruthy();
  const graphId = 'static-contract-' + id(8), runId = 'static-run-' + id(8), traceId = id(16);
  const definition = { graphId, system: systemKey, version: 'v1',
    nodes: [{ id: 'a', label: 'Static A v1' }, { id: 'b', label: 'Static B' }, { id: 'c', label: 'Static candidate C' }],
    edges: [{ from: 'a', to: 'b' }, { from: 'b', to: 'c' }] };
  const published = await machine('/api/v1/graph-topologies', { systemKey, graphId, source: 'static_api', definition });
  expect(published.revision).toBe(1);
  const changed = await machine('/api/v1/graph-topologies', { systemKey, graphId, source: 'static_api',
    definition: { ...definition, version: 'v2', nodes: definition.nodes.map(n => n.id === 'a' ? { ...n, label: 'DO NOT PICK latest v2' } : n) } });
  expect(changed.revision).toBe(2);
  const runs = mode === 'multiple-runs' ? [runId, runId + '-2'] : [runId];
  for (const run of mode === 'unbound' ? [] : runs) {
    await machine('/api/v1/graph-runs', { systemKey, graphId, runId: run, contentHash: published.contentHash,
      executions: [{ executionId: 'exec-a', nodeId: 'a', index: 0 },
        { executionId: 'exec-b', nodeId: 'b', predecessorNodeId: 'a', index: 1 }] });
  }
  const end = BigInt(Date.now()) * 1000000n;
  const parsed = await machine('/api/v1/traces', { resourceSpans: [{
    resource: { attributes: [attr('service.name', 'native-jiuwen-e2e')] },
    scopeSpans: [{ scope: { name: 'static-topology-platform-contract', version: '1' },
      spans: runs.map(run => ({ traceId, spanId: id(8), name: 'agent.graph.run static-only-contract', kind: 1,
        status: { code: 1 }, startTimeUnixNano: String(end - 100000000n), endTimeUnixNano: String(end),
        attributes: [attr('ai.span.kind', 'GRAPH_RUN'), attr('graph.id', mode === 'wrong-graph' ? graphId + '-wrong' : graphId), attr('graph.run.id', run)] })) }],
  }] });
  expect(parsed.data).toMatchObject({ parsed: runs.length, failed: 0 });
  return { traceId, graphId, runId, definition, published, changed, mode };
}
async function open(page, traceId) {
  await page.goto(absoluteAppUrl('/trace?traceId=' + traceId + '&systemKey=' + systemKey), { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(traceId, { timeout: 30000 });
  await page.getByTestId('tvd-tabgraph').click();
}
function save(name, data) { fs.writeFileSync(test.info().outputPath(name), JSON.stringify(data, null, 2)); }

test('OJ-TOPO-01/03: static exact v1 binding without span definition renders observed versus candidate edges', async ({ page, request }) => {
  test.setTimeout(90000);
  const f = await fixture(), before = stored(f.traceId, f.graphId);
  const foreign = await machine('/api/v1/graph-topologies', { systemKey: 'mbank-demo', graphId: f.graphId,
    source: 'static_api', definition: f.definition }, 403);
  expect(foreign.code).toBe('INGEST_SYSTEM_DENIED');
  expect(before).toHaveLength(1);
  expect(JSON.parse(before[0].attributes)).not.toHaveProperty('graph.definition');
  const response = await request.get('/api/v1/traces/' + f.traceId);
  expect(response.status()).toBe(200); const detail = (await response.json()).data;
  expect(JSON.parse(detail.graphDefinition)).toEqual(f.definition);
  const run = detail.businessRuns.find(r => r.runId === f.runId);
  expect(run.definitionRef).toMatchObject({ revision: 1, contentHash: f.published.contentHash });
  expect(run.edges).toEqual([{ from: 'a', to: 'b', evidenceIds: ['exec-b'], state: 'OBSERVED' }]);
  expect(run.nodes.find(n => n.nodeId === 'c').state).toBe('UNKNOWN');
  await open(page, f.traceId);
  const svg = page.getByTestId('tvd-gsvg');
  await expect(page.getByTestId('tvd-collected-title')).toHaveCount(0);
  await expect(svg.locator('g[data-nodeid="a"]')).toContainText('Static A v1');
  await expect(svg).not.toContainText('DO NOT PICK latest v2');
  const observed = svg.locator('path.g-edge[data-from="a"][data-to="b"]');
  const candidate = svg.locator('path.g-edge[data-from="b"][data-to="c"]');
  await expect(observed).toHaveAttribute('data-edge-state', 'OBSERVED');
  await expect(observed).toHaveAttribute('data-evidence-count', '1');
  await expect(observed.locator('title')).toContainText('exec-b');
  await expect(candidate).toHaveAttribute('data-edge-state', 'UNKNOWN');
  await expect(candidate).not.toHaveAttribute('data-evidence-count');
  await expect(candidate.locator('title')).toContainText('尚无业务转移证据');
  const styles = await Promise.all([observed, candidate].map(locator => locator.evaluate(el => {
    const s = getComputedStyle(el); return { stroke: s.stroke, width: s.strokeWidth, opacity: s.opacity };
  })));
  expect(styles[0].stroke).not.toBe(styles[1].stroke);
  await expect(svg.locator('g[data-nodeid="c"]')).toContainText('未知');
  expect(stored(f.traceId, f.graphId)).toEqual(before);
  save('static-binding-contract.json', { evidenceKind: 'synthetic-platform-contract-not-native-definition', fixture: f, sql: before, detail, styles, foreignGraphDenied: foreign });
  await page.screenshot({ path: test.info().outputPath('static-exact-bound-v1.png'), fullPage: true });
});

for (const mode of ['unbound', 'wrong-graph', 'multiple-runs']) test('Static topology fail-closed: ' + mode, async ({ page, request }) => {
  test.setTimeout(90000);
  const f = await fixture(mode), before = stored(f.traceId, f.graphId);
  const response = await request.get('/api/v1/traces/' + f.traceId);
  expect(response.status()).toBe(200); const detail = (await response.json()).data;
  expect(detail.graphDefinition).toBeNull();
  await open(page, f.traceId);
  if (mode !== 'multiple-runs') {
    await expect(page.getByTestId('tvd-business-graph-status')).toContainText('WAITING_SOURCE');
    await expect(page.getByTestId('tvd-collected-title')).toHaveText('已采集调用');
    await expect(page.locator('path.g-edge')).toHaveCount(0);
  } else {
    // R-86 retains multi-run composite layout; this case only forbids choosing a single static definition.
    await expect(page.getByTestId('tvd-gsvg')).not.toContainText('Static A v1');
    await expect(page.getByTestId('tvd-gsvg')).not.toContainText('DO NOT PICK latest v2');
    await expect(page.locator('path.g-edge[data-edge-state="OBSERVED"]')).toHaveCount(0);
  }
  await expect(page.getByTestId('tvd-gsvg').locator('g[data-nodeid="c"]')).toHaveCount(0);
  expect(stored(f.traceId, f.graphId)).toEqual(before);
  save('static-binding-rejected.json', { evidenceKind: 'synthetic-platform-contract', fixture: f, sql: before, detail });
});
