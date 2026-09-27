import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { test, expect, seedReplaySession } from './auth.setup.mjs';

const base = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const api = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';

test.describe.configure({ mode: 'serial' });

function attribute(key, value) {
  return { key, value: { stringValue: value } };
}

function flatten(nodes, result = []) {
  for (const node of nodes || []) {
    result.push(node);
    flatten(node.children, result);
  }
  return result;
}

test('OpenJiuwen OTLP trace renders in structure, waterfall, and graph views', async ({ page, request }) => {
  const ingestToken = process.env.OBS_E2E_INGEST_TOKEN || '';
  test.skip(!ingestToken, 'requires a process-only OBS_E2E_INGEST_TOKEN for isolated machine ingest');

  const traceId = crypto.randomUUID().replaceAll('-', '');
  const rootSpanId = crypto.randomUUID().replaceAll('-', '').slice(0, 16);
  const nodeSpanId = crypto.randomUUID().replaceAll('-', '').slice(0, 16);
  const modelSpanId = crypto.randomUUID().replaceAll('-', '').slice(0, 16);
  const endNs = BigInt(Date.now()) * 1_000_000n;
  const ms = (duration) => String(endNs - BigInt(duration) * 1_000_000n);
  const graphDefinition = JSON.stringify({
    graphId: 'openjiuwen.e2e.graph',
    nodes: [{ id: 'answer' }, { id: 'fallback' }],
    edges: [{ from: 'answer', to: '__end__' }],
  });

  const spans = [
    {
      traceId,
      spanId: rootSpanId,
      name: 'agent.graph.run openjiuwen-e2e',
      kind: 1,
      startTimeUnixNano: ms(60),
      endTimeUnixNano: String(endNs),
      status: { code: 1 },
      attributes: [
        attribute('ai.span.kind', 'GRAPH_RUN'),
        attribute('graph.id', 'openjiuwen.e2e.graph'),
        attribute('graph.run.id', `run-${traceId.slice(0, 12)}`),
        attribute('session.id', `session-${traceId.slice(0, 12)}`),
        attribute('graph.definition', graphDefinition),
        attribute('ai.io.prompt', 'synthetic OpenJiuwen E2E prompt'),
        attribute('ai.io.response', 'synthetic OpenJiuwen E2E response'),
      ],
    },
    {
      traceId,
      spanId: nodeSpanId,
      parentSpanId: rootSpanId,
      name: 'agent.graph.node answer',
      kind: 1,
      startTimeUnixNano: ms(50),
      endTimeUnixNano: ms(5),
      status: { code: 1 },
      attributes: [
        attribute('ai.span.kind', 'GRAPH_NODE'),
        attribute('graph.id', 'openjiuwen.e2e.graph'),
        attribute('graph.run.id', `run-${traceId.slice(0, 12)}`),
        attribute('graph.node.id', 'answer'),
        attribute('graph.node.outcome', 'completed'),
      ],
    },
    {
      traceId,
      spanId: modelSpanId,
      parentSpanId: nodeSpanId,
      name: 'jiuwen.llm.generate',
      kind: 1,
      startTimeUnixNano: ms(40),
      endTimeUnixNano: ms(10),
      status: { code: 1 },
      attributes: [
        attribute('gen_ai.span.type', 'model'),
        attribute('gen_ai.request.model', 'synthetic-model'),
        attribute('ai.token.input', '12'),
        attribute('ai.token.output', '7'),
      ],
    },
  ];

  const ingest = await request.post(`${api}/traces`, {
    data: {
      resourceSpans: [{
        resource: { attributes: [attribute('service.name', 'openjiuwen-e2e-fixture')] },
        scopeSpans: [{
          scope: { name: 'openjiuwen-observability-e2e', version: '1' },
          spans,
        }],
      }],
    },
    headers: { Authorization: `Bearer ${ingestToken}` },
  });
  expect(ingest.status()).toBe(200);
  expect((await ingest.json()).data).toMatchObject({ parsed: 3, failed: 0, partial: false });

  const detailResponse = await request.get(`${api}/traces/${traceId}`);
  expect(detailResponse.ok()).toBeTruthy();
  const detail = (await detailResponse.json()).data;
  const flat = flatten(detail.spanTree);
  expect(flat.map((span) => span.spanKind).sort()).toEqual(['GEN_AI', 'GRAPH_NODE', 'GRAPH_RUN']);
  expect(detail.waterfallSpans).toHaveLength(3);
  expect(JSON.parse(detail.graphDefinition)).toMatchObject({ graphId: 'openjiuwen.e2e.graph' });

  await page.goto(`${base}/trace#trace=${traceId}&view=graph`, { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 30000 });
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(traceId);
  await expect(page.getByTestId('tvd-tabwf')).toBeVisible();
  await page.getByTestId('tvd-tabwf').click();
  await expect(page.getByTestId('tvd-wfview')).toBeVisible();
  await expect(page.getByTestId('tvd-span-count')).toContainText('3 SPANS');
  await page.getByTestId('tvd-tabgraph').click();
  const graph = page.getByTestId('tvd-gsvg');
  await expect(graph).toBeVisible();
  await expect(graph.locator('[data-nodeid="answer"]')).toHaveCount(1);
  await expect(graph.locator('[data-nodeid="fallback"]')).toHaveCount(1);
  const evidenceDir = path.resolve(process.env.OBS_E2E_EVIDENCE_DIR || 'tmp/test/openjiuwen-e2e');
  fs.mkdirSync(evidenceDir, { recursive: true });
  await page.screenshot({ path: path.join(evidenceDir, `openjiuwen-trace-${traceId}.png`), fullPage: true });
});

test('会话事件回放入口能查到并打开完整会话', async ({ page, request }) => {
  const seeded = await seedReplaySession(request);
  test.skip(!seeded, 'requires a process-only OBS_E2E_INGEST_TOKEN for isolated session ingest');
  expect(seeded.accepted).toBe(true);

  const listResponse = await request.get(`${api}/sessions?sessionId=${encodeURIComponent(seeded.sessionId)}&size=10`);
  expect(listResponse.ok()).toBeTruthy();
  const listBody = (await listResponse.json()).data;
  expect((listBody.content || []).some((item) => item.sessionId === seeded.sessionId)).toBe(true);

  await page.goto(`${base}/session`, { waitUntil: 'domcontentloaded' });
  await page.getByPlaceholder('session.id').fill(seeded.sessionId);
  await page.getByRole('button', { name: '查询', exact: true }).click();
  const sessionRow = page.getByText(seeded.sessionId, { exact: true }).first();
  await expect(sessionRow).toBeVisible({ timeout: 30000 });
  await sessionRow.click();
  const replay = page.getByRole('dialog', { name: '会话回放' });
  await expect(replay).toBeVisible();
  await expect(replay.getByText(seeded.sessionId, { exact: true })).toBeVisible();
});
