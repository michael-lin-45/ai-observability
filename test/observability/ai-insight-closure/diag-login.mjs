import fs from 'node:fs';
import path from 'node:path';
const BASE = 'http://127.0.0.1:18766';
const OUT = 'D:/GitHub/mobile-ai-bank-demo/tmp/test/ai-insight-r3/w3/diag';
fs.mkdirSync(OUT, { recursive: true });
const { chromium } = await import('@playwright/test');
const browser = await chromium.launch({ headless: true });
const page = await (await browser.newContext()).newPage();
const net = [];
page.on('response', async (r) => {
  if (r.url().includes('/api/v1/auth/')) {
    let body = '';
    try { body = (await r.text()).slice(0, 200); } catch {}
    net.push({ url: r.url().replace(BASE, ''), status: r.status(), body });
  }
});
await page.goto(BASE + '/login', { waitUntil: 'domcontentloaded' });
await page.locator('#login-username').waitFor({ state: 'visible', timeout: 15000 });
await page.locator('#login-username').fill('r2-admin');
await page.locator('#login-password').fill('R2isolated#Admin2026x');
await page.locator('button[type="submit"]').first().click();
await page.waitForTimeout(4000);
console.log('url=', page.url());
console.log('net=', JSON.stringify(net, null, 1));
console.log('body snippet=', (await page.locator('body').innerText()).slice(0, 200));
await page.screenshot({ path: path.join(OUT, 'diag-login.png'), fullPage: true });
await browser.close();
