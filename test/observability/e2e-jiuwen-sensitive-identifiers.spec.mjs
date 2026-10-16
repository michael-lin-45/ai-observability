import fs from 'node:fs';
import { randomBytes } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

// Synthetic privacy contracts; native application regressions run separately.
const systemKey = 'native-jiuwen';
const rawIdentifier = '13800138000';
const maskedIdentifier = '138****8000';
const alpha = () => [...randomBytes(20)].map(b => String.fromCharCode(97 + b % 26)).join('');
const hex = n => randomBytes(n).toString('hex');
const attr = (key, value) => ({ key, value: { stringValue: value } });
const save = (name, data) => fs.writeFileSync(test.info().outputPath(name), JSON.stringify(data, null, 2));

async function machine(path, data, expected = 200) {
  let response;
  try {
    response = await fetch(new URL(path, process.env.OBS_UI_BASE_URL), {
      method: 'POST', headers: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}`, 'Content-Type': 'application/json' },
      body: JSON.stringify(data), signal: AbortSignal.timeout(20000),
    });
  } catch { throw new Error('Privacy contract transport failed; credentials omitted'); }
  expect(response.status).toBe(expected);
  const body = await response.json();
  expect(JSON.stringify(body)).not.toContain(rawIdentifier);
  return body;
}
function query(sql) {
  const raw = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql', sql, '-list'], { encoding: 'utf8' });
  expect(raw).not.toMatch(/^Error:/m);
  expect(raw).not.toContain(rawIdentifier);
  return parseH2List(raw, { requireEventId: false });
}
function stored(traceId) {
  if (!/^[a-f0-9]{32}$/.test(traceId)) throw new Error('Unsafe test trace identity');
  return query(`SELECT span_id,parent_span_id,system_key,attributes FROM spans WHERE trace_id='${traceId}' ORDER BY span_id`);
}
function topologyCount(graphId) {
  if (!/^privacy-graph-[a-z]+$/.test(graphId)) throw new Error('Unsafe test graph identity');
  return Number(query(`SELECT COUNT(*) AS row_count FROM graph_topology WHERE system_key='${systemKey}' AND graph_id='${graphId}'`)[0].row_count);
}
async function fixture() {
  const graphId = 'privacy-graph-' + alpha(), runId = 'privacy-run-' + alpha();
  const definition = { graphId, system: systemKey, nodes: [{ id: 'a', label: 'Privacy safe A' }, { id: 'b', label: 'Privacy safe B' }], edges: [{ from: 'a', to: 'b' }] };
  const published = await machine('/api/v1/graph-topologies', { systemKey, graphId, source: 'static_api', definition });
  return { graphId, runId, definition, contentHash: published.contentHash };
}
async function bind(f) {
  await machine('/api/v1/graph-runs', { systemKey, graphId: f.graphId, runId: f.runId, contentHash: f.contentHash,
    executions: [{ executionId: 'safe-exec-a', nodeId: 'a', index: 0 }, { executionId: 'safe-exec-b', nodeId: 'b', predecessorNodeId: 'a', index: 1 }] });
}
async function ingest(f, { nodeSensitive = false, definition = null } = {}) {
  const traceId = hex(16), rootId = hex(8), end = BigInt(Date.now()) * 1000000n;
  const attributes = [attr('ai.span.kind', 'GRAPH_RUN'), attr('graph.id', f.graphId), attr('graph.run.id', f.runId)];
  if (definition) attributes.push(attr('graph.definition', definition));
  const spans = [{ traceId, spanId: rootId, name: 'agent.graph.run privacy-contract', kind: 1,
    startTimeUnixNano: String(end - 100000000n), endTimeUnixNano: String(end), attributes }];
  if (nodeSensitive) spans.push({ traceId, spanId: hex(8), parentSpanId: rootId, name: 'agent.invoke privacy-child', kind: 1,
    startTimeUnixNano: String(end - 80000000n), endTimeUnixNano: String(end - 10000000n),
    attributes: [attr('ai.span.kind', 'AGENT_STEP'), attr('graph.node.id', rawIdentifier)] });
  const response = await machine('/api/v1/traces', { resourceSpans: [{ resource: { attributes: [attr('service.name', 'native-jiuwen-e2e')] },
    scopeSpans: [{ scope: { name: 'synthetic-sensitive-identity-contract' }, spans }] }] });
  expect(response.data).toMatchObject({ parsed: spans.length, failed: 0 });
  return traceId;
}
async function detail(request, traceId) {
  const response = await request.get('/api/v1/traces/' + traceId);
  expect(response.status()).toBe(200);
  const data = (await response.json()).data;
  expect(JSON.stringify(data)).not.toContain(rawIdentifier);
  return data;
}
async function open(page, traceId) {
  await page.goto(absoluteAppUrl('/trace?traceId=' + traceId + '&systemKey=' + systemKey), { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(traceId, { timeout: 30000 });
  await page.getByTestId('tvd-tabgraph').click();
}
async function assertSafeFallback(page, traceId) {
  await open(page, traceId);
  await expect(page.getByTestId('tvd-collected-title')).toHaveText('已采集调用');
  await expect(page.getByTestId('tvd-business-graph-status')).toHaveText('图标识已按隐私规则脱敏，无法精确关联定义；当前仅展示已采集调用');
  await expect(page.getByTestId('tvd-gsvg')).not.toContainText('Privacy safe A');
  await expect(page.locator('body')).not.toContainText(rawIdentifier);
}

test('TOPO-EXEC-03 facts: sensitive and ambiguous identity rejection does not write or echo', async ({ request }) => {
  test.setTimeout(90000);
  const f = await fixture(), before = topologyCount(f.graphId), responses = [];
  for (const bad of [rawIdentifier, maskedIdentifier]) {
    for (const payload of [
      { systemKey, graphId: bad, source: 'static_api', definition: f.definition },
      { systemKey, graphId: f.graphId, source: 'static_api', definition: { ...f.definition, nodes: [{ id: bad }] } },
      { systemKey, graphId: f.graphId, source: 'static_api', definition: { ...f.definition, edges: [{ from: 'a', to: bad }] } },
    ]) responses.push(await machine('/api/v1/graph-topologies', payload, 422));
    for (const field of ['runId', 'executionId', 'nodeId', 'predecessorNodeId']) {
      const row = { executionId: 'safe-exec', nodeId: 'a', index: 0 };
      if (field !== 'runId') row[field] = bad;
      responses.push(await machine('/api/v1/graph-runs', { systemKey, graphId: f.graphId,
        runId: field === 'runId' ? bad : f.runId, contentHash: f.contentHash, executions: [row] }, 422));
    }
  }
  for (const response of responses) expect(response.code).toBe('GRAPH_IDENTIFIER_SENSITIVE');
  expect(topologyCount(f.graphId)).toBe(before);
  const bindings = query(`SELECT COUNT(*) AS row_count FROM graph_run_binding WHERE system_key='${systemKey}' AND graph_id='${f.graphId}'`);
  expect(Number(bindings[0].row_count)).toBe(0);
  save('fixed-rejections.json', { evidenceKind: 'synthetic-privacy-contract', rejectionCount: responses.length, responses, topologyRowsUnchanged: true, graphRunBindings: 0 });
  expect(await request.get('/api/v1/auth/me').then(r => r.status())).toBe(200);
});

test('TOPO-EXEC-03 UI: a redacted node blocks exact graph association while preserving parent calls', async ({ page, request }) => {
  test.setTimeout(90000);
  const f = await fixture(); await bind(f);
  const traceId = await ingest(f, { nodeSensitive: true }), before = stored(traceId), data = await detail(request, traceId);
  expect(before).toHaveLength(2);
  expect(JSON.stringify(before)).toContain(maskedIdentifier);
  expect(JSON.stringify(before)).toContain('SENSITIVE_ID_REDACTED');
  expect(data.graphDefinition).toBeNull(); expect(data.businessRuns).toEqual([]);
  expect(data.graphDefinitionUnavailableReason).toBe('SENSITIVE_ID_REDACTED');
  expect(data.collectedSpans).toHaveLength(2);
  await assertSafeFallback(page, traceId);
  expect(stored(traceId)).toEqual(before);
  save('redacted-node.json', { evidenceKind: 'synthetic-privacy-contract', traceId, sql: before, data, readUnchanged: true });
  await page.screenshot({ path: test.info().outputPath('redacted-node.png'), fullPage: true });
});

test('TOPO-EXEC-03 UI: oversized sensitive inline definition is unavailable and adds no topology row', async ({ page, request }) => {
  test.setTimeout(90000);
  const f = await fixture(); await bind(f);
  const graphDefinition = JSON.stringify({ graphId: f.graphId, nodes: [{ id: rawIdentifier, label: 'x'.repeat(9000) }], edges: [] });
  expect(graphDefinition.length).toBeGreaterThan(8192);
  const count = topologyCount(f.graphId), traceId = await ingest(f, { definition: graphDefinition });
  const before = stored(traceId), data = await detail(request, traceId);
  expect(JSON.stringify(before)).toContain('ref:graph-definition:');
  expect(JSON.stringify(before)).toContain('SENSITIVE_ID_REDACTED');
  expect(topologyCount(f.graphId)).toBe(count);
  expect(data.graphDefinition).toBeNull(); expect(data.businessRuns).toEqual([]);
  expect(data.graphDefinitionUnavailableReason).toBe('SENSITIVE_ID_REDACTED');
  await assertSafeFallback(page, traceId);
  expect(stored(traceId)).toEqual(before);
  save('oversized-sensitive.json', { evidenceKind: 'synthetic-privacy-contract', traceId, sql: before, data, topologyRowsUnchanged: true, readUnchanged: true });
  await page.screenshot({ path: test.info().outputPath('oversized-sensitive.png'), fullPage: true });
});

test('TOPO-EXEC-03 positive control: safe identities still render the exactly bound graph', async ({ page, request }) => {
  test.setTimeout(90000);
  const f = await fixture(); await bind(f);
  const traceId = await ingest(f), before = stored(traceId), data = await detail(request, traceId);
  expect(JSON.parse(data.graphDefinition)).toEqual(f.definition);
  expect(data.businessRuns).toHaveLength(1);
  expect(data.graphDefinitionUnavailableReason ?? null).toBeNull();
  await open(page, traceId);
  await expect(page.getByTestId('tvd-collected-title')).toHaveCount(0);
  const svg = page.getByTestId('tvd-gsvg');
  await expect(svg.locator('g[data-nodeid="a"]')).toContainText('Privacy safe A');
  await expect(svg.locator('g[data-nodeid="b"]')).toContainText('Privacy safe B');
  await expect(svg.locator('path.g-edge[data-from="a"][data-to="b"]')).toHaveAttribute('data-edge-state', 'OBSERVED');
  expect(stored(traceId)).toEqual(before);
  save('safe-control.json', { evidenceKind: 'synthetic-privacy-contract', traceId, sql: before, data, readUnchanged: true });
  await page.screenshot({ path: test.info().outputPath('safe-control.png'), fullPage: true });
});
