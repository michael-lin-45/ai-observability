import fs from 'node:fs';
import { randomUUID } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';

const systemKey = 'java-jiuwen';
const producer = 'java-jiuwen-e2e';
const base = () => process.env.JIUWEN_JAVA_URL;
const control = () => process.env.JIUWEN_JAVA_CONTROL_URL;
const state = value => String(value ?? '').toLowerCase().replace(/^task_state_/, '');
const flatten = nodes => (nodes ?? []).flatMap(node => [node, ...flatten(node.children)]);
const traceId = () => randomUUID().replaceAll('-', '');
const headers = trace => ({ 'Content-Type': 'application/json', traceparent: `00-${trace}-1234567890abcdef-01` });
function save(name, value) { fs.writeFileSync(test.info().outputPath(name), JSON.stringify(value, null, 2)); }
function source(sid) {
  const script = "import sqlite3,json,sys; from pathlib import Path; c=sqlite3.connect(Path(sys.argv[1]).resolve().as_uri()+'?mode=ro',uri=True); c.row_factory=sqlite3.Row; print(json.dumps([dict(r) for r in c.execute('SELECT * FROM session_event_outbox WHERE session_id=? ORDER BY sequence_no',(sys.argv[2],))]))";
  return JSON.parse(execFileSync(process.env.JIUWEN_NATIVE_PYTHON,
    ['-c', script, process.env.JIUWEN_JAVA_OUTBOX, sid], { encoding: 'utf8' }));
}
async function modelCount(request) {
  return (await (await request.get(control())).json()).model_request_count;
}
async function verifyPlatform(request, sid, traces, outcomes) {
  await expect.poll(() => source(sid).filter(row => row.status === 'SENT').length,
    { timeout: 60000 }).toBe(2);
  const rows = source(sid);
  const events = rows.map(row => JSON.parse(row.event_json));
  save('hosted-source-events.json', events);
  expect(events.map(event => event.trace_id).sort()).toEqual([...traces].sort());
  expect(events.map(event => event.status).sort()).toEqual([...outcomes].sort());
  expect(new Set(events.map(event => event.turn_id)).size).toBe(2);
  const response = await request.get(`/api/v1/sessions/${sid}`, { params: { systemKey, producer } });
  expect(response.status()).toBe(200);
  const replay = (await response.json()).data;
  expect(replay.turns).toHaveLength(2);
  expect(replay.turns.map(turn => turn.traceId).sort()).toEqual([...traces].sort());
  save('hosted-platform-replay.json', replay);
  const spanIds = [];
  for (const id of traces) {
    let trace;
    await expect.poll(async () => {
      const response = await request.get(`/api/v1/traces/${id}`);
      if (!response.ok()) return false;
      trace = (await response.json()).data;
      save(`hosted-trace-${id}.json`, trace);
      const nodes = flatten(trace.spanTree);
      const ids = new Set(nodes.map(node => node.spanId));
      return nodes.filter(node => node.spanKind === 'GEN_AI').length === 1 &&
        nodes.some(node => node.operationName?.startsWith('chain.')) &&
        nodes.every(node => !node.parentSpanId || ids.has(node.parentSpanId) ||
          node.spanKind === 'HTTP' && node.parentSpanId === '1234567890abcdef');
    }, { timeout: 60000 }).toBe(true);
    const nodes = flatten(trace.spanTree);
    const ids = new Set(nodes.map(node => node.spanId));
    expect(nodes.filter(node => node.spanKind === 'HTTP' && !ids.has(node.parentSpanId))).toHaveLength(1);
    expect(trace.systemKey).toBe(systemKey);
    spanIds.push(...nodes.map(node => node.spanId));
  }
  expect(new Set(spanIds).size).toBe(spanIds.length);
  return { events, replay };
}
async function stream(agent, sid, trace) {
  const controller = new AbortController();
  const events = [];
  const response = await fetch(`${base()}/a2a/agents/${agent}`, {
    method: 'POST', headers: headers(trace), signal: controller.signal,
    body: JSON.stringify({ jsonrpc: '2.0', id: randomUUID(), method: 'SendStreamingMessage', params: {
      message: { role: 'ROLE_USER', messageId: randomUUID(), contextId: sid,
        parts: [{ kind: 'text', text: 'Return NATIVE_UI_OK. No tools or transactions.' }] },
    } }),
  });
  expect(response.status).toBe(200);
  const done = (async () => {
    const reader = response.body.getReader();
    const decoder = new TextDecoder(); let buffer = '';
    for (;;) {
      const next = await reader.read(); if (next.done) break;
      buffer += decoder.decode(next.value, { stream: true }); buffer = buffer.replace(/\r\n/g, '\n');
      let boundary;
      while ((boundary = buffer.indexOf('\n\n')) >= 0) {
        const frame = buffer.slice(0, boundary); buffer = buffer.slice(boundary + 2);
        for (const line of frame.split('\n')) if (line.startsWith('data:')) events.push(JSON.parse(line.slice(5).trim()));
      }
    }
  })();
  done.catch(() => {});
  return { done, events, close: () => controller.abort(), taskId: () => {
    const value = events.map(event => event.result?.statusUpdate ?? event.result?.task ?? event.result)
      .find(result => result?.taskId || result?.id);
    return value?.taskId ?? value?.id;
  } };
}
async function rpc(request, agent, method, id) {
  const response = await request.post(`${base()}/a2a/agents/${agent}`, {
    data: { jsonrpc: '2.0', id: randomUUID(), method, params: { id } }, timeout: 15000,
  });
  expect(response.status()).toBe(200);
  return response.json();
}

test('JAVA-HOSTED-HTTP: two native hosted instances share sid but keep independent non-stream/SSE traces and replay', async ({ request, page }) => {
  test.setTimeout(180000);
  const sid = `java-${randomUUID()}`; const traces = [traceId(), traceId()];
  try {
    await request.get(`${control()}/arm`);
    const pending = ['agent-a', 'agent-b'].map((agent, index) => request.post(`${base()}/v1/query`, {
      headers: headers(traces[index]), data: { agent_id: agent, conversation_id: sid,
        message: 'Return NATIVE_UI_OK. No tools or transactions.', stream: index === 1 }, timeout: 90000,
    }));
    await expect.poll(() => modelCount(request), { timeout: 30000 }).toBe(2);
    await request.get(`${control()}/release`);
    const responses = await Promise.all(pending);
    for (const response of responses) {
      expect(response.status()).toBe(200);
      expect(await response.text()).toContain('NATIVE_UI_OK');
    }
    await verifyPlatform(request, sid, traces, ['COMPLETED', 'COMPLETED']);
    await page.goto(absoluteAppUrl(`/session?sessionId=${sid}&systemKey=${systemKey}&producer=${producer}`), { waitUntil: 'domcontentloaded' });
    await expect(page.getByRole('dialog', { name: '会话回放', exact: true })).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('hosted-http-replay.png') });
  } finally { await request.get(`${control()}/release`); }
});

test('JAVA-HOSTED-SAME-INSTANCE: same agent and sid keep concurrent HTTP/SSE traces and replay independent', async ({ request, page }) => {
  test.setTimeout(180000);
  const sid = `java-${randomUUID()}`; const traces = [traceId(), traceId()];
  try {
    await request.get(`${control()}/arm`);
    const pending = traces.map((trace, index) => request.post(`${base()}/v1/query`, {
      headers: headers(trace), data: { agent_id: 'agent-a', conversation_id: sid,
        message: 'Return NATIVE_UI_OK. No tools or transactions.', stream: index === 1 }, timeout: 90000,
    }));
    // The deterministic model holds each request until both have crossed the
    // actual HTTP/model boundary; serial execution cannot satisfy this gate.
    await expect.poll(() => modelCount(request), { timeout: 30000 }).toBe(2);
    await request.get(`${control()}/release`);
    const responses = await Promise.all(pending);
    for (const response of responses) {
      expect(response.status()).toBe(200);
      expect(await response.text()).toContain('NATIVE_UI_OK');
    }
    await verifyPlatform(request, sid, traces, ['COMPLETED', 'COMPLETED']);
    await page.goto(absoluteAppUrl(`/session?sessionId=${sid}&systemKey=${systemKey}&producer=${producer}`), { waitUntil: 'domcontentloaded' });
    await expect(page.getByRole('dialog', { name: '会话回放', exact: true })).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('hosted-same-instance-replay.png') });
  } finally { await request.get(`${control()}/release`); }
});

test('JAVA-HOSTED-CANCEL: native hosted A canceled while same-sid B completes with closed owned parent chains', async ({ request, page }) => {
  test.setTimeout(180000);
  const sid = `java-${randomUUID()}`; const traces = [traceId(), traceId()]; const streams = [];
  try {
    await request.get(`${control()}/arm`);
    const a = await stream('agent-a', sid, traces[0]); streams.push(a);
    const b = await stream('agent-b', sid, traces[1]); streams.push(b);
    await expect.poll(a.taskId, { timeout: 15000 }).toBeTruthy();
    await expect.poll(b.taskId, { timeout: 15000 }).toBeTruthy();
    await expect.poll(() => modelCount(request), { timeout: 30000 }).toBe(2);
    expect(state((await rpc(request, 'agent-a', 'GetTask', a.taskId())).result?.status?.state)).toBe('working');
    expect(state((await rpc(request, 'agent-b', 'GetTask', b.taskId())).result?.status?.state)).toBe('working');
    expect(state((await rpc(request, 'agent-a', 'CancelTask', a.taskId())).result?.status?.state)).toBe('canceled');
    expect(state((await rpc(request, 'agent-b', 'GetTask', b.taskId())).result?.status?.state)).toBe('working');
    await request.get(`${control()}/release`);
    await Promise.all([a.done, b.done]);
    expect(state((await rpc(request, 'agent-b', 'GetTask', b.taskId())).result?.status?.state)).toBe('completed');
    save('hosted-native-tasks.json', { a: a.events, b: b.events });
    const { events } = await verifyPlatform(request, sid, traces, ['CANCELLED', 'COMPLETED']);
    // Ext deliberately gives each user input a turn identity: clarification can
    // reuse one native Task over multiple inputs. Correlate by the exact request
    // Trace supplied above, not by assuming turn_id equals native taskId.
    expect(events.find(event => event.trace_id === traces[0])).toMatchObject({ status: 'CANCELLED',
      turn_id: expect.stringMatching(/^turn_[a-f0-9-]+$/) });
    expect(events.find(event => event.trace_id === traces[1])).toMatchObject({ status: 'COMPLETED',
      turn_id: expect.stringMatching(/^turn_[a-f0-9-]+$/) });
    save('hosted-task-turn-reconciliation.json', [
      { taskId: a.taskId(), traceId: traces[0], turnId: events.find(event => event.trace_id === traces[0]).turn_id, status: 'CANCELLED' },
      { taskId: b.taskId(), traceId: traces[1], turnId: events.find(event => event.trace_id === traces[1]).turn_id, status: 'COMPLETED' },
    ]);
    await page.goto(absoluteAppUrl(`/session?sessionId=${sid}&systemKey=${systemKey}&producer=${producer}`), { waitUntil: 'domcontentloaded' });
    await expect(page.getByRole('dialog', { name: '会话回放', exact: true })).toBeVisible();
    await expect(page.getByRole('dialog').getByText('已取消', { exact: true }).first()).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('hosted-cancel-replay.png') });
  } finally {
    await request.get(`${control()}/release`);
    for (const item of streams) item.close();
  }
});
