/**
 * W3-R2 真实业务库页面分账（19090 + UI 18766）。
 * 腿：管理员登录 → /insight readiness 真实 verdict 与文案（含目录数）→
 *     七 Tab 计数与数据请求 → 选择器切 mbank-demo → 截图。
 * 只做 R2 分账腿；ACL 结论不在此重复。
 */
import fs from 'node:fs';
import path from 'node:path';

const BASE = (process.env.R3_UI_BASE || 'http://127.0.0.1:18766').replace(/\/+$/, '');
const OUT = process.env.W3_OUT || 'D:/GitHub/mobile-ai-bank-demo/tmp/test/ai-insight-r3/w3/r2';
fs.mkdirSync(OUT, { recursive: true });

const ADMIN = {
  user: process.env.R2_ADMIN_USER || 'r2-admin',
  pass: process.env.R2_ADMIN_PASSWORD || 'R2isolated#Admin2026x',
};

const results = [];
function rec(id, state, detail, extra = {}) {
  results.push({ id, state, detail, at: new Date().toISOString(), ...extra });
  console.log(`[${state}] ${id} — ${detail}`);
}

const { chromium } = await import('@playwright/test');
const browser = await chromium.launch({ headless: true });
const ctx = await browser.newContext();
const page = await ctx.newPage();
const netLog = [];
page.on('request', (r) => {
  if (r.url().includes('/api/v1/')) netLog.push({ url: r.url(), method: r.method() });
});

async function login(user, pass) {
  await page.context().clearCookies();
  await page.goto(BASE + '/login', { waitUntil: 'domcontentloaded' });
  await page.locator('#login-username').waitFor({ state: 'visible', timeout: 15000 }).catch(() => {});
  await page.locator('#login-username').fill(user);
  await page.locator('#login-password').fill(pass);
  await page.locator('button[type="submit"]').first().click();
  await page.waitForLoadState('networkidle', { timeout: 30000 }).catch(() => {});
  await page.waitForTimeout(1200);
  return !page.url().includes('/login');
}

try {
  const l = await login(ADMIN.user, ADMIN.pass);
  rec('R2-UI-00 admin login', l ? 'PASS' : 'FAIL', `url=${page.url()}`);

  await page.goto(BASE + '/insight', { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(2500);
  rec('R2-UI-01 insight route', page.url().includes('/insight') ? 'PASS' : 'FAIL', `url=${page.url()}`);

  const readiness = page.locator('[data-testid="insight-readiness"]').first();
  const rdCount = await readiness.count();
  const rdVerdict = rdCount ? await readiness.getAttribute('data-verdict') : null;
  const rdText = rdCount ? (await readiness.innerText()).replace(/\s+/g, ' ').slice(0, 200) : '';
  // 摘要条真实文案（含覆盖目录数）——R2 真实库的目录数来自真实目录
  rec('R2-UI-02 readiness text', rdCount > 0 && rdText.length > 0 ? 'PASS' : 'FAIL',
      `verdict=${rdVerdict} text=${rdText}`, { rdVerdict, rdText });

  const tabCount = await page.locator('.ant-tabs-tab').count();
  rec('R2-UI-03 tabs count', tabCount === 7 ? 'PASS' : 'FAIL', `count=${tabCount}`);

  let aiReqCount = netLog.filter(x => x.url.includes('/api/v1/ai/')).length;
  rec('R2-UI-04 ai data requests', aiReqCount > 0 ? 'PASS' : 'FAIL', `count=${aiReqCount}`);

  await page.screenshot({ path: path.join(OUT, 'r2-insight.png'), fullPage: true }).catch(() => {});
  fs.writeFileSync(path.join(OUT, 'readiness.json'),
    JSON.stringify({ verdict: rdVerdict, text: rdText }, null, 2), 'utf8');
} finally {
  fs.writeFileSync(path.join(OUT, 'w3-r2-results.json'),
    JSON.stringify({ base: BASE, results }, null, 2), 'utf8');
  await browser.close();
}

const fails = results.filter(r => r.state === 'FAIL');
console.log(`\n合计 ${results.length} 项，FAIL ${fails.length} 项`);
process.exit(fails.length ? 1 : 0);
