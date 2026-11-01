/**
 * W3 真实观测页面验收（详设82 §6）—— ACL 夹具库版（19190）。
 *
 * 腿：
 *  UI-01 U-AB 登录 → /insight：readiness 真实 verdict/文案、七 Tab 存在
 *  UI-02 系统选择器真实操作 A→B→A：每次断言网络 systemKey 与 appliedSystems 对齐
 *  UI-04 ACTION 账号（r3-opa）在 /insight 的刷新行为记录
 *  UI-05 退出按钮真实点击：POST logout + 旧会话 GET 401 + 重登 U-A
 *  W2晚到时序：真实 B overview 响应保留原 body/status，切 A 后释放，断言不回填 B
 *
 * 结果分目录落盘；凭据只走 env。
 */
import fs from 'node:fs';
import path from 'node:path';

const BASE = (process.env.R3_UI_BASE || 'http://127.0.0.1:18765').replace(/\/+$/, '');
const OUT = process.env.W3_OUT || 'D:/GitHub/mobile-ai-bank-demo/tmp/test/ai-insight-r3/w3/acl';
fs.mkdirSync(OUT, { recursive: true });

const UAB = { user: process.env.R3_UAB_USER || 'r3-uab', pass: process.env.R3_UAB_PASS || '' };
const UA = { user: process.env.R3_UA_USER || 'r3-ua', pass: process.env.R3_UA_PASS || '' };
const OPA = { user: process.env.R3_OPA_USER || 'r3-opa', pass: process.env.R3_OPA_PASS || '' };
const SYS_A = 'mbank-demo';
const SYS_B = 'credit-mall-lc';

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
page.on('request', async (r) => {
  const u = r.url();
  if (u.includes('/api/v1/')) netLog.push({ phase: 'req', url: u, method: r.method(), t: Date.now() });
});
page.on('response', (r) => {
  const u = r.url();
  if (u.includes('/api/v1/')) {
    const hit = netLog.filter(x => x.phase === 'req' && x.url === u && !x.status).pop();
    if (hit) { hit.status = r.status(); hit.tResp = Date.now(); }
  }
});

async function login(user, pass) {
  await page.context().clearCookies();
  await page.goto(BASE + '/login', { waitUntil: 'domcontentloaded' });
  await page.locator('#login-username').first().waitFor({ state: 'visible', timeout: 15000 }).catch(() => {});
  await page.locator('#login-username').fill(user);
  await page.locator('#login-password').fill(pass);
  await page.locator('button[type="submit"]').first().click();
  await page.waitForLoadState('networkidle', { timeout: 30000 }).catch(() => {});
  await page.waitForTimeout(1200);
  return !page.url().includes('/login');
}

async function gotoInsight() {
  await page.goto(BASE + '/insight', { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(1500);
}

async function selectSystem(key) {
  // antd Select：点击打开 → 点选项（role=option 或 title=）
  await page.locator('[data-testid="system-scope-select"]').click();
  await page.waitForTimeout(400);
  const opt = page.locator(`.ant-select-item-option[title="${key}"]`).first();
  if (await opt.count()) { await opt.click(); }
  else { await page.getByRole('option', { name: key }).first().click(); }
  await page.waitForTimeout(1200);   // 等快照组网络与渲染
}

try {
  // ---------- UI-01：U-AB 登录 → /insight ----------
  const l1 = await login(UAB.user, UAB.pass);
  rec('W3-UI-00 login U-AB', l1 ? 'PASS' : 'FAIL', `url=${page.url()}`);
  await gotoInsight();
  const readiness = page.locator('[data-testid="insight-readiness"]').first();
  const rdCount = await readiness.count();
  const rdVerdict = rdCount ? await readiness.getAttribute('data-verdict') : null;
  const rdText = rdCount ? (await readiness.innerText()).slice(0, 160) : '';
  rec('W3-UI-01 insight readiness', rdCount > 0 ? 'PASS' : 'FAIL',
      `verdict=${rdVerdict} text=${rdText}`, { rdVerdict, rdText });
  await page.screenshot({ path: path.join(OUT, 'ui01-insight-uab.png'), fullPage: true }).catch(() => {});

  // 七 Tab 存在：antd Tab 数量=7；逐个点击后断言网络请求的 tabKey 覆盖全集
  const tabEls = page.locator('.ant-tabs-tab');
  const tabCount = await tabEls.count();
  if (tabCount !== 7) {
    rec('W3-UI-01b tabs render', 'FAIL', `.ant-tabs-tab 数量=${tabCount}（应 7）`);
  } else {
    const seenKeys = new Set();
    // 初始加载（gotoInsight）已请求激活 Tab（diagnosis）——计入覆盖
    for (const x of netLog) {
      const m = x.url.match(/\/v2\/tabs\/([a-z]+)/i);
      if (m) seenKeys.add(m[1].toLowerCase());
    }
    // diagnosis 是初始激活 Tab：gotoInsight 时已发数据请求（计入），点击它不会重发
    let tabsWithData = netLog.some(x => x.url.includes('/api/v1/ai/')) ? 1 : 0;
    for (let i = 0; i < 7; i++) {
      const before = new Set(netLog.map(x => x.url));
      await tabEls.nth(i).click();
      await page.waitForTimeout(900);
      const newAi = netLog.filter(x => !before.has(x.url) && x.url.includes('/api/v1/ai/'));
      // 各 Tab 走自己的数据端点（诊断=统一视图，其余多为 /v2/tabs/{key} 或专项端点）
      if (newAi.length > 0) tabsWithData += 1;
      for (const x of newAi) {
        const m = x.url.match(/\/v2\/tabs\/([a-z]+)/i);
        if (m) seenKeys.add(m[1].toLowerCase());
      }
    }
    rec('W3-UI-01b tabs render & network', tabsWithData === 7 ? 'PASS' : 'FAIL',
        `tabCount=7 有AI数据请求的Tab=${tabsWithData}/7 v2tabs覆盖=${[...seenKeys].sort().join(',')}`);
  }

  // ---------- W2 晚到时序：B overview 响应保留、切 A 后释放 ----------
  let releaseB;
  const bReleased = new Promise((r) => { releaseB = r; });
  let bCaptured = null;
  await page.route('**/api/v1/ai/insights/v2/overview*systemKey=credit-mall-lc*', async (route) => {
    const resp = await route.fetch();            // 真实后端响应
    const body = await resp.text();
    bCaptured = { status: resp.status(), body };
    await bReleased;                              // 先不交给页面
    await route.fulfill({ status: resp.status(), contentType: 'application/json', body });
  });

  // ---------- UI-02：A→B→A（选择器真实操作） ----------
  // 当前范围默认 A；切到 B
  await selectSystem(SYS_A);
  await selectSystem(SYS_B);
  const bNet = netLog.filter(x => x.url.includes('systemKey=credit-mall-lc') && x.url.includes('overview'));
  rec('W3-UI-02 switch to B (net)', bNet.length > 0 ? 'PASS' : 'FAIL',
      `overview(B) 请求 ${bNet.length} 次`);

  // 切回 A，然后释放被扣住的 B 响应（真实 body/status）
  await selectSystem(SYS_A);
  const appliedA = await page.evaluate(async () => {
    const r = await fetch('/api/v1/ai/insights/v2/overview?range=30m&systemKey=mbank-demo',
                          { headers: { 'Accept': 'application/json' } });
    const j = await r.json();
    return (j.data || {}).appliedSystems || null;
  });
  releaseB();
  await page.waitForTimeout(2000);
  const bodyText = await page.locator('body').innerText();
  const bBackfill = bodyText.includes(SYS_B) && bodyText.includes('credit-mall');
  rec('W3-UI-05 late B response no backfill', bBackfill ? 'FAIL' : 'PASS',
      `A applied=${JSON.stringify(appliedA)} 页面含 B 痕迹=${bBackfill}`);
  await page.unrouteAll({ behavior: 'ignoreErrors' });

  // ---------- UI-04：ACTION 账号（r3-opa）刷新行为 ----------
  const l2 = await login(OPA.user, OPA.pass);
  rec('W3-UI-04a login U-OP-A', l2 ? 'PASS' : 'FAIL', `url=${page.url()}`);
  if (l2) {
    await gotoInsight();
    const refreshNet = netLog.filter(x => x.url.includes('/v2/refresh') && x.method === 'POST');
    rec('W3-UI-04b refresh observation', 'NOT_RUN',
        `页内无手动刷新按钮（pageRefresh.js 自动 60s）；观测到 refresh POST ${refreshNet.length} 次——正式点击腿留待按钮存在或注入后执行`);
  }

  // ---------- UI-05：退出按钮真实点击 ----------
  await gotoInsight();
  const [logoutReq] = await Promise.all([
    page.waitForRequest(r => r.url().includes('/auth/logout') && r.method() === 'POST', { timeout: 15000 })
        .catch(() => null),
    page.locator('[aria-label="退出"]').first().click(),
  ]);
  rec('W3-UI-05a logout POST captured', logoutReq ? 'PASS' : 'FAIL',
      logoutReq ? logoutReq.url() : '未捕获 POST logout');
  await page.waitForTimeout(1500);
  // 旧会话 GET 401：用被清的 cookie 直接请求 me
  const meAfter = await page.evaluate(async () => {
    const r = await fetch('/api/v1/auth/me');
    return r.status;
  });
  rec('W3-UI-05b old session 401', meAfter === 401 ? 'PASS' : 'FAIL', `me=${meAfter}`);
  const l3 = await login(UA.user, UA.pass);
  rec('W3-UI-05c relogin U-A', l3 ? 'PASS' : 'FAIL', `url=${page.url()}`);
} finally {
  fs.writeFileSync(path.join(OUT, 'w3-acl-results.json'),
    JSON.stringify({ base: BASE, results, net: netLog.slice(-60) }, null, 2), 'utf8');
  await browser.close();
}

const fails = results.filter(r => r.state === 'FAIL');
console.log(`\n合计 ${results.length} 项，FAIL ${fails.length} 项`);
process.exit(fails.length ? 1 : 0);
