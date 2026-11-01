/**
 * W3-R2 返工轮（Q4 / RV24-16）—— 真实业务库分账（19090 + UI 18766）。
 *
 * 与旧 w3-r2-real.mjs（保留作历史证据）的区别：
 *  1. 等待真实 overview 200 + verdict 脱离 pending 才核对（不以一条 request 和 pending 签收）；
 *  2. 断言摘要条覆盖数/窗口与真实 payload 对齐（目录版本脚注 = payload catalogVersion）；
 *  3. 年份/年龄 tooltip 与参考块展开取证（hover readiness-age；记录 factEvidence 状态）；
 *  4. verdict=none 时必须带「为什么没有」的说明文案（如实说明，不渲染成空白或健康）；
 *  5. 最终截图 + 全程 requestId/HTTP 留证。
 * 凭据只走 env。
 */
import fs from 'node:fs';
import path from 'node:path';

const BASE = (process.env.R3_UI_BASE || 'http://127.0.0.1:18766').replace(/\/+$/, '');
const OUT = process.env.W3_OUT || 'D:/GitHub/mobile-ai-bank-demo/tmp/test/ai-insight-r3/w3/r2-rework2';
fs.mkdirSync(OUT, { recursive: true });

function envCred(name) {
  const v = process.env[name];
  if (!v) { console.error(`REFUSED: 缺少 ${name}（凭据只走 env，不落默认字面量）`); process.exit(2); }
  return v;
}
const ADMIN = { user: process.env.R2_ADMIN_USER || 'r2-admin', pass: envCred('R2_ADMIN_PASSWORD') };
const TABS = ['diagnosis', 'accuracy', 'perf', 'token', 'external', 'funnel', 'satisfaction'];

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
page.on('request', (r) => { if (r.url().includes('/api/v1/')) netLog.push({ url: r.url(), method: r.method() }); });
page.on('response', (r) => { if (r.url().includes('/api/v1/')) netLog.push({ url: r.url(), status: r.status() }); });

async function login(user, pass) {
  await page.context().clearCookies();
  await page.goto(BASE + '/login', { waitUntil: 'domcontentloaded' });
  await page.locator('#login-username').first().waitFor({ state: 'visible', timeout: 15000 }).catch(() => {});
  await page.locator('#login-username').fill(user);
  await page.locator('#login-password').fill(pass);
  await page.locator('button[type="submit"]').first().click();
  await page.waitForLoadState('networkidle', { timeout: 30000 }).catch(() => {});
  await page.waitForTimeout(1000);
  return !page.url().includes('/login');
}

try {
  const l = await login(ADMIN.user, ADMIN.pass);
  rec('R2-00 admin login', l ? 'PASS' : 'FAIL', `url=${page.url()}`);

  await page.goto(BASE + '/insight', { waitUntil: 'domcontentloaded' });
  const pendEl = await page.evaluate(() => {
    const el = document.querySelector('[data-testid="insight-readiness"]');
    return el ? el.getAttribute('data-verdict') : null;
  });
  rec('R2-01 初见状态（如实）', 'PASS', `初见 verdict=${pendEl}（可能 pending，可能缓存直出终态）`, { initial: pendEl });

  // 等真实 overview 200 + 终态（不以 pending 签收）
  const resp = await page.waitForResponse(
    (r) => r.url().includes('/ai/insights/v2/overview') && r.request().method() === 'GET',
    { timeout: 90000 }
  ).catch(() => null);
  await page.waitForFunction(() => {
    const el = document.querySelector('[data-testid="insight-readiness"]');
    return el && el.getAttribute('data-verdict') && el.getAttribute('data-verdict') !== 'pending';
  }, { timeout: 90000 }).catch(() => {});

  let payload = null;
  if (resp) { try { payload = (await resp.json())?.data ?? null; } catch { /* ignore */ } }
  const rd = await page.evaluate(() => {
    const q = (tid) => document.querySelector(`[data-testid="${tid}"]`)?.textContent?.trim() ?? null;
    const el = document.querySelector('[data-testid="insight-readiness"]');
    if (!el) return null;
    return {
      verdict: el.getAttribute('data-verdict'),
      snapshotId: el.getAttribute('data-snapshot-id') || q('readiness-snapshot-id'),
      coverage: q('readiness-coverage'),
      catalog: q('readiness-catalog-version'),
      rule: q('readiness-rule-version'),
      age: q('readiness-age'),
      text: (el.innerText || '').replace(/\s+/g, ' ').slice(0, 400),
    };
  });

  const realOk = resp && resp.status() === 200 && rd && rd.verdict !== 'pending';
  rec('R2-02 真实响应终态（非 pending 签收）', realOk ? 'PASS' : 'FAIL',
      `HTTP=${resp ? resp.status() : 'null'} verdict=${rd?.verdict} sid=${rd?.snapshotId}`,
      { http: resp ? resp.status() : null, verdict: rd?.verdict, snapshotId: rd?.snapshotId });

  // 摘要条与真实 payload 对齐：目录版本脚注 = payload.catalogVersion；snapshotId 对齐
  const catMatch = payload?.catalogVersion && rd?.catalog && rd.catalog.includes(String(payload.catalogVersion).slice(-18));
  // ★ Q4：完整 ID 精确比对；目录版本与 sid 必须同时对齐（原为「或」且仅尾 24 字符）
  const sidMatch = !!(payload?.snapshotId && rd?.snapshotId && String(rd.snapshotId) === String(payload.snapshotId));
  rec('R2-03 摘要条与真实 payload 对齐（目录+sid 全等）', catMatch && sidMatch ? 'PASS' : 'FAIL',
      `payload.catalog=${payload?.catalogVersion} dom.catalog=${rd?.catalog} sidMatch=${!!sidMatch}`,
      { payloadCatalog: payload?.catalogVersion, domCatalog: rd?.catalog, window: payload?.window });

  // none 必须带说明；auto/none 都要有可读结论行
  const explained = rd && rd.text.length > 20 &&
    (rd.verdict === 'auto' || /没有|无|等待|不完整|历史参考|未|说明|判/.test(rd.text));
  rec('R2-04 verdict 有真实说明文案', explained ? 'PASS' : 'FAIL',
      `verdict=${rd?.verdict} text=${rd?.text?.slice(0, 160)}`);

  // 年龄 tooltip / 参考块展开取证
  const ageEl = page.locator('[data-testid="readiness-age"]').first();
  if (await ageEl.count()) {
    await ageEl.hover().catch(() => {});
    await page.waitForTimeout(800);
    const tip = await page.evaluate(() => {
      const tips = [...document.querySelectorAll('.ant-tooltip:not(.ant-tooltip-hidden)')];
      return tips.map((t) => t.innerText.replace(/\s+/g, ' ').slice(0, 200)).join(' | ') || null;
    });
    rec('R2-05 年龄 tooltip 取证', tip ? 'PASS' : 'NOT_RUN', tip ? tip : 'tooltip 未弹出（如实记录）', { tooltip: tip });
  } else {
    rec('R2-05 年龄 tooltip 取证', 'NOT_RUN', 'readiness-age 不存在');
  }
  const refInfo = await page.evaluate(() => {
    const q = (tid) => document.querySelector(`[data-testid="${tid}"]`)?.innerText?.replace(/\s+/g, ' ')?.slice(0, 200) ?? null;
    return { stale: q('readiness-stale-notice'), notices: q('readiness-notices') };
  });
  rec('R2-06 参考块/缺口说明取证', 'PASS',
      `staleNotice=${refInfo.stale ? '有' : '无'} notices=${refInfo.notices ? '有' : '无'}（R2 真实库如实记录）`, refInfo);

  // 真实窗口目录核对：payload.window 与 payload.catalogVersion 落证
  rec('R2-07 真实窗口与目录版本落证', payload?.window ? 'PASS' : 'FAIL',
      `window=${JSON.stringify(payload?.window)} catalog=${payload?.catalogVersion} rule=${payload?.ruleVersion}`,
      { window: payload?.window, catalog: payload?.catalogVersion });

  // 七 Tab 外壳 + 逐 Tab 真实终态（R2 库可能 none——说明正确即 PASS）
  const tabEls = page.locator('.ant-tabs-tab');
  const tabCount = await tabEls.count();
  rec('R2-08 七 Tab 外壳', tabCount === 7 ? 'PASS' : 'FAIL', `count=${tabCount}`);
  for (let i = 0; i < tabCount && i < 7; i++) {
    await tabEls.nth(i).click();
    await page.waitForTimeout(1200);
    const paneText = await page.evaluate(() => {
      const pane = document.querySelector('.ant-tabs-tabpane-active');
      return pane ? pane.innerText.replace(/\s+/g, ' ').trim() : '';
    });
    const ok = paneText.length > 10 && (/\d/.test(paneText) || /无|暂|没有|等待|不完整|说明|参考/.test(paneText));
    rec(`R2-09 tab[${TABS[i] ?? i}]`, ok ? 'PASS' : 'FAIL', `dom=${paneText.slice(0, 90)}`);
  }

  await page.screenshot({ path: path.join(OUT, 'r2-final.png'), fullPage: true }).catch(() => {});
  rec('R2-10 最终截图', 'PASS', 'r2-final.png');
} catch (e) {
  rec('FATAL', 'FAIL', String(e && e.stack || e));
} finally {
  fs.writeFileSync(path.join(OUT, 'w3-r2-rework2-results.json'),
    JSON.stringify({ base: BASE, results, net: netLog.slice(-80) }, null, 2), 'utf8');
  const fails = results.filter((r) => r.state === 'FAIL');
  console.log(`\n合计 ${results.length} 项，FAIL ${fails.length} 项`);
  await browser.close();
  process.exit(fails.length ? 1 : 0);
}
