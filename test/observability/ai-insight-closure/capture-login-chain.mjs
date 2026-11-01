/**
 * R3 登录链取证：定位「csrf GET 200 但 login 403」的真实原因。
 *
 * 只记录「存在性 / 相等性 / 结构」，**不记录 token、cookie、密码正文**。
 *
 * 用法：node capture-login-chain.mjs --out <dir>
 */

import fs from 'node:fs';
import path from 'node:path';

const UI = (process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:18765').replace(/\/+$/, '');
const argv = process.argv.slice(2);
const argOf = (n, d) => { const i = argv.indexOf(n); return i >= 0 && argv[i + 1] ? argv[i + 1] : d; };
const OUT = argOf('--out', path.join(process.cwd(), 'tmp', 'test', 'ai-insight-r3'));
fs.mkdirSync(OUT, { recursive: true });

const user = process.env.R3_A_USER || 'r3-ua';
const pass = process.env.R3_A_PASS || '';

const evidence = {
  ui: UI,
  capturedAt: new Date().toISOString(),
  frontend: {},
  csrf: {},
  loginRequest: {},
  cookies: {},
  comparison: {},
};

const { chromium } = await import('@playwright/test');

const browser = await chromium.launch({ headless: true });
const ctx = await browser.newContext();
const page = await ctx.newPage();

let csrfRespBody = null;
let loginReqHeaders = null;
let loginReqBodyLen = 0;
let loginStatus = null;
let loginRespBody = null;

page.on('response', async (res) => {
  const u = res.url();
  if (u.endsWith('/api/v1/auth/csrf') && res.status() === 200) {
    try { csrfRespBody = await res.json(); } catch { csrfRespBody = null; }
  }
  if (u.endsWith('/api/v1/auth/login')) {
    loginStatus = res.status();
    try { loginRespBody = await res.json(); } catch { loginRespBody = null; }
  }
});

page.on('request', async (req) => {
  const u = req.url();
  if (u.endsWith('/api/v1/auth/login')) {
    // Playwright 的 headers() 会剥离 cookie；allHeaders() 才含完整头
    const h = await req.allHeaders();
    loginReqHeaders = {
      hasXsrftHeader: Object.keys(h).some((k) => k.toLowerCase() === 'x-xsrf-token'),
      xsrftHeaderName: Object.keys(h).find((k) => k.toLowerCase() === 'x-xsrf-token') || null,
      contentType: h['content-type'] || null,
      hasCookieHeader: !!h['cookie'],
      cookieHasXsrf: /XSRF-TOKEN=/.test(h['cookie'] || ''),
      origin: h['origin'] || null,
      referer: h['referer'] || null,
    };
    loginReqBodyLen = (req.postData() || '').length;
  }
});

// 1) 加载登录页
await page.goto(UI + '/login', { waitUntil: 'domcontentloaded' });
await page.waitForTimeout(1500);

// 2) 前端版本：抓 client.js 里 skipCsrf 与 security.js 里的头设置片段（不含秘密）
const clientSrc = await page.evaluate(async () => {
  const r = await fetch('/src/api/client.js');
  return r.ok ? await r.text() : null;
});
const securitySrc = await page.evaluate(async () => {
  const r = await fetch('/src/api/security.js');
  return r.ok ? await r.text() : null;
});
evidence.frontend = {
  clientJsLoaded: !!clientSrc,
  securityJsLoaded: !!securitySrc,
  clientHasSkipCsrfLogic: !!clientSrc && clientSrc.includes('skipCsrf'),
  clientSetsHeaderAfterSkip: !!clientSrc && /if \(!config\.headers\[headerName\]\)/.test(clientSrc),
  securitySetsHeaderExplicitly: !!securitySrc && /\[headerName\]:\s*csrf\?\.token/.test(securitySrc),
  securityLoginPassesSkipCsrf: !!securitySrc && /skipCsrf:\s*true/.test(securitySrc),
};

// 3) csrf 响应结构（只记字段名与类型）
if (csrfRespBody) {
  const data = csrfRespBody.data || {};
  evidence.csrf = {
    httpOk: true,
    topKeys: Object.keys(csrfRespBody),
    dataKeys: Object.keys(data),
    hasToken: typeof data.token === 'string' && data.token.length > 0,
    tokenLen: typeof data.token === 'string' ? data.token.length : 0,
    headerName: data.headerName || null,
  };
} else {
  evidence.csrf = { httpOk: false };
}

// 4) 填表并提交
const u = page.locator('#login-username, input[name="username"]').first();
const p = page.locator('#login-password, input[type="password"]').first();
if (await u.count()) {
  await u.fill(user);
  await p.fill(pass);
  await page.locator('button[type="submit"]').first().click();
  await page.waitForTimeout(4000);
}

// 5) cookie 存在性（不记值）
const cookies = await ctx.cookies();
const xsrfCookie = cookies.find((c) => c.name === 'XSRF-TOKEN');
const sessionCookie = cookies.find((c) => c.name === 'OBSSESSION');
evidence.cookies = {
  names: cookies.map((c) => c.name),
  xsrfPresent: !!xsrfCookie,
  xsrfDomain: xsrfCookie?.domain || null,
  xsrfPath: xsrfCookie?.path || null,
  xsrfSameSite: xsrfCookie?.sameSite || null,
  xsrfHttpOnly: xsrfCookie?.httpOnly ?? null,
  sessionPresent: !!sessionCookie,
};

// 6) 提交 token 与 cookie token 是否相等（只记布尔）
const cookieTok = xsrfCookie?.value || '';
const bodyTok = csrfRespBody?.data?.token || '';
evidence.comparison = {
  csrfTokenEqualsCookie: !!bodyTok && !!cookieTok && bodyTok === cookieTok,
  bodyTokenLen: bodyTok.length,
  cookieTokenLen: cookieTok.length,
};

evidence.loginRequest = loginReqHeaders || { captured: false };
evidence.loginResponse = {
  status: loginStatus,
  code: loginRespBody?.code ?? null,
  message: loginRespBody?.message ?? null,
  bodyLen: loginReqBodyLen,
};

// 7) 页面状态
evidence.page = {
  url: page.url(),
  stillOnLogin: (await page.locator('#login-password').count()) > 0,
  errorText: await page.locator('.obs-auth__error, [role="alert"]').first().innerText().catch(() => null),
};

await page.screenshot({ path: path.join(OUT, 'login-chain.png'), fullPage: true }).catch(() => {});
await browser.close();

fs.writeFileSync(path.join(OUT, 'login-chain-evidence.json'), JSON.stringify(evidence, null, 2), 'utf8');
console.log(JSON.stringify(evidence, null, 2));
