import fs from 'node:fs';
import { test, expect } from './auth.setup.mjs';

test.skip(process.env.OBS_RESTORED_TRACE_DIAGNOSTIC !== 'true', 'Opt-in restored shared-DB query diagnostic only.');
test('restored shared trace static pagination: measure without changing the acceptance budget', async ({ request }) => {
  test.setTimeout(120000);
  const began = Date.now();
  // 90s is diagnostic only; the revocation acceptance still requires 30s.
  let response;
  try {
    response = await request.get('/api/v1/traces?systemKey=mbank-demo&page=0&size=10', { timeout: 90000 });
  } catch {
    fs.writeFileSync(test.info().outputPath('restored-trace-query-diagnostic.json'), JSON.stringify({
      elapsedMs: Date.now() - began, transport: 'FAILED', originalAcceptanceBudgetMs: 30000,
      historicalBusinessReplayed: false,
    }, null, 2));
    // Playwright's original transport error contains authentication cookies. Do not propagate it.
    throw new Error('Restored Trace diagnostic transport failed; inspect sanitized timing evidence.');
  }
  const body = await response.json();
  fs.writeFileSync(test.info().outputPath('restored-trace-query-diagnostic.json'), JSON.stringify({
    elapsedMs: Date.now() - began, http: response.status(), code: body.code,
    appliedSystems: body.data?.applied_systems, totalElements: body.data?.totalElements,
    rowCount: body.data?.content?.length, originalAcceptanceBudgetMs: 30000,
    historicalBusinessReplayed: false,
  }, null, 2));
  expect(response.status()).toBe(200);
  expect(body.code).toBe(0);
  expect(body.data.applied_systems).toEqual(['mbank-demo']);
});
