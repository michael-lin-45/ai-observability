import fs from 'node:fs';
import { test, expect } from '@playwright/test';
import { absoluteAppUrl } from './auth.setup.mjs';

// Controlled browser contracts for the real AuthRoot. These response doubles
// are not native authentication/backend acceptance or a password-change test.
for (const outcome of ['anonymous', 'must-change']) {
  test(`AUTH-1013-01: delayed ${outcome} auth never inserts business chrome`, async ({ page }) => {
    const businessRequests = [];
    page.on('request', request => {
      const pathname = new URL(request.url()).pathname;
      if (pathname.startsWith('/api/v1/') && !pathname.startsWith('/api/v1/auth/')) {
        businessRequests.push(pathname);
      }
    });
    await page.addInitScript(() => {
      window.__authBusinessInsertions = 0;
      new MutationObserver(records => {
        for (const record of records) {
          for (const node of record.addedNodes) {
            if (node.nodeType === Node.ELEMENT_NODE
              && (node.matches('.ant-layout') || node.querySelector('.ant-layout'))) {
              window.__authBusinessInsertions += 1;
            }
          }
        }
      }).observe(document, { subtree: true, childList: true });
    });
    let release;
    let arrived;
    const responseGate = new Promise(resolve => { release = resolve; });
    const requestArrived = new Promise(resolve => { arrived = resolve; });
    await page.route('**/api/v1/auth/me', async route => {
      arrived();
      await responseGate;
      const data = outcome === 'anonymous' ? null : {
        username: 'controlled-must-change', mustChangePassword: true,
        permissions: ['OBS_DASHBOARD_READ'], featureFlags: { aiInsights: false },
        readableSystemKeys: [], systemScopeRevision: 'controlled-auth-only',
      };
      await route.fulfill({ status: outcome === 'anonymous' ? 401 : 200,
        contentType: 'application/json', body: JSON.stringify({ code: outcome === 'anonymous' ? 401 : 0, data }) });
    });
    try {
      await page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded', timeout: 90000 });
      await requestArrived;
      await expect(page.getByTestId('auth-initializing')).toBeVisible();
      await expect(page.locator('.ant-layout')).toHaveCount(0);
      expect(businessRequests).toEqual([]);
      release();
      const title = outcome === 'anonymous' ? '登录管理台' : '修改初始密码';
      await expect(page.getByRole('heading', { name: title })).toBeVisible();
      await expect(page).toHaveURL(outcome === 'anonymous' ? /\/login\?/ : /\/change-password$/);
      await expect(page.locator('.ant-layout')).toHaveCount(0);
      const inserted = await page.evaluate(() => window.__authBusinessInsertions);
      expect(inserted).toBe(0);
      expect(businessRequests).toEqual([]);
      // Capture the settled card, not an arbitrary frame of its .32s entrance.
      await expect.poll(() => page.locator('.obs-auth__card').evaluate(
        element => Number(getComputedStyle(element).opacity),
      )).toBe(1);
      await page.screenshot({ path: test.info().outputPath(`${outcome}.png`), fullPage: true });
      fs.writeFileSync(test.info().outputPath('commit-summary.json'), JSON.stringify({
        outcome, controlledAuthResponse: true, businessChromeInsertions: inserted,
        businessRequests, initializingObserved: true, finalPage: outcome === 'anonymous' ? 'login' : 'change-password',
        nativeBackendAcceptance: false,
      }, null, 2));
    } finally {
      release();
    }
  });
}
