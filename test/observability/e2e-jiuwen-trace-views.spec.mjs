import fs from 'node:fs';
import { randomBytes } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { request as playwrightRequest } from '@playwright/test';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

// Platform-contract OTLP, not a native tool invocation or a customer Collector.
const attr = (key, value) => ({ key, value: { stringValue: value } });
const flatten = nodes => (nodes || []).flatMap(n => [n, ...flatten(n.children)]);
const save = (name, value) => fs.writeFileSync(test.info().outputPath(name), JSON.stringify(value, null, 2));
async function ingest(spans) {
  expect(process.env.OBS_E2E_INGEST_TOKEN, 'runtime-only machine token required').toBeTruthy();
  const machine = await playwrightRequest.newContext({ baseURL: process.env.OBS_UI_BASE_URL,
    extraHTTPHeaders: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}` } });
  try {
    const end = BigInt(Date.now()) * 1000000n;
    const response = await machine.post('/api/v1/traces', { data: { resourceSpans: [{
      resource: { attributes: [attr('service.name', 'native-jiuwen-e2e')] },
      scopeSpans: [{ scope: { name: 'trace-views-platform-contract', version: '1' },
        spans: spans.map((s, i) => ({ kind: 1, status: { code: 1 },
          startTimeUnixNano: String(end - 100000000n + BigInt(i) * 1000000n), endTimeUnixNano: String(end), ...s })) }],
    }] } });
    expect(response.status()).toBe(200); expect((await response.json()).code).toBe(0);
  } finally { await machine.dispose(); }
}
function stored(traceId) {
  if (!/^[a-f0-9]{32}$/.test(traceId)) throw new Error('Unsafe trace fixture id');
  const output = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql',
    `SELECT span_id,parent_span_id,operation_name,system_key,attributes FROM spans WHERE trace_id='${traceId}' ORDER BY span_id`, '-list'], { encoding: 'utf8' });
  expect(output).not.toMatch(/^Error:/m);
  return parseH2List(output, { requireEventId: false });
}
async function detail(request, traceId) {
  const response = await request.get('/api/v1/traces/' + traceId);
  expect(response.status()).toBe(200);
  const result = (await response.json()).data;
  expect(result.systemKeys).toEqual(['native-jiuwen']);
  return result;
}
async function open(page, traceId) {
  await page.goto(absoluteAppUrl('/trace?traceId=' + traceId + '&systemKey=native-jiuwen'), { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(traceId, { timeout: 30000 });
}

test('OJ-TRACE-01: agent/llm/tool/team survive tree, searchable list and detail share business-root duration', async ({ page, request }) => {
  test.setTimeout(90000);
  const traceId = randomBytes(16).toString('hex'), ids = Array.from({ length: 4 }, () => randomBytes(8).toString('hex'));
  const types = ['agent','llm','tool','team'];
  await ingest(ids.map((spanId, i) => ({ traceId, spanId, name: 'contract ' + types[i],
    ...(i ? { parentSpanId: ids[0] } : {}), attributes: [attr('gen_ai.span.type', types[i])] })));
  const sql = stored(traceId), data = await detail(request, traceId);
  expect(sql).toHaveLength(4); expect(flatten(data.spanTree).map(s=>s.spanId).sort()).toEqual([...ids].sort());
  const response = await request.get('/api/v1/traces', { params: { traceId, systemKey: 'native-jiuwen' } });
  expect(response.status()).toBe(200); const list = (await response.json()).data;
  expect(list.content).toHaveLength(1); expect(list.content[0].traceId).toBe(traceId);
  // Hand-derived root: end - (end - 100,000,000 ns) = 100 ms.
  expect(list.content[0].durationMs).toBe(100); expect(data.totalDurationMs).toBe(100);
  await open(page, traceId);
  for (const id of ids) await expect(page.locator(`.tvd-row[data-id="${id}"] .tvd-structure-cell`)).toBeVisible();
  await expect(page.getByTestId('tvd-stat-total')).toContainText('100ms');
  // Unknown team semantics remain evidence; do not promote them to an invented kind.
  await expect(page.locator(`.tvd-row[data-id="${ids[3]}"]`)).toContainText('类型未识别');
  expect(stored(traceId)).toEqual(sql);
  save('trace-all-kinds-contract.json', { evidenceKind: 'synthetic-platform-contract', traceId, sql, data, list, rootDurationMs: 100 });
  await page.screenshot({ path: test.info().outputPath('trace-all-kinds.png'), fullPage: true });
});

test('OJ-TRACE-02/03: tool-name-only semantic waterfall and unknown kind retained in real structure', async ({ page, request }) => {
  test.setTimeout(90000);
  const traceId = randomBytes(16).toString('hex'), toolId = randomBytes(8).toString('hex'), unknownId = randomBytes(8).toString('hex');
  const tool = { traceId, spanId: toolId, name: 'contract opaque action', attributes: [attr('gen_ai.tool.name', 'contract_balance')] };
  const unknown = { traceId, spanId: unknownId, name: 'contract opaque unknown', attributes: [attr('gen_ai.span.type', 'vendor_unrecognized')] };
  await ingest([tool, unknown]);
  const sql = stored(traceId); expect(sql).toHaveLength(2);
  expect(JSON.parse(sql.find(r => r.span_id === toolId).attributes)).toEqual({ 'gen_ai.tool.name': 'contract_balance' });
  const data = await detail(request, traceId), tree = flatten(data.spanTree);
  expect(tree.find(s => s.spanId === toolId).spanKind).toBe('TOOL');
  expect(tree.find(s => s.spanId === unknownId).spanKind).toBe('OTHER');
  expect(data.waterfallSpans.some(s => s.spanId === toolId && s.spanKind === 'TOOL')).toBe(true);
  await open(page, traceId);
  await expect(page.locator(`.tvd-row[data-id="${toolId}"] .tvd-structure-cell`)).toContainText('工具调用');
  await expect(page.locator(`.tvd-bar[data-id="${toolId}"]`)).toBeVisible();
  const unknownRow = page.locator(`.tvd-row[data-id="${unknownId}"] .tvd-structure-cell`);
  await expect(unknownRow).toBeVisible(); await expect(unknownRow).toContainText('类型未识别');
  expect(stored(traceId)).toEqual(sql);
  save('trace-kind-contract.json', { evidenceKind: 'synthetic-platform-contract', traceId, sql, data, rawPreserved: true });
  await page.screenshot({ path: test.info().outputPath('trace-kind.png'), fullPage: true });
});

test('OJ-TOPO-02: agent sequence without definition is WAITING_SOURCE, never a fabricated business path', async ({ page, request }) => {
  test.setTimeout(90000);
  const traceId = randomBytes(16).toString('hex'), ids = Array.from({ length: 3 }, () => randomBytes(8).toString('hex'));
  await ingest(ids.map((spanId, i) => ({ traceId, spanId, name: 'contract agent ' + i,
    ...(i ? { parentSpanId: ids[0] } : {}), attributes: [attr('gen_ai.span.type', 'agent')] })));
  const sql = stored(traceId), data = await detail(request, traceId);
  expect(sql).toHaveLength(3); expect(data.graphDefinition).toBeFalsy();
  expect(data.collectedSpans).toHaveLength(3);
  await open(page, traceId); await page.getByTestId('tvd-tabgraph').click();
  await expect(page.getByTestId('tvd-business-graph-status')).toContainText('WAITING_SOURCE');
  await expect(page.getByTestId('tvd-collected-title')).toHaveText('已采集调用');
  const edges = page.locator('path.g-edge'); await expect(edges).toHaveCount(2);
  for (const [i, id] of ids.entries()) await expect(page.locator(`g.g-node[data-nodeid="${id}"]`)).toContainText(`${100-i}ms`);
  for (const target of ids.slice(1)) {
    await expect(page.locator(`path.g-edge[data-from="${ids[0]}"][data-to="${target}"]`)).toHaveAttribute('data-edge-state', 'COLLECTED_PARENT');
  }
  for (const id of ['tvd-replay', 'tvd-gstep', 'tvd-g-start-arrow', 'tvd-g-end-arrow', 'tvd-g-end']) await expect(page.getByTestId(id)).toHaveCount(0);
  expect(stored(traceId)).toEqual(sql);
  save('trace-no-definition-contract.json', { evidenceKind: 'synthetic-platform-contract', traceId, sql, data, observedEdges: [[ids[0],ids[1]],[ids[0],ids[2]]], fabricatedBusinessEdges: 0 });
  await page.screenshot({ path: test.info().outputPath('trace-call-forest.png'), fullPage: true });
  await page.setViewportSize({ width: 900, height: 900 });
  const notice = page.getByTestId('tvd-business-graph-status');
  await expect(notice).toBeVisible();
  const box = await notice.boundingBox(); expect(box.x).toBeGreaterThanOrEqual(0); expect(box.x+box.width).toBeLessThanOrEqual(900);
  await page.screenshot({ path: test.info().outputPath('trace-call-forest-narrow.png'), fullPage: true });
});

test('OJ-TRACE-06: retained sampled siblings are explicitly incomplete and never promote missing steps to success', async ({ page, request }) => {
  test.setTimeout(90000);
  const traceId = randomBytes(16).toString('hex'), absentParent = randomBytes(8).toString('hex'), ids = [randomBytes(8).toString('hex'),randomBytes(8).toString('hex')];
  // Controlled partial export: both children survive, their parent and a third sibling do not.
  await ingest(ids.map((spanId, i) => ({ traceId, spanId, parentSpanId: absentParent,
    name: 'contract retained sampled ' + i, attributes: [attr('gen_ai.span.type', 'agent')] })));
  const sql = stored(traceId), data = await detail(request, traceId);
  expect(sql).toHaveLength(2); expect(flatten(data.spanTree).map(s => s.spanId).sort()).toEqual([...ids].sort());
  expect(data.telemetryCompleteness).toBe('PARTIAL'); expect(data.missingParentCount).toBe(2);
  expect(data.businessStatus).not.toBe('COMPLETED');
  await open(page, traceId);
  await expect(page.getByTestId('tvd-completeness')).toContainText('部分链路');
  await expect(page.getByTestId('tvd-status-chip')).not.toContainText('业务已完成');
  await page.getByTestId('tvd-tabgraph').click();
  await expect(page.locator('path.g-edge')).toHaveCount(0);
  await expect(page.getByTestId('tvd-business-graph-status')).toContainText('WAITING_SOURCE');
  await expect(page.getByTestId('tvd-replay')).toHaveCount(0);
  expect(stored(traceId)).toEqual(sql);
  save('trace-partial-contract.json', { evidenceKind: 'controlled-partial-export-platform-contract', traceId, absentParent, retainedIds: ids, sql, data, inventedSuccess: false });
  await page.screenshot({ path: test.info().outputPath('trace-partial.png'), fullPage: true });
});
