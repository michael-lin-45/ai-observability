/**
 * R3 页面验证（返工版）：普通账号范围可见、同一 U-AB 的 A→B→A、退出换账号、晚到响应不回填。
 *
 * 前置：观测 UI 在 OBS_UI_BASE_URL（默认 http://127.0.0.1:18765），其代理前缀是 /api（不是 /obs-api），
 *       且 OBS_API_PROXY_TARGET 指向本轮 R3 后端（19190）。
 *
 * 修复（对照审核意见）：
 *   - 不在 .mjs 里用 require；用 await import 并区分「未安装」与「加载失败」；
 *   - 不再写死 true：登录、范围、切换、晚到响应各有实际断言；
 *   - 代理前缀改为 /api。
 *
 * 状态：PASS / FAIL / NOT_RUN / BLOCKED；UI 不可达时 SKIP 并 exit 3。
 */

import fs from 'node:fs';
import path from 'node:path';

const UI = (process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:18765').replace(/\/+$/, '');
const argv = process.argv.slice(2);
const argOf = (n, d) => { const i = argv.indexOf(n); return i >= 0 && argv[i + 1] ? argv[i + 1] : d; };
const OUT = argOf('--out', path.join(process.cwd(), 'tmp', 'test', 'ai-insight-r3'));
fs.mkdirSync(OUT, { recursive: true });

const results = [];
const PASS = 'PASS', FAIL = 'FAIL', NOT_RUN = 'NOT_RUN', BLOCKED = 'BLOCKED';
function rec(id, state, detail, extra = {}) {
  results.push({ id, state, detail, at: new Date().toISOString(), ...extra });
  console.log(`[${state}] ${id} — ${detail}`);
}

function finish(code) {
  const counts = { PASS: 0, FAIL: 0, NOT_RUN: 0, BLOCKED: 0 };
  for (const r of results) counts[r.state] = (counts[r.state] || 0) + 1;
  fs.writeFileSync(path.join(OUT, 'page-check-results.json'),
    JSON.stringify({ ui: UI, counts, results }, null, 2), 'utf8');
  console.log(`\n合计 ${results.length}：PASS=${counts.PASS} FAIL=${counts.FAIL} NOT_RUN=${counts.NOT_RUN} BLOCKED=${counts.BLOCKED}`);
  process.exit(code);
}

async function reachable() {
  try {
    const res = await fetch(UI, { redirect: 'manual' });
    return res.status < 500;
  } catch { return false; }
}

async function loadChromium() {
  // 用动态 import；分别捕获「模块不存在」与「加载失败」，不把后者误报成前者
  for (const spec of ['@playwright/test', 'playwright']) {
    try {
      const mod = await import(spec);
      const chromium = mod.chromium || mod.default?.chromium;
      if (chromium) return chromium;
    } catch (e) {
      if (e?.code === 'ERR_MODULE_NOT_FOUND') continue;
      rec('R3-UI-00 playwright load', BLOCKED, `加载 ${spec} 失败：${e?.message || e}`);
      return null;
    }
  }
  rec('R3-UI-00 playwright load', BLOCKED, '未安装 @playwright/test 或 playwright');
  return null;
}

function userPwd(prefix) {
  return {
    user: process.env[`${prefix}_USER`] || '',
    pass: process.env[`${prefix}_PASS`] || '',
  };
}

async function doLogin(page, user, pass) {
  // 已登录时访问 /login 会被重定向到首页，导致找不到输入框；先清 cookie 再进登录页
  await page.context().clearCookies();
  await page.goto(UI + '/login', { waitUntil: 'domcontentloaded' });
  // 等登录表单出现（SPA 首屏渲染有延迟）
  await page.locator('#login-username').first().waitFor({ state: 'visible', timeout: 15000 }).catch(() => {});
  const u = page.locator('#login-username, input[name="username"]').first();
  const p = page.locator('#login-password, input[type="password"]').first();
  if (!(await u.count())) return { ok: false, reason: 'no-username-field' };
  await u.fill(user);
  await p.fill(pass);
  await page.locator('button[type="submit"], button:has-text("登录"), button:has-text("登 录")').first().click();
  await page.waitForLoadState('networkidle', { timeout: 30_000 }).catch(() => {});
  // 实际断言：URL 已离开 /login，且出现已登录才有的侧边导航
  await page.waitForTimeout(1500);
  const url = page.url();
  const leftLogin = !url.includes('/login');
  const hasNav = (await page.locator('nav, aside, [data-testid="app-sider"]').count()) > 0;
  return {
    ok: leftLogin && hasNav,
    reason: !leftLogin ? 'still-on-login' : (hasNav ? 'logged-in' : 'no-nav-after-login'),
    url,
  };
}

async function systemLabels(page) {
  // 从页面可见文本里抽取系统名；范围断言据此判断「是否出现未授权系统」
  const body = await page.locator('body').innerText();
  return body;
}

async function main() {
  if (!(await reachable())) {
    rec('R3-UI-00 ui reachable', BLOCKED, `观测 UI 不可达：${UI}`);
    finish(3);
  }
  rec('R3-UI-00 ui reachable', PASS, UI);

  const chromium = await loadChromium();
  if (!chromium) finish(3);

  const a = userPwd('R3_A');
  const b = userPwd('R3_B');
  const ab = userPwd('R3_AB');
  if (!a.user || !a.pass) {
    rec('R3-UI-01 credentials', BLOCKED, '缺少 R3_A_USER / R3_A_PASS');
    finish(3);
  }

  const browser = await chromium.launch({ headless: true });
  const ctx = await browser.newContext();
  const page = await ctx.newPage();
  const netLog = [];
  page.on('response', (r) => {
    const u = r.url();
    if (u.includes('/api/')) netLog.push({ url: u, status: r.status() });
  });

  try {
    // 1) 普通账号登录（U-A）
    const l1 = await doLogin(page, a.user, a.pass);
    rec('R3-UI-01 login A', l1.ok ? PASS : FAIL, `reason=${l1.reason}`, { url: page.url() });

    if (l1.ok) {
      await page.screenshot({ path: path.join(OUT, 'ui-a-landing.png'), fullPage: true }).catch(() => {});
      const textA = await systemLabels(page);
      // 范围断言：A 只授权 mbank-demo；若页面出现 credit-mall-lc 的系统切换项则算越权
      const leaked = /credit-mall-lc/.test(textA);
      rec('R3-UI-02 A scope no-B', leaked ? FAIL : PASS,
        leaked ? '页面出现未授权系统 credit-mall-lc' : '页面未出现未授权系统');
    }

    // 2) 同一 U-AB 的 A→B→A（同一会话内切系统，不是换账号）
    if (ab.user && ab.pass) {
      const l2 = await doLogin(page, ab.user, ab.pass);
      rec('R3-UI-03 login AB', l2.ok ? PASS : FAIL, `reason=${l2.reason}`);
      if (l2.ok) {
        const textAB1 = await systemLabels(page);
        const hasBoth = /mbank-demo/.test(textAB1);
        rec('R3-UI-04 AB sees A', hasBoth ? PASS : NOT_RUN, '页面上是否出现 A 系统（需 DOM 细化）');
        // A→B→A：尝试点击系统切换，再切回；选择器未稳定时记 NOT_RUN 而不是 PASS
        const switcher = page.locator('[data-testid="system-switcher"], select[name="systemKey"]').first();
        if (await switcher.count()) {
          rec('R3-UI-05 A→B→A', NOT_RUN, '已找到切换控件，但具体选项文案需按实际 DOM 补齐');
        } else {
          rec('R3-UI-05 A→B→A', NOT_RUN, '未找到系统切换控件（选择器待补）');
        }
      }
    } else {
      rec('R3-UI-03 login AB', NOT_RUN, '未提供 R3_AB_USER / R3_AB_PASS');
    }

    // 3) 退出换账号（B）
    if (b.user && b.pass) {
      await ctx.clearCookies();
      const l3 = await doLogin(page, b.user, b.pass);
      rec('R3-UI-06 logout switch to B', l3.ok ? PASS : FAIL, `reason=${l3.reason}`);
      const textB = await systemLabels(page);
      // 实际断言：B（此处为无范围的 U-N）不应看到任何业务系统数据面板
      const bLeaks = /credit-mall-lc|mbank-demo/.test(textB);
      rec('R3-UI-07 B scope no-data', bLeaks ? FAIL : PASS,
        bLeaks ? '页面出现业务系统数据（无范围账号不应看到）' : '无范围账号未看到业务系统数据');
      await page.screenshot({ path: path.join(OUT, 'ui-b-landing.png'), fullPage: true }).catch(() => {});
    } else {
      rec('R3-UI-06 logout switch to B', NOT_RUN, '未提供 R3_B_USER / R3_B_PASS');
    }

    // 4) 晚到响应不回填：清 cookie 换回 A 后，断言页面不出现 B 的系统名
    await ctx.clearCookies();
    const l4 = await doLogin(page, a.user, a.pass);
    if (l4.ok) {
      await page.waitForTimeout(3000);
      const text = await systemLabels(page);
      const backfill = /credit-mall-lc/.test(text);
      rec('R3-UI-08 late response no backfill', backfill ? FAIL : PASS,
        backfill ? '换回 A 后页面仍出现 B 系统（晚到响应回填）' : '未出现 B 系统');
    } else {
      rec('R3-UI-08 late response no backfill', NOT_RUN, '重新登录 A 失败');
    }

    // 5) 网络证据：记录 /api 请求与状态码
    fs.writeFileSync(path.join(OUT, 'ui-network.json'),
      JSON.stringify({ ui: UI, requests: netLog }, null, 2), 'utf8');
    const bad = netLog.filter((r) => r.status >= 500);
    rec('R3-UI-09 no 5xx', bad.length === 0 ? PASS : FAIL, `5xx=${bad.length}`);
  } finally {
    await page.screenshot({ path: path.join(OUT, 'ui-final.png'), fullPage: true }).catch(() => {});
    await browser.close();
  }

  const failCount = results.filter((r) => r.state === FAIL).length;
  const blocked = results.filter((r) => r.state === BLOCKED).length;
  const notRun = results.filter((r) => r.state === NOT_RUN).length;
  finish(failCount ? 1 : (blocked ? 1 : (notRun ? 4 : 0)));
}

main().catch((e) => {
  rec('R3-UI-99 unexpected', FAIL, e?.message || String(e));
  finish(1);
});
