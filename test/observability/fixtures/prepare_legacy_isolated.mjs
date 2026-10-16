import fs from 'node:fs';
import { request as playwrightRequest } from '@playwright/test';
import { requireIsolatedTarget, guardedRequests, expect } from '../legacy.auth.setup.mjs';

// This prepares only the owned copy. No database rows, metric values or trace
// fixtures are synthesized to satisfy the original scenario requirements.
const origin = requireIsolatedTarget();
const context = await playwrightRequest.newContext({ baseURL: origin });
const request = guardedRequests(context, origin);
try {
  const username = process.env.OBS_E2E_ADMIN_USERNAME, password = process.env.OBS_E2E_ADMIN_PASSWORD;
  if (!username || !password) throw new Error('Missing in-memory credentials; none printed');
  const login = await request.post('/api/v1/auth/login', { form: { username, password } });
  expect(login.status()).toBe(200);
  const prior = (await (await request.get('/api/v1/settings')).json()).data.aiInsightsEnabled;
  const change = await request.patch('/api/v1/settings', { data: { aiInsightsEnabled: false } });
  expect(change.status()).toBe(200);
  const after = (await (await request.get('/api/v1/settings')).json()).data.aiInsightsEnabled;
  expect(after).toBe(false);
  const at = process.argv.indexOf('--output');
  if (at >= 0) fs.writeFileSync(process.argv[at + 1], JSON.stringify({ isolatedOrigin: origin,
    insightsBefore: prior, insightsAfter: after, sharedDatabaseTouched: false,
    metricValuesSeeded: false, businessTracesSeeded: false }, null, 2), { flag: 'wx' });
  console.log('Isolated preconditions verified; credentials and cookies never written.');
} finally {
  try { await request.post('/api/v1/auth/logout'); } catch { /* omit secret-bearing diagnostics */ }
  await context.dispose();
}
