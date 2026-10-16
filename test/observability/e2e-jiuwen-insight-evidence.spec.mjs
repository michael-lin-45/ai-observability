import fs from 'node:fs';
import { randomBytes } from 'node:crypto';
import { request as machineRequest } from '@playwright/test';
import { test, expect, absoluteAppUrl, csrfHeader } from './auth.setup.mjs';

// Explicit platform fixtures, NOT native producer/model or production business evidence.
test('INSIGHT-05 contract: authenticated machine facts → v2 window refs → current UI → canonical replay', async ({ page, request }) => {
  test.setTimeout(150000);
  const sid = 'insight-contract-' + randomBytes(10).toString('hex');
  const at = new Date(Math.floor(Date.now() / 300000) * 300000 - 1000).toISOString();
  expect(process.env.OBS_E2E_INGEST_TOKEN).toBeTruthy();
  const machine = await machineRequest.newContext({ baseURL: process.env.OBS_UI_BASE_URL,
    extraHTTPHeaders: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}` } });
  try {
    for (const [index, type] of ['TURN_COMPLETED', 'CONTEXT_COMMITTED', 'TRAJECTORY_RECORDED'].entries()) {
      const response = await machine.post('/api/v1/sessions/events', { data: {
        schema_version: '1.0', event_id: sid + '-' + index, event_type: type, occurred_at: at,
        producer: 'native-jiuwen-e2e', session_id: sid, turn_id: 'controlled-turn', sequence: index + 1,
        status: 'COMPLETED', safe_projection: { input_summary: 'CONTROLLED_CONTEXT_BODY_ONLY', output_summary: 'CONTROLLED_CONTEXT_RESULT', channel: 'contract' },
      } });
      expect(response.status()).toBe(202);
      expect((await response.json()).data.ingest_status).toBe('ACCEPTED');
    }
  } finally { await machine.dispose(); }
  const refresh = await request.post('/api/v1/ai/insights/v2/refresh?range=24h&systemKey=native-jiuwen', { headers: await csrfHeader(request) });
  expect(refresh.status()).toBe(200);
  const response = await request.get('/api/v1/ai/insights/v2/overview?range=24h&systemKey=native-jiuwen');
  expect(response.status()).toBe(200);
  const body = await response.json();
  expect(body.code).toBe(0);
  expect(Array.isArray(body.data.fact_evidence_refs)).toBe(true);
  const refs = body.data.fact_evidence_refs.filter(ref => ref.sessionId === sid);
  expect(refs).toHaveLength(2);
  expect(new Set(refs.map(ref => ref.refId)).size).toBe(2);
  expect(refs.every(ref => ref.relation === 'WINDOW_CONTEXT' && ref.systemKey === 'native-jiuwen' && ref.producer === 'native-jiuwen-e2e')).toBe(true);
  expect(JSON.stringify(refs)).not.toContain('CONTROLLED_CONTEXT_BODY_ONLY');
  const repeat = await request.get('/api/v1/ai/insights/v2/overview?range=24h&systemKey=native-jiuwen');
  expect((await repeat.json()).data.fact_evidence_refs.filter(ref => ref.sessionId === sid)).toEqual(refs);
  await page.goto(absoluteAppUrl('/insight'), { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('combobox', { name: '系统范围' })).toBeEnabled();
  await page.getByTestId('system-scope-selector').locator('.ant-select-selector').click();
  await page.locator('.ant-select-dropdown').getByTitle('native-jiuwen', { exact: true }).click();
  const row = page.locator(`[data-fact-ref="${refs[0].refId}"]`);
  await expect(row).toBeVisible({ timeout: 90000 });
  await expect(page.getByTestId('governed-fact-evidence')).toContainText('不代表指标异常的因果证据');
  await page.screenshot({ path: test.info().outputPath('fact-window-context.png'), fullPage: true });
  await row.getByRole('link', { name: '查看事实会话' }).click();
  await expect(page).toHaveURL(new RegExp('/session\\?sessionId=' + sid + '&systemKey=native-jiuwen&producer=native-jiuwen-e2e'));
  const modal = page.getByRole('dialog');
  await expect(modal).toContainText('CONTROLLED_CONTEXT_RESULT', { timeout: 30000 });
  fs.writeFileSync(test.info().outputPath('fact-proof.json'), JSON.stringify({
    boundary: 'platform controlled machine fixture; not original Jiuwen source', sid, refs, stableRepeatedRead: true,
    actualMachineIngest: true, actualBackendSnapshot: true, actualCurrentComponent: true, canonicalReplayOpened: true,
    clobCopiedIntoFactRefs: false, causalClaim: false,
  }, null, 2));
});

test('INSIGHT-03/04 presentation contract: governed model supplement remains advisory beside original rule', async ({ page }) => {
  test.setTimeout(120000);
  await page.route('**/api/v1/ai/insights/v2/overview?**', async route => {
    const response = await route.fetch();
    const body = await response.json();
    body.data.topInsights = [{ metricId: 'RUN-004', insightId: 'AIINS-RUN-004-P95', severity: 'HIGH',
      conclusion: 'CONTROLLED_RULE_VERDICT', evidence: [{ value: 8000, unit: 'ms', statistic: 'P95', sampleSize: 40 }],
      explanation: { status: 'MODEL_SUPPLEMENT', reason: 'VALIDATED', conclusion: 'CONTROLLED_MODEL_ADVISORY',
        impact: 'Review only', recommendedAction: 'Inspect only', advisoryOnly: true } }];
    await route.fulfill({ response, json: body });
  });
  await page.goto(absoluteAppUrl('/insight'), { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('governed-current-RUN-004')).toContainText('CONTROLLED_RULE_VERDICT', { timeout: 90000 });
  await expect(page.getByTestId('governed-model-supplement')).toContainText('CONTROLLED_MODEL_ADVISORY');
  await expect(page.getByTestId('governed-model-supplement')).toContainText('仅供复核，不自动执行');
  await page.screenshot({ path: test.info().outputPath('model-advisory-controlled.png'), fullPage: true });
  fs.writeFileSync(test.info().outputPath('presentation-proof.json'), JSON.stringify({
    boundary: 'controlled overview response for real UI presentation only; provider path tested separately through isolated HTTP',
    originalRuleVisible: true, supplementVisible: true, advisoryOnly: true, productionModelAcceptance: false,
  }, null, 2));
});
