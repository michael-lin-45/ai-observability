import { randomBytes } from 'node:crypto';
import {
  test, expect, absoluteAppUrl, createE2EUser, grantSystemScope, loginAs, openAdminPage,
} from './auth.setup.mjs';

// Deliberately synthetic platform evidence, NOT an upstream Jiuwen business/Collector receipt.
const attr = (key, value) => ({ key, value: { stringValue: value } });
const id = (bytes = 16) => randomBytes(bytes).toString('hex');
const flatten = (nodes) => (nodes || []).flatMap((node) => [node, ...flatten(node.children)]);

async function screenshot(page, name) {
  const path = test.info().outputPath(name);
  await page.screenshot({ path });
  await test.info().attach(name, { path, contentType: 'image/png' });
}

async function machinePost(url, data) {
  expect(process.env.OBS_E2E_INGEST_TOKEN, 'isolated machine token is required; never skip').toBeTruthy();
  const machine = await (await import('@playwright/test')).request.newContext({
    baseURL: process.env.OBS_UI_BASE_URL,
    extraHTTPHeaders: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}` },
  });
  try {
    const response = await machine.post(url, { data });
    expect(response.status(), await response.text()).toBe(200);
    const body = await response.json();
    expect(body.code).toBe(0);
    return body.data;
  } finally { await machine.dispose(); }
}

async function viewer(browser, admin, systems) {
  const created = await createE2EUser(admin.request, { role: 'VIEWER', prefix: 'nonempty' });
  expect(created.response.ok(), await created.response.text()).toBeTruthy();
  const user = (await created.response.json()).data;
  for (const system of systems) {
    const response = await grantSystemScope(admin.request, user.id, system);
    expect(response.ok(), await response.text()).toBeTruthy();
  }
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL });
  const page = await context.newPage();
  await loginAs(page, created.username, created.password);
  return { context, page };
}

async function adminContext(browser) {
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL });
  const page = await context.newPage();
  await openAdminPage(page, '/session');
  return { context, request: context.request };
}

async function traceFixture(system, definition = true) {
  const traceId = id(); const root = id(8); const node = id(8); const model = id(8);
  const now = BigInt(Date.now()) * 1000000n;
  const time = (ms) => String(now - BigInt(ms) * 1000000n);
  const graph = JSON.stringify({ graphId: 'b1.synthetic.graph', nodes: [{ id: 'answer' }, { id: 'fallback' }], edges: [{ from: 'answer', to: '__end__' }] });
  const span = (spanId, parentSpanId, name, start, end, attributes) => ({
    traceId, spanId, ...(parentSpanId ? { parentSpanId } : {}), name, kind: 1,
    startTimeUnixNano: time(start), endTimeUnixNano: time(end), status: { code: 1 }, attributes,
  });
  const common = [attr('session.id', `synthetic-${traceId}`), attr('evidence.kind', 'synthetic-platform')];
  const spans = definition ? [
    span(root, null, 'agent.graph.run synthetic-platform', 60, 0, [...common, attr('ai.span.kind', 'GRAPH_RUN'), attr('graph.id', 'b1.synthetic.graph'), attr('graph.run.id', traceId), attr('graph.definition', graph)]),
    span(node, root, 'agent.graph.node answer', 50, 5, [attr('ai.span.kind', 'GRAPH_NODE'), attr('graph.node.id', 'answer'), attr('graph.run.id', traceId), attr('graph.node.outcome', 'completed')]),
    span(model, node, 'synthetic.llm.generate', 40, 10, [attr('gen_ai.span.type', 'model'), attr('gen_ai.request.model', 'synthetic-model'), attr('ai.token.input', '12'), attr('ai.token.output', '7')]),
  ] : [
    span(root, null, 'agent.invoke synthetic-no-definition', 60, 0, [...common, attr('ai.span.kind', 'AGENT')]),
    span(model, root, 'synthetic.llm.generate', 40, 10, [attr('gen_ai.span.type', 'model')]),
  ];
  const result = await machinePost('/api/v1/traces', { resourceSpans: [{
    resource: { attributes: [attr('service.name', `b1-platform-otel-${system}`)] },
    scopeSpans: [{ scope: { name: 'synthetic-platform', version: '1' }, spans }],
  }] });
  expect(result).toMatchObject({ parsed: spans.length, failed: 0, partial: false });
  return { traceId, root, node, model, graph };
}

test('B1-L-TRACE: registered nonempty tree/waterfall/definition graph and foreign denial', async ({ browser }) => {
  const admin = await adminContext(browser);
  const a = await traceFixture('a'); const b = await traceFixture('b');
  const { context, page } = await viewer(browser, admin, ['scope-a']);
  try {
    const response = await context.request.get(`/api/v1/traces/${a.traceId}`);
    expect(response.status()).toBe(200);
    const detail = (await response.json()).data;
    expect(detail.systemKey).toBe('scope-a');
    expect(flatten(detail.spanTree).map((span) => span.spanKind).sort()).toEqual(['GEN_AI', 'GRAPH_NODE', 'GRAPH_RUN']);
    expect(detail.spanTree[0].children[0].children[0].spanId).toBe(a.model);
    expect(detail.waterfallSpans).toHaveLength(3);
    expect(JSON.parse(detail.graphDefinition)).toEqual(JSON.parse(a.graph));
    const denied = await context.request.get(`/api/v1/traces/${b.traceId}`);
    const unknown = await context.request.get(`/api/v1/traces/${id()}`);
    expect(denied.status()).toBe(404); expect(unknown.status()).toBe(404);
    expect((await denied.json()).message).toBe((await unknown.json()).message);
    const list = await context.request.get('/api/v1/traces?systemKey=scope-a&size=200');
    expect(await list.text()).not.toContain(b.traceId);
    await page.goto(absoluteAppUrl(`/trace#trace=${a.traceId}`), { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible();
    await expect(page.getByTestId('tvd-trace-id')).toHaveText(a.traceId);
    await page.getByTestId('tvd-tabwf').click();
    await expect(page.getByTestId('tvd-span-count')).toContainText('3 SPANS');
    for (const spanId of [a.root, a.node, a.model]) {
      await expect(page.locator(`.tvd-row[data-id="${spanId}"] .tvd-structure-cell`)).toBeVisible();
      await expect(page.locator(`.tvd-bar[data-id="${spanId}"]`)).toBeVisible();
    }
    await screenshot(page, 'synthetic-tree-waterfall.png');
    await page.getByTestId('tvd-tabgraph').click();
    const svg = page.getByTestId('tvd-gsvg');
    await expect(svg).toBeVisible();
    await expect(svg.locator('[data-nodeid="answer"]')).toHaveCount(1);
    await expect(svg.locator('[data-nodeid="fallback"]')).toHaveCount(1);
    await expect(svg.locator('[data-nodeid="fallback"]')).toContainText('未执行');
    await screenshot(page, 'synthetic-definition-graph.png');
  } finally { await context.close(); await admin.context.close(); }
});

test('B1-L-TRACE-NODEF: nonempty Agent spans do not fabricate graph definition', async ({ browser }) => {
  const admin = await adminContext(browser); const fixture = await traceFixture('a', false);
  const { context, page } = await viewer(browser, admin, ['scope-a']);
  try {
    const response = await context.request.get(`/api/v1/traces/${fixture.traceId}`);
    expect(response.status()).toBe(200);
    const detail = (await response.json()).data;
    expect(flatten(detail.spanTree)).toHaveLength(2);
    expect(detail.waterfallSpans).toHaveLength(2);
    expect(detail.graphDefinition ?? null).toBeNull();
    await page.goto(absoluteAppUrl(`/trace#trace=${fixture.traceId}`), { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('tvd-span-count')).toContainText('2 SPANS');
    await page.getByTestId('tvd-tabgraph').click();
    await expect(page.getByTestId('tvd-graph-empty')).toHaveText('无图定义');
    await expect(page.getByTestId('tvd-gsvg')).toHaveCount(0);
    await screenshot(page, 'synthetic-no-definition.png');
  } finally { await context.close(); await admin.context.close(); }
});

test('R76-PARTIAL: missing parent is visible without invented ancestry or business outcome', async ({ browser }) => {
  const traceId = id(); const child = id(8); const absentParent = id(8);
  const now = BigInt(Date.now()) * 1000000n;
  await machinePost('/api/v1/traces', { resourceSpans: [{
    resource: { attributes: [attr('service.name', 'b1-platform-otel-a')] },
    scopeSpans: [{ scope: { name: 'synthetic-platform' }, spans: [{
      traceId, spanId: child, parentSpanId: absentParent, name: 'synthetic.partial.model', kind: 1,
      startTimeUnixNano: String(now - 10000000n), endTimeUnixNano: String(now),
      status: { code: 1 }, attributes: [attr('gen_ai.span.type', 'model')],
    }] }],
  }] });
  const admin = await adminContext(browser); const { context, page } = await viewer(browser, admin, ['scope-a']);
  try {
    const response = await context.request.get(`/api/v1/traces/${traceId}`);
    expect(response.status()).toBe(200);
    const detail = (await response.json()).data;
    expect(detail).toMatchObject({ telemetryCompleteness: 'PARTIAL', missingParentCount: 1,
      businessStatus: 'UNKNOWN', businessStatusSource: 'WAITING_SOURCE' });
    expect(flatten(detail.spanTree).map((row) => row.spanId)).toEqual([child]);
    expect(detail.waterfallSpans).toHaveLength(1);
    expect(detail.graphDefinition ?? null).toBeNull();
    await page.goto(absoluteAppUrl(`/trace#trace=${traceId}`), { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible();
    await expect(page.getByTestId('tvd-completeness')).toContainText('缺少 1 个父Span');
    await expect(page.getByTestId('tvd-status-chip')).toContainText('终态缺源');
    await expect(page.getByTestId('tvd-span-count')).toContainText('1 SPANS');
    for (const width of [1280, 900]) {
      await page.setViewportSize({ width, height: 900 });
      const overlaps = await page.locator('.tvd-head').evaluate(head => {
        const nodes = [...head.querySelectorAll('.tvd-title > span, :scope > .tvd-chip, :scope > .tvd-stats, :scope > .tvd-head-actions')];
        const boxes = nodes.map(node => ({ text: node.textContent, ...node.getBoundingClientRect().toJSON() }));
        const errors = [];
        for (let i = 0; i < boxes.length; i++) {
          const a = boxes[i];
          if (a.left < -1 || a.right > innerWidth + 1) errors.push(`outside: ${a.text}`);
          for (let j = i + 1; j < boxes.length; j++) {
            const b = boxes[j];
            if (Math.min(a.right, b.right) - Math.max(a.left, b.left) > 1
              && Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top) > 1) errors.push(`${a.text} overlaps ${b.text}`);
          }
        }
        return errors;
      });
      expect(overlaps, `header geometry at ${width}px`).toEqual([]);
    }
    await page.getByTestId('tvd-tabgraph').click();
    await expect(page.getByTestId('tvd-graph-empty')).toHaveText('无图定义');
    await screenshot(page, 'synthetic-partial-no-invented-parent.png');
  } finally { await context.close(); await admin.context.close(); }
});

test('B1-L-LOG: nonempty exact filters exclude near ids and another system in API/UI', async ({ browser }) => {
  const suffix = id(8); const userId = `u-${suffix}`; const sessionId = `s-${suffix}`;
  const messages = ['exact', 'wrong-user', 'wrong-session', 'near-user', 'foreign'].map((value) => `synthetic-${value}-${suffix}`);
  const data = [['a', messages[0], userId, sessionId], ['a', messages[1], `other-${userId}`, sessionId],
    ['a', messages[2], userId, `other-${sessionId}`], ['a', messages[3], `x${userId}`, sessionId], ['b', messages[4], userId, sessionId]];
  for (const [system, message, user, session] of data) {
    const result = await machinePost('/api/v1/logs', { resourceLogs: [{
      resource: { attributes: [attr('service.name', `b1-platform-otel-${system}`)] },
      scopeLogs: [{ scope: { name: 'synthetic-platform' }, logRecords: [{ timeUnixNano: String(BigInt(Date.now()) * 1000000n), severityText: 'INFO', body: { stringValue: message }, attributes: [attr('user.id', user), attr('session.id', session)] }] }],
    }] });
    expect(result.parsed).toBe(1);
  }
  const admin = await adminContext(browser); const { context, page } = await viewer(browser, admin, ['scope-a']);
  try {
    const response = await context.request.get('/api/v1/logs', { params: { userId, sessionId, systemKey: 'scope-a' } });
    expect(response.status()).toBe(200); const result = (await response.json()).data;
    expect(result.content.map((row) => row.message)).toEqual([messages[0]]);
    expect(result.totalElements).toBe(1); expect(result.content[0].systemKey).toBe('scope-a');
    expect((await context.request.get('/api/v1/logs', { params: { userId, sessionId, systemKey: 'scope-b' } })).status()).toBe(403);
    await page.goto(absoluteAppUrl('/logs'), { waitUntil: 'domcontentloaded' });
    await page.getByPlaceholder('user.id').fill(userId); await page.getByPlaceholder('session.id').fill(sessionId);
    await page.getByRole('button', { name: '查询', exact: true }).click();
    await expect(page.getByText('共 1 条', { exact: true })).toBeVisible();
    await expect(page.locator('main').getByText(`[b1-platform-otel-a] ${messages[0]}`, { exact: true })).toBeVisible();
    for (const message of messages.slice(1)) await expect(page.locator('main').getByText(message, { exact: false })).toHaveCount(0);
    await screenshot(page, 'synthetic-exact-log.png');
    const dual = await viewer(browser, admin, ['scope-a', 'scope-b']);
    try {
      const merged = await dual.context.request.get('/api/v1/logs', { params: { userId, sessionId } });
      expect(merged.status()).toBe(200);
      expect((await merged.json()).data.content.map((row) => row.systemKey).sort()).toEqual(['scope-a', 'scope-b']);
      for (const [system, message] of [['scope-a', messages[0]], ['scope-b', messages[4]]]) {
        const narrowed = await dual.context.request.get('/api/v1/logs', { params: { userId, sessionId, systemKey: system } });
        expect((await narrowed.json()).data.content.map((row) => row.message)).toEqual([message]);
      }
    } finally { await dual.context.close(); }
  } finally { await context.close(); await admin.context.close(); }
});
