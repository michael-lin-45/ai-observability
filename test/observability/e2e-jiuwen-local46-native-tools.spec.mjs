import fs from 'node:fs';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';

const flatten = (nodes = []) => nodes.flatMap(node => [node, ...flatten(node.children)]);
test('LOCAL46 original Swarm UI executes actual read-only tool and context reliable facts correlate to platform', async ({ browser, page, request }) => {
  test.setTimeout(180000);
  const context = await browser.newContext();
  const native = await context.newPage();
  let sid;
  native.on('websocket', socket => socket.on('framereceived', frame => {
    try { const event = JSON.parse(String(frame.payload));
      if (event.event === 'chat.final') sid = event.payload?.session_id;
    } catch { }
  }));
  try {
    await native.goto(process.env.JIUWEN_NATIVE_UI_URL, { waitUntil: 'domcontentloaded' });
    const input = native.getByTestId('chat-input');
    await expect(input).toBeVisible({ timeout: 45000 });
    await input.fill('LOCAL46_READ_ONLY_TOOL. Use only the fixed local read-only fixture; do not execute code, write files, or perform any transactions.');
    await input.press('Enter');
    await expect(native.getByText('LOCAL46_TOOL_OK', { exact: true })).toBeVisible({ timeout: 90000 });
    await expect.poll(() => sid, { timeout: 10000 }).toBeTruthy();
    const source = () => JSON.parse(execFileSync(process.env.JIUWEN_NATIVE_PYTHON, [
      'test/observability/fixtures/prepare_native_reconciliation.py', '--snapshot', sid], { encoding: 'utf8' })).events;
    await expect.poll(() => {
      const events = source();
      return events.some(event => event.body.event_type === 'TURN_COMPLETED') && events.every(event => event.status === 'SENT');
    }, { timeout: 45000 }).toBe(true);
    const events = source();
    const terminal = events.find(event => event.body.event_type === 'TURN_COMPLETED').body;
    expect(terminal.status).toBe('COMPLETED');
    expect(terminal.safe_projection.output_summary).toBe('LOCAL46_TOOL_OK');
    if (process.env.JIUWEN_CAPTURE_CONTEXT === 'true') {
      const commits = events.filter(event => event.body.event_type === 'CONTEXT_COMMITTED');
      expect(commits.length).toBeGreaterThanOrEqual(2);
      expect(new Set(commits.map(event => event.body.safe_projection.context_version)).size).toBeGreaterThanOrEqual(2);
      expect(commits[1].body.safe_projection.caused_by_event_id).toBeTruthy();
    }
    const identity = new URLSearchParams({ systemKey: 'native-jiuwen', producer: 'native-jiuwen-e2e' });
    const session = (await (await request.get(`/api/v1/sessions/${sid}?${identity}`)).json()).data;
    expect(session.turns).toHaveLength(1);
    expect(session.turns[0].outputProjection).toBe('LOCAL46_TOOL_OK');
    let trace;
    await expect.poll(async () => {
      const response = await request.get(`/api/v1/traces/${terminal.trace_id}`);
      if (!response.ok()) return false;
      trace = (await response.json()).data;
      const observed = flatten(trace.spanTree);
      // Independent source batches can expose the tool before the second model
      // call. Converge on the complete existing contract, not its first slice.
      return observed.some(span => span.spanKind === 'TOOL')
        && observed.filter(span => span.spanKind === 'GEN_AI').length >= 2;
    }, { timeout: 45000 }).toBe(true);
    const spans = flatten(trace.spanTree);
    expect(spans.some(span => /read_file/i.test(JSON.stringify(span)))).toBe(true);
    expect(spans.filter(span => span.spanKind === 'GEN_AI').length).toBeGreaterThanOrEqual(2);
    expect(spans.some(span => JSON.stringify(span).includes('LOCAL46_READ_ONLY_OK'))).toBe(true);
    const logs = (await (await request.get('/api/v1/logs', { params: { systemKey: 'native-jiuwen', sessionId: sid, size: 100 } })).json()).data;
    expect(logs.totalElements).toBeGreaterThan(0);
    await page.goto(absoluteAppUrl(`/session?sessionId=${sid}&${identity}`), { waitUntil: 'domcontentloaded' });
    await expect(page.getByRole('dialog', { name: '会话回放', exact: true }).getByText('LOCAL46_TOOL_OK', { exact: true })).toBeVisible();
    await native.screenshot({ path: test.info().outputPath('original-tool-round.png') });
    await page.screenshot({ path: test.info().outputPath('platform-tool-replay.png') });
    fs.writeFileSync(test.info().outputPath('native-tool-summary.json'), JSON.stringify({ sid,
      traceId: terminal.trace_id, events, source: 'actual original Swarm UI with deterministic model',
      tool: 'actual read_file on fixed synthetic fixture', bankReceipt: false, spanCount: spans.length,
      modelSpanCount: spans.filter(span => span.spanKind === 'GEN_AI').length, logCount: logs.totalElements }, null, 2));
  } finally { await context.close(); }
});
