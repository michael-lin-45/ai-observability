import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { request, chromium } from '@playwright/test';
import * as legacy from './legacy.auth.setup.mjs';
const { guardedRequests } = legacy;

async function server(handler) {
  const instance = http.createServer(handler);
  await new Promise(resolve => instance.listen(0, '127.0.0.1', resolve));
  return { origin: `http://127.0.0.1:${instance.address().port}`, async close() {
    instance.closeAllConnections();
    await new Promise(resolve => instance.close(resolve));
  } };
}

test('legacy console writes carry actual CSRF bootstrap and preserve request body', async () => {
  const received = [];
  const target = await server((req, res) => {
    res.setHeader('Content-Type', 'application/json');
    if (req.url === '/api/v1/auth/csrf') return res.end(JSON.stringify({ data: { token: 'fake-csrf-control', headerName: 'X-XSRF-TOKEN' } }));
    let body = ''; req.on('data', chunk => { body += chunk; });
    req.on('end', () => { received.push({ method: req.method, csrf: req.headers['x-xsrf-token'], body: JSON.parse(body) }); res.end('{}'); });
  });
  const context = await request.newContext({ baseURL: target.origin });
  try {
    const response = await guardedRequests(context, target.origin).patch('/api/v1/settings', { data: { aiInsightsEnabled: false } });
    assert.equal(response.status(), 200);
    assert.deepEqual(received, [{ method: 'PATCH', csrf: 'fake-csrf-control', body: { aiInsightsEnabled: false } }]);
  } finally { await context.dispose(); await target.close(); }
});

for (const method of ['get', 'head', 'fetch', 'post', 'patch', 'put', 'delete']) test(`legacy ${method} refuses a foreign origin before cookie-bearing network I/O`, async () => {
  let hits = 0;
  const foreign = await server((_req, res) => { hits++; res.end('{}'); });
  const consoleOrigin = 'http://127.0.0.1:19465';
  const context = await request.newContext({ baseURL: consoleOrigin, storageState: {
    cookies: [{ name: 'OBSSESSION', value: 'fake-cookie-control', domain: '127.0.0.1', path: '/', expires: -1, httpOnly: true, secure: false, sameSite: 'Lax' }], origins: [],
  } });
  try {
    await assert.rejects(() => guardedRequests(context, consoleOrigin)[method](foreign.origin + '/api/v1/settings'), /escaped the isolated console origin/);
    assert.equal(hits, 0);
  } finally { await context.dispose(); await foreign.close(); }
});

test('legacy requests never follow an origin-escaping redirect', async () => {
  let hits = 0;
  const foreign = await server((_req, res) => { hits++; res.end('{}'); });
  const consoleServer = await server((_req, res) => {
    res.writeHead(302, { Location: foreign.origin + '/api/v1/settings' }); res.end();
  });
  const context = await request.newContext({ baseURL: consoleServer.origin });
  try {
    const response = await guardedRequests(context, consoleServer.origin).get('/redirect', { maxRedirects: 10 });
    assert.equal(response.status(), 302);
    assert.equal(hits, 0);
  } finally { await context.dispose(); await consoleServer.close(); await foreign.close(); }
});

test('legacy browser public events reach only the owned copy with the real status', async () => {
  let foreignHits = 0;
  const received = [];
  const mobile = await server((req, res) => {
    if (req.url === '/') { res.setHeader('Content-Type', 'text/html'); return res.end('<html>local mobile</html>'); }
    foreignHits++; res.end('{}');
  });
  const owned = await server((req, res) => {
    let body = ''; req.on('data', part => { body += part; });
    req.on('end', () => { received.push({ path: req.url, body: JSON.parse(body) }); res.writeHead(403); res.end('{}'); });
  });
  const browser = await chromium.launch();
  try {
    const page = await browser.newPage();
    assert.equal(typeof legacy.installLegacyBrowserGuard, 'function');
    await legacy.installLegacyBrowserGuard(page, owned.origin);
    await page.goto(mobile.origin);
    const status = await page.evaluate(async () => (await fetch('/obs-api/api/v1/public/business-events', {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ eventType: 'test-only-control' }),
    })).status);
    assert.equal(status, 403);
    assert.equal(foreignHits, 0);
    assert.deepEqual(received, [{ path: '/api/v1/public/business-events', body: { eventType: 'test-only-control' } }]);
  } finally { await browser.close(); await owned.close(); await mobile.close(); }
});

test('legacy browser rejects an unmocked foreign business request', async () => {
  let hits = 0;
  const foreign = await server((req, res) => {
    if (req.url === '/') { res.setHeader('Content-Type', 'text/html'); return res.end('<html>local mobile</html>'); }
    hits++; res.end('{}');
  });
  const browser = await chromium.launch();
  try {
    const page = await browser.newPage();
    assert.equal(typeof legacy.installLegacyBrowserGuard, 'function');
    await legacy.installLegacyBrowserGuard(page, 'http://127.0.0.1:19465');
    await page.goto(foreign.origin);
    const result = await page.evaluate(() => fetch('/api/bank/chat', { method: 'POST', body: '{}' }).then(() => 'sent', () => 'blocked'));
    assert.equal(result, 'blocked');
    assert.equal(hits, 0);
  } finally { await browser.close(); await foreign.close(); }
});
