import { test as base, expect } from '@playwright/test';
import { csrfHeader } from './auth.setup.mjs';

// Existing regression assertions remain unchanged. Only transport/auth setup is
// modernized; a copy of the database is mandatory for dictionary writes.
const ui = process.env.OBS_UI_BASE_URL;
export function requireIsolatedTarget() {
  const target = new URL(ui);
  if (process.env.OBS_E2E_LEGACY_ISOLATED !== 'true'
      || !['127.0.0.1', 'localhost'].includes(target.hostname)
      || ['8765', '9090', ''].includes(target.port)) {
    throw new Error('Legacy write regression requires an explicitly owned isolated loopback stack, never the shared database');
  }
  return target.origin;
}

export function guardedRequests(context, origin) {
  return new Proxy(context, {
    get(target, property) {
      if (['get', 'head', 'fetch', 'post', 'patch', 'put', 'delete'].includes(property)) return async (url, options = {}) => {
        const destination = new URL(url, origin);
        if (destination.origin !== origin) throw new Error('Legacy API request escaped the isolated console origin; nothing sent');
        // Do not send console CSRF/auth material to a business/provider origin.
        const unsafe = ['post', 'patch', 'put', 'delete'].includes(property)
          || (property === 'fetch' && !['GET', 'HEAD', 'OPTIONS'].includes(String(options.method || 'GET').toUpperCase()));
        const sameConsole = unsafe && destination.pathname.startsWith('/api/v1/');
        const headers = sameConsole ? { ...options.headers, ...(await csrfHeader(context)) } : options.headers;
        // Even a same-origin request can redirect outside the owned stack.
        // Keep redirects visible to the test instead of forwarding cookies.
        try { return await target[property](destination.href, { ...options, headers, maxRedirects: 0 }); }
        catch { throw new Error(`Legacy ${String(property).toUpperCase()} transport failed; headers and payload omitted`); }
      };
      const value = Reflect.get(target, property);
      return typeof value === 'function' ? value.bind(target) : value;
    },
  });
}

export async function installLegacyBrowserGuard(page, origin) {
  await page.route('**/*', async (route) => {
    const request = route.request();
    const destination = new URL(request.url());
    if (destination.origin === origin) return route.fallback();
    // The existing mobile Vite proxy targets the shared platform. Rewrite
    // public tracking to the owned copy without manufacturing an acceptance.
    const trackingPath = destination.pathname.replace(/^\/obs-api/, '');
    if (trackingPath === '/api/v1/public/business-events'
        || trackingPath === '/api/v1/public/answer-feedback') {
      const response = await route.fetch({ url: origin + trackingPath + destination.search, maxRedirects: 0 });
      return route.fulfill({ response });
    }
    // Later scenario-specific page.route handlers may satisfy UI fixtures.
    // Anything falling through must not contact a real business backend.
    if (destination.pathname.startsWith('/api/') || destination.pathname.startsWith('/obs-api/')) {
      return route.abort('blockedbyclient');
    }
    return route.fallback();
  });
}

export const test = base.extend({
  legacyAdminRequest: [async ({ playwright }, use) => {
    const origin = requireIsolatedTarget();
    const username = process.env.OBS_E2E_ADMIN_USERNAME;
    const password = process.env.OBS_E2E_ADMIN_PASSWORD;
    if (!username || !password) throw new Error('Legacy regression requires credentials in memory; none printed');
    const context = await playwright.request.newContext({ baseURL: origin });
    const request = guardedRequests(context, origin);
    try {
      const response = await request.post('/api/v1/auth/login', { form: { username, password } });
      expect(response.status(), 'isolated API login must succeed').toBe(200);
      const me = await context.get('/api/v1/auth/me');
      expect(me.status()).toBe(200);
      expect((await me.json()).data.username).toBe(username);
      await use(request);
    } finally {
      try { await request.post('/api/v1/auth/logout'); } catch { /* no secret-bearing teardown diagnostic */ }
      await context.dispose();
    }
  }, { scope: 'worker' }],
  storageState: async ({ legacyAdminRequest }, use) => {
    // No path supplied: cookies exist only in memory, never as storageState.json.
    await use(await legacyAdminRequest.storageState());
  },
  request: async ({ legacyAdminRequest }, use) => { await use(legacyAdminRequest); },
  page: async ({ page }, use, testInfo) => {
    const origin = requireIsolatedTarget();
    // Console performance cases must retain their original HTTP-cache mode.
    // Only the two mobile-page suites can reach the separate Vite proxy.
    if (/[\\/](e2e-mobile-ui-full|e2e-search-card-funnel)\.spec\.mjs$/.test(testInfo.file)) {
      await installLegacyBrowserGuard(page, origin);
    }
    await use(page);
  },
});

export { expect };
export { postJson, patchJson, putJson, absoluteAppUrl } from './auth.setup.mjs';
