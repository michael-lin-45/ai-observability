import crypto from 'node:crypto';
import { test as base, expect } from '@playwright/test';

/**
 * Runtime-only authentication helpers for Task 8 browser verification.
 *
 * The fixture deliberately does not create a storageState file.  The backend
 * session and CSRF cookies remain in the in-memory BrowserContext only, and
 * all credentials are read from the process environment.  This keeps the
 * browser evidence useful without turning it into a credential artifact.
 */

const configuredUiBase = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
let uiBase = configuredUiBase.replace(/\/+$/, '');
let inferredBasePath = '';
try {
  const parsedUiBase = new URL(configuredUiBase);
  uiBase = parsedUiBase.origin;
  inferredBasePath = parsedUiBase.pathname.replace(/\/+$/, '');
  if (inferredBasePath === '/') inferredBasePath = '';
} catch {
  // Preserve a caller-provided non-URL base for the same explicit diagnostic.
}
const configuredPath = process.env.OBS_E2E_BASE_PATH;
const basePath = configuredPath == null
  ? inferredBasePath
  : configuredPath.replace(/^\/+|\/+$/g, '') ? `/${configuredPath.replace(/^\/+|\/+$/g, '')}` : '';

const initialAdminUsername = process.env.OBS_E2E_ADMIN_USERNAME || process.env.OBS_E2E_USERNAME || '';
let activeAdminPassword = process.env.OBS_E2E_ADMIN_PASSWORD || process.env.OBS_E2E_PASSWORD || '';

function requireAdminCredentials() {
  if (!initialAdminUsername || !activeAdminPassword) {
    throw new Error('Task 8 browser E2E requires OBS_E2E_ADMIN_USERNAME/OBS_E2E_ADMIN_PASSWORD (or OBS_E2E_USERNAME/OBS_E2E_PASSWORD) in the process environment; no credential was persisted.');
  }
  return { username: initialAdminUsername, password: activeAdminPassword };
}

export function appPath(path = '/') {
  const suffix = path.startsWith('/') ? path : `/${path}`;
  return `${basePath}${suffix}` || '/';
}

export function absoluteAppUrl(path = '/') {
  return `${uiBase}${appPath(path)}`;
}

export function randomSecret(prefix = 'E2E') {
  // PasswordPolicy accepts 12-128 characters.  Keep this value in memory and
  // never print it, put it in a URL, or write it to an artifact.
  return `${prefix}-${crypto.randomBytes(18).toString('base64url')}-2026!`;
}

function isOn(pathname, expected) {
  return pathname.replace(/\/+$/, '') === appPath(expected).replace(/\/+$/, '');
}

async function fillLogin(page, username, password) {
  await page.getByLabel('用户名').fill(username);
  await page.getByLabel('密码', { exact: true }).fill(password);
  const response = page.waitForResponse((result) =>
    new URL(result.url()).pathname.endsWith('/api/v1/auth/login') && result.request().method() === 'POST');
  await page.getByRole('button', { name: '登录', exact: true }).click();
  expect((await response).status(), 'login POST must finish successfully before querying auth/me').toBe(200);
}

async function changeForcedPassword(page, oldPassword) {
  const newPassword = randomSecret('Task8Admin');
  await page.getByLabel('当前密码', { exact: true }).fill(oldPassword);
  await page.getByLabel('新密码', { exact: true }).fill(newPassword);
  await page.getByLabel('确认新密码', { exact: true }).fill(newPassword);
  await page.getByRole('button', { name: '修改密码', exact: true }).click();
  await expect(page).toHaveURL(new RegExp(`${appPath('/login').replace('/', '\\/')}`), { timeout: 30000 });
  return newPassword;
}

/** Log in through the real page and handle the one-time bootstrap password. */
export async function loginAs(page, username, password, { bootstrap = false } = {}) {
  let authenticatedPassword = password;
  await page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded', timeout: 90000 });
  await expect(page.getByRole('heading', { name: '登录管理台' })).toBeVisible({ timeout: 30000 });
  await fillLogin(page, username, password);
  // SPA history replacement need not produce another document lifecycle event.
  await expect.poll(() => isOn(new URL(page.url()).pathname, '/login'), {
    timeout: 30000, message: 'successful login must leave the login route',
  }).toBe(false);

  if (isOn(new URL(page.url()).pathname, '/change-password')) {
    const changed = await changeForcedPassword(page, password);
    authenticatedPassword = changed;
    if (bootstrap) activeAdminPassword = changed;
    await fillLogin(page, username, changed);
  }

  await expect(page).not.toHaveURL(new RegExp(`${appPath('/login').replace('/', '\\/')}`), { timeout: 30000 });
  await expect(page.locator('[data-testid="auth-initializing"]')).toHaveCount(0, { timeout: 30000 });
  const me = await page.context().request.get(`${uiBase}/api/v1/auth/me`);
  expect(me.status(), 'login must establish a real authenticated session').toBe(200);
  expect((await me.json()).data?.username).toBe(username);
  return { username, password: bootstrap ? activeAdminPassword : authenticatedPassword };
}

export async function openAdminPage(page) {
  const credentials = requireAdminCredentials();
  return loginAs(page, credentials.username, credentials.password, { bootstrap: true });
}

export async function csrfHeader(request) {
  const response = await request.get('/api/v1/auth/csrf');
  expect(response.ok(), 'CSRF bootstrap must be available to an authenticated browser context').toBeTruthy();
  const body = await response.json();
  const token = body?.data?.token;
  const headerName = body?.data?.headerName || 'X-XSRF-TOKEN';
  if (!token) throw new Error('CSRF response did not contain a token; token was not logged or persisted.');
  return { [headerName]: token };
}

export async function postJson(request, path, data, options = {}) {
  return request.post(path, {
    data,
    headers: { ...(await csrfHeader(request)), ...(options.headers || {}) },
  });
}

export async function patchJson(request, path, data, options = {}) {
  return request.patch(path, {
    data,
    headers: { ...(await csrfHeader(request)), ...(options.headers || {}) },
  });
}

export async function putJson(request, path, data, options = {}) {
  return request.put(path, {
    data,
    headers: { ...(await csrfHeader(request)), ...(options.headers || {}) },
  });
}

export async function createE2EUser(request, { role = 'VIEWER', prefix = 'task8-viewer' } = {}) {
  const username = `${prefix}-${crypto.randomUUID().slice(0, 8)}`;
  const password = randomSecret('Task8User');
  const response = await postJson(request, '/api/v1/security/users', {
    username,
    displayName: `Task 8 ${role}`,
    password,
    roles: [role],
  });
  return { response, username, password };
}

export async function grantSystemScope(request, userId, systemKey) {
  return postJson(request, '/api/v1/admin/system-scope', { userId, systemKey });
}

export async function revokeSystemScope(request, userId, systemKey) {
  return request.delete(
    `/api/v1/admin/system-scope?userId=${encodeURIComponent(userId)}&systemKey=${encodeURIComponent(systemKey)}`,
    { headers: { ...(await csrfHeader(request)) } },
  );
}

export async function createE2ERole(request, permissionCodes = ['OBS_ALERT_READ', 'OBS_ALERT_WRITE']) {
  const code = `TASK8_${crypto.randomUUID().replaceAll('-', '').slice(0, 10).toUpperCase()}`;
  const response = await postJson(request, '/api/v1/security/roles', {
    code,
    name: 'Task 8 E2E role',
    description: 'ephemeral browser verification role',
    permissionCodes,
  });
  return { response, code };
}

/** Seed one short-lived session replay through the real machine-ingest contract. */
export async function seedReplaySession(request) {
  const token = process.env.OBS_E2E_INGEST_TOKEN || '';
  if (!token) return null;
  const suffix = crypto.randomUUID().replaceAll('-', '').slice(0, 16);
  const sessionId = `task8-${suffix}`;
  const traceId = suffix.padEnd(32, '0');
  const graphRunId = `task8-run-${suffix}`;
  const occurredAt = new Date().toISOString();
  const events = [
    ['SESSION_STARTED', 1, 'task8-start'],
    ['TURN_COMPLETED', 2, 'task8-turn'],
    ['SESSION_COMPLETED', 3, 'task8-end'],
  ];
  for (const [eventType, sequence, eventId] of events) {
    const response = await request.post('/api/v1/sessions/events', {
      data: {
        schema_version: '1.0',
        event_id: `${eventId}-${suffix}`,
        event_type: eventType,
        occurred_at: occurredAt,
        producer: 'task8-browser-e2e',
        session_id: sessionId,
        turn_id: `turn-${sequence}`,
        sequence,
        trace_id: traceId,
        graph_run_id: graphRunId,
        resume_of_graph_run_id: null,
        graph_id: 'task8-browser-graph',
        status: eventType.endsWith('STARTED') ? 'RUNNING' : 'COMPLETED',
        payload_ref: null,
        safe_projection: {
          input_summary: 'Task 8 session replay fixture',
          output_summary: 'Task 8 session replay fixture',
          intent: 'AUTH_E2E_013',
          channel: 'browser',
        },
      },
      headers: {
        Authorization: `Bearer ${token}`,
      },
    });
    if (!response.ok()) return { sessionId, traceId, accepted: false, status: response.status() };
  }
  return { sessionId, traceId, accepted: true };
}

export async function assertNoHorizontalOverflow(page) {
  const dimensions = await page.evaluate(() => ({
    clientWidth: document.documentElement.clientWidth,
    scrollWidth: document.documentElement.scrollWidth,
  }));
  expect(dimensions.scrollWidth, `document overflow ${dimensions.scrollWidth} > ${dimensions.clientWidth}`).toBeLessThanOrEqual(dimensions.clientWidth);
  return dimensions;
}

async function createAdminFixture(browser) {
    const context = await browser.newContext({ baseURL: uiBase });
    const page = await context.newPage();
    const consoleErrors = [];
    const requestFailures = [];
    const httpErrors = [];
    page.on('console', (message) => {
      // Chromium emits a generic console error for non-2xx HTTP responses.
      // Keep JavaScript console errors here; track HTTP failures separately
      // below so the expected anonymous /auth/me probe does not look like a
      // frontend runtime error.
      if (message.type() === 'error' && !/^Failed to load resource: the server responded with a status of \d{3}/i.test(message.text())) {
        consoleErrors.push(message.text());
      }
    });
    page.on('pageerror', (error) => consoleErrors.push(error.message));
    page.on('requestfailed', (request) => requestFailures.push(`${request.method()} ${new URL(request.url()).pathname}`));
    page.on('response', (response) => {
      if (response.status() < 400) return;
      const url = new URL(response.url());
      const method = response.request().method();
      const path = url.pathname;
      const expectedAnonymousProbe = method === 'GET'
        && path.endsWith('/api/v1/auth/me')
        && response.status() === 401;
      if (!expectedAnonymousProbe) httpErrors.push({ method, path, status: response.status() });
    });
    await openAdminPage(page);
    return { context, page, request: context.request, consoleErrors, requestFailures, httpErrors };
}

export const test = base.extend({
  authenticatedAdmin: async ({ browser }, use) => {
    const fixture = await createAdminFixture(browser);
    try {
      await use(fixture);
    } finally {
      await fixture.context.close();
    }
  },
  page: async ({ authenticatedAdmin }, use) => {
    await use(authenticatedAdmin.page);
  },
  request: async ({ authenticatedAdmin }, use) => {
    await use(authenticatedAdmin.request);
  },
  admin: async ({ authenticatedAdmin }, use) => {
    await use(authenticatedAdmin);
  },
});

export { expect };
