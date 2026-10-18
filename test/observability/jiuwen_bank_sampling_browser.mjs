// Read-only console verification for a real sampled-out, three-turn native bank session.
// Does not create fixtures or submit feedback; authentication stays in memory.
import assert from 'node:assert/strict';
import { readFileSync, mkdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { chromium, expect } from '@playwright/test';

const out = resolve(process.argv[2]);
const proof = JSON.parse(readFileSync(resolve(process.argv[3]), 'utf8'));
assert.equal(proof.pass, true); assert.equal(proof.replayTurns, 3); assert.equal(proof.traceCount, 0);
assert.ok(proof.totalDurationMs > 0); assert.equal(proof.tokenSource, 'WAITING_SOURCE');
const base = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const account = readFileSync(resolve('tmp/test/jiuwen-manual-durable/accounts.local.txt'), 'utf8')
  .split(/\r?\n/).map(line => line.trim().split(/\s{2,}|\t/))
  .find(row => row[0] === 'jiuwen-admin' && row[1] === 'SUPER_ADMIN');
assert.ok(account?.[2]);
mkdirSync(out, { recursive: true });
const browser = await chromium.launch({ headless: true });
const result = { pass: false, sessionId: proof.sessionId, readOnly: true };
try {
  const page = await browser.newPage({ viewport: { width: 1400, height: 1000 } });
  page.setDefaultTimeout(30000);
  await page.goto(base + '/dashboard', { waitUntil: 'domcontentloaded' });
  await page.getByLabel('用户名').fill('jiuwen-admin');
  await page.getByLabel('密码', { exact: true }).fill(account[2]);
  const login = page.waitForResponse(response => response.url().endsWith('/api/v1/auth/login') && response.request().method() === 'POST');
  await page.getByRole('button', { name: '登录', exact: true }).click();
  assert.equal((await login).status(), 200);
  await expect(page).not.toHaveURL(/\/login/);
  const query = new URLSearchParams({ sessionId: proof.sessionId, systemKey: 'mobile-bank-jiuwen-java', producer: 'mobile-bank-jiuwen-java-e2e' });
  await page.goto(base + '/session?' + query, { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('session-identity')).toContainText('mobile-bank-jiuwen-java', { timeout: 45000 });
  await expect(page.getByText('暂无对话轮次', { exact: true })).toHaveCount(0);
  await expect(page.getByText('查我的余额', { exact: true })).toHaveCount(3);
  await expect(page.getByText('总 Token', { exact: true }).locator('..')).toContainText('缺数');
  const durationText = await page.getByText('总耗时', { exact: true }).locator('..').innerText();
  assert.ok(!/^总耗时\s*(?:0(?:\.0+)?\s*(?:ms|s|秒)?|[-–])$/.test(durationText));
  await page.screenshot({ path: resolve(out, 'sampled-replay.png'), fullPage: true });
  const traceResponse = page.waitForResponse(response => {
    const url = new URL(response.url());
    return url.pathname === '/api/v1/traces' && url.searchParams.get('sessionId') === proof.sessionId;
  }, { timeout: 45000 });
  await page.goto(base + '/trace?' + query, { waitUntil: 'domcontentloaded' });
  const actualTraceResponse = await traceResponse;
  assert.equal(actualTraceResponse.status(), 200);
  const traceData = (await actualTraceResponse.json()).data;
  assert.equal(traceData.totalElements, 0); assert.deepEqual(traceData.content, []);
  await expect(page.getByPlaceholder('session.id')).toHaveValue(proof.sessionId);
  await expect(page.getByText('暂无 Trace 数据', { exact: true })).toBeVisible({ timeout: 45000 });
  await page.screenshot({ path: resolve(out, 'sampled-no-trace.png'), fullPage: true });
  Object.assign(result, { pass: true, visibleTurns: 3, totalDurationMs: proof.totalDurationMs, durationText,
    missingTokenVisible: true, traceListEmpty: true, fixtureUsed: false, source: 'native Java bank' });
} finally {
  await browser.close();
  writeFileSync(resolve(out, 'result.json'), JSON.stringify(result, null, 2));
}
assert.ok(result.pass);
console.log('Sampled-out native bank: three real replay turns, nonzero duration, missing tokens and empty Trace page verified.');
