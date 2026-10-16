import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

const producer = 'native-jiuwen-e2e';
const systemKey = 'native-jiuwen';
const nativeInput = 'Please reply with the local verification phrase. Do not use tools or perform transactions.';
const flatten = (nodes) => (nodes || []).flatMap((n) => [n, ...flatten(n.children)]);
function save(name, value) {
  fs.writeFileSync(test.info().outputPath(name), JSON.stringify(value, null, 2));
}
async function shot(page, name) {
  await page.screenshot({ path: test.info().outputPath(name) });
}
function source(sessionId) {
  return JSON.parse(execFileSync(process.env.JIUWEN_NATIVE_PYTHON, [
    'test/observability/fixtures/prepare_native_reconciliation.py', '--snapshot', sessionId,
  ], { encoding: 'utf8' })).events;
}
function facts(sessionId) {
  if (!/^[a-zA-Z0-9_-]+$/.test(sessionId)) throw new Error('Unexpected upstream session id syntax');
  const sql = `SELECT schema_version,event_id,event_type,CAST(occurred_at AS TIMESTAMP WITH TIME ZONE) AS occurred_at,producer,session_id,turn_id,sequence_no,trace_id,graph_run_id,resume_of_graph_run_id,graph_id,status,payload_ref,system_key,safe_projection_json FROM session_fact_events WHERE producer='${producer}' AND session_id='${sessionId}' ORDER BY sequence_no`;
  const output = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR,
    'org.h2.tools.Shell', '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql', sql, '-list'], { encoding: 'utf8' });
  return parseH2List(output);
}

test('NATIVE-RECON-01: original UI → durable source → lost ACK/retry → exact platform facts → Replay/Trace/logs', async ({ browser, page, request }) => {
  test.setTimeout(150000);
  const nativeContext = await browser.newContext();
  const native = await nativeContext.newPage();
  let sent = false; let sessionId = null;
  native.on('websocket', (socket) => {
    socket.on('framesent', (frame) => { try { sent ||= JSON.parse(String(frame.payload)).method === 'chat.send'; } catch {} });
    socket.on('framereceived', (frame) => {
      try { const v = JSON.parse(String(frame.payload)); if (v.type === 'event' && v.event === 'chat.final') sessionId = v.payload?.session_id || sessionId; } catch {}
    });
  });
  try {
    const health = await request.get(process.env.JIUWEN_LOCAL_MODEL_URL);
    expect((await health.json()).fixture).toBe('native-local-model');
    const modelControl = new URL(process.env.JIUWEN_LOCAL_MODEL_URL);
    modelControl.pathname = '/arm';
    expect((await request.get(modelControl.href)).ok()).toBe(true);
    await native.goto(process.env.JIUWEN_NATIVE_UI_URL, { waitUntil: 'domcontentloaded' });
    const editor = native.getByTestId('chat-input');
    await expect(editor).toBeVisible({ timeout: 45000 });
    await expect(native.locator('.app-connection-toast')).toHaveCount(0);
    await editor.fill(nativeInput);
    await editor.press('Enter');
    await expect(native.getByText('NATIVE_UI_OK', { exact: true })).toBeVisible({ timeout: 45000 });
    await expect.poll(() => sessionId, { timeout: 15000 }).toBeTruthy();
    expect(sent).toBe(true);
    if (await native.locator('.model-setup-guide').count()) {
      await native.locator('[data-model-setup-guide-target="more"]').click();
      await native.locator('.model-setup-guide__text-button--primary').click();
      await expect(native.locator('.model-setup-guide')).toHaveCount(0);
      await native.locator('.icon-rail-nav-item').filter({ hasText: /^(工作|Work)$/ }).click();
    }
    await shot(native, 'native-source-turn.png');
    await expect.poll(() => {
      const rows = source(sessionId);
      return rows.every(e => e.status === 'SENT')
        && rows.filter(e => ['TURN_STARTED', 'TURN_COMPLETED'].includes(e.body.event_type)).length === 2;
    }, { timeout: 45000 }).toBe(true);
    const allEvents = source(sessionId);
    const events = allEvents.filter(e => ['TURN_STARTED', 'TURN_COMPLETED'].includes(e.body.event_type));
    save('source-events.json', allEvents);
    expect(events.map((e) => e.body.event_type)).toEqual(['TURN_STARTED', 'TURN_COMPLETED']);
    expect(allEvents.map((e) => e.body.sequence)).toEqual(allEvents.map((_, i) => i + 1));
    if (process.env.JIUWEN_CAPTURE_CONTEXT === 'true') {
      expect(allEvents.filter(e => e.body.event_type === 'CONTEXT_COMMITTED').length).toBeGreaterThan(0);
    } else expect(allEvents).toHaveLength(2);
    expect(events[0].body.safe_projection.input_summary).toBe(nativeInput);
    expect(events[1].body.safe_projection.output_summary).toBe('NATIVE_UI_OK');
    for (const event of events) {
      expect(event.body.safe_projection).not.toHaveProperty('tokens');
      expect(event.body.safe_projection).not.toHaveProperty('duration_ms');
    }
    expect(new Set(events.map((e) => e.body.turn_id)).size).toBe(1);
    expect(events[0].attempt).toBeGreaterThanOrEqual(2);
    const acknowledgments = (await (await request.get(process.env.JIUWEN_ACK_PROXY_URL)).json()).requests;
    save('actual-ack-retries.json', acknowledgments);
    const firstAttempts = acknowledgments.filter((e) => e.event_id === events[0].body.event_id);
    expect(firstAttempts.map((e) => [e.backend_status, e.source_status])).toEqual([[202, 503], [200, 200]]);
    const rows = facts(sessionId); save('platform-facts.json', rows);
    expect(rows).toHaveLength(allEvents.length);
    for (let i = 0; i < allEvents.length; i++) {
      const body = allEvents[i].body; const row = rows[i];
      for (const key of ['schema_version', 'event_id', 'event_type', 'producer', 'session_id', 'turn_id', 'trace_id', 'graph_run_id', 'resume_of_graph_run_id', 'graph_id', 'status', 'payload_ref']) expect(row[key], key).toBe(body[key] ?? 'null');
      const storedInstant = row.occurred_at.replace(' ', 'T').replace(/\s*([+-]\d{2})$/, '$1:00');
      expect(Math.abs(Date.parse(storedInstant) - Date.parse(body.occurred_at))).toBeLessThanOrEqual(1);
      expect(Number(row.sequence_no)).toBe(body.sequence);
      expect(row.system_key).toBe(systemKey);
      expect(JSON.parse(row.safe_projection_json)).toEqual(body.safe_projection);
    }
    const identity = `systemKey=${systemKey}&producer=${producer}`;
    const detailResponse = await request.get(`/api/v1/sessions/${sessionId}?${identity}`);
    expect(detailResponse.status()).toBe(200);
    const session = (await detailResponse.json()).data; save('session-projection.json', session);
    expect(session.systemKey).toBe(systemKey); expect(session.producer).toBe(producer);
    expect(session.turns).toHaveLength(1);
    expect(session.turns[0].inputProjection).toBe(nativeInput);
    expect(session.turns[0].outputProjection).toBe('NATIVE_UI_OK');
    expect(session.tokens).toBeNull();
    expect(session.tokenSource).toBe('WAITING_SOURCE');
    expect(session.turns[0].tokens).toBeNull();
    expect(session.turns[0].durationMs).toBeNull();
    expect(session.turns[0].ttftMs).toBeNull();
    const traceId = events[0].body.trace_id;
    expect(traceId).toMatch(/^[a-f0-9]{32}$/);
    expect(events[1].body.trace_id).toBe(traceId);
    let trace;
    await expect.poll(async () => {
      const response = await request.get(`/api/v1/traces/${traceId}`);
      if (!response.ok()) return 0;
      trace = (await response.json()).data;
      // Gateway and AgentServer have independent BatchSpanProcessors. Wait for
      // both actual model semantics and a closed parent chain, not an interim
      // gateway-only or agent-only tree. This UI fixture has no external parent.
      const spans = flatten(trace.spanTree);
      const ids = new Set(spans.map((s) => s.spanId));
      if (spans.some((s) => s.parentSpanId && !ids.has(s.parentSpanId))) return 0;
      return spans.filter((s) => s.attributes?.['gen_ai.operation.name'] === 'chat').length;
    }, { timeout: 45000 }).toBeGreaterThan(0);
    save('native-trace.json', trace);
    // Model spans arrive in an independent batch, so query the turn again after convergence.
    const convergedSession = (await (await request.get(`/api/v1/sessions/${sessionId}?${identity}`)).json()).data;
    expect(convergedSession.turns[0].model).toBe('native-local-model');
    save('session-projection.json', convergedSession);
    expect(trace.systemKey).toBe(systemKey);
    // Existing waterfall intentionally excludes HTTP/DB/OTHER; the raw tree is fuller.
    // The current SDK stamps semantic attributes at the real model-call boundary.
    // Acceptance selects by those attributes, never operation-name guesses.
    const businessKinds = new Set(['GRAPH_RUN', 'GRAPH_NODE', 'AGENT', 'GEN_AI', 'RAG', 'MCP', 'SKILL', 'TOOL']);
    const treeSpans = flatten(trace.spanTree);
    const treeIds = new Set(treeSpans.map((s) => s.spanId));
    expect(treeSpans.filter((s) => s.parentSpanId && !treeIds.has(s.parentSpanId))).toEqual([]);
    const modelSpans = treeSpans.filter((s) => s.attributes?.['gen_ai.operation.name'] === 'chat');
    expect(modelSpans.length, 'actual model-call semantic attributes must survive ingestion').toBeGreaterThan(0);
    const observedModels = (await (await request.get(process.env.JIUWEN_LOCAL_MODEL_URL)).json()).observed_models;
    expect(observedModels, 'independent actual model HTTP requests').toContain('native-local-model');
    save('actual-model-names.json', { observedModels });
    for (const span of modelSpans) {
      expect(span.spanKind).toBe('GEN_AI');
      expect(observedModels).toContain(span.attributes['gen_ai.request.model']);
    }
    expect(trace.waterfallSpans.map((s) => s.spanId).sort()).toEqual(treeSpans.filter((s) => businessKinds.has(s.spanKind)).map((s) => s.spanId).sort());
    expect(trace.waterfallSpans.length).toBeGreaterThan(0);
    expect(trace.spanTree.some((root) => root.children?.length > 0), 'native trace must preserve an actual parent-child edge').toBe(true);
    await page.goto(absoluteAppUrl(`/session?sessionId=${sessionId}&${identity}`), { waitUntil: 'domcontentloaded' });
    const replay = page.getByRole('dialog', { name: '会话回放', exact: true });
    await expect(replay).toBeVisible();
    await expect(replay.getByText(`系统 ${systemKey}`, { exact: true })).toBeVisible();
    await expect(replay.getByText(`Producer ${producer}`, { exact: true })).toBeVisible();
    await expect(replay.getByText(nativeInput, { exact: true })).toBeVisible();
    await expect(replay.getByText('NATIVE_UI_OK', { exact: true })).toBeVisible();
    await expect(replay.getByText('Token 缺数', { exact: true }).first()).toBeVisible();
    await expect(replay.getByText(/耗时 缺数/)).toBeVisible();
    await expect(replay.getByText(/^🧠\s*native-local-model$/)).toBeVisible();
    await expect(replay.getByText(/规则模式/)).toHaveCount(0);
    await shot(page, 'native-platform-replay.png');
    await page.goto(absoluteAppUrl(`/trace#trace=${traceId}`), { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('tvd-trace-id')).toHaveText(traceId);
    await page.getByTestId('tvd-tabwf').click();
    for (const span of trace.waterfallSpans) {
      await expect(page.locator(`.tvd-row[data-id="${span.spanId}"] .tvd-structure-cell`)).toBeVisible();
      await expect(page.locator(`.tvd-bar[data-id="${span.spanId}"]`)).toBeVisible();
    }
    for (const span of treeSpans.filter(s => s.spanKind === 'OTHER')) {
      await expect(page.locator(`.tvd-row[data-id="${span.spanId}"] .tvd-structure-cell`)).toContainText('类型未识别');
    }
    await shot(page, 'native-platform-waterfall.png');
    await page.getByTestId('tvd-tabgraph').click();
    if (!trace.graphDefinition) {
      if (trace.collectedSpans?.length) {
        // 77/78: raw parent-call evidence is not an inferred business path.
        await expect(page.getByTestId('tvd-collected-title')).toHaveText('已采集调用');
        await expect(page.getByTestId('tvd-business-graph-status')).toContainText('WAITING_SOURCE');
        await expect(page.getByTestId('tvd-gsvg')).toHaveCount(1);
        await expect(page.getByTestId('tvd-replay')).toHaveCount(0);
        await expect(page.getByTestId('tvd-gstep')).toHaveCount(0);
        const collectedIds = new Set(trace.collectedSpans.map(s => s.spanId));
        const originalEdges = trace.collectedSpans.filter(s => s.parentSpanId && collectedIds.has(s.parentSpanId));
        await expect(page.locator('path.g-edge')).toHaveCount(originalEdges.length);
        for (const child of originalEdges) {
          await expect(page.locator(`path.g-edge[data-from="${child.parentSpanId}"][data-to="${child.spanId}"]`)).toHaveAttribute('data-edge-state', 'COLLECTED_PARENT');
        }
        await expect(page.getByTestId('tvd-g-start-arrow')).toHaveCount(0);
        await expect(page.getByTestId('tvd-g-end-arrow')).toHaveCount(0);
      } else {
        await expect(page.getByTestId('tvd-graph-empty')).toHaveText('无图定义');
        await expect(page.getByTestId('tvd-gsvg')).toHaveCount(0);
      }
    }
    await shot(page, 'native-platform-run-view.png');
    let logs;
    await expect.poll(async () => {
      const response = await request.get('/api/v1/logs', { params: { systemKey, sessionId, size: 100 } });
      expect(response.status()).toBe(200); logs = (await response.json()).data;
      return logs.totalElements;
    }, { timeout: 45000 }).toBeGreaterThan(0);
    save('native-platform-logs.json', logs);
    await page.goto(absoluteAppUrl('/logs'), { waitUntil: 'domcontentloaded' });
    await page.getByPlaceholder('session.id').fill(sessionId);
    await page.getByRole('button', { name: '查询', exact: true }).click();
    await expect(page.getByText(`共 ${logs.totalElements} 条`, { exact: true })).toBeVisible();
    await shot(page, 'native-platform-log-query.png');
    save('reconciliation-summary.json', { sessionId, traceId, systemKey, producer, sourceEventIds: events.map((e) => e.body.event_id), platformFactCount: rows.length, retryDeduplicated: true, traceSpanCount: treeSpans.length, waterfallSpanCount: trace.waterfallSpans.length, modelSemanticSpanCount: modelSpans.length, unknownSpanCount: treeSpans.filter((s) => s.spanKind === 'OTHER').length, logCount: logs.totalElements, safeProjectionPresent: events.some((e) => Object.keys(e.body.safe_projection).length > 0), graphDefinitionPresent: Boolean(trace.graphDefinition), bankReceipt: false, model: 'local-deterministic', collector: 'local-not-customer' });
  } finally { await nativeContext.close(); }
});
