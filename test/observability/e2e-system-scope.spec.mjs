import { randomBytes } from 'node:crypto';
import fs from 'node:fs';
import {
  test, expect, absoluteAppUrl, appPath, createE2EUser, createE2ERole, grantSystemScope,
  loginAs, openAdminPage, postJson, putJson, revokeSystemScope, csrfHeader,
} from './auth.setup.mjs';

/**
 * B1-L8/L9/L10 的真实 HTTP 与浏览器子检查。不改产品代码。
 * 前置：已登记 scope-a/scope-b 与 producer-p/q/r，并设置 OBS_E2E_INGEST_TOKEN。
 * 需要新写入/竞争的场景使用独立 ID；可在保留历史的手工库重复执行，不删除旧事实。
 * 运行入口：scripts/observability/run-b1-task6.ps1
 */

const SYSTEM_A = 'scope-a';
const SYSTEM_B = 'scope-b';
const PRODUCER_P = 'producer-p';
const PRODUCER_Q = 'producer-q';
const PRODUCER_R = 'producer-r';
const SHARED_SID = 'b1-shared-sid';

test('B1-L8-01: me returns the granted set, omits unregistered keys, and changes revision', async ({ browser }) => {
  const admin = await openFreshAdmin(browser);
  const catalog = await readableKeys(admin.request);
  expect(catalog, 'run scripts/observability/run-b1-task6.ps1 so scope-a and scope-b exist').toEqual(
    expect.arrayContaining([SYSTEM_A, SYSTEM_B, 'mbank-demo']),
  );
  expect(catalog).not.toContain('scope-u');

  const single = await provisionViewer(admin.request, 'l8-single', [SYSTEM_A]);
  const singleMe = await loginApi(browser, single);
  expect(singleMe.readableSystemKeys).toEqual([SYSTEM_A]);
  expect(singleMe.readableSystemKeys).not.toContain('scope-u');
  const revisionBefore = singleMe.systemScopeRevision;

  const none = await provisionViewer(admin.request, 'l8-none', []);
  const noneMe = await loginApi(browser, none);
  expect(noneMe.readableSystemKeys).toEqual([]);

  const widened = await grantSystemScope(admin.request, single.user.id, SYSTEM_B);
  expect(widened.ok(), await widened.text()).toBeTruthy();
  const after = await loginApi(browser, single);
  expect(after.readableSystemKeys).toEqual([SYSTEM_A, SYSTEM_B]);
  expect(after.systemScopeRevision).not.toBe(revisionBefore);

  const superMe = await (await admin.request.get('/api/v1/auth/me')).json();
  expect(superMe.data.roles).toContain('SUPER_ADMIN');
  expect(superMe.data.readableSystemKeys).toEqual([...catalog].sort());
  await admin.context.close();
});

test('B1-L8-02: batch narrows to the selected system and refuses an ungranted key', async ({ browser }) => {
  const admin = await openFreshAdmin(browser);
  const single = await provisionViewer(admin.request, 'l8-batch-single', [SYSTEM_A]);
  const dual = await provisionViewer(admin.request, 'l8-batch-dual', [SYSTEM_A, SYSTEM_B]);
  const none = await provisionViewer(admin.request, 'l8-batch-none', []);
  const singleContext = await contextFor(browser, single);
  const dualContext = await contextFor(browser, dual);
  const noneContext = await contextFor(browser, none);

  const omitted = await metricBatch(singleContext.request, undefined);
  expect(omitted.status).toBe(200);
  expect(omitted.meta.applied_systems).toEqual([SYSTEM_A]);
  expect(JSON.stringify(omitted.body)).not.toContain('999');

  const narrowed = await metricBatch(dualContext.request, SYSTEM_A);
  expect(narrowed.status).toBe(200);
  expect(narrowed.meta.applied_systems).toEqual([SYSTEM_A]);
  expect(JSON.stringify(narrowed.body)).not.toContain(SYSTEM_B);
  expect(JSON.stringify(narrowed.body)).not.toContain('999');

  const foreign = await metricBatch(singleContext.request, SYSTEM_B);
  expect(foreign.status).toBe(403);
  const empty = await metricBatch(noneContext.request, undefined);
  expect(empty.status).toBe(403);
  const audit = await admin.request.get(
    `/api/v1/security/audit-events?actorUsername=${encodeURIComponent(none.username)}&action=ACCESS_DENIED&size=20`,
  );
  expect(audit.ok(), await audit.text()).toBeTruthy();
  const rows = (await audit.json()).data?.content || [];
  expect(rows.some((row) => row.actorUsername === none.username)).toBeTruthy();

  const legacy = await metricBatch(singleContext.request, undefined);
  expect(legacy.body.data).toBeTruthy();
  expect(Array.isArray(legacy.meta.applied_systems)).toBeTruthy();
  await singleContext.close();
  await dualContext.close();
  await noneContext.close();
  await admin.context.close();
});

test('B1-L8-03: six pages send the selected system and keep row attribution', async ({ browser }) => {
  test.setTimeout(180000); // 六页真实冷加载与证据检查，不更改任一数据/权限oracle。
  const admin = await openFreshAdmin(browser);
  await ingestIdentitySet();
  const dual = await provisionViewer(admin.request, 'l8-pages', [SYSTEM_A, SYSTEM_B]);
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const page = await context.newPage();
  const calls = [];
  page.on('request', (request) => {
    const url = new URL(request.url());
    if (url.pathname.startsWith('/api/v1/') && !url.pathname.startsWith('/api/v1/auth/')) {
      calls.push({ method: request.method(), path: url.pathname, systemKey: url.searchParams.get('systemKey'), body: request.postData() });
    }
  });
  await loginAs(page, dual.username, dual.password);
  await chooseSystem(page, SYSTEM_A);
  const pages = [
    ['/dashboard', 'AI 业务可观测总览', '总览大屏'],
    ['/catalog', '指标全景', '指标全景'],
    ['/session', '会话回放', '会话回放'],
    ['/trace', '链路追踪', '链路追踪'],
    ['/logs', '日志查询', '日志查询'],
  ];
  const me = await (await context.request.get('/api/v1/auth/me')).json();
  if (me.data.featureFlags?.aiInsights === true) pages.push(['/insight', 'AI 洞察', 'AI 洞察']);
  for (const [path, heading, menu] of pages) {
    calls.length = 0;
    // 范围是会话内偏好；实际点击 SPA 菜单，不用整页重载偷偷重建 Provider。
    await scopeMenu(page, menu).click();
    if (path === '/dashboard') await page.getByRole('button', { name: '刷新', exact: true }).click();
    await expect(page.getByText(heading, { exact: true }).first()).toBeVisible({ timeout: 30000 });
    await expect(page.getByText('尚未获系统授权')).toHaveCount(0);
    await page.waitForTimeout(500);
    const scoped = calls.filter((call) => call.systemKey === SYSTEM_A
      || (call.body && call.body.includes(`"systemKey":"${SYSTEM_A}"`)));
    expect(scoped.length, `${path} did not narrow to ${SYSTEM_A}: ${JSON.stringify(calls)}`).toBeGreaterThan(0);
    expect(JSON.stringify(calls)).not.toContain(SYSTEM_B);
  }
  await scopeMenu(page, '会话回放').click();
  // Repeated acceptance retains history: the shared fixture may legitimately
  // move off page 1. Use the real query controls instead of deleting old rows.
  await page.getByRole('textbox', { name: 'session.id', exact: true }).fill(SHARED_SID);
  await page.getByRole('button', { name: '查询', exact: true }).click();
  await expect(page.getByText(SHARED_SID).first()).toBeVisible({ timeout: 30000 });
  await expect(page.getByText('999')).toHaveCount(0);
  await expect(page.getByText(PRODUCER_P).first()).toBeVisible();
  await test.info().attach('l8-pages.png', { body: await page.screenshot(), contentType: 'image/png' });
  await context.close();
  await admin.context.close();
});

test('B1-L8-04: a late response from system A does not paint after the operator switches to B', async ({ browser }) => {
  const admin = await openFreshAdmin(browser);
  await ingestIdentitySet();
  const dual = await provisionViewer(admin.request, 'l8-race', [SYSTEM_A, SYSTEM_B]);
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const page = await context.newPage();
  let releaseLate;
  let lateRequestSeen = false;
  const lateGate = new Promise((resolve) => { releaseLate = resolve; });
  await page.route('**/api/v1/sessions?**', async (route) => {
    const url = new URL(route.request().url());
    if (url.searchParams.get('systemKey') === SYSTEM_A) {
      lateRequestSeen = true;
      await lateGate;
    }
    await route.continue();
  });
  await loginAs(page, dual.username, dual.password);
  await chooseSystem(page, SYSTEM_A);
  await scopeMenu(page, '会话回放').click();
  await expect.poll(() => lateRequestSeen).toBe(true);
  await chooseSystem(page, SYSTEM_B);
  releaseLate();
  await expect(page.getByText('999').first()).toBeVisible({ timeout: 30000 });
  await expect(page.getByText(PRODUCER_P)).toHaveCount(0);
  await context.close();
  await admin.context.close();
});

test('B1-L8-04b: revoking the selected system clears the old selection and stops business queries', async ({ browser }) => {
  const admin = await openFreshAdmin(browser);
  const dual = await provisionViewer(admin.request, 'l8-revoke', [SYSTEM_A, SYSTEM_B]);
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const page = await context.newPage();
  const business = [];
  page.on('request', (request) => {
    const path = new URL(request.url()).pathname;
    if (path.startsWith('/api/v1/') && !path.startsWith('/api/v1/auth/')) business.push(path);
  });
  await loginAs(page, dual.username, dual.password);
  await chooseSystem(page, SYSTEM_A);
  // Finish the route's initial query before measuring revoke/focus behavior.
  // A queued route mount request is not a request from the revoked generation.
  const initialList = page.waitForResponse((response) => {
    const url = new URL(response.url());
    return url.pathname === '/api/v1/sessions'
      && url.searchParams.get('systemKey') === SYSTEM_A && response.status() === 200;
  });
  await scopeMenu(page, '会话回放').click();
  await initialList;
  const revoked = await revokeSystemScope(admin.request, dual.user.id, SYSTEM_A);
  expect(revoked.ok(), await revoked.text()).toBeTruthy();
  business.length = 0;
  // 保留被撤销的选择，触发真实 focus 对账；reload 的默认全集不是本用例。
  await page.evaluate(() => window.dispatchEvent(new Event('focus')));
  await expect(page.getByTestId('system-scope-warning')).toBeVisible({ timeout: 30000 });
  // Hidden dropdown options are not the selected value. Require an empty
  // selection and an explicit reselect placeholder, never an automatic all.
  const selector = page.getByTestId('system-scope-selector');
  await expect(selector.locator('.ant-select-selection-item')).toHaveCount(0);
  await expect(selector.locator('.ant-select-selection-placeholder')).toHaveText('请选择系统');
  await page.getByRole('button', { name: '刷新', exact: true }).click();
  expect(business.filter((path) => path.includes('/sessions') || path.includes('/metrics/query'))).toEqual([]);
  await context.close();
  await admin.context.close();
});

test('B1-L8-05: a response whose applied systems disagree with the selection is not rendered', async ({ browser }) => {
  const admin = await openFreshAdmin(browser);
  const single = await provisionViewer(admin.request, 'l8-mismatch', [SYSTEM_A]);
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const page = await context.newPage();
  await page.route('**/api/v1/metrics/query/batch', async (route) => {
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        code: 0,
        data: { 'RUN-001': { status: 'OK', points: [{ value: 999 }] } },
        meta: { applied_systems: [SYSTEM_B], scope_kind: 'AUTHORIZED_SET' },
      }),
    });
  });
  await loginAs(page, single.username, single.password);
  await page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded' });
  await expect(page.getByText(/查询范围不一致/)).toBeVisible({ timeout: 30000 });
  await expect(page.getByText('999')).toHaveCount(0);
  await context.close();
  await admin.context.close();
});

test('B1-L8-06: shared session ids keep the system and producer triple', async ({ browser }) => {
  const admin = await openFreshAdmin(browser);
  await ingestIdentitySet();
  const dual = await provisionViewer(admin.request, 'l8-link', [SYSTEM_A, SYSTEM_B]);
  const onlyA = await provisionViewer(admin.request, 'l8-link-a', [SYSTEM_A]);
  const dualContext = await contextFor(browser, dual);
  const onlyContext = await contextFor(browser, onlyA);

  const ambiguous = await dualContext.request.get(`/api/v1/sessions/resolve-link?sessionId=${SHARED_SID}`, { maxRedirects: 0 });
  expect(ambiguous.status()).toBe(409);
  const ambiguousBody = await ambiguous.json();
  const labels = (ambiguousBody.data?.candidates || []).map((row) => `${row.systemKey}/${row.producer}`);
  expect(labels.sort()).toEqual([`${SYSTEM_A}/${PRODUCER_P}`, `${SYSTEM_A}/${PRODUCER_Q}`, `${SYSTEM_B}/${PRODUCER_R}`].sort());

  const precise = await dualContext.request.get(
    `/api/v1/sessions/${SHARED_SID}?systemKey=${SYSTEM_A}&producer=${PRODUCER_P}`,
  );
  expect(precise.status()).toBe(200);
  const preciseBody = await precise.json();
  expect(JSON.stringify(preciseBody)).toContain(PRODUCER_P);
  expect(JSON.stringify(preciseBody)).not.toContain('999');

  const missing = await onlyContext.request.get(`/api/v1/sessions/b1-only-b`);
  expect(missing.status()).toBe(404);
  const explicitForeign = await onlyContext.request.get(
    `/api/v1/sessions/${SHARED_SID}?systemKey=${SYSTEM_B}&producer=${PRODUCER_R}`,
  );
  expect(explicitForeign.status()).toBe(404);

  const page = await dualContext.newPage();
  // contextFor已真实登录；新tab共享Session，不再要求它先出现登录页。
  const deepLink = absoluteAppUrl(`/session?sessionId=${SHARED_SID}&systemKey=${SYSTEM_A}&producer=${PRODUCER_P}`);
  await page.goto(deepLink, { waitUntil: 'domcontentloaded' });
  const replay = page.getByRole('dialog', { name: '会话回放', exact: true });
  const assertReplay = async () => {
    await expect(replay).toBeVisible({ timeout: 30000 });
    await expect(replay.getByText(`系统 ${SYSTEM_A}`, { exact: true })).toBeVisible();
    await expect(replay.getByText(`Producer ${PRODUCER_P}`, { exact: true })).toBeVisible();
    await expect(replay.getByText(`Producer ${PRODUCER_Q}`, { exact: true })).toHaveCount(0);
    await expect(replay.getByText('999', { exact: true })).toHaveCount(0);
  };
  await assertReplay();
  await page.reload({ waitUntil: 'domcontentloaded' });
  await assertReplay();
  expect(page.url()).toContain(`systemKey=${SYSTEM_A}`);
  expect(page.url()).toContain(`producer=${PRODUCER_P}`);
  expect(page.url()).toContain(`sessionId=${SHARED_SID}`);
  await page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('dialog', { name: '会话回放', exact: true })).toHaveCount(0);
  await page.goBack({ waitUntil: 'domcontentloaded' });
  await assertReplay();
  await page.goForward({ waitUntil: 'domcontentloaded' });
  await expect(page).toHaveURL(absoluteAppUrl('/dashboard'));
  await page.goBack({ waitUntil: 'domcontentloaded' });
  await assertReplay();
  expect(page.url()).toContain(`producer=${PRODUCER_P}`);
  await dualContext.close();
  await onlyContext.close();
  await admin.context.close();
});

test('OJ-IDENT-05: legacy HTTP 302 and JSON 200 resolve the same authorized triple under obs', async ({ browser }) => {
  const sid = `b1-unique-link-${randomBytes(8).toString('hex')}`;
  expect((await machineIngest(eventBody(PRODUCER_P, sid, `${sid}-turn`, 'TURN_COMPLETED', 2, 10))).status).toBe(202);
  const admin = await openFreshAdmin(browser);
  const own = await provisionViewer(admin.request, 'unique-link', [SYSTEM_A]);
  const foreign = await provisionViewer(admin.request, 'unique-link-foreign', [SYSTEM_B]);
  const ownContext = await contextFor(browser, own);
  const foreignContext = await contextFor(browser, foreign);
  try {
    const redirect = await ownContext.request.get(`/api/v1/sessions/resolve-link?sessionId=${sid}`, { maxRedirects: 0 });
    expect(redirect.status()).toBe(302);
    const location = redirect.headers().location;
    const canonical = new URL(location, process.env.OBS_UI_BASE_URL);
    expect(canonical.origin).toBe(new URL(process.env.OBS_UI_BASE_URL).origin);
    expect(canonical.pathname).toBe(appPath('/session'));
    expect(Object.fromEntries(canonical.searchParams)).toEqual({ systemKey: SYSTEM_A, producer: PRODUCER_P, sessionId: sid });
    const json = await ownContext.request.get(`/api/v1/sessions/${sid}`, { maxRedirects: 0 });
    expect(json.status()).toBe(200);
    expect((await json.json()).data.canonicalUrl).toBe(location);
    for (const path of [`/api/v1/sessions/${sid}`, `/api/v1/sessions/resolve-link?sessionId=${sid}`]) {
      const denied = await foreignContext.request.get(path, { maxRedirects: 0 });
      expect(denied.status()).toBe(404);
      expect((await denied.json()).message).toBe('Session not found');
    }
    expect((await ownContext.request.get(`/api/v1/sessions/${sid}?systemKey=${SYSTEM_A}`)).status()).toBe(400);
    const page = await ownContext.newPage();
    await page.goto(absoluteAppUrl(`/session?sessionId=${sid}`), { waitUntil: 'domcontentloaded' });
    await expect(page.getByRole('dialog', { name: '会话回放', exact: true })).toBeVisible();
    await expect.poll(() => Object.fromEntries(new URL(page.url()).searchParams)).toEqual(
      { systemKey: SYSTEM_A, producer: PRODUCER_P, sessionId: sid });
    fs.writeFileSync(test.info().outputPath('legacy-unique-canonical.json'), JSON.stringify({
      sessionId: sid, systemKey: SYSTEM_A, producer: PRODUCER_P, httpStatus: 302,
      jsonStatus: 200, canonicalUrl: location, deniedStatus: 404, partialIdentityStatus: 400,
      finalUrl: page.url(), replayVisible: true,
    }, null, 2));
    await test.info().attach('legacy-unique-canonical.png', { body: await page.screenshot(), contentType: 'image/png' });
  } finally { await ownContext.close(); await foreignContext.close(); await admin.context.close(); }
});

test('B1-L9-01: the legacy bridge accepts a canonical event and refuses a flat or foreign write', async ({ browser }) => {
  const admin = await openFreshAdmin(browser);
  const diag = await provisionDiagnostics(admin.request, 'l9-bridge', [SYSTEM_A]);
  const context = await contextFor(browser, diag);
  const before = await countSessions(admin.request, SYSTEM_A);
  const acceptedSid = `b1-bridge-ok-${randomBytes(8).toString('hex')}`;
  const accepted = await postJson(context.request, '/api/v1/sessions', canonicalBridge(SYSTEM_A, PRODUCER_P, acceptedSid, 10));
  expect(accepted.status(), await accepted.text()).toBe(202);

  const flat = await postJson(context.request, '/api/v1/sessions', { sessionId: 'flat-should-not-land', systemKey: SYSTEM_A });
  expect(flat.status()).toBe(400);
  expect(await flat.text()).toContain('LEGACY_BRIDGE_IDENTITY_REQUIRED');

  const unregistered = await postJson(context.request, '/api/v1/sessions', canonicalBridge(SYSTEM_A, 'producer-missing', 'b1-bridge-missing', 1));
  expect(unregistered.status()).toBe(400);

  const conflict = await postJson(context.request, '/api/v1/sessions', canonicalBridge(SYSTEM_B, PRODUCER_P, 'b1-bridge-conflict', 1));
  expect(conflict.status()).toBe(409);

  const foreign = await postJson(context.request, '/api/v1/sessions', canonicalBridge(SYSTEM_B, PRODUCER_R, 'b1-bridge-foreign', 999));
  expect(foreign.status()).toBe(403);
  const after = await countSessions(admin.request, SYSTEM_A);
  expect(after).toBe(before + 1);
  const listed = await admin.request.get(`/api/v1/sessions?systemKey=${SYSTEM_A}&sessionId=b1-bridge-foreign&size=20`);
  expect(JSON.stringify(await listed.json())).not.toContain('b1-bridge-foreign');
  await context.close();
  await admin.context.close();
});

test('B1-L9-02: A/P, A/Q and B/R keep their own tokens and a replay is a duplicate', async ({ browser }) => {
  const admin = await openFreshAdmin(browser);
  await ingestIdentitySet();
  const listedA = await admin.request.get(`/api/v1/sessions?systemKey=${SYSTEM_A}&sessionId=${SHARED_SID}&size=20`);
  const rowsA = (await listedA.json()).data.content;
  expect(rowsA.map((row) => row.producer).sort()).toEqual([PRODUCER_P, PRODUCER_Q]);
  expect(rowsA.map((row) => row.tokens)).toEqual([10, 10]);
  const listedB = await admin.request.get(`/api/v1/sessions?systemKey=${SYSTEM_B}&sessionId=${SHARED_SID}&size=20`);
  const rowsB = (await listedB.json()).data.content;
  expect(rowsB).toHaveLength(1);
  expect(rowsB[0].producer).toBe(PRODUCER_R);
  expect(rowsB[0].tokens).toBe(999);

  const replay = await machineIngest(eventBody(PRODUCER_P, SHARED_SID, 'b1-p-turn', 'TURN_COMPLETED', 2, 10));
  expect(replay.status).toBe(200);
  const again = await admin.request.get(`/api/v1/sessions?systemKey=${SYSTEM_A}&sessionId=${SHARED_SID}&size=20`);
  expect((await again.json()).data.content.filter((row) => row.producer === PRODUCER_P)[0].tokens).toBe(10);
  await admin.context.close();
});

test('B1-L9-03: concurrent same event is one duplicate, and a sequence clash is 409', async ({ browser }) => {
  const token = requireIngestToken();
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const runId = randomBytes(8).toString('hex');
  const same = eventBody(PRODUCER_P, `b1-race-same-${runId}`, `b1-race-event-${runId}`, 'TURN_COMPLETED', 2, 10);
  const [first, second] = await Promise.all([
    context.request.post('/api/v1/sessions/events', { data: same, headers: { Authorization: `Bearer ${token}` } }),
    context.request.post('/api/v1/sessions/events', { data: same, headers: { Authorization: `Bearer ${token}` } }),
  ]);
  const statuses = [first.status(), second.status()].sort();
  expect(statuses).toEqual([200, 202]);
  expect([await first.text(), await second.text()].join('')).not.toContain('500');

  const left = eventBody(PRODUCER_P, `b1-race-seq-${runId}`, `b1-race-left-${runId}`, 'TURN_COMPLETED', 2, 10);
  const right = eventBody(PRODUCER_P, `b1-race-seq-${runId}`, `b1-race-right-${runId}`, 'TURN_COMPLETED', 2, 11);
  const [ok, clash] = await Promise.all([
    context.request.post('/api/v1/sessions/events', { data: left, headers: { Authorization: `Bearer ${token}` } }),
    context.request.post('/api/v1/sessions/events', { data: right, headers: { Authorization: `Bearer ${token}` } }),
  ]);
  expect([ok.status(), clash.status()].sort()).toEqual([202, 409]);
  await context.close();
});

test('B1-L9-04: machine and human credentials are not interchangeable, and CSRF still guards the bridge', async ({ browser }) => {
  const admin = await openFreshAdmin(browser);
  const token = requireIngestToken();
  const machine = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const machineOnHuman = await machine.request.post('/api/v1/sessions', {
    data: canonicalBridge(SYSTEM_A, PRODUCER_P, 'b1-machine-on-human', 1),
    // 合法匿名CSRF先通过，才测机器token不能给人类诊断入口认证。
    headers: { ...(await csrfHeader(machine.request)), Authorization: `Bearer ${token}` },
  });
  expect(machineOnHuman.status()).toBe(401);
  const humanOnMachine = await admin.request.post('/api/v1/sessions/events', {
    data: eventBody(PRODUCER_P, 'b1-human-on-machine', 'b1-human-event', 'TURN_COMPLETED', 2, 1),
  });
  expect([401, 403]).toContain(humanOnMachine.status());
  const noCsrf = await admin.request.post('/api/v1/sessions', {
    data: canonicalBridge(SYSTEM_A, PRODUCER_P, 'b1-no-csrf', 1),
  });
  expect(noCsrf.status()).toBe(403);
  await machine.close();
  await admin.context.close();
});

test('B1-L10-04 supplement: a zero-scope VIEWER still reaches the business shell and does not query it', async ({ browser }) => {
  const admin = await openFreshAdmin(browser);
  const none = await provisionViewer(admin.request, 'l10-zero-scope', []);
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const page = await context.newPage();
  const business = [];
  page.on('request', (request) => {
    const path = new URL(request.url()).pathname;
    if (['/api/v1/sessions', '/api/v1/metrics/query/batch', '/api/v1/logs'].some((item) => path.startsWith(item))) {
      business.push(path);
    }
  });
  await loginAs(page, none.username, none.password);
  await page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('heading', { name: '无权访问该页面', exact: true })).toHaveCount(0);
  await expect(page.getByText('尚未获系统授权，无法查询本页数据；请联系管理员开通系统范围。')).toBeVisible({ timeout: 30000 });
  expect(business).toEqual([]);
  const query = await context.request.get('/api/v1/sessions');
  expect(query.status()).toBe(403);
  await context.close();
  await admin.context.close();
});

async function openFreshAdmin(browser) {
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const page = await context.newPage();
  await openAdminPage(page);
  return { context, page, request: context.request };
}

test('B1-L-FEEDBACK: a real replay rating is precise, failure stays retryable, and foreign writes are zero', async ({ browser }) => {
  const admin = await openFreshAdmin(browser);
  await ingestIdentitySet();
  const account = await provisionViewer(admin.request, 'feedback', [SYSTEM_A]);
  const context = await contextFor(browser, account);
  const page = await context.newPage();
  const detail = async (systemKey, producer, sid = SHARED_SID) => {
    const response = await admin.request.get(`/api/v1/sessions/${sid}?systemKey=${systemKey}&producer=${producer}`);
    expect(response.status()).toBe(200);
    return (await response.json()).data;
  };
  const beforeP = await detail(SYSTEM_A, PRODUCER_P);
  const beforeQ = await detail(SYSTEM_A, PRODUCER_Q);
  const beforeB = await detail(SYSTEM_B, PRODUCER_R);
  let failOnce = true;
  await page.route('**/api/v1/ai/satisfaction', async (route) => {
    if (route.request().method() === 'POST' && failOnce) {
      failOnce = false;
      // Fault injection only for the client failure UI; successful retry hits the actual backend.
      await route.fulfill({ status: 500, contentType: 'application/json', body: JSON.stringify({ code: 500, message: 'Injected failure' }) });
    } else await route.continue();
  });
  await page.goto(absoluteAppUrl(`/session?sessionId=${SHARED_SID}&systemKey=${SYSTEM_A}&producer=${PRODUCER_P}`), { waitUntil: 'domcontentloaded' });
  const modal = page.getByRole('dialog', { name: '会话回放', exact: true });
  await expect(modal).toBeVisible();
  await modal.getByRole('button', { name: '👍', exact: true }).click();
  await expect(modal.getByRole('alert')).toContainText('评价提交失败');
  await expect(modal.getByText(/评价已提交/)).toHaveCount(0);
  expect((await detail(SYSTEM_A, PRODUCER_P)).satisfactionRating).toBe(beforeP.satisfactionRating);
  const saved = page.waitForResponse((r) => new URL(r.url()).pathname === '/api/v1/ai/satisfaction' && r.request().method() === 'POST' && r.status() === 200);
  await modal.getByRole('button', { name: '👍', exact: true }).click();
  const response = await saved;
  expect(response.request().postDataJSON()).toMatchObject({ sessionId: SHARED_SID, systemKey: SYSTEM_A, producer: PRODUCER_P });
  await expect(modal.getByText(/评价已提交/)).toBeVisible();
  expect((await detail(SYSTEM_A, PRODUCER_P)).satisfactionRating).toBe('satisfied');
  expect((await detail(SYSTEM_A, PRODUCER_Q)).satisfactionRating).toBe(beforeQ.satisfactionRating);
  expect((await detail(SYSTEM_B, PRODUCER_R)).satisfactionRating).toBe(beforeB.satisfactionRating);
  await test.info().attach('feedback-success.png', { body: await page.screenshot(), contentType: 'image/png' });
  await page.goto(absoluteAppUrl(`/session?sessionId=${SHARED_SID}&systemKey=${SYSTEM_A}&producer=${PRODUCER_Q}`), { waitUntil: 'domcontentloaded' });
  await expect(modal).toBeVisible();
  await expect(modal.getByRole('button', { name: '👍', exact: true })).toBeEnabled();
  for (const payload of [
    { sessionId: 'b1-only-b', rating: 'unsatisfied' },
    { sessionId: 'b1-unknown-feedback', rating: 'unsatisfied' },
    { sessionId: SHARED_SID, systemKey: SYSTEM_B, producer: PRODUCER_R, rating: 'unsatisfied' },
  ]) {
    const denied = await postJson(context.request, '/api/v1/ai/satisfaction', payload);
    expect(denied.status()).toBe(404);
    expect((await denied.json()).message).toBe('Session or answer not found');
  }
  const ambiguous = await postJson(context.request, '/api/v1/ai/satisfaction', { sessionId: SHARED_SID, rating: 'unsatisfied' });
  expect(ambiguous.status()).toBe(409);
  expect(await ambiguous.text()).not.toContain(SYSTEM_B);
  expect((await detail(SYSTEM_B, PRODUCER_R)).satisfactionRating).toBe(beforeB.satisfactionRating);
  const revoked = await revokeSystemScope(admin.request, account.user.id, SYSTEM_A);
  expect(revoked.ok()).toBeTruthy();
  expect((await postJson(context.request, '/api/v1/ai/satisfaction', { sessionId: SHARED_SID, systemKey: SYSTEM_A, producer: PRODUCER_P, rating: 'unsatisfied' })).status()).toBe(404);
  expect((await detail(SYSTEM_A, PRODUCER_P)).satisfactionRating).toBe('satisfied');
  await context.close(); await admin.context.close();
});

for (const [label, route, endpoint] of [
  ['总览大屏', 'dashboard', '/api/v1/metrics/query/batch'],
  ['指标全景', 'catalog', '/api/v1/metrics/query/batch'],
  ['会话回放', 'session', '/api/v1/sessions'],
  ['链路追踪', 'trace', '/api/v1/traces'],
  ['日志查询', 'logs', '/api/v1/logs'],
  ['AI 洞察', 'insight', '/api/v1/ai/insights/v2/overview'],
]) {
  test(`R13-REVOKE: ${label} clears old scope, denies API, and requires explicit reselection`, async ({ browser }) => {
    test.setTimeout(150000);
    const admin = await openFreshAdmin(browser);
    const account = await provisionViewer(admin.request, `matrix-${route}`, [SYSTEM_A, SYSTEM_B]);
    const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL });
    const page = await context.newPage();
    const observations = [];
    const errors = [];
    page.on('pageerror', error => errors.push(error.message));
    try {
      await loginAs(page, account.username, account.password);
      await chooseSystem(page, SYSTEM_A);
      const loaded = page.waitForResponse(response => {
        const url = new URL(response.url());
        return url.pathname === endpoint && (url.searchParams.get('systemKey')
          || response.request().postDataJSON()?.systemKey) === SYSTEM_A && response.status() === 200;
      });
      await scopeMenu(page, label).click();
      const response = await loaded;
      const payload = await response.json();
      const applied = payload.meta?.applied_systems || payload.data?.applied_systems || payload.data?.appliedSystems;
      expect(applied).toEqual([SYSTEM_A]);
      if (route === 'insight') {
        for (const tabLabel of ['智能诊断', '准确率分析', 'Agent 性能', 'Token 用量', '外部调用', '业务转化漏斗', '用户满意度']) {
          const tab = page.getByRole('tab', { name: new RegExp(tabLabel) });
          await tab.click({ position: { x: 10, y: 10 } });
          await expect(tab).toHaveAttribute('aria-selected', 'true');
        }
      }
      expect((await revokeSystemScope(admin.request, account.user.id, SYSTEM_A)).ok()).toBe(true);
      await page.evaluate(() => window.dispatchEvent(new Event('focus')));
      await expect(page.getByTestId('system-scope-warning')).toBeVisible();
      await expect(page.getByTestId('system-scope-selector').locator('.ant-select-selection-item')).toHaveCount(0);
      await expect(page.getByText(PRODUCER_P, { exact: true })).toHaveCount(0);
      await expect(page.getByRole('dialog')).toHaveCount(0);
      // Every collection route must deny explicit revoked scope, even if the
      // current page already purged its data. UI hiding is not authorization.
      for (const path of ['/api/v1/sessions', '/api/v1/traces', '/api/v1/logs', '/api/v1/ai/insights/v2/overview']) {
        const denied = await context.request.get(`${path}?systemKey=${SYSTEM_A}`);
        observations.push({ path, status: denied.status() });
        expect(denied.status(), path).toBe(403);
      }
      expect((await metricBatch(context.request, SYSTEM_A)).status).toBe(403);
      expect((await context.request.get(`/api/v1/sessions/${SHARED_SID}?systemKey=${SYSTEM_A}&producer=${PRODUCER_P}`)).status()).toBe(404);
      if (route === 'insight') {
        const denied = await context.request.get(`/api/v1/ai/insights/v2/tabs/diagnosis?systemKey=${SYSTEM_A}&snapshotId=${payload.data.snapshotId}`);
        expect([403, 404]).toContain(denied.status());
      }
      await page.screenshot({ path: test.info().outputPath(`revoked-${route}.png`), fullPage: true });
      // No implicit switch to all/B. The remaining grant works only after the
      // user actively chooses B, and the actual query echoes that new scope.
      const resumed = page.waitForResponse(response => new URL(response.url()).pathname === endpoint
        && (new URL(response.url()).searchParams.get('systemKey') || response.request().postDataJSON()?.systemKey) === SYSTEM_B);
      await chooseSystem(page, SYSTEM_B);
      const after = await resumed;
      expect(after.status()).toBe(200);
      expect(errors).toEqual([]);
      fs.writeFileSync(test.info().outputPath(`revocation-${route}.json`), JSON.stringify({
        surface: label, appliedBefore: applied, explicitDenials: observations, requiresReselection: true,
        resumedStatus: after.status(), pageErrors: errors,
      }, null, 2));
    } finally { await context.close(); await admin.context.close(); }
  });
}

async function provisionViewer(request, prefix, systemKeys) {
  const created = await createE2EUser(request, { role: 'VIEWER', prefix: `task6-${prefix}` });
  expect(created.response.ok(), await created.response.text()).toBeTruthy();
  const user = (await created.response.json()).data;
  for (const systemKey of systemKeys) {
    const granted = await grantSystemScope(request, user.id, systemKey);
    expect(granted.ok(), await granted.text()).toBeTruthy();
  }
  return { ...created, user };
}

async function provisionDiagnostics(request, prefix, systemKeys) {
  const role = await createE2ERole(request, ['OBS_ADMIN_DIAGNOSTICS', 'OBS_SESSION_READ']);
  expect(role.response.ok(), await role.response.text()).toBeTruthy();
  const created = await provisionViewer(request, prefix, systemKeys);
  const replaced = await putJson(request, `/api/v1/security/users/${created.user.id}/roles`, {
    roleCodes: [role.code],
    version: created.user.version,
  });
  expect(replaced.ok(), await replaced.text()).toBeTruthy();
  created.user = (await replaced.json()).data;
  return created;
}

async function loginApi(browser, account) {
  const context = await contextFor(browser, account);
  const response = await context.request.get('/api/v1/auth/me');
  expect(response.ok(), await response.text()).toBeTruthy();
  const me = (await response.json()).data;
  await context.close();
  return me;
}

async function contextFor(browser, account) {
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const page = await context.newPage();
  const session = await loginAs(page, account.username, account.password);
  account.password = session.password;
  return context;
}

async function readableKeys(request) {
  const response = await request.get('/api/v1/auth/me');
  expect(response.ok(), await response.text()).toBeTruthy();
  return (await response.json()).data.readableSystemKeys;
}

async function metricBatch(request, systemKey) {
  const now = new Date();
  const body = {
    metricIds: ['RUN-001'],
    from: new Date(now.getTime() - 60 * 60 * 1000).toISOString(),
    to: now.toISOString(),
    step: '5m',
  };
  if (systemKey) body.systemKey = systemKey;
  const response = await postJson(request, '/api/v1/metrics/query/batch', body);
  const text = await response.text();
  let parsed = {};
  try { parsed = JSON.parse(text); } catch { parsed = { raw: text }; }
  return { status: response.status(), body: parsed, meta: parsed.meta || {} };
}

function requireIngestToken() {
  const token = process.env.OBS_E2E_INGEST_TOKEN || '';
  expect(token, 'OBS_E2E_INGEST_TOKEN is required and must stay in the process environment').toBeTruthy();
  return token;
}

function eventBody(producer, sessionId, eventId, eventType, sequence, tokens) {
  return {
    schema_version: '1.0',
    event_id: eventId,
    event_type: eventType,
    occurred_at: new Date().toISOString(),
    producer,
    session_id: sessionId,
    turn_id: 'turn-1',
    sequence,
    trace_id: randomBytes(16).toString('hex'),
    graph_run_id: `run-${sessionId}`,
    graph_id: 'b1-task6-graph',
    status: eventType === 'SESSION_STARTED' ? 'RUNNING' : 'COMPLETED',
    safe_projection: {
      input_summary: 'task6 fixture',
      output_summary: 'task6 fixture',
      intent: 'B1_SCOPE',
      channel: 'browser',
      tokens,
    },
  };
}

function canonicalBridge(systemKey, producer, sessionId, tokens) {
  return { systemKey, event: eventBody(producer, sessionId, `${sessionId}-turn`, 'TURN_COMPLETED', 2, tokens) };
}

async function chooseSystem(page, systemKey) {
  await expect(page.getByRole('combobox', { name: '系统范围' })).toBeEnabled();
  // readonly搜索input被已选标签覆盖；点击用户实际可见的selector/option，不force穿透。
  await page.getByTestId('system-scope-selector').locator('.ant-select-selector').click();
  await page.locator('.ant-select-dropdown').getByTitle(systemKey, { exact: true }).click();
}

// Ant 菜单的图标也进入 accessible name；匹配固定标签尾部，不为产品改标签。
function scopeMenu(page, label) { return page.getByRole('menuitem', { name: new RegExp(`${label}$`) }); }

async function machineIngest(event) {
  const token = requireIngestToken();
  const context = await (await import('@playwright/test')).request.newContext({
    baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765',
    extraHTTPHeaders: { Authorization: `Bearer ${token}` },
  });
  const response = await context.post('/api/v1/sessions/events', { data: event });
  const status = response.status();
  const text = await response.text();
  await context.dispose();
  return { status, text };
}

async function ingestIdentitySet() {
  const specs = [
    [PRODUCER_P, SHARED_SID, 'b1-p', 10],
    [PRODUCER_Q, SHARED_SID, 'b1-q', 10],
    [PRODUCER_R, SHARED_SID, 'b1-r', 999],
    [PRODUCER_R, 'b1-only-b', 'b1-only', 999],
  ];
  for (const [producer, sessionId, prefix, tokens] of specs) {
    const turned = await machineIngest(eventBody(producer, sessionId, `${prefix}-turn`, 'TURN_COMPLETED', 2, tokens));
    // 相同 fixture 被多个独立用例复用；幂等 ACK 必须接受，不把 duplicate 当新写入。
    expect([200, 202], turned.text).toContain(turned.status);
  }
}

async function countSessions(request, systemKey) {
  const response = await request.get(`/api/v1/sessions?systemKey=${encodeURIComponent(systemKey)}&size=200`);
  expect(response.ok(), await response.text()).toBeTruthy();
  return (await response.json()).data.totalElements;
}
