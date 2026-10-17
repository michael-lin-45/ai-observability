import fs from 'node:fs';
import { test, expect, absoluteAppUrl, createE2EUser, grantSystemScope, loginAs } from './auth.setup.mjs';

const SYSTEM_KEY = 'deepagent-e2e';
const PRODUCER = 'deepagent-e2e-producer';
const identityManifestPath = () => process.env.DEEPLAT_IDENTITY_MANIFEST;

function readIdentityManifest() {
  const file = identityManifestPath();
  if (!file || !fs.existsSync(file)) {
    throw new Error('DEEPLAT_IDENTITY_MANIFEST must point to the current isolated run identity allowlist.');
  }
  const manifest = JSON.parse(fs.readFileSync(file, 'utf8'));
  if (manifest.schema_version !== 1 || manifest.producer !== PRODUCER || !Array.isArray(manifest.events)) {
    throw new Error('DeepAgent identity manifest schema or producer did not match the isolated run.');
  }
  if (manifest.events.some(event => Object.keys(event).some(key => /payload|projection|authorization|token|raw|json/i.test(key)))) {
    throw new Error('DeepAgent identity manifest contains a field outside the approved identity allowlist.');
  }
  return manifest.events;
}

function flatten(nodes = []) {
  return nodes.flatMap(node => [node, ...flatten(node.children)]);
}

async function detailForEvent(request, event) {
  const traceResponse = await request.get(`/api/v1/traces/${encodeURIComponent(event.trace_id)}`);
  expect(traceResponse.status(), `Trace ${event.trace_id} must be persisted in the isolated platform`).toBe(200);
  const trace = (await traceResponse.json()).data;
  expect(trace.systemKey).toBe(SYSTEM_KEY);
  expect(flatten(trace.spanTree).length).toBeGreaterThan(0);
  expect(trace.graphDefinition).toBeFalsy();
  expect(trace.collectedSpans.length).toBeGreaterThan(0);

  const sessionResponse = await request.get(`/api/v1/sessions/${encodeURIComponent(event.session_id)}`, {
    params: { systemKey: SYSTEM_KEY, producer: PRODUCER },
  });
  expect(sessionResponse.status()).toBe(200);
  const replay = (await sessionResponse.json()).data;
  expect(replay.systemKey).toBe(SYSTEM_KEY);
  expect(replay.producer).toBe(PRODUCER);
  expect(replay.sessionId).toBe(event.session_id);
  expect(replay.turns.some(turn => turn.turnId === event.turn_id
    && turn.traceId === event.trace_id
    && turn.status === event.status.toLowerCase())).toBeTruthy();
  return { trace, replay };
}

test('DEE-PLAT-03..08: persisted Trace/Replay, real UI, source-waiting graph, and system ACL', async ({ request, page, browser }) => {
  test.setTimeout(180000);
  const events = readIdentityManifest();
  expect(events).toHaveLength(2);
  expect(new Set(events.map(event => event.event_id)).size).toBe(2);
  expect(new Set(events.map(event => event.session_id)).size).toBe(2);
  expect(events.every(event => event.producer === PRODUCER
    && event.event_type === 'TURN_COMPLETED'
    && event.status === 'COMPLETED'
    && /^[0-9a-f]{32}$/.test(event.trace_id))).toBeTruthy();

  const details = [];
  for (const event of events) details.push(await detailForEvent(request, event));

  const first = events[0];
  await page.goto(absoluteAppUrl(`/trace#trace=${first.trace_id}&view=graph`), { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(first.trace_id, { timeout: 30000 });
  await expect(page.getByTestId('tvd-business-graph-status')).toContainText('WAITING_SOURCE');
  await expect(page.getByTestId('tvd-collected-title')).toHaveText('已采集调用');
  await page.screenshot({ path: test.info().outputPath('deepagent-trace-no-definition.png') });

  await page.goto(absoluteAppUrl(`/session?sessionId=${encodeURIComponent(first.session_id)}&systemKey=${SYSTEM_KEY}&producer=${PRODUCER}`), {
    waitUntil: 'domcontentloaded',
  });
  const replayDialog = page.getByRole('dialog', { name: '会话回放', exact: true });
  await expect(replayDialog).toBeVisible({ timeout: 30000 });
  await expect(replayDialog.getByText(first.session_id, { exact: true })).toBeVisible();
  await page.screenshot({ path: test.info().outputPath('deepagent-session-replay.png') });

  const created = await createE2EUser(request, { role: 'VIEWER', prefix: 'deeplat-acl' });
  expect(created.response.ok(), await created.response.text()).toBeTruthy();
  const user = (await created.response.json()).data;
  let viewerPassword = created.password;
  const viewerContext = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL });
  try {
    const viewerPage = await viewerContext.newPage();
    const viewerLogin = await loginAs(viewerPage, created.username, viewerPassword);
    viewerPassword = viewerLogin.password;
    const hiddenTrace = await viewerContext.request.get(`/api/v1/traces/${encodeURIComponent(first.trace_id)}`);
    const hiddenSession = await viewerContext.request.get(`/api/v1/sessions/${encodeURIComponent(first.session_id)}`, {
      params: { systemKey: SYSTEM_KEY, producer: PRODUCER },
    });
    expect([403, 404]).toContain(hiddenTrace.status());
    expect([403, 404]).toContain(hiddenSession.status());
    expect(await hiddenTrace.text()).not.toContain(first.trace_id);
    expect(await hiddenSession.text()).not.toContain(first.session_id);

    const grant = await grantSystemScope(request, user.id, SYSTEM_KEY);
    expect(grant.ok(), await grant.text()).toBeTruthy();
    const scopedContext = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL });
    try {
      const scopedPage = await scopedContext.newPage();
      await loginAs(scopedPage, created.username, viewerPassword);
      expect((await scopedContext.request.get(`/api/v1/traces/${encodeURIComponent(first.trace_id)}`)).status()).toBe(200);
      expect((await scopedContext.request.get(`/api/v1/sessions/${encodeURIComponent(first.session_id)}`, {
        params: { systemKey: SYSTEM_KEY, producer: PRODUCER },
      })).status()).toBe(200);
    } finally {
      await scopedContext.close();
    }
  } finally {
    await viewerContext.close();
  }

  const anonymous = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL });
  try {
    const anonymousTrace = await anonymous.request.get(`/api/v1/traces/${encodeURIComponent(first.trace_id)}`);
    const anonymousSession = await anonymous.request.get(`/api/v1/sessions/${encodeURIComponent(first.session_id)}`, {
      params: { systemKey: SYSTEM_KEY, producer: PRODUCER },
    });
    expect([401, 403]).toContain(anonymousTrace.status());
    expect([401, 403]).toContain(anonymousSession.status());
    expect(await anonymousTrace.text()).not.toContain(first.trace_id);
    expect(await anonymousSession.text()).not.toContain(first.session_id);
  } finally {
    await anonymous.close();
  }

  const machine = await browser.newContext({
    baseURL: process.env.OBS_UI_BASE_URL,
    extraHTTPHeaders: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}` },
  });
  try {
    const machineRead = await machine.request.get(`/api/v1/traces/${encodeURIComponent(first.trace_id)}`);
    expect([401, 403]).toContain(machineRead.status());
    expect(await machineRead.text()).not.toContain(first.trace_id);
  } finally {
    await machine.close();
  }

  const safeEvidence = events.map(event => ({
    event_id: event.event_id, session_id: event.session_id, turn_id: event.turn_id,
    sequence: event.sequence, trace_id: event.trace_id, event_type: event.event_type, status: event.status,
    span_count: flatten(details.find(item => item.trace.traceId === event.trace_id)?.trace.spanTree).length,
  }));
  fs.writeFileSync(test.info().outputPath('deepagent-safe-evidence.json'), JSON.stringify(safeEvidence, null, 2));
});
