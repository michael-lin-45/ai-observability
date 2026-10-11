import fs from 'node:fs';
import { randomBytes, createHash } from 'node:crypto';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';

// Synthetic persistence/HTTP/UI contracts, never an upstream Dify/Jiuwen business receipt.
const systemKey = 'native-jiuwen';
const attr = (key, value) => ({ key, value: { stringValue: value } });
const id = bytes => randomBytes(bytes).toString('hex');
async function machine(path, payload) {
  let response;
  try {
    response = await fetch(new URL(path, process.env.OBS_UI_BASE_URL), {
      method: 'POST', headers: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}`,
        'Content-Type': 'application/json' }, body: JSON.stringify(payload), signal: AbortSignal.timeout(20000),
    });
    return { status: response.status, body: await response.json() };
  } catch { throw new Error('Graph contract transport failed; credentials omitted'); }
}

async function checkDetail(request, fixture) {
  const response = await request.get(`/api/v1/traces/${fixture.traceId}`, { params: { systemKey } });
  expect(response.status()).toBe(200);
  const detail = (await response.json()).data;
  expect(detail.systemKey).toBe(systemKey);
  expect(detail.graphDefinition).toBe(fixture.definition);
  const root = detail.collectedSpans.find(row => row.spanId === fixture.root);
  expect(root.attributes['graph.definition']).toBe(fixture.definition);
  expect(root.attributes['graph.definition.ref']).toBe(`ref:graph-definition:${fixture.rawHash}`);
  const run = detail.businessRuns.find(row => row.runId === fixture.runId);
  expect(run.executionListComplete).toBe(false);
  expect(run.nodes.filter(row => row.state === 'OBSERVED').map(row => row.nodeId).sort()).toEqual(['a', 'b', 'c']);
  expect(run.nodes.find(row => row.nodeId === 'fallback').state).toBe('UNKNOWN');
  expect(run.edges.map(row => [row.from, row.to])).toEqual([['a', 'b'], ['b', 'c']]);
  return detail;
}

test('GRAPH-DB: real concurrent publishing, stable replay/merge and archived definition UI/restart', async ({ request, admin }) => {
  test.setTimeout(120000);
  expect(process.env.OBS_E2E_INGEST_TOKEN, 'owned machine credential required').toBeTruthy();
  const statePath = process.env.OBS_GRAPH_VERIFY_STATE;
  expect(statePath).toBeTruthy();
  let fixture;
  const evidence = { synthetic: true, phase: process.env.OBS_GRAPH_VERIFY_PHASE || 'seed', systemKey };
  try {
    if (evidence.phase === 'read-after-restart') {
      fixture = JSON.parse(fs.readFileSync(statePath, 'utf8'));
      expect(process.env.OBS_GRAPH_BACKEND_STARTED).not.toBe(fixture.backendStarted);
      evidence.previousBackendStarted = fixture.backendStarted;
      evidence.backendStarted = process.env.OBS_GRAPH_BACKEND_STARTED;
    } else {
      const graphId = `db-contract-${id(8)}`; const runId = `db-run-${id(8)}`;
      const definition = { graphId, system: systemKey, description: 'archive-padding-'.repeat(650),
        nodes: [{ id: 'a', label: 'Archive start' }, { id: 'b', label: 'Archive B' },
          { id: 'c', label: 'Archive C' }, { id: 'fallback', label: 'Archive unknown' }],
        edges: [{ from: 'a', to: 'b' }, { from: 'b', to: 'c' }] };
      const topologyBody = { systemKey, graphId, source: 'workflow_snapshot', definition };
      const same = await Promise.all(Array.from({ length: 6 }, () => machine('/api/v1/graph-topologies', topologyBody)));
      expect(same.map(row => row.status)).toEqual(Array(6).fill(200));
      expect(same.filter(row => row.body.created)).toHaveLength(1);
      expect(same.map(row => row.body.revision)).toEqual(Array(6).fill(1));
      const changed = await Promise.all(['variant-1', 'variant-2'].map(version => machine('/api/v1/graph-topologies',
        { ...topologyBody, definition: { ...definition, version } })));
      expect(changed.map(row => row.status)).toEqual([200, 200]);
      expect(changed.map(row => row.body.revision).sort()).toEqual([2, 3]);
      const foreign = await machine('/api/v1/graph-topologies', { ...topologyBody, systemKey: 'mbank-demo' });
      expect(foreign.status).toBe(403);
      const contentHash = same[0].body.contentHash;
      const submit = executions => machine('/api/v1/graph-runs', { systemKey, graphId, runId, contentHash, executions });
      const a = { executionId: 'exec-a', nodeId: 'a', index: 0 };
      expect((await submit([a])).status).toBe(200);
      expect((await submit([a])).status).toBe(200);
      const increments = await Promise.all([
        submit([{ executionId: 'exec-b', nodeId: 'b', predecessorNodeId: 'a', index: 1 }]),
        submit([{ executionId: 'exec-c', nodeId: 'c', predecessorNodeId: 'b', index: 2 }]),
      ]);
      expect(increments.map(row => row.status)).toEqual([200, 200]);
      expect((await submit([a])).status).toBe(200);
      expect((await submit([{ executionId: 'exec-b', nodeId: 'b', predecessorNodeId: 'foreign', index: 1 }])).status).toBe(409);
      const raw = JSON.stringify(definition); expect(raw.length).toBeGreaterThan(8192);
      const traceId = id(16); const root = id(8); const node = id(8);
      const now = BigInt(Date.now()) * 1000000n;
      const span = (spanId, parentSpanId, name, attributes) => ({ traceId, spanId,
        ...(parentSpanId ? { parentSpanId } : {}), name, kind: 1, startTimeUnixNano: String(now - 40000000n),
        endTimeUnixNano: String(now), status: { code: 1 }, attributes });
      const trace = await machine('/api/v1/traces', { resourceSpans: [{
        resource: { attributes: [attr('service.name', 'native-jiuwen-e2e')] },
        scopeSpans: [{ scope: { name: 'synthetic-graph-database-contract', version: '1' }, spans: [
          span(root, null, 'agent.graph.run archive-contract', [attr('ai.span.kind', 'GRAPH_RUN'),
            attr('graph.id', graphId), attr('graph.run.id', runId), attr('graph.definition', raw)]),
          span(node, root, 'agent.graph.node a', [attr('ai.span.kind', 'GRAPH_NODE'), attr('graph.id', graphId),
            attr('graph.run.id', runId), attr('graph.node.id', 'a')]),
        ] }],
      }] });
      expect(trace.status).toBe(200); expect(trace.body.data).toMatchObject({ parsed: 2, failed: 0 });
      fixture = { systemKey, graphId, runId, traceId, root, contentHash, definition: raw,
        rawHash: createHash('sha256').update(raw).digest('hex'), backendStarted: process.env.OBS_GRAPH_BACKEND_STARTED };
      evidence.publish = same; evidence.variants = changed; evidence.increments = increments;
      fs.writeFileSync(statePath, JSON.stringify(fixture, null, 2));
    }
    evidence.detail = await checkDetail(request, fixture);
    await admin.page.goto(absoluteAppUrl(`/trace#trace=${fixture.traceId}`), { waitUntil: 'domcontentloaded' });
    await expect(admin.page.getByTestId('tvd-trace-id')).toHaveText(fixture.traceId);
    await admin.page.getByTestId('tvd-tabgraph').click();
    await expect(admin.page.getByTestId('tvd-collected-title')).toHaveCount(0);
    const svg = admin.page.getByTestId('tvd-gsvg');
    await expect(svg.locator('[data-nodeid="a"]')).toHaveCount(1);
    for (const nodeId of ['b', 'c']) {
      await expect(svg.locator(`[data-nodeid="${nodeId}"]`)).toContainText('已观测执行');
    }
    for (const [from, to] of [['a', 'b'], ['b', 'c']]) {
      await expect(svg.locator(`path[data-from="${from}"][data-to="${to}"]`)).toHaveAttribute('data-edge-state', 'OBSERVED');
    }
    await expect(svg.locator('[data-nodeid="fallback"]')).toContainText('未知');
    await admin.page.screenshot({ path: test.info().outputPath('archived-definition-ui.png'), fullPage: true });
    evidence.fixture = { graphId: fixture.graphId, runId: fixture.runId, traceId: fixture.traceId,
      rawHash: fixture.rawHash, definitionLength: fixture.definition.length };
  } finally {
    fs.writeFileSync(test.info().outputPath('graph-database-contract.json'), JSON.stringify(evidence, null, 2));
  }
});
