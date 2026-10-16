import fs from 'node:fs';
import { randomUUID } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2List, parseH2LogList } from './fixtures/h2_fact_reader.mjs';

const producer = 'java-jiuwen-e2e';
const systemKey = 'java-jiuwen';
const state = (value) => String(value ?? '').toLowerCase().replace(/^task_state_/, '');
function save(name, value) { fs.writeFileSync(test.info().outputPath(name), JSON.stringify(value, null, 2)); }
async function ownRootDuration(request, trace) {
  const roots = trace.spanTree.filter(span => !span.parentSpanId && span.spanKind === 'HTTP');
  expect(roots).toHaveLength(1);
  // Cancellation can finish HTTP before an already-started model tail exits.
  // Keep raw time/parent evidence; existing conservative clock eligibility is
  // authoritative, not a claim that every positive raw root is a valid E2E.
  if (roots[0].clockSkewReason || roots[0].durationMs < 0) {
    expect(trace.durationMs).toBeNull();
    expect(trace.durationStatus).toBe('UNAVAILABLE');
    expect(trace.durationReason).toBe('CLOCK_SKEW');
  } else {
    expect(trace.durationMs).toBe(roots[0].durationMs);
    expect(trace.durationStatus).toBe('AVAILABLE');
    expect(trace.durationReason).toBe('ROOT_DURATION');
  }
  const response = await request.get('/api/v1/traces', { params: { systemKey, traceId: trace.traceId } });
  expect(response.status()).toBe(200);
  const data = (await response.json()).data;
  expect(data.content).toHaveLength(1);
  expect(data.content[0]).toMatchObject({ traceId: trace.traceId, systemKey, durationMs: trace.durationMs,
    durationStatus: trace.durationStatus, durationReason: trace.durationReason });
  return { traceId: trace.traceId, rootSpanId: roots[0].spanId,
    rootDurationMs: roots[0].durationMs, detailDurationMs: trace.durationMs, listDurationMs: data.content[0].durationMs };
}
function source(sid) {
  const code = "import sqlite3,json,sys; c=sqlite3.connect(sys.argv[1]); c.row_factory=sqlite3.Row; print(json.dumps([dict(r) for r in c.execute('SELECT * FROM session_event_outbox WHERE session_id=? ORDER BY sequence_no',(sys.argv[2],))]))";
  return JSON.parse(execFileSync(process.env.JIUWEN_NATIVE_PYTHON,
    ['-c', code, process.env.JIUWEN_JAVA_OUTBOX, sid], { encoding: 'utf8' }));
}
function facts(sid) {
  if (!/^java-[a-f0-9-]+$/.test(sid)) throw new Error('Unsafe generated sid');
  return parseH2List(execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql',
    `SELECT event_id,event_type,turn_id,system_key,producer,session_id,trace_id FROM session_fact_events WHERE producer='${producer}' AND session_id='${sid}' ORDER BY sequence_no`,
    '-list'], { encoding: 'utf8' }));
}
function executionLogs(sid) {
  if (!/^java-[a-f0-9-]+$/.test(sid)) throw new Error('Unsafe generated sid');
  return parseH2LogList(execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql',
    `SELECT trace_id,span_id,system_key,service_name,message,attributes FROM logs WHERE system_key='java-jiuwen' AND attributes LIKE '%${sid}%' ORDER BY id`,
    '-list'], { encoding: 'utf8' }));
}

async function openStream(sid, text = 'Reply with the local verification phrase. No tools or transactions.') {
  const controller = new AbortController();
  const events = [];
  const response = await fetch(`${process.env.JIUWEN_JAVA_URL}/a2a`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, signal: controller.signal,
    body: JSON.stringify({ jsonrpc: '2.0', id: randomUUID(), method: 'SendStreamingMessage', params: {
      message: { role: 'ROLE_USER', messageId: randomUUID(), contextId: sid,
        parts: [{ kind: 'text', text }] },
    } }),
  });
  expect(response.status).toBe(200);
  const done = (async () => {
    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let buffer = '';
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      buffer = buffer.replace(/\r\n/g, '\n');
      let boundary;
      while ((boundary = buffer.indexOf('\n\n')) >= 0) {
        const frame = buffer.slice(0, boundary); buffer = buffer.slice(boundary + 2);
        for (const line of frame.split('\n')) if (line.startsWith('data:')) {
          events.push(JSON.parse(line.slice(5).trim()));
        }
      }
    }
  })();
  // A rejected stream must not become an unhandled promise while a task is being polled.
  done.catch(() => {});
  return { events, done, close: () => controller.abort(), taskId: () => {
    // SDK 1.0 StreamingEventKind is a discriminated statusUpdate/task envelope.
    const item = events.map((event) => event.result?.statusUpdate ?? event.result?.task ?? event.result)
      .find((result) => result?.taskId || result?.id);
    return item?.taskId ?? item?.id;
  } };
}

test('JAVA-ACTIVE-CANCEL: working Task → reliable cancelled turn; old task cannot cancel next active task', async ({ request, page }) => {
  test.setTimeout(180000);
  expect(process.env.JIUWEN_JAVA_CONTROL_URL).toBeTruthy();
  const sid = `java-${randomUUID()}`;
  const streams = [];
  const rpc = async (method, id) => {
    const response = await request.post(`${process.env.JIUWEN_JAVA_URL}/a2a`, {
      data: { jsonrpc: '2.0', id: randomUUID(), method, params: { id } }, timeout: 15000,
    });
    expect(response.status()).toBe(200);
    return response.json();
  };
  try {
    await request.get(`${process.env.JIUWEN_JAVA_CONTROL_URL}/arm`);
    const first = await openStream(sid); streams.push(first);
    await expect.poll(first.taskId, { timeout: 15000 }).toBeTruthy();
    const firstId = first.taskId();
    await expect.poll(async () => (await request.get(process.env.JIUWEN_JAVA_CONTROL_URL)).json()
      .then((body) => body.model_started), { timeout: 20000 }).toBe(true);
    const before = await rpc('GetTask', firstId);
    expect(state(before.result?.status?.state)).toBe('working');
    const cancelled = await rpc('CancelTask', firstId);
    expect(cancelled.error).toBeUndefined();
    expect(state(cancelled.result?.status?.state)).toBe('canceled');
    await request.get(`${process.env.JIUWEN_JAVA_CONTROL_URL}/release`);
    await first.done;
    await expect.poll(() => source(sid).filter((row) => row.status === 'SENT').length, { timeout: 45000 }).toBe(1);
    const firstEvent = JSON.parse(source(sid)[0].event_json);
    expect(firstEvent.event_type).toBe('SESSION_CANCELLED');
    expect(firstEvent.status).toBe('CANCELLED');
    expect(firstEvent.turn_id).toBe(firstId);
    expect(state((await rpc('GetTask', firstId)).result.status.state)).toBe('canceled');
    const identity = `systemKey=${systemKey}&producer=${producer}`;
    const cancelledDetail = (await (await request.get(`/api/v1/sessions/${sid}?${identity}`)).json()).data;
    expect(cancelledDetail.status).toBe('cancelled');
    expect(cancelledDetail.turns[0].status).toBe('cancelled');
    await page.goto(absoluteAppUrl(`/session?sessionId=${sid}&${identity}`), { waitUntil: 'domcontentloaded' });
    await expect(page.getByRole('dialog', { name: '会话回放', exact: true })).toBeVisible();
    await expect(page.getByRole('dialog').getByText('已取消', { exact: true }).first()).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('java-native-cancel-replay.png') });

    await request.get(`${process.env.JIUWEN_JAVA_CONTROL_URL}/arm`);
    const second = await openStream(sid); streams.push(second);
    await expect.poll(second.taskId, { timeout: 15000 }).toBeTruthy();
    const secondId = second.taskId(); expect(secondId).not.toBe(firstId);
    await expect.poll(async () => (await request.get(process.env.JIUWEN_JAVA_CONTROL_URL)).json()
      .then((body) => body.model_started), { timeout: 20000 }).toBe(true);
    const oldCancel = await rpc('CancelTask', firstId);
    expect(oldCancel.error?.code).toBe(-32002);
    expect(state((await rpc('GetTask', secondId)).result.status.state)).toBe('working');
    await request.get(`${process.env.JIUWEN_JAVA_CONTROL_URL}/release`);
    await second.done;
    expect(state((await rpc('GetTask', secondId)).result.status.state)).toBe('completed');
    await expect.poll(() => source(sid).filter((row) => row.status === 'SENT').length, { timeout: 45000 }).toBe(2);
    const events = source(sid).map((row) => JSON.parse(row.event_json));
    expect(events.map((event) => event.event_type)).toEqual(['SESSION_CANCELLED', 'TURN_COMPLETED']);
    expect(events.map((event) => event.turn_id)).toEqual([firstId, secondId]);
    const stored = facts(sid); expect(stored).toHaveLength(2);
    for (let index = 0; index < 2; index++) {
      expect(stored[index]).toMatchObject({ event_id: events[index].event_id, event_type: events[index].event_type,
        turn_id: events[index].turn_id, system_key: systemKey, producer, session_id: sid });
    }
    const detail = (await (await request.get(`/api/v1/sessions/${sid}?${identity}`)).json()).data;
    expect(detail.turns.map((turn) => turn.status)).toEqual(['cancelled', 'completed']);
    expect(detail.turns[1].outputProjection).toBe('NATIVE_UI_OK');
    let logs;
    await expect.poll(async () => {
      const response = await request.get('/api/v1/logs', { params: { systemKey, sessionId: sid, size: 100 } });
      expect(response.status()).toBe(200); logs = (await response.json()).data; return logs.totalElements;
    }, { timeout: 15000 }).toBe(4);
    expect(logs.content.filter((log) => log.message === 'agent.execution.terminated')).toHaveLength(2);
    expect(logs.content.every((log) => log.systemKey === systemKey && events.some((event) => event.trace_id === log.traceId))).toBe(true);
    const storedLogs = executionLogs(sid); expect(storedLogs).toHaveLength(4);
    for (const [index, event] of events.entries()) {
      const ownLogs = storedLogs.filter((row) => JSON.parse(row.attributes)['turn.id'] === event.turn_id);
      expect(ownLogs).toHaveLength(2);
      expect(ownLogs.map((row) => row.message)).toEqual(['agent.execution.started', 'agent.execution.terminated']);
      expect(ownLogs.every((row) => row.trace_id === event.trace_id && row.system_key === systemKey && row.service_name === producer)).toBe(true);
      expect(JSON.parse(ownLogs[1].attributes)['obs.execution.outcome']).toBe(index === 0 ? 'CANCELLED' : 'COMPLETED');
    }
    if (process.env.JIUWEN_JAVA_RAW_LOGS) {
      const attr = (items = []) => Object.fromEntries(items.map(({ key, value }) => [key, value?.stringValue]));
      const readSourceLogs = () => !fs.existsSync(process.env.JIUWEN_JAVA_RAW_LOGS) ? [] : fs.readFileSync(process.env.JIUWEN_JAVA_RAW_LOGS, 'utf8').trim().split('\n').filter(Boolean)
        .flatMap((line) => JSON.parse(line).resourceLogs ?? []).flatMap((resource) =>
          (resource.scopeLogs ?? []).flatMap((scope) => scope.logRecords ?? []))
        .filter((record) => attr(record.attributes)['session.id'] === sid);
      await expect.poll(() => readSourceLogs().length, { timeout: 15000 }).toBe(4);
      const sourceLogs = readSourceLogs();
      expect(sourceLogs).toHaveLength(4);
      for (const [index, event] of events.entries()) {
        const own = sourceLogs.filter((record) => attr(record.attributes)['turn.id'] === event.turn_id);
        expect(own).toHaveLength(2);
        expect(own.every((record) => record.traceId === event.trace_id)).toBe(true);
        expect(attr(own[1].attributes)['obs.execution.outcome']).toBe(index === 0 ? 'CANCELLED' : 'COMPLETED');
      }
      save('java-active-cancel-source-logs.json', sourceLogs);
    }
    save('java-active-cancel-stored-logs.json', storedLogs);
    save('java-active-cancel-logs.json', logs);
    save('java-active-cancel-source.json', source(sid)); save('java-active-cancel-facts.json', stored);
    save('java-active-cancel-session.json', detail); save('java-active-cancel-streams.json', streams.map((stream) => stream.events));
    save('java-active-cancel-summary.json', { sessionId: sid, firstTask: firstId, nextTask: secondId,
      firstState: 'canceled', nextState: 'completed', sourceCount: 2, factCount: 2,
      nativeEndpoint: true, activeDependencyHeld: true, sameContextIsolation: true,
      simultaneousNativeTasks: false, bankingReceipt: false, logsAccepted: true, logsCount: 4 });
  } finally {
    save('java-active-stream-attempts.json', streams.map((stream) => stream.events));
    await request.get(`${process.env.JIUWEN_JAVA_CONTROL_URL}/release`).catch(() => {});
    for (const stream of streams) stream.close();
  }
});

test('JAVA-PARALLEL: two native tasks in the same session are both active; cancel one only', async ({ request, page }) => {
  test.setTimeout(180000);
  const sid = `java-${randomUUID()}`;
  const inputs = ['parallel-A', 'parallel-B'].map(marker =>
    `Reply with the local verification phrase. No tools or transactions. ${marker}`);
  const streams = [];
  const evidence = { sessionId: sid, systemKey, producer, simultaneousNativeTasks: false,
    modelDependency: 'local-controlled-real-HTTP', bankReceipt: false };
  const rpc = async (method, id) => {
    const response = await request.post(`${process.env.JIUWEN_JAVA_URL}/a2a`, {
      data: { jsonrpc: '2.0', id: randomUUID(), method, params: { id } }, timeout: 15000,
    });
    expect(response.status()).toBe(200);
    return response.json();
  };
  try {
    await request.get(`${process.env.JIUWEN_JAVA_CONTROL_URL}/arm`);
    // Start without awaiting completion. The wire-level model counter and both
    // native GetTask states must confirm actual overlap before cancellation.
    for (const input of inputs) streams.push(await openStream(sid, input));
    await expect.poll(() => streams.every(stream => Boolean(stream.taskId())), { timeout: 15000 }).toBe(true);
    const taskIds = streams.map(stream => stream.taskId());
    expect(new Set(taskIds).size).toBe(2);
    evidence.taskIds = taskIds;
    await expect.poll(async () => {
      const response = await request.get(process.env.JIUWEN_JAVA_CONTROL_URL);
      evidence.dependency = await response.json();
      return evidence.dependency.model_request_count;
    }, { timeout: 20000 }).toBe(2);
    for (const id of taskIds) expect(state((await rpc('GetTask', id)).result?.status?.state)).toBe('working');
    evidence.simultaneousNativeTasks = true;
    const cancelled = await rpc('CancelTask', taskIds[0]);
    expect(cancelled.error).toBeUndefined();
    expect(state(cancelled.result?.status?.state)).toBe('canceled');
    expect(state((await rpc('GetTask', taskIds[1])).result?.status?.state)).toBe('working');
    await request.get(`${process.env.JIUWEN_JAVA_CONTROL_URL}/release`);
    await Promise.all(streams.map(stream => stream.done));
    expect(state((await rpc('GetTask', taskIds[0])).result?.status?.state)).toBe('canceled');
    expect(state((await rpc('GetTask', taskIds[1])).result?.status?.state)).toBe('completed');
    await expect.poll(() => source(sid).filter(row => row.status === 'SENT').length, { timeout: 45000 }).toBe(2);
    const rows = source(sid); expect(rows).toHaveLength(2);
    const events = rows.map(row => JSON.parse(row.event_json));
    expect(new Set(events.map(event => event.trace_id)).size).toBe(2);
    const stored = facts(sid); expect(stored).toHaveLength(2);
    save('java-parallel-source.json', rows); save('java-parallel-facts.json', stored);
    const traces = [];
    evidence.durations = [];
    const flatten = (nodes = []) => nodes.flatMap(node => [node, ...flatten(node.children)]);
    for (const [index, id] of taskIds.entries()) {
      const event = events.find(item => item.turn_id === id);
      expect(event).toBeTruthy();
      expect(event.event_type).toBe(index === 0 ? 'SESSION_CANCELLED' : 'TURN_COMPLETED');
      expect(event.safe_projection.input_summary).toBe(inputs[index]);
      expect(stored.find(item => item.event_id === event.event_id)).toMatchObject({
        turn_id: id, trace_id: event.trace_id, system_key: systemKey, producer,
      });
      let trace;
      await expect.poll(async () => {
        const response = await request.get(`/api/v1/traces/${event.trace_id}`);
        if (response.status() !== 200) return false;
        trace = (await response.json()).data;
        save(`java-parallel-last-trace-${index}.json`, trace);
        const nodes = flatten(trace.spanTree);
        const ids = new Set(nodes.map(node => node.spanId));
        return nodes.some(node => node.spanKind === 'GEN_AI') &&
          nodes.every(node => !node.parentSpanId || ids.has(node.parentSpanId));
      }, { timeout: 45000 }).toBe(true);
      expect(trace.systemKey).toBe(systemKey);
      expect(flatten(trace.spanTree).filter(node => node.spanKind === 'GEN_AI')).toHaveLength(1);
      evidence.durations.push(await ownRootDuration(request, trace));
      traces.push(trace);
    }
    const detail = await request.get(`/api/v1/sessions/${sid}`, { params: { systemKey, producer } });
    expect(detail.status()).toBe(200);
    const session = (await detail.json()).data;
    expect(session.turns).toHaveLength(2);
    expect(session.turns.map(turn => turn.status).sort()).toEqual(['cancelled', 'completed']);
    let logs;
    await expect.poll(async () => {
      const response = await request.get('/api/v1/logs', { params: { systemKey, sessionId: sid, size: 100 } });
      expect(response.status()).toBe(200);
      logs = (await response.json()).data;
      return logs.totalElements;
    }, { timeout: 15000 }).toBe(4);
    const storedLogs = executionLogs(sid); expect(storedLogs).toHaveLength(4);
    for (const event of events) {
      const own = storedLogs.filter(row => JSON.parse(row.attributes)['turn.id'] === event.turn_id);
      expect(own).toHaveLength(2);
      expect(own.map(row => row.message)).toEqual(['agent.execution.started', 'agent.execution.terminated']);
      expect(own.every(row => row.trace_id === event.trace_id && row.system_key === systemKey && row.service_name === producer)).toBe(true);
      expect(JSON.parse(own[1].attributes)['obs.execution.outcome']).toBe(event.status);
      expect(logs.content.filter(log => log.traceId === event.trace_id)).toHaveLength(2);
    }
    save('java-parallel-logs.json', logs); save('java-parallel-stored-logs.json', storedLogs);
    await page.goto(absoluteAppUrl(`/session?sessionId=${sid}&systemKey=${systemKey}&producer=${producer}`),
      { waitUntil: 'domcontentloaded' });
    await expect(page.getByRole('dialog', { name: '会话回放', exact: true })).toBeVisible();
    await expect(page.getByRole('dialog').getByText('NATIVE_UI_OK', { exact: true })).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('java-parallel-replay.png') });
    evidence.sourceCount = rows.length; evidence.factCount = stored.length;
    save('java-parallel-source.json', rows); save('java-parallel-facts.json', stored);
    save('java-parallel-traces.json', traces); save('java-parallel-session.json', session);
  } finally {
    save('java-parallel-summary.json', evidence);
    save('java-parallel-streams.json', streams.map(stream => stream.events));
    await request.get(`${process.env.JIUWEN_JAVA_CONTROL_URL}/release`).catch(() => {});
    for (const stream of streams) stream.close();
  }
});

test('JAVA-PARALLEL-HTTP: simultaneous non-stream requests across sessions keep roots, facts and E2E separate', async ({ request }) => {
  test.setTimeout(180000);
  const sessions = [0, 1].map(() => `java-${randomUUID()}`);
  const input = index => `Reply with the local verification phrase. No tools or transactions. nonstream-parallel-${index}`;
  const calls = [];
  const evidence = { sessions, simultaneousNativeRequests: false, stream: false, bankReceipt: false, traces: [] };
  try {
    expect((await request.get(`${process.env.JIUWEN_JAVA_CONTROL_URL}/arm`)).status()).toBe(200);
    for (const [index, sid] of sessions.entries()) {
      const call = request.post(`${process.env.JIUWEN_JAVA_URL}/v1/query`, {
        data: { message: input(index), conversation_id: sid, stream: false }, timeout: 60000,
      });
      call.catch(() => {});
      calls.push(call);
    }
    await expect.poll(async () => {
      const response = await request.get(process.env.JIUWEN_JAVA_CONTROL_URL);
      evidence.dependency = await response.json();
      return evidence.dependency.model_request_count;
    }, { timeout: 20000 }).toBe(2);
    evidence.simultaneousNativeRequests = true;
    await request.get(`${process.env.JIUWEN_JAVA_CONTROL_URL}/release`);
    const responses = await Promise.all(calls);
    const allTraceIds = [];
    const allSpanIds = [];
    for (const [index, sid] of sessions.entries()) {
      expect(responses[index].status()).toBe(200);
      expect(await responses[index].text()).toContain('NATIVE_UI_OK');
      await expect.poll(() => source(sid).filter(row => row.status === 'SENT').length, { timeout: 45000 }).toBe(1);
      const rows = source(sid); expect(rows).toHaveLength(1);
      const event = JSON.parse(rows[0].event_json);
      expect(event.event_type).toBe('TURN_COMPLETED');
      expect(event.safe_projection.input_summary).toBe(input(index));
      const stored = facts(sid); expect(stored).toHaveLength(1);
      expect(stored[0]).toMatchObject({ event_id: event.event_id, session_id: sid,
        turn_id: event.turn_id, trace_id: event.trace_id, system_key: systemKey, producer });
      let trace;
      const flatten = (nodes = []) => nodes.flatMap(node => [node, ...flatten(node.children)]);
      await expect.poll(async () => {
        const response = await request.get(`/api/v1/traces/${event.trace_id}`);
        if (response.status() !== 200) return false;
        trace = (await response.json()).data;
        const nodes = flatten(trace.spanTree);
        const ids = new Set(nodes.map(span => span.spanId));
        return nodes.some(span => span.spanKind === 'GEN_AI')
          && nodes.every(span => !span.parentSpanId || ids.has(span.parentSpanId));
      }, { timeout: 45000 }).toBe(true);
      allTraceIds.push(event.trace_id);
      allSpanIds.push(...flatten(trace.spanTree).map(span => span.spanId));
      evidence.traces.push({ sessionId: sid, sourceCount: rows.length, factCount: stored.length,
        duration: await ownRootDuration(request, trace) });
      save(`java-parallel-http-${index}.json`, { source: rows, facts: stored, trace });
    }
    expect(new Set(allTraceIds).size).toBe(2);
    expect(new Set(allSpanIds).size).toBe(allSpanIds.length);
  } finally {
    await request.get(`${process.env.JIUWEN_JAVA_CONTROL_URL}/release`).catch(() => {});
    await Promise.allSettled(calls);
    save('java-parallel-http-summary.json', evidence);
  }
});
