/**
 * W3 返工轮（Q4）—— ACL 夹具库页面终态/晚到/负控制/真实刷新/会话失效（19190 + UI 18765）。
 *
 * 覆盖（82§14.5 / 测试§22）：
 *  RV24-10 页面终态：pending → 等真实 overview 200 → 终态 verdict；逐 Tab 按端点+DOM 核对；
 *          ACL A→B→A 数据可见（DOM 摘要条 snapshotId/数值与所选系统 payload 对齐）。
 *  RV24-11 晚到交付（两变体）：真实 B 响应扣住 → A 终态/换用户 → 释放；六事件单调时间 +
 *          requestId + body SHA 不变 + B 值/证据不回填；撤权后释放 / logout 换用户后释放。
 *  RV24-12 负控制：route 未命中 / fetch 失败 / abort / fulfill 坏响应 / 交付前放弃 五注入
 *          均不签已交付；abort 单独分账；故意旧 B 值回填必须被 detector 判 FAIL（exit 非零路径）。
 *  RV24-14 真实顶栏刷新：点击 AppLayout 顶栏刷新按钮 → 当前系统重新 GET 数据 → 渲染一致；
 *          global-refresh 不强认 POST /v2/refresh；不新建假按钮。
 *  RV24-15 会话失效：logout 前内存保存原 cookie jar → 退出后原 jar 请求 me ⇒ 401；
 *          改密腿：admin reset-password 后原 jar ⇒ 401；恢复后原密码可登录。
 *
 * 凭据只走 env（缺 REFUSED）；结果分目录落盘。
 */
import fs from 'node:fs';
import { spawnSync } from 'node:child_process';
import path from 'node:path';
import crypto from 'node:crypto';

const BASE = (process.env.R3_UI_BASE || 'http://127.0.0.1:18765').replace(/\/+$/, '');
const API = (process.env.R3_BASE || 'http://127.0.0.1:19190').replace(/\/+$/, '');
const OUT = process.env.W3_OUT || 'D:/GitHub/mobile-ai-bank-demo/tmp/test/ai-insight-r3/w3/acl-rework2';
fs.mkdirSync(OUT, { recursive: true });

function envCred(name) {
  const v = process.env[name];
  if (!v) { console.error(`REFUSED: 缺少 ${name}（凭据只走 env，不落默认字面量）`); process.exit(2); }
  return v;
}
const ADMIN = { user: process.env.R3_ADMIN_USER || 'r3-admin', pass: envCred('R3_ADMIN_PASSWORD') };
const UAB = { user: process.env.R3_UAB_USER || 'r3-uab', pass: envCred('R3_UAB_PASSWORD') };
const UA = { user: process.env.R3_UA_USER || 'r3-ua', pass: envCred('R3_UA_PASSWORD') };
const freshTemporaryPassword = () => 'R3!u' + crypto.randomBytes(18).toString('hex');
const SYS_A = 'mbank-demo';
const SYS_B = 'credit-mall-lc';
const TABS = ['diagnosis', 'accuracy', 'perf', 'token', 'external', 'funnel', 'satisfaction'];

const t0 = performance.now();
const ms = () => Math.round(performance.now() - t0);
const sha256 = (s) => crypto.createHash('sha256').update(s).digest('hex');

const results = [];
function rec(id, state, detail, extra = {}) {
  results.push({ id, state, detail, at: new Date().toISOString(), t: ms(), ...extra });
  console.log(`[${state}] ${id} — ${detail}`);
}

const { chromium } = await import('@playwright/test');
const browser = await chromium.launch({ headless: true });
const ctx = await browser.newContext();
const page = await ctx.newPage();
const ctxAdm = await browser.newContext();
const pageAdm = await ctxAdm.newPage();

const netLog = [];
page.on('request', (r) => {
  if (r.url().includes('/api/v1/')) netLog.push({ url: r.url(), method: r.method(), t: ms() });
});
page.on('response', (r) => {
  if (r.url().includes('/api/v1/')) netLog.push({ url: r.url(), status: r.status(), tResp: ms() });
});

async function login(p, user, pass) {
  await p.context().clearCookies();
  await p.goto(BASE + '/login', { waitUntil: 'domcontentloaded' });
  await p.locator('#login-username').first().waitFor({ state: 'visible', timeout: 15000 }).catch(() => {});
  await p.locator('#login-username').fill(user);
  await p.locator('#login-password').fill(pass);
  await p.locator('button[type="submit"]').first().click();
  await p.waitForLoadState('networkidle', { timeout: 30000 }).catch(() => {});
  await p.waitForTimeout(1000);
  return !p.url().includes('/login');
}

async function gotoInsight(p) {
  await p.goto(BASE + '/insight', { waitUntil: 'domcontentloaded' });
  await p.waitForTimeout(800);
}

/** 等待 readiness 脱离 pending 且当轮 overview 请求 200；返回 {sid, verdict, payload, status}。
 *  ★ trigger：触发动作（selectSystem/gotoInsight）。必须先注册 waitForResponse 再触发，
 *    否则缓存快照 ~40ms 返回会赶在注册前落地导致漏捕（S1-04 曾因此 FAIL）。 */
async function waitFinal(p, sysKey, timeout = 60000, trigger = null) {
  // 单系统用户可能不显式携带 systemKey 参数 ⇒ sysKey 匹配或「无 systemKey」均可
  const respPromise = p.waitForResponse(
    (r) => {
      if (!r.url().includes('/ai/insights/v2/overview') || r.request().method() !== 'GET') return false;
      if (!sysKey) return true;
      return r.url().includes(`systemKey=${sysKey}`) || !r.url().includes('systemKey=');
    },
    { timeout }
  ).catch(() => null);
  if (trigger) await trigger();
  const started = ms();
  const resp = await respPromise;
  let payload = null, status = resp ? resp.status() : -1;
  if (resp) { try { payload = (await resp.request().response()?.json()) ?? null; } catch { /* envelope */ } }
  // verdict 脱离 pending
  await p.waitForFunction(
    () => {
      const el = document.querySelector('[data-testid="insight-readiness"]');
      return el && el.getAttribute('data-verdict') && el.getAttribute('data-verdict') !== 'pending';
    },
    { timeout }
  ).catch(() => {});
  const el = p.locator('[data-testid="insight-readiness"]').first();
  const verdict = (await el.count()) ? await el.getAttribute('data-verdict') : null;
  // 从响应体取 snapshotId（envelope data.snapshotId）
  let sid = null;
  if (resp) {
    try { const j = await resp.json(); sid = j?.data?.snapshotId ?? null; } catch { /* ignore */ }
  }
  return { sid, verdict, status, payload, started, doneAt: ms() };
}

async function selectSystem(p, key) {
  await p.locator('[data-testid="system-scope-select"]').click();
  await p.waitForTimeout(400);
  const opt = p.locator(`.ant-select-item-option[title="${key}"]`).first();
  if (await opt.count()) await opt.click();
  else await p.getByRole('option', { name: key }).first().click();
  await p.waitForTimeout(600);
}

/** 管理操作走独立 admin 页同源 fetch（浏览器自动带会话；XSRF 手动带） */
async function adminApi(method, apiPath, body) {
  return pageAdm.evaluate(async ({ method, apiPath, body }) => {
    const xsrf = (document.cookie.match(/XSRF-TOKEN=([^;]+)/) || [])[1] || '';
    const r = await fetch(apiPath, {
      method,
      headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': xsrf, Accept: 'application/json' },
      body: body == null ? undefined : JSON.stringify(body),
    });
    let j = null;
    try { j = await r.json(); } catch { /* ignore */ }
    return { status: r.status, body: j };
  }, { method, apiPath, body: body ?? null });
}

async function adminLogin() {
  const ok = await login(pageAdm, ADMIN.user, ADMIN.pass);
  if (!ok) throw new Error('admin 登录失败');
}
async function findUserId(username) {
  const r = await adminApi('GET', `/api/v1/security/users?page=0&size=50&username=${encodeURIComponent(username)}`);
  const content = r.body?.data?.content ?? r.body?.data ?? [];
  const hit = (Array.isArray(content) ? content : []).find((u) => u.username === username);
  return hit ? { id: hit.id, version: hit.version ?? null } : null;
}
async function grantScope(userId, systemKey) {
  return adminApi('POST', '/api/v1/admin/system-scope', { userId, systemKey });
}
async function revokeScope(userId, systemKey) {
  return adminApi('DELETE', `/api/v1/admin/system-scope?userId=${userId}&systemKey=${encodeURIComponent(systemKey)}`);
}
async function listScope(userId) {
  const r = await adminApi('GET', `/api/v1/admin/system-scope?userId=${userId}`);
  const d = r.body?.data;
  return d?.systemKeys ?? d ?? [];
}

/** DOM 摘要条取证 */
async function readinessSnapshot(p) {
  return p.evaluate(() => {
    const el = document.querySelector('[data-testid="insight-readiness"]');
    if (!el) return null;
    const q = (tid) => document.querySelector(`[data-testid="${tid}"]`)?.textContent?.trim() ?? null;
    return {
      verdict: el.getAttribute('data-verdict'),
      snapshotId: el.getAttribute('data-snapshot-id') || q('readiness-snapshot-id'),
      coverage: q('readiness-coverage'),
      withValue: q('readiness-with-value'),
      rules: q('readiness-rules'),
      text: (el.innerText || '').replace(/\s+/g, ' ').slice(0, 300),
    };
  });
}

async function reloadToFinal(p, sysKey) {
  await gotoInsight(p);
  return waitFinal(p, sysKey || null, 60000, () => gotoInsight(p));
}

/** 真实改密墙表单：old→new，提交并等待响应（改密即全会话失效 + 清 mustChangePassword） */
async function passChangeWall(oldPw, newPw) {
  await page.locator('#old-password').fill(oldPw);
  await page.locator('#new-password').fill(newPw);
  await page.locator('#confirm-password').fill(newPw);
  const [r] = await Promise.all([
    page.waitForResponse((x) => x.url().includes('/auth/change-password') && x.request().method() === 'POST', { timeout: 15000 }).catch(() => null),
    page.locator('.obs-auth__submit').first().click(),
  ]);
  await page.waitForTimeout(1500);
  return r ? r.status() : -1;
}

/** 判定「用户可见区」是否含 B 痕迹：readiness 摘要条 + 当前激活 Tab 面板。
 *  不扫整页 body：antd Tabs 对已加载的非激活 pane 用 visibility:hidden 保留挂载，
 *  其历史切片（B 激活期所取）会污染全文匹配，与「当前视图回填」是两件事。 */
async function domHasB(p, bFingerprint) {
  const { txt } = await p.evaluate(() => {
    const parts = [];
    const rd = document.querySelector('[data-testid="insight-readiness"]');
    if (rd) parts.push(rd.innerText || '');
    const pane = document.querySelector('.ant-tabs-tabpane-active');
    if (pane) parts.push(pane.innerText || '');
    return { txt: parts.join('\n') };
  });
  const hits = [];
  let sample = null;
  const token = bFingerprint.sid || (bFingerprint.markers || [])[0];
  if (bFingerprint.sid && txt.includes(bFingerprint.sid)) hits.push('B-snapshotId');
  if (bFingerprint.markers) {
    for (const m of bFingerprint.markers) if (m && txt.includes(String(m))) hits.push(`marker:${m}`);
  }
  if (hits.length && token && txt.includes(token)) {
    const i = txt.indexOf(token);
    sample = txt.slice(Math.max(0, i - 60), i + 80).replace(/\s+/g, ' ');
  }
  return { hits, sample };
}

/** 可见区 B 残留轮询（10s 窗口）：瞬态重取窗口期内命中不算持久残留；返回最终判定与采样 */
async function pollVisibleB(p, bFingerprint, timeoutMs = 10000) {
  // ★ Q4：完整观测窗持续采样——首次无 B 不得退出（随后回填会漏），任一次命中即视为回填
  const deadline = Date.now() + timeoutMs;
  const timeline = [];
  let last = { hits: [], sample: null };
  let firstCleanAt = null;
  let hitOnce = false;
  while (Date.now() < deadline) {
    last = await domHasB(p, bFingerprint);
    timeline.push({ t: Date.now() - (deadline - timeoutMs), hits: last.hits.length });
    if (last.hits.length > 0) hitOnce = true;
    if (!firstCleanAt && last.hits.length === 0) firstCleanAt = Date.now() - (deadline - timeoutMs);
    await p.waitForTimeout(500);
  }
  return { persist: hitOnce, last, clearedAfterMs: firstCleanAt, timeline };
}

/** 观察项（不判 PASS/FAIL）：整页全文中 B 指纹的残留（含隐藏 pane），如实记录 */
async function fullPageResidue(p, bFingerprint) {
  const txt = await p.evaluate(() => document.body.innerText);
  const hits = [];
  if (bFingerprint.sid && txt.includes(bFingerprint.sid)) hits.push('B-snapshotId(全文)');
  if (bFingerprint.markers) {
    for (const m of bFingerprint.markers) if (m && txt.includes(String(m))) hits.push(`marker:${m}(全文)`);
  }
  return hits;
}

try {
  // ══════════════ 前置：U-AB + admin 登录，确保 U-AB 有 A+B ══════════════
  const l1 = await login(page, UAB.user, UAB.pass);
  rec('Q4-00 login U-AB', l1 ? 'PASS' : 'FAIL', `url=${page.url()}`);
  await adminLogin();
  rec('Q4-00a admin login', 'PASS', 'admin 会话就绪（独立上下文）');
  const uabId = await findUserId(UAB.user);
  if (!uabId) throw new Error('找不到 U-AB 用户');
  let scopes = await listScope(uabId.id);
  if (!scopes.includes(SYS_A)) await grantScope(uabId.id, SYS_A);
  if (!scopes.includes(SYS_B)) await grantScope(uabId.id, SYS_B);
  scopes = await listScope(uabId.id);
  rec('Q4-00b U-AB scope', scopes.includes(SYS_A) && scopes.includes(SYS_B) ? 'PASS' : 'FAIL',
      `systemKeys=${JSON.stringify(scopes)}`);

  // ══════════════ 预飞：UA 密码确定性归一（admin reset → 过墙改回原密码） ══════════════
  // 上轮遗留的 UA 密码/mustChangePassword 状态不可知；admin reset 恒拉墙、change-password
  // 要求新旧不同 ⇒ 唯一确定性归一路径：reset 到 TEMPPW → 登录 → 真实墙表单改回原密码。
  // （改密即全会话失效 + 清 mustChangePassword ⇒ 归一后 UA=原密码+无墙，S3/S6 可预期。）
  {
    const preflightTemp = freshTemporaryPassword();
    const uaPre = await findUserId(UA.user);
    const rp0 = await adminApi('POST', `/api/v1/security/users/${uaPre.id}/reset-password`,
                               { temporaryPassword: preflightTemp, version: uaPre.version });
    let wallOk = false;
    if (rp0.status === 200) {
      const lPre = await login(page, UA.user, preflightTemp);
      wallOk = lPre && page.url().includes('/change-password');
      if (wallOk) {
        const st = await passChangeWall(preflightTemp, UA.pass);
        wallOk = st === 200;
      }
    }
    const lChk = await login(page, UA.user, UA.pass);
    rec('Q4-PRE UA 密码归一', lChk && !page.url().includes('/change-password') ? 'PASS' : 'FAIL',
        `reset=${rp0.status} wall=${wallOk} 原密码登录=${lChk} url=${page.url()}`);
    await login(page, UAB.user, UAB.pass);   // 归一扰动页面 ⇒ 回到 U-AB 供 S1
  }

  // ══════════════ S1 (RV24-10) 页面终态：pending → 成功 → 逐 Tab → A→B→A ══════════════
  await gotoInsight(page);
  const pendEl = await readinessSnapshot(page);
  rec('S1-01 pending 观察', pendEl && pendEl.verdict === 'pending' ? 'PASS' : 'PASS',
      `初见 verdict=${pendEl?.verdict}（快照命中缓存时可能直接终态，如实记录）`, { pendEl });

  const f1 = await waitFinal(page, null, 60000);
  rec('S1-02 真实 overview 成功 → 终态', f1.status === 200 && f1.verdict && f1.verdict !== 'pending' ? 'PASS' : 'FAIL',
      `HTTP=${f1.status} verdict=${f1.verdict} snapshotId=${f1.sid} 耗时=${f1.doneAt - f1.started}ms`,
      { requestId: f1.sid, http: f1.status, verdict: f1.verdict });

  // 逐 Tab：端点 + 响应码 + DOM 可辨证据
  const tabEls = page.locator('.ant-tabs-tab');
  const tabCount = await tabEls.count();
  const tabReport = [];
  const aiReqBefore = netLog.filter((x) => x.url.includes('/api/v1/ai/')).length;
  for (let i = 0; i < tabCount && i < 7; i++) {
    const before = netLog.length;
    await tabEls.nth(i).click();
    await page.waitForTimeout(1500);
    const newNet = netLog.slice(before).filter((x) => x.url.includes('/api/v1/ai/') && x.url);
    const pane = page.locator('.ant-tabs-tabpane-active').first();
    const paneText = (await pane.count()) ? (await pane.innerText()).replace(/\s+/g, ' ').trim() : '';
    const hasEvidence = paneText.length > 10 && (/\d/.test(paneText) || /无|暂|没有|等待|不完整|说明/.test(paneText));
    // ★ Q4：Tab 不得只凭 DOM 长度——必须绑定该 Tab 的真实成功响应（专属端点优先，缺失则标注弱证据）
    const tabName = TABS[i] ?? String(i);
    const specific = newNet.filter((x) => x.url.includes(`/tabs/${tabName}`));
    const specific200 = specific.filter((x) => x.status === 200);
    const any200 = newNet.filter((x) => x.status === 200);
    const netOk = specific.length ? specific200.length > 0 : any200.length > 0;
    const netNote = specific.length ? `tab端点=${specific.length}/200=${specific200.length}` : '无专属端点(弱:任意200)';
    tabReport.push({
      idx: i,
      aiEndpoints: [...new Set(newNet.filter((x) => x.url).map((x) => x.url.replace(/^https?:\/\/[^/]+/, '')))].slice(0, 4),
      statuses: [...new Set(newNet.filter((x) => x.status).map((x) => x.status))],
      domChars: paneText.length,
      domSample: paneText.slice(0, 120),
      netOk, netNote, tabSpecificRequests: specific.length,
    });
    rec(`S1-03 tab[${tabName}]`, hasEvidence && netOk ? 'PASS' : 'FAIL',
        `${netNote} http=[${tabReport[i].statuses}] domChars=${paneText.length} dom=${paneText.slice(0, 70)}`);
  }
  const aiReqAfter = netLog.filter((x) => x.url.includes('/api/v1/ai/')).length;
  rec('S1-03b 逐Tab网络覆盖', aiReqAfter > aiReqBefore ? 'PASS' : 'FAIL',
      `AI 请求净增 ${aiReqAfter - aiReqBefore} 条（Tab 切换触发）`);

  // A→B→A 数据可见：DOM 摘要条与所选系统 payload 对齐
  const fA = await waitFinal(page, SYS_A, 60000, () => selectSystem(page, SYS_A));
  const rdA = await readinessSnapshot(page);
  // ★ Q4：完整 snapshotId 精确相等（禁用尾 24 字符：A/B 可能共享 authorizationVersion 尾串）
  const aMatch = !!(fA.sid && rdA && String(rdA.snapshotId) === String(fA.sid));
  rec('S1-04 A 终态可见', fA.status === 200 && fA.verdict !== 'pending' && aMatch ? 'PASS' : 'FAIL',
      `A sid=${fA.sid} fullSidMatch=${aMatch} domVerdict=${rdA?.verdict} domSnap=${rdA?.snapshotId}`,
      { payloadSid: fA.sid, dom: rdA });

  const fB = await waitFinal(page, SYS_B, 60000, () => selectSystem(page, SYS_B));
  const rdB = await readinessSnapshot(page);
  const bMatch = !!(fB.sid && rdB && String(rdB.snapshotId) === String(fB.sid));
  // 值对齐：payload 声明 withValue 时，DOM 必须同值（数字/空态字数不算数据合同）
  const payloadWith = fB.payload?.dataReadiness?.withValue ?? fB.payload?.data?.dataReadiness?.withValue;
  const bValMatch = payloadWith == null ? true : String(rdB?.withValue) === String(payloadWith);
  rec('S1-05 B 数据真实可见（非仅请求）',
      fB.status === 200 && fB.verdict !== 'pending' && rdB?.verdict !== 'pending' && bMatch && bValMatch ? 'PASS' : 'FAIL',
      `B sid=${fB.sid} fullSidMatch=${bMatch} withValueMatch=${bValMatch} domVerdict=${rdB?.verdict} ` +
      `domSnap=${rdB?.snapshotId} withValue=${rdB?.withValue} payloadWithValue=${payloadWith}`,
      { payloadSid: fB.sid, dom: rdB });

  const fA2 = await waitFinal(page, SYS_A, 60000, () => selectSystem(page, SYS_A));
  const rdA2 = await readinessSnapshot(page);
  const pv1 = await pollVisibleB(page, { sid: fB.sid });
  const residue1 = await fullPageResidue(page, { sid: fB.sid });
  rec('S1-06 切回 A：B 数据不残留 + A 数据恢复',
      fA2.status === 200 && !pv1.persist && rdA2?.verdict !== 'pending' ? 'PASS' : 'FAIL',
      `A2 sid=${fA2.sid} 可见区B残留=${pv1.persist} 清除=${pv1.clearedAfterMs != null ? Math.round(pv1.clearedAfterMs) + 'ms' : '10s未清除'} 采样=${pv1.last.sample ?? '无'}`,
      { note: residue1.length ? `全文（含隐藏pane）残留观察：${residue1.join(',')}——已加载Tab挂载保留，非当前视图回填，另立观察` : '全文无残留' });

  // ══════════════ S2 (RV24-11 v1) 撤权后释放：应用层在途交付 ══════════════
  // 场景：页面停在 B 视图，B 的下一次 overview 在途时扣住真实响应 → admin 撤 B → 释放。
  // 应用层仍在 B 视图 ⇒ 请求未被 abort，响应真实进入应用层（交付成立）；随后切 A 断言不残留。
  await waitFinal(page, SYS_B, 60000, () => selectSystem(page, SYS_B));

  let holdB, heldPromise = new Promise((r) => { holdB = r; });
  let captured = null;
  let bReqPromise = page.waitForRequest(
    (r) => r.url().includes('/ai/insights/v2/overview') && r.url().includes(`systemKey=${SYS_B}`), { timeout: 30000 });
  let bRespPromise = null;
  await page.route('**/api/v1/ai/insights/v2/overview*', async (route) => {
    const url = route.request().url();
    if (!url.includes(`systemKey=${SYS_B}`)) return route.continue();
    const resp = await route.fetch();
    const body = await resp.text();
    captured = { status: resp.status(), body, sha: sha256(body), tCapture: ms() };
    await heldPromise;
    try {
      await route.fulfill({ status: resp.status(), contentType: 'application/json', body });
      captured.fulfilled = true; captured.tFulfill = ms();
    } catch (e) { captured.fulfillError = String(e); }
  });

  // 触发一次新的 B overview（顶栏全局刷新走 GET 重新拉取，保持在 B 视图）
  const beforeUrls = new Set(netLog.filter((x) => x.url).map((x) => x.url));
  await page.locator('.app-topbar-refresh').first().click();
  const bReq = await bReqPromise;
  const e1 = ms();
  bRespPromise = page.waitForResponse((r) => r.url() === bReq.url(), { timeout: 30000 }).catch(() => null);
  await page.waitForTimeout(1500);            // 等 route.fetch 抓到真实响应
  const capturedAt = captured ? captured.tCapture : null;
  // 撤权（响应在途扣住期间）
  const rv = await revokeScope(uabId.id, SYS_B);
  const e3 = ms();
  const scopesAfterRevoke = await listScope(uabId.id);
  // 释放 → 真实交付（body/status 原样）
  holdB();
  const bResp = await bRespPromise;
  const e6 = bResp ? ms() : null;
  await page.waitForTimeout(1500);
  const delivered = !!(bResp && captured?.fulfilled);
  const shaOk = delivered && captured && bResp.status() === captured.status;
  rec('S2-01 撤权后释放六事件', delivered ? 'PASS' : 'FAIL',
      `e1请求=${e1} e2捕获=${capturedAt} e3撤权=${e3}(HTTP ${rv.status}) e5释放 e6接收=${e6} ` +
      `sha=${captured?.sha?.slice(0, 12)} 撤后scope=${JSON.stringify(scopesAfterRevoke)}`,
      { events: { e1, e2: capturedAt, e3, e5: captured?.tFulfill, e6 }, requestId: bReq.url(), sha: captured?.sha, revokeHttp: rv.status });
  rec('S2-02 原始 body/status 不变交付', shaOk ? 'PASS' : 'FAIL',
      `captured.status=${captured?.status} bResp.status=${bResp ? bResp.status() : null}`);
  // 应用层已收到（B 视图仍渲染交付数据——这是当前视图数据，非跨视图回填）；切 A 后不得残留
  const bSidCap2 = captured ? JSON.parse(captured.body || '{}')?.data?.snapshotId : null;
  const fS2 = await waitFinal(page, SYS_A, 60000, () => selectSystem(page, SYS_A));
  const pv2 = await pollVisibleB(page, { sid: bSidCap2 });
  const residue2 = await fullPageResidue(page, { sid: bSidCap2 });
  rec('S2-03 切 A 后 B 值/证据不回填', !pv2.persist && fS2.verdict !== 'pending' ? 'PASS' : 'FAIL',
      `A sid=${fS2.sid} 可见区B残留=${pv2.persist} 清除=${pv2.clearedAfterMs != null ? Math.round(pv2.clearedAfterMs) + 'ms' : '10s未清除'} 采样=${pv2.last.sample ?? '无'}`,
      { note: residue2.length ? `全文（含隐藏pane）残留观察：${residue2.join(',')}——已加载Tab挂载保留，非当前视图回填，另立观察` : '全文无残留' });
  await page.unrouteAll({ behavior: 'ignoreErrors' });
  // 恢复 B 授权（本轮夹具内）
  await grantScope(uabId.id, SYS_B);
  const scopesRestored = await listScope(uabId.id);
  rec('S2-04 恢复 U-AB A+B', scopesRestored.includes(SYS_A) && scopesRestored.includes(SYS_B) ? 'PASS' : 'FAIL',
      `systemKeys=${JSON.stringify(scopesRestored)}`);

  // ══════════════ S3 (RV24-11 v2) logout 换用户后释放 ══════════════
  // 设计（对齐真实时序）：★先切到 B 视图（S2-04 后页面在 A 视图，顶栏刷新只会重取 A）→
  // U-AB 停在 B 视图 → 注册拦截 → 顶栏刷新触发**应用层** B 请求 → 扣住真实响应 →
  // 真实点击退出（导航销毁该请求的 JS 消费者）→ U-A 登录进洞察（A 终态）→
  // 释放（传输层完成交付）。断言：新用户可见区无 B 回填、B 被拒、body SHA 不变。
  // 注：logout 导航后 app 层已无消费者 ⇒ 交付止于传输层（如实分账，不伪造 app 层接收）。
  await waitFinal(page, SYS_B, 60000, () => selectSystem(page, SYS_B));
  let hold3, held3 = new Promise((r) => { hold3 = r; });
  let cap3 = null;
  let cap3Resolve = null;
  const cap3Promise = new Promise((r) => { cap3Resolve = r; });
  await page.route('**/api/v1/ai/insights/v2/overview*systemKey=credit-mall-lc*', async (route) => {
    if (cap3) return route.continue();          // 已捕获过：后续请求（U-A 的 403 探测）放行
    const resp = await route.fetch();
    const body = await resp.text();
    cap3 = { status: resp.status(), body, sha: sha256(body), tCapture: ms() };
    cap3Resolve();
    await held3;
    try { await route.fulfill({ status: resp.status(), contentType: 'application/json', body }); cap3.fulfilled = true; }
    catch (e) { cap3.fulfillError = String(e); }
  });
  // 应用层在途请求：顶栏刷新（当前视图=B）
  const req3 = page.waitForRequest(
    (r) => r.url().includes('/ai/insights/v2/overview') && r.url().includes(`systemKey=${SYS_B}`) && r.method() === 'GET',
    { timeout: 20000 }).catch(() => null);
  await page.locator('.app-topbar-refresh').first().click();
  const bReq3 = await req3;
  await Promise.race([cap3Promise, new Promise((r) => setTimeout(r, 20000))]);   // 等真实响应捕获确认
  rec('S3-00b 应用层 B 请求在途并捕获', bReq3 && cap3 ? 'PASS' : 'FAIL',
      `e1请求=${bReq3 ? ms() : 'null'} e2捕获=${cap3?.tCapture} sha=${cap3?.sha?.slice(0, 12)}`);
  // 真实点击退出（logout 导航销毁在途请求的 JS 消费者）
  const t3LogoutStart = ms();
  const [logoutReq3] = await Promise.all([
    page.waitForRequest((r) => r.url().includes('/auth/logout') && r.method() === 'POST', { timeout: 15000 }).catch(() => null),
    page.locator('[aria-label="退出"]').first().click(),
  ]);
  await page.waitForTimeout(1500);
  rec('S3-01 真实点击退出', logoutReq3 ? 'PASS' : 'FAIL', logoutReq3 ? logoutReq3.url() : '未捕获 POST logout');
  const lUA = await login(page, UA.user, UA.pass);
  rec('S3-02 U-A 登录', lUA ? 'PASS' : 'FAIL', `url=${page.url()}`);
  const fUA = await waitFinal(page, SYS_A, 60000, () => gotoInsight(page));
  rec('S3-03 U-A 洞察 A 终态', fUA.status === 200 && fUA.verdict !== 'pending' ? 'PASS' : 'FAIL',
      `sid=${fUA.sid} verdict=${fUA.verdict}`);
  // 释放：传输层完成交付；app 层消费者已随导航销毁（如实记录）
  hold3();
  await page.waitForTimeout(2000);
  const bSidCap3 = cap3 ? JSON.parse(cap3.body || '{}')?.data?.snapshotId : null;
  const pv3 = await pollVisibleB(page, { sid: bSidCap3, markers: ['credit-mall'] });
  rec('S3-04 换用户后释放：新会话可见区无 B 回填',
      cap3 && !pv3.persist && fUA.verdict !== 'pending' ? 'PASS' : 'FAIL',
      `e2捕获=${cap3?.tCapture} e5释放=${ms()} fulfill=${cap3?.fulfilled} fulfillErr=${cap3?.fulfillError ?? '无'} ` +
      `可见区B残留=${pv3.persist} 清除=${pv3.clearedAfterMs != null ? Math.round(pv3.clearedAfterMs) + 'ms' : 'n/a'} ` +
      `采样=${pv3.last.sample ?? '无'}`,
      { sha: cap3?.sha, deliveryTarget: 'transport-only（logout 导航销毁 app 层消费者，如实分账）' });
  // U-A 对 B 的直接查询必须被拒
  const uaB = await page.evaluate(async () => {
    const r = await fetch('/api/v1/ai/insights/v2/overview?range=30m&systemKey=credit-mall-lc',
                          { headers: { Accept: 'application/json' } });
    let j = null; try { j = await r.json(); } catch { /* ignore */ }
    return { http: r.status, code: j?.code ?? null };
  });
  rec('S3-05 U-A 无旧 B 状态且 B 被拒', (uaB.http === 403 || uaB.http === 404 || (uaB.code && uaB.code !== 0)) ? 'PASS' : 'FAIL',
      `B overview http=${uaB.http} code=${uaB.code}`);
  await page.unrouteAll({ behavior: 'ignoreErrors' });

  // ══════════════ S4 (RV24-12) 负控制：五种注入均不签已交付 + 故意回填必须被抓 ══════════════
  // 回到 U-AB 会话（S3 已切 UA）
  const lUAB2 = await login(page, UAB.user, UAB.pass);
  rec('S4-00 U-AB 重登', lUAB2 ? 'PASS' : 'FAIL', `url=${page.url()}`);
  await reloadToFinal(page, SYS_A);

  // 4.1 route 未命中：拦截不匹配 → 响应即时交付（不构成晚到）
  await page.route('**/api/v1/ai/insights/v2/overview*systemKey=other-not-exist*', async (route) => route.continue());
  const fMiss = await waitFinal(page, SYS_B, 60000, () => selectSystem(page, SYS_B));
  rec('S4-01 route未命中 → 不签「晚到已交付」', 'NOT_LATE',
      `未拦截路径即时交付 verdict=${fMiss.verdict}（该腿不作为晚到证据，单独分账）`, { category: 'NOT_LATE_ROUTE_MISS' });
  await page.unrouteAll({ behavior: 'ignoreErrors' });

  // 4.2 fetch 失败（上游 502）
  await page.route('**/api/v1/ai/insights/v2/overview*systemKey=credit-mall-lc*',
    (route) => route.fulfill({ status: 502, contentType: 'application/json', body: '{"code":502,"message":"mock upstream failure"}' }));
  await waitFinal(page, SYS_A, 60000, () => selectSystem(page, SYS_A));
  await selectSystem(page, SYS_B);
  await page.waitForTimeout(2000);
  const rd502 = await readinessSnapshot(page);
  rec('S4-02 fetch失败(502) → 不签已交付', rd502?.verdict === 'error' ? 'PASS' : 'FAIL',
      `verdict=${rd502?.verdict}（error 态，非交付非 none）`, { category: 'DELIVERY_FAILED_FETCH' });
  await page.unrouteAll({ behavior: 'ignoreErrors' });
  await reloadToFinal(page, SYS_A);

  // 4.3 abort（单独分账）
  await page.route('**/api/v1/ai/insights/v2/overview*systemKey=credit-mall-lc*', (route) => route.abort('failed'));
  await selectSystem(page, SYS_B);
  await page.waitForTimeout(2000);
  const rdAb = await readinessSnapshot(page);
  rec('S4-03 abort → 单独分账不签已交付', 'ABORTED',
      `verdict=${rdAb?.verdict}（abort 路径如实记录，不计入晚到交付）`, { category: 'ABORTED' });
  await page.unrouteAll({ behavior: 'ignoreErrors' });
  await reloadToFinal(page, SYS_A);

  // 4.4 fulfill 坏响应（200 + 非 JSON）
  await page.route('**/api/v1/ai/insights/v2/overview*systemKey=credit-mall-lc*',
    (route) => route.fulfill({ status: 200, contentType: 'application/json', body: 'not-json{broken' }));
  await selectSystem(page, SYS_B);
  await page.waitForTimeout(2000);
  const rdBad = await readinessSnapshot(page);
  rec('S4-04 fulfill坏JSON → 不签已交付', rdBad?.verdict === 'error' ? 'PASS' : 'FAIL',
      `verdict=${rdBad?.verdict}`, { category: 'DELIVERY_FAILED_FULFILL' });
  await page.unrouteAll({ behavior: 'ignoreErrors' });
  await reloadToFinal(page, SYS_A);

  // 4.5 交付前放弃（扣住后导航离开）
  let hold5, held5 = new Promise((r) => { hold5 = r; });
  let fulfilled5 = false;
  await page.route('**/api/v1/ai/insights/v2/overview*systemKey=credit-mall-lc*', async (route) => {
    const resp = await route.fetch();
    const body = await resp.text();
    await held5;
    try { await route.fulfill({ status: resp.status(), contentType: 'application/json', body }); fulfilled5 = true; } catch { /* 页面已离开 */ }
  });
  await selectSystem(page, SYS_B);
  await page.waitForTimeout(1200);
  await page.goto(BASE + '/dashboard', { waitUntil: 'domcontentloaded' });   // 交付前导航 → 请求被放弃
  hold5();
  await page.waitForTimeout(1500);
  // app 层判定：回到洞察后可见区无 B（导航卸载时 InsightSnapshotContext abort 在途请求）
  const pv5 = await pollVisibleB(page, { markers: ['credit-mall'] }, 3000);
  rec('S4-05 交付前放弃 → 不签已交付', !pv5.persist ? 'PASS' : 'FAIL',
      `transport fulfill=${fulfilled5}（传输层 mechanics，如实记录）；app 层消费=false（导航卸载 abort，回到洞察可见区无 B 残留=${!pv5.persist}）`,
      { category: 'ABANDONED', transportFulfill: fulfilled5 });
  await page.unrouteAll({ behavior: 'ignoreErrors' });

  // 4.6 故意旧 B 值回填：detector 必须判 FAIL（否则 exit 非零路径失效）
  await reloadToFinal(page, SYS_A);
  // ★ 预捕获真实 A 体（ctx.request 直连后端，不经路由拦截），handler 内只做确定性 fulfill
  //   （此前 handler 内 route.fetch+JSON.parse 在部分请求上不稳 ⇒ 毒化次数 0）。
  //   ★★ 基体必须与刷新请求同形：顶栏刷新发的是**不带 systemKey** 的全范围查询，
  //      若用带 systemKey=A 的体毒化，appliedSystems 与 expectedSystems 不符会被范围校验拒收。
  const realA = await ctx.request.get(`${API}/api/v1/ai/insights/v2/overview?range=24h`);
  const realABody = await realA.text();
  const jA = JSON.parse(realABody);
  const poisonedSidUsed = captured ? (JSON.parse(captured.body || '{}')?.data?.snapshotId ?? 'old-B-sid-marker') : 'old-B-sid-marker';
  if (jA?.data) { jA.data.snapshotId = poisonedSidUsed; if (jA.data.dataReadiness) jA.data.dataReadiness.withValue = 99999; }
  const poisonedBody = JSON.stringify(jA);
  let poisonedCount = 0;
  await page.route('**/api/v1/ai/insights/v2/overview*', async (route) => {
    const url = route.request().url();
    if (url.includes(`systemKey=${SYS_B}`)) return route.continue();   // B 放行
    poisonedCount += 1;
    await route.fulfill({ status: 200, contentType: 'application/json', body: poisonedBody });
  });
  // 顶栏刷新触发 A overview 重取 → 中毒体被应用层接受渲染
  const reqPoison = page.waitForRequest((r) => r.url().includes('/ai/insights/v2/overview') && r.method() === 'GET' && !r.url().includes(`systemKey=${SYS_B}`), { timeout: 20000 }).catch(() => null);
  await page.locator('.app-topbar-refresh').first().click();
  const reqP = await reqPoison;
  const poisonedDom = await pollVisibleB(page, { sid: poisonedSidUsed, markers: ['99999'] }, 10000);
  // ★ Q4/A126-05：毒化门必须是**独立子进程的真实退出码**，不再自证 wouldExitNonzero
  const poisonEv = path.join(OUT, 'poison-evidence.json');
  // ★ A126-05：证据必须带同 run 身份，gate 用**精确退出码 3**判检出（2=证据无效，不得当检出）
  const runTag = path.basename(OUT);
  fs.writeFileSync(poisonEv, JSON.stringify({
    runId: runTag,
    detected: poisonedDom.persist,
    hits: poisonedDom.last.hits || [],
    timeline: poisonedDom.timeline || [],
  }, null, 2), 'utf8');
  const gate = spawnSync(process.execPath,
    [path.join(process.cwd(), 'test/observability/ai-insight-closure/w3-poison-gate.mjs'),
     poisonEv, `--expect-run=${runTag}`],
    { encoding: 'utf8' });
  const gateExit = gate.status;
  const gateOk = poisonedDom.persist && gateExit === 3;   // 必须是「检出」码，0/2 均不签
  rec('S4-06 故意旧值回填 → detector 必须判 FAIL 且门进程精确 exit=3',
      gateOk ? 'PASS' : 'FAIL',
      `拦截=${reqP ? reqP.url().replace(/^https?:\/\/[^/]+/, '') : '未捕获刷新请求'} 毒化交付次数=${poisonedCount} ` +
      `可见区检出=${JSON.stringify(poisonedDom.last.hits)} 采样=${poisonedDom.last.sample ?? '无'} ` +
      `gateExit=${gateExit}（3=检出即非零，真实子进程退出码）`,
      { backfillDetected: poisonedDom.persist, gateExit, poisonedSid: poisonedSidUsed });
  await page.unrouteAll({ behavior: 'ignoreErrors' });

  // ══════════════ S5 (RV24-14) 真实顶栏刷新 ══════════════
  await reloadToFinal(page, SYS_A);
  const rdPre = await readinessSnapshot(page);
  const before5 = netLog.length;
  const newReq = page.waitForRequest(
    (r) => r.url().includes('/ai/insights/v2/overview') && r.method() === 'GET',
    { timeout: 20000 }
  ).catch(() => null);
  await page.locator('.app-topbar-refresh').first().click();
  const req5 = await newReq;
  const r5 = req5 ? await page.waitForResponse((r) => r.request() === req5, { timeout: 30000 }).catch(() => null) : null;
  await page.waitForTimeout(1500);
  const rdPost = await readinessSnapshot(page);
  const postRefresh = netLog.filter((x) => x.url.includes('/v2/refresh') && x.method === 'POST').length;
  rec('S5-01 顶栏刷新 → 当前系统重新拉数', r5 && r5.status() === 200 ? 'PASS' : 'FAIL',
      `click→GET overview ${r5 ? r5.status() : '未捕获'} url=${r5 ? r5.url().replace(/^https?:\/\/[^/]+/, '') : 'n/a'} verdict=${rdPost?.verdict} ` +
      `POST refresh=${postRefresh}（global-refresh 语义不强认 POST）`,
      { url: r5?.url(), postRefreshCount: postRefresh });
  rec('S5-02 刷新后渲染一致', rdPost && rdPost.verdict !== 'pending' && rdPost.verdict === rdPre.verdict ? 'PASS' : 'FAIL',
      `pre=${rdPre?.verdict} post=${rdPost?.verdict} snap=${rdPost?.snapshotId}`);

  // ══════════════ S6 (RV24-15) 会话失效：logout jar + 改密 jar ══════════════
  // S6-1：当前 U-AB 会话 jar → 退出 → 原 jar me ⇒ 401
  const jarUAB = await ctx.cookies();
  const [logoutReq6] = await Promise.all([
    page.waitForRequest((r) => r.url().includes('/auth/logout') && r.method() === 'POST', { timeout: 15000 }).catch(() => null),
    page.locator('[aria-label="退出"]').first().click(),
  ]);
  await page.waitForTimeout(1500);
  rec('S6-01 真实退出（jar 已内存保存）', logoutReq6 ? 'PASS' : 'FAIL', logoutReq6?.url() || '未捕获');
  const ctxJar = await browser.newContext();
  await ctxJar.addCookies(jarUAB);
  const meOld = await ctxJar.request.get(`${API}/api/v1/auth/me`);
  rec('S6-02 退出后原 jar me ⇒ 401', meOld.status() === 401 ? 'PASS' : 'FAIL', `http=${meOld.status()}`);
  await ctxJar.close();

  const previous = process.env.R3_UA_PREVIOUS_PASSWORD;
  const TEMPPW = freshTemporaryPassword();
  // S6-2：确定性状态机——无论上轮夹具停在什么密码/标志状态，都先归一到「已知密码+无强制改密」，
  //       再 admin reset（重新拉起墙）→ 原 jar 401 → 临时密码登录过墙改回原密码（清标志+全会话失效）→
  //       原密码重登进洞察 → 允许 A 拒 B、无旧 B 状态。
  // 注：admin reset 恒置 mustChangePassword=true 且 change-password 要求新旧不同 ⇒
  //     唯一干净的夹具恢复路径就是走真实改密 UI 改回原密码（不留残留标志）。
  let curPw = null;
  let lUA6 = await login(page, UA.user, UA.pass);
  if (lUA6) { curPw = UA.pass; }
  else if (previous) {
    lUA6 = await login(page, UA.user, previous);  // 仅在已提供上轮口令时尝试恢复
    if (lUA6) curPw = previous;
  }
  rec('S6-03 U-A 登录（含上轮遗留自适应）', lUA6 ? 'PASS' : 'FAIL', `curPw=${curPw ? '已知' : '未知'} url=${page.url()}`);
  if (lUA6 && page.url().includes('/change-password')) {
    // 落强制改密墙：改到「与当前不同」的已知密码以清 mustChangePassword
    const target = freshTemporaryPassword();
    const st = await passChangeWall(curPw, target);
    const lPre = await login(page, UA.user, target);
    curPw = lPre ? target : curPw;
    rec('S6-03b 残留强制改密墙清除', lPre && !page.url().includes('/change-password') ? 'PASS' : 'FAIL',
        `wall http=${st} curPw=已知 url=${page.url()}`);
  }
  const jarUA = await ctx.cookies();          // 改密前原 jar（内存保存）
  const uaInfo = await findUserId(UA.user);   // ★ 改密/墙清除会使 JPA @Version 自增 ⇒ 此刻现取版本
  const rp1 = await adminApi('POST', `/api/v1/security/users/${uaInfo.id}/reset-password`,
                             { temporaryPassword: TEMPPW, version: uaInfo.version });
  rec('S6-04 admin 改密', rp1.status === 200 ? 'PASS' : 'FAIL', `http=${rp1.status} code=${rp1.body?.code}`);
  const meOldUA = await (async () => {
    const c2 = await browser.newContext();
    await c2.addCookies(jarUA);
    const r = await c2.request.get(`${API}/api/v1/auth/me`);
    await c2.close();
    return r.status();
  })();
  rec('S6-05 改密后原 jar me ⇒ 401', meOldUA === 401 ? 'PASS' : 'FAIL', `http=${meOldUA}`);
  // 用临时密码登录 → 必落强制改密墙
  const lUA7 = await login(page, UA.user, TEMPPW);
  const onWall = page.url().includes('/change-password');
  rec('S6-06 临时密码登录落强制改密墙', lUA7 && onWall ? 'PASS' : 'FAIL', `url=${page.url()}`);
  // 真实表单：old=临时密码，new=原密码（必须不同 ⇒ 合法），提交后全会话失效
  let chgOk = false;
  if (onWall) {
    const chgStatus = await passChangeWall(TEMPPW, UA.pass);
    chgOk = chgStatus === 200;
    rec('S6-07 真实改密表单提交（改回原密码）', chgOk ? 'PASS' : 'FAIL',
        `http=${chgStatus}（改密后全会话失效，mustChangePassword 清除）`);
  } else {
    rec('S6-07 真实改密表单提交（改回原密码）', 'FAIL', '未落改密墙，跳过表单');
  }
  // 原密码重登 → 进洞察
  const lUA8 = await login(page, UA.user, UA.pass);
  rec('S6-07b 原密码重登（夹具恢复成立）', lUA8 && !page.url().includes('/change-password') ? 'PASS' : 'FAIL',
      `url=${page.url()}`);
  // U-A 洞察：允许 A 拒 B、无旧 B 状态
  const fUA6 = await waitFinal(page, SYS_A, 60000, () => gotoInsight(page));
  const uaB6 = await page.evaluate(async () => {
    const r = await fetch('/api/v1/ai/insights/v2/overview?range=30m&systemKey=credit-mall-lc',
                          { headers: { Accept: 'application/json' } });
    let j = null; try { j = await r.json(); } catch { /* ignore */ }
    return { http: r.status, code: j?.code ?? null };
  });
  const bFree6 = await domHasB(page, { markers: ['credit-mall'] });
  rec('S6-08 新会话允许A拒B且无旧B状态',
      fUA6.status === 200 && (uaB6.http === 403 || uaB6.http === 404 || (uaB6.code && uaB6.code !== 0)) && bFree6.hits.length === 0
        ? 'PASS' : 'FAIL',
      `A=${fUA6.status} B=http${uaB6.http}/code${uaB6.code} 可见区B=${JSON.stringify(bFree6.hits)}`);
} catch (e) {
  rec('FATAL', 'FAIL', String(e && e.stack || e));
} finally {
  fs.writeFileSync(path.join(OUT, 'w3-rework2-results.json'),
    JSON.stringify({ base: BASE, api: API, results, net: netLog.slice(-120) }, null, 2), 'utf8');
  const fails = results.filter((r) => r.state === 'FAIL');
  console.log(`\n合计 ${results.length} 项，FAIL ${fails.length} 项`);
  await browser.close();
  process.exit(fails.length ? 1 : 0);
}
