import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

const scenario = process.env.JIUWEN_NATIVE_SCENARIO;
const producer = 'native-jiuwen-e2e', systemKey = 'native-jiuwen';
const input = 'Please reply with the local verification phrase. Do not use tools or perform transactions.';
const save = (name, value) => fs.writeFileSync(test.info().outputPath(name), JSON.stringify(value, null, 2));
const flatten = nodes => (nodes || []).flatMap(node => [node, ...flatten(node.children)]);
const traceComplete = trace => {
  const spans = flatten(trace?.spanTree), ids = new Set(spans.map(span => span.spanId));
  return spans.some(span => span.attributes?.['gen_ai.operation.name'] === 'chat') &&
    spans.every(span => !span.parentSpanId || ids.has(span.parentSpanId));
};
function source(sid) {
  return JSON.parse(execFileSync(process.env.JIUWEN_NATIVE_PYTHON,
    ['test/observability/fixtures/prepare_native_reconciliation.py', '--snapshot', sid], { encoding: 'utf8' })).events;
}
function sql(query) {
  return parseH2List(execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql', query, '-list'], { encoding: 'utf8' }), { requireEventId: false });
}

test(`NATIVE-EXCEPTION: original UI ${scenario} → source/facts → actual replay`, async ({ browser, page, request }) => {
  // A real app restart includes startup plus the persisted outbox lease/backoff.
  // Only extend the lifecycle budget; field/count/identity oracles stay unchanged.
  test.setTimeout(scenario === 'restart' ? 300000 : 180000);
  expect(['failure', 'cancel', 'sample0', 'restart']).toContain(scenario);
  const context = await browser.newContext(), native = await context.newPage();
  let sid, sent = false, cancelled = false, final = false;
  const observed = [];
  native.on('websocket', socket => {
    socket.on('framesent', frame => {
      try {
        const v = JSON.parse(String(frame.payload));
        if (v.method === 'chat.send') { sent = true; sid = v.params?.session_id || sid; }
        if (v.method === 'chat.interrupt' && v.params?.intent === 'cancel') { cancelled = true; sid = v.params.session_id || sid; }
      } catch {}
    });
    socket.on('framereceived', frame => {
      try {
        const v = JSON.parse(String(frame.payload));
        if (v.type === 'event' && v.event?.startsWith('chat.')) {
          sid = v.payload?.session_id || sid;
          final ||= v.event === 'chat.final';
          observed.push({ event: v.event, sessionId: v.payload?.session_id });
        }
      } catch {}
    });
  });
  try {
    const config = JSON.parse(fs.readFileSync(process.env.JIUWEN_NATIVE_EVIDENCE_DIR + '/native-effective-telemetry.json'));
    expect(config.enabled).toBe(true);
    expect(config.sample_rate).toBe(scenario === 'sample0' ? 0 : 1);
    const initialSpanCount = scenario === 'sample0' ? Number(sql('SELECT COUNT(*) AS n FROM spans')[0].n) : null;
    if (scenario === 'sample0' && process.env.OBS_TASK6_FRESH_DATABASE === 'true') expect(initialSpanCount).toBe(0);
    save('effective-telemetry.json', config);
    await native.goto(process.env.JIUWEN_NATIVE_UI_URL, { waitUntil: 'domcontentloaded' });
    const editor = native.getByTestId('chat-input');
    await expect(editor).toBeVisible({ timeout: 45000 });
    await expect(native.locator('.app-connection-toast')).toHaveCount(0);
    await request.get(process.env.JIUWEN_LOCAL_MODEL_URL.replace('/health', '/arm'));
    await editor.fill(input); await editor.press('Enter');
    await expect.poll(() => sid, { timeout: 15000 }).toBeTruthy();
    expect(sid).toMatch(/^[a-zA-Z0-9_-]+$/); expect(sent).toBe(true);
    if (scenario === 'cancel') {
      await expect.poll(async () => (await (await request.get(process.env.JIUWEN_LOCAL_MODEL_URL)).json()).model_started,
        { timeout: 45000 }).toBe(true);
      const stop = native.getByTestId('chat-send');
      await expect(stop).toHaveClass(/chat-input-btn--stop/);
      await stop.click();
      await expect.poll(() => cancelled, { timeout: 10000 }).toBe(true);
      await request.get(process.env.JIUWEN_LOCAL_MODEL_URL.replace('/health', '/release'));
    } else if (scenario === 'failure') {
      await expect(native.getByText(/LOCAL_DEPENDENCY_FAILURE/).first()).toBeVisible({ timeout: 45000 });
    } else if (scenario === 'sample0' || scenario === 'restart') {
      await expect(native.getByText('NATIVE_UI_OK', { exact: true })).toBeVisible({ timeout: 45000 });
      await expect.poll(() => final, { timeout: 10000 }).toBe(true);
    }
    let beforeRestart, beforeTraceIds;
    if (scenario === 'restart') {
      await expect.poll(() => source(sid).length, { timeout: 30000 }).toBe(2);
      beforeRestart = source(sid);
      expect(['PENDING', 'IN_FLIGHT']).toContain(beforeRestart[0].status);
      save('source-before-real-restart.json', beforeRestart);
      let beforeFacts;
      await expect.poll(() => {
        beforeFacts = sql(`SELECT event_id FROM session_fact_events WHERE producer='${producer}' AND session_id='${sid}' ORDER BY sequence_no`);
        return beforeFacts.length;
      }, { timeout: 30000 }).toBe(2);
      expect(beforeFacts).toHaveLength(2); save('facts-before-real-restart.json', beforeFacts);
      expect(beforeFacts.map(fact => fact.event_id)).toEqual(beforeRestart.map(event => event.body.event_id));
      // E4 verifies durable recovery of a completed task, not lossless in-memory
      // telemetry on arbitrary crash. Keep the ACK held while actual export ends.
      let beforeTrace;
      try {
        await expect.poll(async () => {
          const response = await request.get(`/api/v1/traces/${beforeRestart[0].body.trace_id}`);
          if (!response.ok()) return false;
          beforeTrace = (await response.json()).data;
          return traceComplete(beforeTrace);
        }, { timeout: 45000 }).toBe(true);
      } finally { save('trace-before-real-restart.json', beforeTrace ?? null); }
      beforeTraceIds = flatten(beforeTrace.spanTree).map(span => span.spanId).sort();
      expect(['PENDING', 'IN_FLIGHT']).toContain(source(sid)[0].status);
      fs.writeFileSync(process.env.JIUWEN_NATIVE_EVIDENCE_DIR + '/restart-request.json', JSON.stringify({ session_id: sid }));
      await expect.poll(() => fs.existsSync(process.env.JIUWEN_NATIVE_EVIDENCE_DIR + '/native-restart-result.json'), { timeout: 120000 }).toBe(true);
      const restarted = JSON.parse(fs.readFileSync(process.env.JIUWEN_NATIVE_EVIDENCE_DIR + '/native-restart-result.json', 'utf8'));
      expect(restarted.session_id).toBe(sid); expect(restarted.old_exited).toBe(true);
      expect(restarted.new_pid).not.toBe(restarted.old_pid);
      expect(Date.parse(restarted.new_start)).toBeGreaterThan(Date.parse(restarted.old_start));
      save('actual-process-restart.json', restarted);
      await expect(native.locator('.app-connection-toast')).toHaveCount(0, { timeout: 45000 });
      await expect(native.getByText('NATIVE_UI_OK', { exact: true })).toBeVisible();
    }
    await expect.poll(() => source(sid).filter(e => e.status === 'SENT').length, { timeout: 90000 }).toBe(2);
    const events = source(sid); save('source-events.json', events); save('native-ui-boundaries.json', { sent, cancelled, final, observed });
    if (beforeRestart) expect(events.map(e => e.body)).toEqual(beforeRestart.map(e => e.body));
    const terminal = scenario === 'failure' ? 'TURN_FAILED' : scenario === 'cancel' ? 'SESSION_CANCELLED' : 'TURN_COMPLETED';
    expect(events.map(e => e.body.event_type)).toEqual(['TURN_STARTED', terminal]);
    expect(events.map(e => e.body.sequence)).toEqual([1, 2]);
    expect(new Set(events.map(e => e.body.turn_id)).size).toBe(1);
    expect(events[0].body.safe_projection.input_summary).toBe(input);
    expect(events[0].attempt).toBeGreaterThanOrEqual(2);
    const rows = sql(`SELECT schema_version,event_id,event_type,CAST(occurred_at AS TIMESTAMP WITH TIME ZONE) AS occurred_at,producer,session_id,turn_id,sequence_no,trace_id,graph_run_id,resume_of_graph_run_id,graph_id,status,payload_ref,system_key,safe_projection_json FROM session_fact_events WHERE producer='${producer}' AND session_id='${sid}' ORDER BY sequence_no`);
    save('platform-facts.json', rows); expect(rows).toHaveLength(2);
    for (let i = 0; i < 2; i++) {
      const body = events[i].body, row = rows[i];
      for (const key of ['schema_version','event_id','event_type','producer','session_id','turn_id','trace_id','graph_run_id','resume_of_graph_run_id','graph_id','status','payload_ref']) expect(row[key], key).toBe(body[key] ?? 'null');
      expect(Number(row.sequence_no)).toBe(body.sequence); expect(row.system_key).toBe(systemKey);
      expect(JSON.parse(row.safe_projection_json)).toEqual(body.safe_projection);
      const instant = row.occurred_at.replace(' ', 'T').replace(/\s*([+-]\d{2})$/, '$1:00');
      expect(Math.abs(Date.parse(instant) - Date.parse(body.occurred_at))).toBeLessThanOrEqual(1);
    }
    const acknowledgments = (await (await request.get(process.env.JIUWEN_ACK_PROXY_URL)).json()).requests;
    save('actual-ack-retries.json', acknowledgments);
    const startAcks = acknowledgments.filter(e => e.event_id === events[0].body.event_id);
    if (scenario === 'restart') {
      expect([startAcks[0].backend_status, startAcks[0].source_status]).toEqual([202, 503]);
      expect([startAcks.at(-1).backend_status, startAcks.at(-1).source_status]).toEqual([200, 200]);
      expect(startAcks.every(e => e.producer === producer && e.sequence === 1)).toBe(true);
      const counts = sql(`SELECT (SELECT COUNT(*) FROM sessions WHERE system_key='${systemKey}' AND producer='${producer}' AND session_id='${sid}') AS sessions, (SELECT COUNT(*) FROM session_turns WHERE system_key='${systemKey}' AND producer='${producer}' AND session_id='${sid}') AS turns`);
      expect(Number(counts[0].sessions)).toBe(1); expect(Number(counts[0].turns)).toBe(1);
      save('restart-projection-cardinality.json', counts);
    } else expect(startAcks.map(e => [e.backend_status,e.source_status])).toEqual([[202,503],[200,200]]);
    const identity = `systemKey=${systemKey}&producer=${producer}`;
    const response = await request.get(`/api/v1/sessions/${sid}?${identity}`); expect(response.status()).toBe(200);
    const detail = (await response.json()).data; save('session-projection.json', detail);
    const turnStatus = scenario === 'failure' ? 'failed' : scenario === 'cancel' ? 'cancelled' : 'completed';
    expect(detail.status).toBe(scenario === 'failure' ? 'error' : turnStatus);
    expect(detail.turns).toHaveLength(1); expect(detail.turns[0].status).toBe(turnStatus);
    expect(detail.tokens).toBeNull(); expect(detail.tokenSource).toBe('WAITING_SOURCE');
    if (scenario === 'sample0') {
      // Count the whole database, including UNKNOWN/foreign attribution. A
      // durable manual stack keeps old evidence; assert zero new rows instead
      // of falsely requiring its preserved historical database to be empty.
      const spans = sql('SELECT COUNT(*) AS n FROM spans');
      save('sample0-span-count.json', { initialSpanCount, rows: spans });
      expect(Number(spans[0].n)).toBe(initialSpanCount);
      expect(detail.turns[0].model).toBeNull(); expect(detail.turns[0].ttftMs).toBeNull();
      const logs = (await (await request.get('/api/v1/logs', { params: { systemKey, sessionId: sid, size: 100 } })).json()).data;
      save('sample0-log-count.json', logs); expect(logs.totalElements).toBe(0);
    }
    await native.screenshot({ path: test.info().outputPath('native-exception-source.png') });
    await page.goto(absoluteAppUrl(`/session?sessionId=${sid}&${identity}`), { waitUntil: 'domcontentloaded' });
    const replay = page.getByRole('dialog', { name: '会话回放', exact: true });
    await expect(replay).toBeVisible(); await expect(replay.getByText(input, { exact: true })).toBeVisible();
    await expect(replay.locator(`[title="${turnStatus.toUpperCase()}"]`).first()).toBeVisible();
    await expect(replay.getByText('Token 缺数', { exact: true }).first()).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('native-exception-replay.png') });
    if (scenario === 'cancel') {
      await page.keyboard.press('Escape');
      await expect(replay).toHaveCount(0);
      const row = page.getByRole('row').filter({ hasText: sid });
      await expect(row).toHaveCount(1);
      await expect(row.getByText('已取消', { exact: true })).toBeVisible();
      await expect(row.getByText('正常', { exact: true })).toHaveCount(0);
      await page.screenshot({ path: test.info().outputPath('native-cancel-session-list.png') });
    }
    if (scenario !== 'sample0') {
      const traceId = events[0].body.trace_id;
      expect(traceId).toMatch(/^[a-f0-9]{32}$/); expect(events[1].body.trace_id).toBe(traceId);
      let trace;
      await expect.poll(async () => {
        const response = await request.get(`/api/v1/traces/${traceId}`);
        if (!response.ok()) return false;
        trace = (await response.json()).data;
        return traceComplete(trace);
      }, { timeout: 45000 }).toBe(true);
      save('native-exception-trace.json', trace);
      expect(trace.businessStatus).toBe(turnStatus.toUpperCase());
      expect(trace.businessStatusSource).toBe('EXACT_SESSION_TURN');
      expect(trace.telemetryCompleteness).toBe('NOT_PROVEN');
      expect(trace.missingParentCount).toBe(0);
      if (beforeTraceIds) expect(flatten(trace.spanTree).map(span => span.spanId).sort()).toEqual(beforeTraceIds);
      expect(trace.systemKey).toBe(systemKey); expect(trace.waterfallSpans.length).toBeGreaterThan(0);
      await page.goto(absoluteAppUrl(`/trace#trace=${traceId}`), { waitUntil: 'domcontentloaded' });
      await expect(page.getByTestId('tvd-trace-id')).toHaveText(traceId);
      await expect(page.getByTestId('tvd-status-chip')).toHaveText(scenario === 'failure' ? '业务失败' : scenario === 'cancel' ? '业务已取消' : '业务已完成');
      await expect(page.getByTestId('tvd-technical-status')).toHaveText(`技术状态 ${trace.statusCode}`);
      await page.getByTestId('tvd-tabwf').click();
      for (const span of trace.waterfallSpans) {
        await expect(page.locator(`.tvd-row[data-id="${span.spanId}"] .tvd-structure-cell`)).toBeVisible();
        await expect(page.locator(`.tvd-bar[data-id="${span.spanId}"]`)).toBeVisible();
      }
      await page.screenshot({ path: test.info().outputPath('native-exception-waterfall.png') });
      await page.getByTestId('tvd-tabgraph').click();
      expect(trace.graphDefinition).toBeFalsy();
      await expect(page.getByTestId('tvd-graph-empty')).toHaveText('无图定义');
      await expect(page.getByTestId('tvd-gsvg')).toHaveCount(0);
      await page.screenshot({ path: test.info().outputPath('native-exception-run-view.png') });
      let logs;
      await expect.poll(async () => {
        const response = await request.get('/api/v1/logs', { params: { systemKey, sessionId: sid, size: 100 } });
        expect(response.status()).toBe(200); logs = (await response.json()).data;
        return logs.totalElements;
      }, { timeout: 45000 }).toBe(2);
      save('native-exception-logs.json', logs);
      expect(logs.applied_filters?.sessionId).toBe(sid);
      expect(logs.applied_systems).toEqual([systemKey]);
      expect(logs.content.map(log => log.message).sort()).toEqual(['TURN_STARTED', terminal].sort());
      expect(logs.content.every(log => log.traceId === traceId && log.systemKey === systemKey)).toBe(true);
      await page.goto(absoluteAppUrl('/logs'), { waitUntil: 'domcontentloaded' });
      await page.getByPlaceholder('session.id').fill(sid);
      await page.getByRole('button', { name: '查询', exact: true }).click();
      await expect(page.getByText('共 2 条', { exact: true })).toBeVisible();
      await page.screenshot({ path: test.info().outputPath('native-exception-log-query.png') });
    }
    save('exception-summary.json', { scenario, sessionId: sid, sourceEventCount: events.length, factCount: rows.length,
      turnStatus, sampleRate: config.sample_rate, bankReceipt: false, processRestartVerified: scenario === 'restart' });
  } finally { await context.close(); }
});
