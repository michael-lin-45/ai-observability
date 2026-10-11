import fs from 'node:fs';
import { createHash } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

const systemKey = 'java-jiuwen';
const producer = 'java-jiuwen-e2e';
const hash = value => createHash('sha256').update(value).digest('hex');
function source(sid) {
  const code = "import sqlite3,json,sys; c=sqlite3.connect(sys.argv[1]); c.row_factory=sqlite3.Row; print(json.dumps([dict(r) for r in c.execute('SELECT * FROM session_event_outbox WHERE session_id=? ORDER BY sequence_no',(sys.argv[2],))]))";
  return JSON.parse(execFileSync(process.env.JIUWEN_NATIVE_PYTHON,
    ['-c', code, process.env.JIUWEN_JAVA_OUTBOX, sid], { encoding: 'utf8' }));
}
function facts(sid) {
  expect(sid).toMatch(/^java-ui-[a-f0-9]+$/);
  const output = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql',
    `SELECT event_id,event_type,turn_id,sequence_no,trace_id,system_key,producer,session_id FROM session_fact_events `
      + `WHERE producer='${producer}' AND session_id='${sid}' ORDER BY sequence_no`, '-list'], { encoding: 'utf8' });
  expect(output).not.toMatch(/^Error:/m);
  return parseH2List(output);
}
async function receipts(request, id) {
  const response = await request.get(`${process.env.JIUWEN_JAVA_ACK_PROXY}/evidence`);
  expect(response.status()).toBe(200);
  const body = await response.json();
  expect(body.holding_terminal_acks).toBe(true);
  return body.requests.filter(row => row.event_id === id);
}
const save = (name, data) => fs.writeFileSync(test.info().outputPath(name), JSON.stringify(data, null, 2));

test(`JAVA-CRASH-${process.env.JIUWEN_JAVA_CRASH_PHASE}: persisted native terminal survives hard process termination and ACK loss`, async ({ request, page }) => {
  test.setTimeout(120000);
  expect(process.env.JIUWEN_JAVA_CRASH_STATE).toBeTruthy();
  const phase = process.env.JIUWEN_JAVA_CRASH_PHASE;
  expect(['before', 'after']).toContain(phase);
  if (phase === 'before') {
    const hold = await request.get(`${process.env.JIUWEN_JAVA_ACK_PROXY}/hold-terminal`);
    expect(hold.status()).toBe(200);
    expect((await hold.json()).holding_terminal_acks).toBe(true);
    // Use the original repository Demo UI, not a direct synthetic SessionEvent.
    await page.goto(process.env.JIUWEN_JAVA_URL, { waitUntil: 'domcontentloaded' });
    const sid = await page.getByLabel('会话号', { exact: true }).inputValue();
    await page.getByLabel('要问的话', { exact: true }).fill('Reply with the local verification phrase. No tools or transactions. crash-reliable');
    await page.getByRole('button', { name: '发送', exact: true }).click();
    await expect(page.locator('#log')).toContainText('NATIVE_UI_OK', { timeout: 30000 });
    await expect.poll(() => source(sid).length, { timeout: 15000 }).toBe(1);
    const row = source(sid)[0];
    const event = JSON.parse(row.event_json);
    expect(event.event_type).toBe('TURN_COMPLETED');
    let before;
    await expect.poll(async () => {
      before = await receipts(request, event.event_id);
      return before.some(receipt => receipt.backend_status === 202 && receipt.source_status === 503);
    }, { timeout: 15000 }).toBe(true);
    expect(['PENDING', 'IN_FLIGHT']).toContain(source(sid)[0].status);
    const stored = facts(sid); expect(stored).toHaveLength(1);
    expect(stored[0]).toMatchObject({ event_id: event.event_id, system_key: systemKey, producer,
      event_type: event.event_type, turn_id: event.turn_id, trace_id: event.trace_id });
    // Drain evidence before the kill. This is durable-terminal crash recovery,
    // explicitly not a claim of arbitrary in-flight telemetry losslessness.
    await expect.poll(async () => {
      const response = await request.get('/api/v1/logs', { params: { systemKey, sessionId: sid, size: 100 } });
      return (await response.json()).data?.totalElements;
    }, { timeout: 15000 }).toBe(2);
    const state = { sid, eventId: event.event_id, turnId: event.turn_id, traceId: event.trace_id,
      sequence: event.sequence, payloadSha256: hash(row.event_json), receiptCount: before.length,
      sourceStatus: source(sid)[0].status, systemKey, producer, persistedTerminalOnly: true,
      sourceOutbox: process.env.JIUWEN_JAVA_OUTBOX, bankReceipt: false };
    fs.writeFileSync(process.env.JIUWEN_JAVA_CRASH_STATE, JSON.stringify(state, null, 2));
    save('java-crash-before.json', { state, receipts: before, facts: stored });
    await page.screenshot({ path: test.info().outputPath('java-crash-native-before.png') });
  } else {
    const state = JSON.parse(fs.readFileSync(process.env.JIUWEN_JAVA_CRASH_STATE, 'utf8'));
    expect(process.env.JIUWEN_JAVA_OUTBOX).toBe(state.sourceOutbox);
    let after;
    await expect.poll(async () => {
      after = await receipts(request, state.eventId);
      return after.length;
    }, { timeout: 45000 }).toBeGreaterThan(state.receiptCount);
    expect(after.slice(state.receiptCount).some(receipt => receipt.backend_status === 200 && receipt.source_status === 503)).toBe(true);
    expect(source(state.sid)).toHaveLength(1);
    expect(['PENDING', 'IN_FLIGHT']).toContain(source(state.sid)[0].status);
    const release = await request.get(`${process.env.JIUWEN_JAVA_ACK_PROXY}/release-terminal`);
    expect((await release.json()).holding_terminal_acks).toBe(false);
    await expect.poll(() => source(state.sid)[0].status, { timeout: 45000 }).toBe('SENT');
    const finalRows = source(state.sid); expect(finalRows).toHaveLength(1);
    expect(hash(finalRows[0].event_json)).toBe(state.payloadSha256);
    const event = JSON.parse(finalRows[0].event_json);
    expect(event.event_id).toBe(state.eventId);
    expect(event.sequence).toBe(state.sequence);
    const stored = facts(state.sid); expect(stored).toHaveLength(1);
    expect(stored[0]).toMatchObject({ event_id: state.eventId, turn_id: state.turnId,
      trace_id: state.traceId, system_key: systemKey, producer, event_type: 'TURN_COMPLETED' });
    const detail = await request.get(`/api/v1/sessions/${state.sid}`, { params: { systemKey, producer } });
    expect(detail.status()).toBe(200);
    const session = (await detail.json()).data;
    expect(session.turns).toHaveLength(1);
    expect(session.turns[0].status).toBe('completed');
    expect(session.turns[0].outputProjection).toBe('NATIVE_UI_OK');
    await page.goto(absoluteAppUrl(`/session?sessionId=${state.sid}&systemKey=${systemKey}&producer=${producer}`),
      { waitUntil: 'domcontentloaded' });
    await expect(page.getByRole('dialog', { name: '会话回放', exact: true }).getByText('NATIVE_UI_OK', { exact: true })).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('java-crash-recovered-replay.png') });
    const response = await request.get(`${process.env.JIUWEN_JAVA_ACK_PROXY}/evidence`);
    const finalReceipts = (await response.json()).requests.filter(row => row.event_id === state.eventId);
    expect(finalReceipts.at(-1)).toMatchObject({ backend_status: 200, source_status: 200 });
    save('java-crash-after.json', { state, receipts: finalReceipts, source: finalRows,
      facts: stored, session, payloadUnchanged: true, sourceCount: 1, factCount: 1, replayTurnCount: 1 });
  }
});
