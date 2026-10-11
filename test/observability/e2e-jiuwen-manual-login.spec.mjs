import fs from 'node:fs';
import path from 'node:path';
import { test, expect } from '@playwright/test';
import { absoluteAppUrl } from './auth.setup.mjs';

// Local manual credentials are consumed only in memory. No storageState,
// trace, credential attachment or password-change helper is used here.
const accountPath = path.resolve('tmp/test/jiuwen-manual-durable/accounts.local.txt');
const accounts = fs.readFileSync(accountPath, 'utf8').split(/\r?\n/)
  .map((line) => line.trim().split(/\s+/))
  .filter((parts) => parts.length === 3 && parts[0].startsWith('jiuwen-'))
  .map(([username, role, password]) => ({ username, role, password }));
if (accounts.length !== 4) throw new Error('Expected four manual role accounts; credentials were not logged.');

for (const account of accounts) {
  test(`manual persisted ${account.role} can log in through configured UI base and log out`, async ({ page }) => {
    await page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded' });
    await expect(page.getByRole('heading', { name: '登录管理台' })).toBeVisible();
    await page.getByLabel('用户名').fill(account.username);
    await page.getByLabel('密码', { exact: true }).fill(account.password);
    const loginResponse = page.waitForResponse((response) =>
      new URL(response.url()).pathname.endsWith('/api/v1/auth/login') && response.request().method() === 'POST');
    await page.getByRole('button', { name: '登录', exact: true }).click();
    expect((await loginResponse).status(), 'real login response must succeed before querying the session').toBe(200);
    await expect(page.getByRole('heading', { name: '登录管理台' })).toHaveCount(0);
    await expect(page).not.toHaveURL(/change-password/);
    const meResponse = await page.context().request.get(new URL('/api/v1/auth/me', page.url()).href);
    expect(meResponse.status()).toBe(200);
    const me = (await meResponse.json()).data;
    expect(me.username).toBe(account.username);
    expect(me.roles).toContain(account.role);
    expect(me.mustChangePassword).toBe(false);
    // Shared accounts may intentionally have no system grants. Login must not
    // silently grant access, nor may this test require restoring revoked scopes.
    expect(Array.isArray(me.readableSystemKeys)).toBe(true);
    if (account.role === 'SUPER_ADMIN') expect(me.readableSystemKeys).toContain('native-jiuwen');
    if (me.readableSystemKeys.length === 0) {
      await expect(page.getByTestId('system-scope-selector')).toContainText('尚未获系统授权');
      await expect(page.getByTestId('system-scope-select').locator('input')).toBeDisabled();
      await expect(page.locator('main')).toContainText('尚未获系统授权');
    }
    await expect(page.getByTestId('auth-initializing')).toHaveCount(0);
    await page.screenshot({ path: test.info().outputPath(`${account.role}-logged-in.png`), fullPage: true });
    const csrf = await page.context().request.get(new URL('/api/v1/auth/csrf', page.url()).href);
    const token = (await csrf.json()).data;
    const logout = await page.context().request.post(new URL('/api/v1/auth/logout', page.url()).href,
      { headers: { [token.headerName]: token.token } });
    expect(logout.status()).toBe(200);
    expect((await page.context().request.get(new URL('/api/v1/auth/me', page.url()).href)).status()).toBe(401);
  });
}
