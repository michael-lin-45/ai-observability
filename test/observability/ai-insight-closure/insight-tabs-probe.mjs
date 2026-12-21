// One real login, one shared overview and six API slices. Persist only bounded, non-secret evidence.
import { chromium, expect } from '@playwright/test';
import fs from 'node:fs';
import { tabAnchors, endpointFor } from './ui23-contract.mjs';

const origin = 'http://127.0.0.1:18765';
const inputs = process.env;
const user = inputs.UI_USER;
const pass = inputs.UI_PASS;
delete inputs.UI_PASS;
if (inputs.UI_BASE !== origin || !user || !pass || !inputs.UI_OUT) throw new Error('Invalid local UI23 inputs');
const tabs = Object.entries(tabAnchors);
const result = { url: null, apiTotal: 0, results: [] };
const browser = await chromium.launch({ headless: true });
let step = 'login';
try {
  const page = await browser.newPage({ locale: 'zh-CN' });
  page.setDefaultTimeout(45_000);
  await page.goto(origin + '/');
  step = 'login form';
  await page.getByLabel('用户名').fill(user);
  await page.getByLabel('密码', { exact: true }).fill(pass);
  step = 'login response';
  const [login] = await Promise.all([
    page.waitForResponse(r => r.url() === origin + '/api/v1/auth/login' && r.request().method() === 'POST'),
    page.getByRole('button', { name: '登录', exact: true }).click(),
  ]);
  if (login.status() !== 200) throw new Error('Login refused');
  await page.locator('input[type="password"]').first().waitFor({ state: 'hidden' });

  let shared;
  for (const [key, anchor] of tabs) {
    step = key + ' response';
    const isOverview = key === 'diagnosis';
    const endpoint = endpointFor(key);
    const button = page.locator('#insight-tab-' + key);
    const panel = page.locator('#insight-panel-' + key);
    const [response] = await Promise.all([
      page.waitForResponse(r => r.request().method() === 'GET' &&
        new URL(r.url()).origin === origin && new URL(r.url()).pathname === endpoint),
      isOverview ? page.goto(origin + '/insight') : button.click(),
    ]);
    if (response.status() !== 200) throw new Error('Unexpected HTTP status');
    step = key + ' snapshot';
    const { code, data } = await response.json();
    if (code !== 0 || !data?.snapshotId) throw new Error('Missing snapshot');
    if (isOverview) {
      shared = data.snapshotId;
      result.url = new URL(page.url()).origin + new URL(page.url()).pathname;
      if (result.url !== origin + '/insight') throw new Error('Wrong page');
    } else if (data.snapshotId !== shared || data.tabKey !== key ||
               new URL(response.url()).searchParams.get('snapshotId') !== shared) {
      throw new Error('Slice does not match the shared snapshot');
    }
    step = key + ' panel';
    await expect(button).toHaveAttribute('aria-selected', 'true', { timeout: 15_000 });
    await expect(panel).toBeVisible({ timeout: 15_000 });
    await panel.getByTestId(anchor).waitFor({ state: 'visible' });
    await expect(panel).toHaveText(/\S/, { timeout: 15_000 });
    result.results.push({ key, exists: true, panel: anchor, api: ['200 ' + endpoint], aligned: true });
    result.apiTotal++;
  }
  fs.writeFileSync(inputs.UI_OUT, JSON.stringify(result, null, 2), { flag: 'wx' });
} catch (error) {
  console.error('UI23 probe failed at ' + step + ' (' + error.name + ')');
  process.exitCode = 1;
} finally {
  await browser.close();
}
