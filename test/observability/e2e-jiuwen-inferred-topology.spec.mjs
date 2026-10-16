import fs from 'node:fs';
import { randomBytes } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';
const id = n => randomBytes(n).toString('hex');
const attr = (key, value) => ({ key, value: { stringValue: value } });
function stored(traceId) {
  if (!/^[a-f0-9]{32}$/.test(traceId)) throw new Error('Unsafe identity');
  const raw = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql',
    `SELECT span_id,parent_span_id,system_key,attributes FROM spans WHERE trace_id='${traceId}' ORDER BY span_id`, '-list'], { encoding: 'utf8' });
  expect(raw).not.toMatch(/^Error:/m); return parseH2List(raw, { requireEventId: false });
}
async function fixture(page, request) {
  const traceId = id(16), end = BigInt(Date.now()) * 1000000n, spans = [];
  for (let i = 0; i < 2; i += 1) {
    const parent = id(8), run = 'inference-' + id(8), graph = 'inference-graph-' + i;
    const attrs = [attr('graph.id', graph), attr('graph.run.id', run)];
    const start = end - BigInt(300 - i * 100) * 1000000n;
    spans.push({ traceId, spanId: parent, name: 'agent.graph.run inference-' + i, kind: 1,
      startTimeUnixNano: String(start), endTimeUnixNano: String(start + 90000000n), status: { code: 1 },
      attributes: [...attrs, attr('ai.span.kind', 'GRAPH_RUN')] });
    for (let j = 0; j < 2; j += 1) spans.push({ traceId, spanId: id(8), parentSpanId: parent,
      name: 'agent.graph.node ' + ['a', 'b'][j], kind: 1, status: { code: 1 },
      startTimeUnixNano: String(start + BigInt(10 + j * 30) * 1000000n),
      endTimeUnixNano: String(start + BigInt(30 + j * 30) * 1000000n),
      attributes: [...attrs, attr('ai.span.kind', 'GRAPH_NODE'), attr('graph.node.id', ['a', 'b'][j])] });
  }
  let response;
  try { response = await fetch(new URL('/api/v1/traces', process.env.OBS_UI_BASE_URL), {
    method: 'POST', headers: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}`, 'Content-Type': 'application/json' },
    body: JSON.stringify({ resourceSpans: [{ resource: { attributes: [attr('service.name', 'native-jiuwen-e2e')] },
      scopeSpans: [{ scope: { name: 'inferred-topology-platform-contract' }, spans }] }] }), signal: AbortSignal.timeout(20000) });
  } catch { throw new Error('Ingest transport failed; credential omitted'); }
  expect(response.status).toBe(200); expect((await response.json()).data).toMatchObject({ parsed: 6, failed: 0 });
  const before = stored(traceId); expect(before).toHaveLength(6);
  const detail = await request.get('/api/v1/traces/' + traceId); expect(detail.status()).toBe(200);
  const body = (await detail.json()).data;
  expect(body.graphDefinition).toBeNull(); expect(body.businessRuns || []).toHaveLength(0);
  await page.goto(absoluteAppUrl('/trace?traceId=' + traceId + '&systemKey=native-jiuwen'), { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(traceId); await page.getByTestId('tvd-tabgraph').click();
  await expect(page.getByTestId('tvd-g-cluster')).toHaveCount(2);
  return { traceId, before, detail: body, evidenceKind: 'synthetic-platform-contract-not-native-business-topology' };
}
function save(name, data) { fs.writeFileSync(test.info().outputPath(name), JSON.stringify(data, null, 2)); }
test('OJ-TOPO-04: composite inference is visibly dashed and cannot claim business evidence', async ({ page, request }) => {
  test.setTimeout(90000); const f = await fixture(page, request);
  const edges = page.locator('path[data-edge]'); await expect(edges).toHaveCount(3);
  const states = await edges.evaluateAll(es => es.map(e => ({ state: e.dataset.edgeState,
    dash: getComputedStyle(e).strokeDasharray, title: e.querySelector('title')?.textContent,
    evidence: e.dataset.evidenceCount }))); save('inferred-style.json', { ...f, states });
  for (const e of states) { expect(e.state).toBe('INFERRED'); expect(e.dash).not.toBe('none'); expect(e.title).toContain('推断'); expect(e.evidence).toBeUndefined(); }
  expect(stored(f.traceId)).toEqual(f.before);
  await page.screenshot({ path: test.info().outputPath('inferred-composite.png'), fullPage: true });
});
test('OJ-TOPO-04: replay never upgrades inferred joins to execution path', async ({ page, request }) => {
  test.setTimeout(90000); const f = await fixture(page, request);
  await page.getByTestId('tvd-replay').click();
  const replay = await page.evaluate(() => new Promise(resolve => {
    const observations = []; const started = performance.now();
    const timer = setInterval(() => {
      observations.push({ atMs: performance.now() - started,
        active: [...document.querySelectorAll('path[data-edge].runedge')].map(e => ({ from: e.dataset.from, to: e.dataset.to, state: e.dataset.edgeState })) });
      if (performance.now() - started >= 10000) { clearInterval(timer); resolve(observations); }
    }, 50);
  }));
  save('inferred-replay.json', { ...f, replay });
  expect(replay.length).toBeGreaterThan(50); expect(replay.flatMap(x => x.active)).toHaveLength(0);
  expect(stored(f.traceId)).toEqual(f.before);
});
