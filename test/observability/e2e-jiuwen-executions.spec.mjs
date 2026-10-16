import fs from 'node:fs';
import { randomBytes } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

const systemKey = 'native-jiuwen';
const id = n => randomBytes(n).toString('hex');
// Keep the positive fixture outside phone/card-like content; masking remains enabled.
const opaqueId = () => id(8).replace(/[0-9]/g, n => String.fromCharCode(103 + Number(n)));
const attr = (key, value) => ({ key, value: { stringValue: value } });
async function machine(path, data) {
  let response;
  try { response = await fetch(new URL(path, process.env.OBS_UI_BASE_URL), { method: 'POST',
    headers: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(data), signal: AbortSignal.timeout(20000) }); }
  catch { throw new Error('Execution contract transport failed; credentials omitted'); }
  expect(response.status).toBe(200); return response.json();
}
function sqlRows(runId) {
  if (!/^execution-run-[a-p]+$/.test(runId)) throw new Error('Unsafe fixture identity');
  const sql = `SELECT execution_id,node_id,predecessor_node_id,step_index FROM graph_run_execution WHERE system_key='native-jiuwen' AND run_id='${runId}' ORDER BY execution_id`;
  const out = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql', sql, '-list'], { encoding: 'utf8' });
  expect(out).not.toMatch(/^Error:/m); return parseH2List(out, { requireEventId: false });
}
test('OJ-TOPO-05: received loop identities and declared fork survive retries, SQL, human query and canvas', async ({ page, request }) => {
  test.setTimeout(90000);
  expect(process.env.OBS_E2E_INGEST_TOKEN).toBeTruthy();
  const graphId = 'execution-graph-' + opaqueId(), runId = 'execution-run-' + opaqueId(), traceId = id(16);
  const definition = { graphId, system: systemKey, nodes: [{ id: 'a', label: 'Observed repeat A' },
    { id: 'b', label: 'Declared branch B' }, { id: 'c', label: 'Declared branch C' }],
    edges: [{ from: 'a', to: 'a' }, { from: 'a', to: 'b' }, { from: 'a', to: 'c' }] };
  const published = await machine('/api/v1/graph-topologies', { systemKey, graphId, source: 'static_api', definition });
  const executions = [{ executionId: 'round-1', nodeId: 'a', index: 0 },
    { executionId: 'round-2', nodeId: 'a', predecessorNodeId: 'a', index: 1 },
    { executionId: 'left', nodeId: 'b', predecessorNodeId: 'a', index: 2 },
    { executionId: 'right', nodeId: 'c', predecessorNodeId: 'a', index: 2 }];
  const body = { systemKey, graphId, runId, contentHash: published.contentHash, executions };
  await machine('/api/v1/graph-runs', body); await machine('/api/v1/graph-runs', body);
  const before = sqlRows(runId); expect(before).toHaveLength(4);
  const end = BigInt(Date.now()) * 1000000n;
  await machine('/api/v1/traces', { resourceSpans: [{ resource: { attributes: [attr('service.name', 'native-jiuwen-e2e')] },
    scopeSpans: [{ scope: { name: 'synthetic-execution-contract' }, spans: [{ traceId, spanId: id(8),
      name: 'agent.graph.run execution-contract', kind: 1, status: { code: 1 },
      startTimeUnixNano: String(end - 100000000n), endTimeUnixNano: String(end),
      attributes: [attr('ai.span.kind', 'GRAPH_RUN'), attr('graph.id', graphId), attr('graph.run.id', runId)] }] }] }] });
  const response = await request.get('/api/v1/traces/' + traceId);
  expect(response.status()).toBe(200); const detail = (await response.json()).data;
  fs.writeFileSync(test.info().outputPath('execution-api-before-ui.json'), JSON.stringify({
    evidenceKind: 'synthetic positive contract, governed non-sensitive opaque identity', graphId, runId, traceId, detail,
  }, null, 2));
  expect(JSON.parse(detail.graphDefinition)).toEqual(definition);
  const run = detail.businessRuns.find(r => r.systemKey === systemKey && r.runId === runId);
  expect(run.executionListComplete).toBe(false);
  expect(run).toHaveProperty('executions', expect.any(Array));
  expect(run.executions).toHaveLength(4);
  expect(new Set(run.executions.map(e => e.executionId))).toEqual(new Set(['round-1', 'round-2', 'left', 'right']));
  expect(run.executions.filter(e => e.stepIndex === 2).map(e => e.nodeId).sort()).toEqual(['b', 'c']);
  expect(run.edges.map(e => e.from + ':' + e.to).sort()).toEqual(['a:a', 'a:b', 'a:c']);
  await page.goto(absoluteAppUrl('/trace?traceId=' + traceId + '&systemKey=' + systemKey), { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(traceId, { timeout: 30000 });
  await page.getByTestId('tvd-tabgraph').click(); const svg = page.getByTestId('tvd-gsvg');
  const a = svg.locator('g[data-nodeid="a"]');
  await expect(a).toContainText('已观测执行×2');
  await expect(a.locator('title').first()).toContainText('round-1');
  await expect(a.locator('title').first()).toContainText('round-2');
  await expect(a.locator('title').first()).toContainText('完整性未知');
  await expect(a).not.toHaveAttribute('role', 'button');
  await expect(svg).not.toContainText('循环×');
  for (const to of ['a', 'b', 'c']) {
    await expect(svg.locator(`path[data-from="a"][data-to="${to}"]`)).toHaveAttribute('data-edge-state', 'OBSERVED');
  }
  await expect(svg.locator('path[data-from="b"][data-to="c"],path[data-from="c"][data-to="b"]')).toHaveCount(0);
  const boxes = await Promise.all(['b', 'c'].map(node => svg.locator(`g[data-nodeid="${node}"] rect.g-box`).first().boundingBox()));
  expect(boxes[0].x).toBeCloseTo(boxes[1].x, 0); expect(boxes[0].y).not.toBe(boxes[1].y);
  expect(sqlRows(runId)).toEqual(before);
  fs.writeFileSync(test.info().outputPath('execution-contract.json'), JSON.stringify({
    evidenceKind: 'synthetic platform loop/fork, not native upstream completeness', graphId, runId, traceId,
    executions, sql: before, detail, branchBoxes: boxes, readUnchanged: true,
  }, null, 2));
  await page.screenshot({ path: test.info().outputPath('observed-executions.png'), fullPage: true });
});
