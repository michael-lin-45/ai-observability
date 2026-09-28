import { randomUUID } from 'node:crypto';
import { test, expect, absoluteAppUrl, appPath, assertNoHorizontalOverflow, createE2EUser, createE2ERole, loginAs, openAdminPage, patchJson, postJson, putJson, seedReplaySession } from './auth.setup.mjs';

test.describe.configure({ mode: 'serial' });

test('AUTH-E2E-001/002: anonymous deep link is gated, wrong password is generic, valid admin login is usable', async ({ browser }) => {
  const anonymous = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const page = await anonymous.newPage();
  const authEvents = [];
  const uiErrors = [];
  const authPath = (url) => {
    const path = new URL(url).pathname;
    return path.startsWith('/api/v1/auth/') ? path : null;
  };
  page.on('request', (request) => {
    const path = authPath(request.url());
    if (path) authEvents.push({ type: 'request', method: request.method(), path });
  });
  page.on('response', (response) => {
    const path = authPath(response.url());
    if (path) authEvents.push({ type: 'response', method: response.request().method(), path, status: response.status() });
  });
  page.on('pageerror', () => uiErrors.push({ type: 'pageerror' }));
  page.on('console', (message) => {
    if (message.type() === 'error') uiErrors.push({ type: 'console-error' });
  });
  const unauthenticatedApi = await anonymous.request.get('/api/v1/sessions');
  expect(unauthenticatedApi.status()).toBe(401);
  await page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded', timeout: 90000 });
  await expect(page).toHaveURL(new RegExp(`${appPath('/login').replace('/', '\\/')}`));
  await expect(page.getByRole('heading', { name: '登录管理台' })).toBeVisible();
  const username = process.env.OBS_E2E_ADMIN_USERNAME || process.env.OBS_E2E_USERNAME || '';
  const password = process.env.OBS_E2E_ADMIN_PASSWORD || process.env.OBS_E2E_PASSWORD || '';
  expect(username && password, 'E2E credentials are process-only inputs').toBeTruthy();

  await page.getByLabel('用户名').fill(username);
  await page.getByLabel('密码', { exact: true }).fill(`${password}-wrong`);
  await page.getByRole('button', { name: '登录', exact: true }).click();
  await expect(page.getByRole('alert')).toHaveText('用户名或密码错误');
  await loginAs(page, username, password, { bootstrap: true });
  await expect(page.locator('.app-topbar')).toBeVisible({ timeout: 30000 });
  const authResponses = authEvents.filter((event) => event.type === 'response');
  const staleCsrfIndex = authResponses.findIndex((event) =>
    event.method === 'GET' && event.path === '/api/v1/auth/csrf' && event.status === 401);
  expect(staleCsrfIndex, 'the expired HttpOnly session must be rejected on the first CSRF bootstrap').toBeGreaterThanOrEqual(0);
  expect(authResponses[staleCsrfIndex + 1]).toMatchObject({
    method: 'GET', path: '/api/v1/auth/csrf', status: 200,
  });
  expect(authResponses[staleCsrfIndex + 2]).toMatchObject({
    method: 'POST', path: '/api/v1/auth/login', status: 200,
  });
  test.info().annotations.push({
    type: 'AUTH_DIAGNOSTIC',
    description: JSON.stringify({ authEvents, uiErrors }),
  });
  await anonymous.close();
});

test('AUTH-E2E-003/004/010: viewer menu, direct route/API denial, logout and stale-session denial', async ({ browser }) => {
  const adminContext = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const adminPage = await adminContext.newPage();
  await openAdminPage(adminPage);
  const settingsBeforeResponse = await adminContext.request.get('/api/v1/settings');
  expect(settingsBeforeResponse.ok()).toBeTruthy();
  const settingsBefore = (await settingsBeforeResponse.json()).data;
  const viewer = await createE2EUser(adminContext.request, { role: 'VIEWER' });
  expect(viewer.response.ok(), await viewer.response.text()).toBeTruthy();

  const viewerContext = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const viewerPage = await viewerContext.newPage();
  await loginAs(viewerPage, viewer.username, viewer.password);
  await expect(viewerPage.locator('.app-topbar')).toBeVisible();
  await expect(viewerPage.getByText('管理', { exact: true })).toHaveCount(0);
  for (const [path, heading] of [
    ['/dashboard', 'AI 业务可观测总览'],
    ['/session', '会话回放'],
    ['/trace', '链路追踪'],
  ]) {
    await viewerPage.goto(absoluteAppUrl(path), { waitUntil: 'domcontentloaded', timeout: 90000 });
    await expect(viewerPage.getByText(heading, { exact: true }).first()).toBeVisible({ timeout: 30000 });
  }
  await viewerPage.goto(absoluteAppUrl('/settings'), { waitUntil: 'domcontentloaded' });
  await expect(viewerPage.getByRole('heading', { name: '403 无权访问' })).toBeVisible({ timeout: 30000 });
  const denied = await patchJson(viewerContext.request, '/api/v1/settings', { redactUserData: true });
  expect(denied.status()).toBe(403);
  const settingsAfterResponse = await adminContext.request.get('/api/v1/settings');
  expect(settingsAfterResponse.ok()).toBeTruthy();
  expect((await settingsAfterResponse.json()).data).toEqual(settingsBefore);
  await expect(viewerPage.getByRole('button', { name: '退出', exact: true })).toHaveCount(1, { timeout: 5000 });
  await viewerPage.getByRole('button', { name: '退出', exact: true }).click();
  await expect(viewerPage).toHaveURL(new RegExp(`${appPath('/login').replace('/', '\\/')}`));
  await viewerPage.reload();
  await expect(viewerPage.getByRole('heading', { name: '登录管理台' })).toBeVisible();
  await viewerContext.close();
  await adminContext.close();
});

test('AUTH-E2E-005: administrator configures an alert role; ordinary users cannot reach unrelated admin writes', async ({ admin }) => {
  const role = await createE2ERole(admin.request);
  expect(role.response.ok(), await role.response.text()).toBeTruthy();
  const rolePayload = (await role.response.json()).data;
  const customUser = await createE2EUser(admin.request, { role: 'VIEWER', prefix: 'task8-operator' });
  expect(customUser.response.ok(), await customUser.response.text()).toBeTruthy();
  const userPayload = (await customUser.response.json()).data;
  const assignment = await putRoleAssignment(admin.request, userPayload.id, [role.code], userPayload.version);
  expect(assignment.ok(), await assignment.text()).toBeTruthy();

  for (const path of ['/admin/users', '/admin/roles', '/admin/security-audit']) {
    await admin.page.goto(absoluteAppUrl(path), { waitUntil: 'domcontentloaded', timeout: 90000 });
    await expect(admin.page.getByRole('heading', { name: path === '/admin/users' ? '用户管理' : path === '/admin/roles' ? '角色权限' : '安全审计' })).toBeVisible({ timeout: 30000 });
  }

  const viewerContext = await admin.context.browser().newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const viewerPage = await viewerContext.newPage();
  await loginAs(viewerPage, customUser.username, customUser.password);
  await viewerPage.goto(absoluteAppUrl('/alerts'), { waitUntil: 'domcontentloaded' });
  await expect(viewerPage.getByRole('heading', { name: '告警规则' })).toBeVisible({ timeout: 30000 });
  await expect(viewerPage.getByText('告警规则', { exact: true }).first()).toBeVisible();
  const alertRules = await viewerContext.request.get('/api/v1/alerts/rules');
  expect(alertRules.status()).toBe(200);
  const ruleName = `task8-role-${rolePayload.code}`;
  const createRule = await postJson(viewerContext.request, '/api/v1/alerts/rules', {
    ruleName,
    metricId: 'RUN-001',
    severity: 'WARNING',
  });
  expect(createRule.status(), await createRule.text()).toBe(200);
  expect((await createRule.json()).data?.ruleName).toBe(ruleName);
  const unrelatedAdminWrite = await patchJson(viewerContext.request, '/api/v1/settings', { redactUserData: true });
  expect(unrelatedAdminWrite.status()).toBe(403);
  const userAdministration = await viewerContext.request.get('/api/v1/security/users');
  expect(userAdministration.status()).toBe(403);

  await viewerPage.goto(absoluteAppUrl('/admin/roles'), { waitUntil: 'domcontentloaded' });
  await expect(viewerPage.getByRole('heading', { name: '403 无权访问' })).toBeVisible({ timeout: 30000 });
  await viewerContext.close();
});

test('AUTH-E2E-006: disabling a user invalidates the already-open browser session', async ({ admin, browser }) => {
  const created = await createE2EUser(admin.request, { role: 'VIEWER', prefix: 'task8-disable' });
  expect(created.response.ok(), await created.response.text()).toBeTruthy();
  const createdUser = (await created.response.json()).data;
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const page = await context.newPage();
  await loginAs(page, created.username, created.password);
  await expect(page.locator('.app-topbar')).toBeVisible();

  const currentUser = await findAdminUser(admin.request, created.username);
  const disabled = await patchJson(admin.request, `/api/v1/security/users/${currentUser.id}`, {
    enabled: false,
    version: currentUser.version,
  });
  expect(disabled.ok(), await disabled.text()).toBeTruthy();
  expect((await disabled.json()).data?.enabled).toBe(false);
  expect((await context.request.get('/api/v1/auth/me')).status()).toBe(401);
  expect((await context.request.get('/api/v1/sessions')).status()).toBe(401);
  await page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('heading', { name: '登录管理台' })).toBeVisible({ timeout: 30000 });
  await context.close();
});

test('AUTH-E2E-007: administrator reset requires a temporary-password change and invalidates the old session', async ({ admin, browser }) => {
  const created = await createE2EUser(admin.request, { role: 'VIEWER', prefix: 'task8-reset' });
  expect(created.response.ok(), await created.response.text()).toBeTruthy();
  const createdUser = (await created.response.json()).data;
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const page = await context.newPage();
  const firstLogin = await loginAs(page, created.username, created.password);
  await expect(page.locator('.app-topbar')).toBeVisible();

  const currentUser = await findAdminUser(admin.request, created.username);
  const temporaryPassword = randomUUID().replaceAll('-', '').slice(0, 12) + 'Reset!A1';
  const reset = await postJson(admin.request, `/api/v1/security/users/${currentUser.id}/reset-password`, {
    temporaryPassword,
    version: currentUser.version,
  });
  expect(reset.ok(), await reset.text()).toBeTruthy();
  expect((await reset.json()).data?.mustChangePassword).toBe(true);
  expect((await context.request.get('/api/v1/auth/me')).status()).toBe(401);

  await page.goto(absoluteAppUrl('/login'), { waitUntil: 'domcontentloaded' });
  await page.getByLabel('用户名').fill(created.username);
  await page.getByLabel('密码', { exact: true }).fill(firstLogin.password);
  await page.getByRole('button', { name: '登录', exact: true }).click();
  await expect(page.getByRole('alert')).toHaveText('用户名或密码错误');

  const afterReset = await loginAs(page, created.username, temporaryPassword);
  await expect(page.locator('.app-topbar')).toBeVisible({ timeout: 30000 });
  expect(afterReset.password).not.toBe(temporaryPassword);
  await context.close();
});

test('AUTH-E2E-008: five failed logins lock the user until an administrator unlocks it', async ({ admin, browser }) => {
  const created = await createE2EUser(admin.request, { role: 'VIEWER', prefix: 'task8-lock' });
  expect(created.response.ok(), await created.response.text()).toBeTruthy();
  const createdUser = (await created.response.json()).data;
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const page = await context.newPage();
  await page.goto(absoluteAppUrl('/login'), { waitUntil: 'domcontentloaded' });
  for (let attempt = 0; attempt < 5; attempt += 1) {
    await page.getByLabel('用户名').fill(created.username);
    await page.getByLabel('密码', { exact: true }).fill(`${created.password}-wrong-${attempt}`);
    await page.getByRole('button', { name: '登录', exact: true }).click();
    await expect(page.getByRole('alert')).toHaveText('用户名或密码错误');
  }

  const lockedUser = await findAdminUser(admin.request, created.username);
  expect(lockedUser.locked).toBe(true);
  const unlock = await postJson(admin.request, `/api/v1/security/users/${createdUser.id}/unlock`, { version: lockedUser.version });
  expect(unlock.ok(), await unlock.text()).toBeTruthy();
  expect((await unlock.json()).data?.locked).toBe(false);
  const audit = await admin.request.get('/api/v1/security/audit-events?action=USER_UNLOCKED&size=50');
  expect(audit.ok()).toBeTruthy();
  const unlockAudit = (await audit.json()).data?.content || [];
  expect(unlockAudit.some((event) => event.targetType === 'AUTH_USER'
    && event.targetId === String(createdUser.id)
    && event.outcome === 'SUCCESS')).toBe(true);
  await loginAs(page, created.username, created.password);
  await expect(page.locator('.app-topbar')).toBeVisible({ timeout: 30000 });
  await context.close();
});

test('AUTH-E2E-009: changing a role permission revokes the live session and constrains the next login', async ({ admin, browser }) => {
  const role = await createE2ERole(admin.request, ['OBS_DASHBOARD_READ', 'OBS_ALERT_READ', 'OBS_ALERT_WRITE']);
  expect(role.response.ok(), await role.response.text()).toBeTruthy();
  const rolePayload = (await role.response.json()).data;
  const created = await createE2EUser(admin.request, { role: 'VIEWER', prefix: 'task8-revoke' });
  expect(created.response.ok(), await created.response.text()).toBeTruthy();
  const createdUser = (await created.response.json()).data;
  const assignment = await putRoleAssignment(admin.request, createdUser.id, [role.code], createdUser.version);
  expect(assignment.ok(), await assignment.text()).toBeTruthy();

  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const page = await context.newPage();
  const userLogin = await loginAs(page, created.username, created.password);
  await page.goto(absoluteAppUrl('/alerts'), { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('heading', { name: '告警规则' })).toBeVisible({ timeout: 30000 });

  const revoke = await putJson(admin.request, `/api/v1/security/roles/${rolePayload.id}/permissions`, {
    permissionCodes: ['OBS_DASHBOARD_READ'],
    version: rolePayload.version,
  });
  expect(revoke.ok(), await revoke.text()).toBeTruthy();
  expect((await context.request.get('/api/v1/auth/me')).status()).toBe(401);
  await page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('heading', { name: '登录管理台' })).toBeVisible({ timeout: 30000 });
  await loginAs(page, created.username, userLogin.password);
  await expect(page.getByText('AI 业务可观测总览', { exact: true }).first()).toBeVisible({ timeout: 30000 });
  await page.goto(absoluteAppUrl('/alerts'), { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('heading', { name: '403 无权访问' })).toBeVisible({ timeout: 30000 });
  expect((await context.request.get('/api/v1/alerts/rules')).status()).toBe(403);
  await context.close();
});

async function putRoleAssignment(request, id, roleCodes, version) {
  return request.put(`/api/v1/security/users/${encodeURIComponent(id)}/roles`, {
    data: { roleCodes, version },
    headers: { ...(await csrf(request)) },
  });
}

async function csrf(request) {
  const response = await request.get('/api/v1/auth/csrf');
  expect(response.ok()).toBeTruthy();
  const body = await response.json();
  return { [body.data.headerName || 'X-XSRF-TOKEN']: body.data.token };
}

async function findAdminUser(request, username) {
  const response = await request.get(`/api/v1/security/users?username=${encodeURIComponent(username)}&size=100`);
  expect(response.ok(), await response.text()).toBeTruthy();
  const users = (await response.json()).data?.content || [];
  const user = users.find((entry) => entry.username === username);
  expect(user, 'administrator user lookup returns the exact isolated E2E user').toBeTruthy();
  return user;
}

for (const viewport of [
  { width: 1366, height: 768 },
  { width: 1557, height: 900 },
  { width: 1024, height: 768 },
]) {
  test(`AUTH-E2E-012: management pages fit ${viewport.width}x${viewport.height}`, async ({ admin }) => {
    await admin.page.setViewportSize(viewport);
    for (const [path, heading] of [
      ['/admin/users', '用户管理'],
      ['/admin/roles', '角色权限'],
      ['/admin/security-audit', '安全审计'],
    ]) {
      await admin.page.goto(absoluteAppUrl(path), { waitUntil: 'domcontentloaded', timeout: 90000 });
      await expect(admin.page.getByRole('heading', { name: heading })).toBeVisible({ timeout: 30000 });
      await assertNoHorizontalOverflow(admin.page);
    }
    expect(admin.consoleErrors, `${viewport.width}x${viewport.height} console errors`).toEqual([]);
    expect(admin.requestFailures, `${viewport.width}x${viewport.height} failed requests`).toEqual([]);
    expect(admin.httpErrors, `${viewport.width}x${viewport.height} unexpected HTTP errors`).toEqual([]);
  });
}

test('AUTH-E2E-011/013: governed dashboard/session/trace/catalog continuity and session-level CSAT contract', async ({ admin }) => {
  for (const [path, heading] of [
    ['/dashboard', 'AI 业务可观测总览'],
    ['/catalog', '指标全景'],
    ['/session', '会话回放'],
    ['/trace', '链路追踪'],
    ['/metric-dictionary', '指标字典'],
  ]) {
    await admin.page.goto(absoluteAppUrl(path), { waitUntil: 'domcontentloaded', timeout: 90000 });
    await expect(admin.page.getByText(heading, { exact: true }).first()).toBeVisible({ timeout: 30000 });
  }

  const seeded = await seedReplaySession(admin.request);
  if (!seeded?.accepted) {
    // An annotation plus `return` still reports as passed, which would let "0 skipped" stand in for
    // "the CSAT assertions ran". Failing loudly keeps the entry count honest.
    throw new Error('Session-level CSAT could not be seeded (missing isolated ingest token or session row); '
      + 'AUTH-E2E-011/013 must be recorded as BLOCKED, not passed.');
  }

  const observed = [];
  const listener = (request) => {
    const requestUrl = new URL(request.url());
    if (request.method() !== 'POST' || requestUrl.pathname !== '/api/v1/ai/satisfaction') return;
    void request.allHeaders().then((headers) => {
      const body = request.postDataJSON() || {};
      const hasHeader = (name) => Object.entries(headers)
        .some(([key, value]) => key.toLowerCase() === name && Boolean(value));
      observed.push({
        url: requestUrl.pathname,
        method: request.method(),
        hasCookie: hasHeader('cookie'),
        hasCsrf: hasHeader('x-xsrf-token'),
        sessionMatches: body.sessionId === seeded.sessionId,
        rating: body.rating,
        messageIdPresent: Object.prototype.hasOwnProperty.call(body, 'messageId'),
      });
    });
  };
  admin.page.on('request', listener);
  await admin.page.goto(absoluteAppUrl('/session'), { waitUntil: 'domcontentloaded', timeout: 90000 });
  const filter = admin.page.getByPlaceholder('session.id');
  await filter.fill(seeded.sessionId);
  await admin.page.getByRole('button', { name: '查询' }).click();
  const open = admin.page.getByText('查看', { exact: true }).first();
  await expect(open).toBeVisible({ timeout: 30000 });
  await open.click();
  await expect(admin.page.getByRole('dialog', { name: '会话回放' })).toBeVisible({ timeout: 30000 });
  const like = admin.page.getByRole('button', { name: '👍', exact: true });
  await like.click();
  await expect.poll(() => observed.length, { timeout: 30000 }).toBe(1);
  expect(observed).toHaveLength(1);
  expect(observed[0]).toEqual({
    url: '/api/v1/ai/satisfaction',
    method: 'POST',
    hasCookie: true,
    hasCsrf: true,
    sessionMatches: true,
    rating: 'satisfied',
    messageIdPresent: false,
  });
  await admin.page.keyboard.press('Escape');
  expect(await admin.page.getByRole('dialog', { name: '会话回放' }).count()).toBe(0);
  admin.page.off('request', listener);
});

test('AUTH-ING-011/019: public business event and answer feedback use exact routes and reconcile the count receipt', async ({ browser, admin }) => {
  const publicContext = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const suffix = randomUUID().replaceAll('-', '').slice(0, 16);
  const sessionId = `task8-public-${suffix}`;
  const messageId = `task8-answer-${suffix}`;
  const eventId = `task8-answer-presented-${suffix}`;
  const countPath = '/api/v1/business-events/count?event=mbank_answer_presented&from=2020-01-01T00:00:00Z&to=2100-01-01T00:00:00Z';
  const beforeResponse = await admin.request.get(countPath);
  expect(beforeResponse.ok()).toBeTruthy();
  const beforeCount = Number((await beforeResponse.json()).data);

  const eventResponse = await publicContext.request.post('/api/v1/public/business-events', {
    data: {
      event_id: eventId,
      event_type: 'mbank_answer_presented',
      session_id: sessionId,
      turn_id: `task8-turn-${suffix}`,
      answer_id: messageId,
      answer_status: 'completed',
      presentation_version: 1,
      source: 'browser-e2e',
      ts: new Date().toISOString(),
    },
  });
  expect(eventResponse.status()).toBe(202);
  const eventReceipt = await eventResponse.json();
  expect(eventReceipt.code).toBe(0);

  const afterResponse = await admin.request.get(countPath);
  expect(afterResponse.ok()).toBeTruthy();
  const afterCount = Number((await afterResponse.json()).data);
  expect(afterCount - beforeCount).toBe(1);

  const feedbackResponse = await publicContext.request.post('/api/v1/public/answer-feedback', {
    data: {
      session_id: sessionId,
      message_id: messageId,
      rating: 'satisfied',
      reason: 'Task 8 public feedback receipt',
    },
  });
  expect(feedbackResponse.status()).toBe(200);
  const feedbackReceipt = await feedbackResponse.json();
  expect(feedbackReceipt.code).toBe(0);
  expect(feedbackReceipt.data).toMatchObject({ scope: 'ANSWER', messageId });
  await publicContext.close();
});

test('AUTH-E2E-014: basename deep link is safe when the browser is served under /obs', async ({ browser }) => {
  test.skip(!process.env.OBS_E2E_BASE_PATH, 'Run this case with OBS_E2E_BASE_PATH=/obs and an /obs Vite build.');
  const context = await browser.newContext({ baseURL: process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765' });
  const page = await context.newPage();
  await page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded', timeout: 90000 });
  await expect(page).toHaveURL(new RegExp(`${appPath('/login').replace('/', '\\/')}`));
  await expect(page.getByRole('heading', { name: '登录管理台' })).toBeVisible();
  await context.close();
});
