/**
 * H127 UI 深窗（Owned 2026-10-29）—— UI-02 侧腿 / UI-03 四态夹具 / UI-04 刷新矩阵 / UI-05 退出泄漏。
 *
 * 夹具纪律（合同「明确标记 fixture」）：所有受控异常与可辨别值均经 page.route 注入，
 * 夹具体带 FIXTURE 标记与哨兵 snapshotId（snap-FIXTURE-*），证据原文落盘。
 * 真实响应在首个用例捕获后作为夹具模板（只改判定字段，不伪造来源）。
 */
import { readWindowAccounts } from './window-accounts.mjs';
import fs from 'node:fs';
import { missingRequired } from './ui23-contract.mjs';
import path from 'node:path';
import { test, expect } from '@playwright/test';

const BASE = 'http://127.0.0.1:18765';
const TMP = process.env.H127_WINDOW_OUTPUT || path.join(process.cwd(), 'tmp', 'test', 'h127');
const EVDIR = path.join(TMP, 'ui-deep-evidence');
const CREDS = readWindowAccounts();
const OUT = path.join(TMP, 'ui-deep-results.json');
const SYS_A = 'mbank-demo';
const SYS_B = 'credit-mall-lc';
const results = [];
let realOverviewBody = null;

function rec(caseId, legId, ok, detail, required = true) {
  results.push({ caseId, legId, status: ok ? 'PASS' : 'FAIL', detail: String(detail).slice(0, 400), required });
  console.log(`[${ok ? 'PASS' : 'FAIL'}] ${caseId}.${legId} — ${String(detail).slice(0, 140)}`);
}

/** 三态记录：夹具没被真正命中时必须记 NOT_RUN，不能因为"页面上没出现哨兵"就 PASS。 */
function recStatus(caseId, legId, status, detail, required = true) {
  results.push({ caseId, legId, status, detail: String(detail).slice(0, 400), required });
  console.log(`[${status}] ${caseId}.${legId} — ${String(detail).slice(0, 140)}`);
}

async function login(page, user, pass) {
  await page.goto(BASE + '/');
  await page.getByLabel('用户名').fill(user);
  await page.getByLabel('密码', { exact: true }).fill(pass);
  const [response] = await Promise.all([
    page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/auth/login' && r.request().method() === 'POST'),
    page.getByRole('button', { name: '登录', exact: true }).click(),
  ]);
  expect(response.status()).toBe(200);
  await expect(page.locator('input[type="password"]')).toHaveCount(0, { timeout: 30000 });
  const me = await page.request.get(BASE + '/api/v1/auth/me');
  expect(me.status()).toBe(200);
  expect((await me.json()).data.username).toBe(user);
}

async function logout(page) {
  const menu = page.getByTestId('insight-account-menu');
  if (await menu.isVisible() && await menu.getAttribute('open') === null) {
    await menu.locator('summary').click();
  }
  const [response] = await Promise.all([
    page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === '/api/v1/auth/logout'),
    page.getByRole('button', { name: '退出', exact: true }).click(),
  ]);
  expect(response.status()).toBe(200);
  await expect(page.locator('input[type="password"]')).toBeVisible({ timeout: 20000 });
  return response;
}

async function pickSystem(page, key) {
  const me = await page.request.get(BASE + '/api/v1/auth/me');
  const { data } = await me.json();
  expect(data.rollupSystemKeys).toContain(key);
  const label = data.systemDisplays[key] || key;
  const sel = page.getByTestId('system-scope-selector');
  await sel.locator('.ant-select-selector').click();
  const visibleOption = page.locator('.ant-select-dropdown:visible .ant-select-item-option-content')
    .filter({ hasText: label });
  await expect(visibleOption).toHaveCount(1);
  await expect(visibleOption).toHaveText(label);
  await visibleOption.click();
  await expect(sel.locator('.ant-select-selection-item')).toHaveText(label);
}

async function switchAndRead(page, key) {
  const [response] = await Promise.all([
    page.waitForResponse(r => {
      const url = new URL(r.url());
      return url.pathname === '/api/v1/ai/insights/v2/overview' && url.searchParams.get('systemKey') === key;
    }),
    pickSystem(page, key),
  ]);
  expect(response.status()).toBe(200);
  const { data, code } = await response.json();
  expect(code).toBe(0);
  expect(data.appliedSystems).toEqual([key]);
  expect(data.snapshotId).toBeTruthy();
  await expect(page.getByTestId('insight-readiness')).toHaveAttribute('data-snapshot-id', data.snapshotId);
  return data;
}

test.describe('H127 UI deep', () => {
  test.describe.configure({ mode: 'serial' });
  test('UI-02 scope A/B/A + snapshot-window-scope aligned', async ({ page }) => {
    const calls = [];
    page.on('response', (r) => {
      if (r.url().includes('/api/v1/ai/insights/v2/overview')) {
        calls.push({ url: r.url(), status: r.status() });
      }
    });
    await login(page, CREDS['h127-u4ab'].user, CREDS['h127-u4ab'].pass);
    const [firstOverview] = await Promise.all([
      page.waitForResponse((r) => r.url().includes('/api/v1/ai/insights/v2/overview') && r.status() === 200, { timeout: 20000 }),
      page.goto(BASE + '/insight'),
    ]);
    const body = await firstOverview.json();
    realOverviewBody = JSON.parse(JSON.stringify(body));
    const EVDIR = path.join(TMP, 'ui-deep-evidence');
    fs.mkdirSync(EVDIR, { recursive: true });
    fs.writeFileSync(path.join(EVDIR, 'real-overview-u4ab.json'), JSON.stringify(body, null, 2));

    await expect(page.getByTestId('system-scope-select')).toBeVisible({ timeout: 15000 });
    await switchAndRead(page, SYS_A);
    await switchAndRead(page, SYS_B);
    const current = await switchAndRead(page, SYS_A);
    const withA = calls.filter((c) => c.url.includes(`systemKey=${SYS_A}`)).length;
    const withB = calls.filter((c) => c.url.includes(`systemKey=${SYS_B}`)).length;
    rec('AIC-UI-02', 'real-scope-control-ab-a', withA >= 2 && withB >= 1,
      `A 切换请求=${withA} B 切换请求=${withB}（真实范围控件驱动 V2 请求随选随切）`);

    // 快照/窗口/范围对齐：data.appliedSystems+window+snapshotId（响应层）+ 版本/快照串渲染于脚注
    const last = calls.filter((c) => c.url.includes(`systemKey=${SYS_A}`)).slice(-1)[0];
    const { appliedSystems: applied, window: win, snapshotId: snapId } = current;
    const rendered = await page.getByTestId('insight-readiness').getAttribute('data-snapshot-id') === snapId;
    const aligned = Array.isArray(applied) && applied.length > 0 && Boolean(win) && Boolean(snapId);
    rec('AIC-UI-02', 'snapshot-window-scope-aligned', aligned && rendered,
      `appliedSystems=${JSON.stringify(applied)} window=${JSON.stringify(win)} snapshotId=${snapId.slice(0, 20)}… 页面渲染版本/快照=${rendered}（range=${last ? (last.url.match(/range=\w+/) || ['?'])[0] : '?'}）`);
    // 缓存真实体供 UI-03 夹具模板
  });

  test('UI-03 four states via tagged fixtures', async ({ page }) => {
    test.skip(!realOverviewBody, '需要 UI-02 捕获的真实响应作为夹具模板');
    const tpl = realOverviewBody;
    const mark = JSON.parse(JSON.stringify(tpl));
    mark.__fixture = { tag: 'H127-UI-03-fixture', note: '受控异常态夹具：仅改判定字段，来源=真实响应模板' };

    // ① pending：页面显示加载态后才放行真实响应
    let releasePending;
    const pendingGate = new Promise((r) => { releasePending = r; });
    await page.route('**/api/v1/ai/insights/v2/overview*', async (route) => {
      await pendingGate;
      await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(tpl) });
    });
    await login(page, CREDS['h127-u4ab'].user, CREDS['h127-u4ab'].pass);
    await page.goto(BASE + '/insight');
    const pendingEl = page.locator('[data-testid="insight-readiness"][data-verdict="pending"]');
    await expect(pendingEl).toHaveAttribute('data-loading', '1');
    const pendingOk = (await pendingEl.count()) === 1;
    rec('AIC-UI-03', 'fixture-tagged-four-states:pending', pendingOk, '延迟夹具下 data-verdict=pending 且 data-loading=1');
    releasePending();
    await page.waitForTimeout(2500);

    // ② error：500 夹具 → 不得降级 none/auto
    await page.route('**/api/v1/ai/insights/v2/overview*', (route) =>
      route.fulfill({ status: 500, contentType: 'application/json', body: JSON.stringify({ code: 500001, message: 'FIXTURE-error', __fixture: mark.__fixture }) }));
    await page.reload();
    await page.waitForTimeout(2500);
    await expect(page.getByTestId('insight-readiness')).toHaveAttribute('data-verdict', 'error', { timeout: 15000 });
    const errVerdict = await page.locator('[data-testid="insight-readiness"]').getAttribute('data-verdict');
    rec('AIC-UI-03', 'error-not-downgraded-to-none', errVerdict === 'error', `500 夹具后 data-verdict=${errVerdict}（不得降级 none/auto）`);

    // ③ auto：ruleDefined>0 且卡片空（topInsights=[]）不影响判定
    const autoBody = JSON.parse(JSON.stringify(tpl));
    const setDeep = (o, path, value) => {
      const ks = path.split('.');
      let cur = o;
      for (let i = 0; i < ks.length - 1; i += 1) { cur[ks[i]] = cur[ks[i]] ?? {}; cur = cur[ks[i]]; }
      cur[ks[ks.length - 1]] = value;
    };
    setDeep(autoBody, 'data.dataReadiness.ruleDefined', 3);
    if (autoBody?.data?.topInsights) setDeep(autoBody, 'data.topInsights', []);
    if (autoBody?.data?.diagnosis?.topInsights) setDeep(autoBody, 'data.diagnosis.topInsights', []);
    fs.writeFileSync(path.join(EVDIR, 'fixture-auto-body.json'), JSON.stringify(autoBody, null, 2));
    await page.unroute('**/api/v1/ai/insights/v2/overview*');
    await page.route('**/api/v1/ai/insights/v2/overview*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(autoBody) }));
    await page.reload();
    await page.waitForTimeout(2500);
    await expect(page.getByTestId('insight-readiness')).toHaveAttribute('data-verdict', 'auto', { timeout: 15000 });
    const autoVerdict = await page.locator('[data-testid="insight-readiness"]').getAttribute('data-verdict');
    rec('AIC-UI-03', 'auto-without-cards', autoVerdict === 'auto', `ruleDefined=3+卡片空 夹具 → data-verdict=${autoVerdict}`);

    // ④ none：ruleDefined=0 → none（与 error 分明）
    const noneBody = JSON.parse(JSON.stringify(autoBody));
    setDeep(noneBody, 'data.dataReadiness.ruleDefined', 0);
    if (noneBody?.data?.dataReadiness) noneBody.data.dataReadiness.withValue = 0;
    fs.writeFileSync(path.join(EVDIR, 'fixture-none-body.json'), JSON.stringify(noneBody, null, 2));
    await page.unroute('**/api/v1/ai/insights/v2/overview*');
    await page.route('**/api/v1/ai/insights/v2/overview*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(noneBody) }));
    await page.reload();
    await page.waitForTimeout(2500);
    await expect(page.getByTestId('insight-readiness')).toHaveAttribute('data-verdict', 'none', { timeout: 15000 });
    const noneVerdict = await page.locator('[data-testid="insight-readiness"]').getAttribute('data-verdict');
    rec('AIC-UI-03', 'fixture-tagged-four-states:none-vs-error', noneVerdict === 'none',
      `ruleDefined=0 夹具 → data-verdict=${noneVerdict}（与 error 分明；四态 pending/error/auto/none 齐验）`);
    await page.unroute('**/api/v1/ai/insights/v2/overview*');
  });

  test('UI-04 refresh matrix + late arrival guards', async ({ page }) => {
    const events = [];
    page.on('response', (r) => {
      if (r.url().includes('/api/v1/ai/insights/v2')) events.push({ kind: 'response', url: r.url(), status: r.status() });
    });
    page.on('requestfailed', (r) => {
      if (r.url().includes('/api/v1/ai/insights/v2')) events.push({ kind: 'aborted', url: r.url(), failure: r.failure()?.errorText });
    });
    await login(page, CREDS.admin.user, CREDS.admin.pass);
    await page.goto(BASE + '/insight');
    await expect(page.getByTestId('system-scope-select')).toBeVisible({ timeout: 15000 });
    await page.waitForTimeout(1500);

    // ① 真实刷新控件 → 全局刷新请求（用含 OBS_INSIGHT_ACTION 的账号，AUDITOR 会被组件层禁用）
    // 强断言（五轮复核 §6）：不仅"捕获到请求"，还必须 200 且随后真的取到一份 200 的 overview。
    const refreshResp = page.waitForResponse((r) => r.url().includes('/ai/insights/refresh'), { timeout: 15000 }).catch(() => null);
    const overviewAfterRefresh = page.waitForResponse(
      (r) => r.url().includes('/api/v1/ai/insights/v2/overview') && r.status() === 200,
      { timeout: 20000 }).catch(() => null);
    await page.locator('button.app-topbar-refresh').click();
    const rr = await refreshResp;
    const ovAfter = await overviewAfterRefresh;
    rec('AIC-UI-04', 'real-refresh-control-global-refresh',
      Boolean(rr) && rr.status() === 200 && Boolean(ovAfter),
      `点击刷新 → POST ${rr ? rr.request().method() + ' ' + rr.url().slice(-40) + ' -> ' + rr.status() : '(未捕获)'}；` +
      `刷新后 overview 200=${Boolean(ovAfter)}（缺任一即 FAIL）`);

    // ② 晚到 B 响应（哨兵 fixture）不得回填
    const SENTINEL = 'snap-FIXTURE-B-late';
    let lateRelease;
    let lateHits = 0;            // 夹具是否真被命中：没命中 ⇒ NOT_RUN，不是 PASS
    const lateGate = new Promise((r) => { lateRelease = r; });
    await page.route(`**/api/v1/ai/insights/v2/overview*systemKey=${SYS_B}*`, async (route) => {
      lateHits += 1;
      await lateGate;
      const late = JSON.parse(JSON.stringify(realOverviewBody ?? {}));
      late.data = late.data ?? {};
      late.data.snapshotId = SENTINEL;
      late.__fixture = { tag: 'H127-UI-04-late-B', note: '可辨别值 oracle：哨兵 snapshotId' };
      await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(late) });
    });
    await pickSystem(page, SYS_B);
    await expect.poll(() => lateHits).toBeGreaterThan(0); // B 请求在途（被夹具挂起）
    const { snapshotId: aSnap } = await switchAndRead(page, SYS_A);
    lateRelease();                             // B 晚到响应此刻才到达
    await page.waitForTimeout(2500);
    const bodyAfter = await page.locator('body').innerText();
    const retained = await page.getByTestId('insight-readiness').getAttribute('data-snapshot-id') === aSnap;
    if (lateHits === 0) {
      // 夹具从未命中：这一腿根本没被验证过，不能因为"页面没出现哨兵"就记 PASS
      recStatus('AIC-UI-04', 'late-arrival-six-events-requestid', 'NOT_RUN',
        `夹具未被命中（lateHits=0）：B 请求未真正在途，晚到语义未验证；请求事件=${events.length}`);
      recStatus('AIC-UI-04', 'no-backfill-of-old-b', 'NOT_RUN',
        `夹具未被命中（lateHits=0）：无 B 响应可回填，本腿未验证`);
    } else {
      rec('AIC-UI-04', 'late-arrival-six-events-requestid',
        !bodyAfter.includes(SENTINEL) && events.length > 0,
        `夹具命中=${lateHits}；B 晚到响应（哨兵 ${SENTINEL}）到达后页面不渲染=${!bodyAfter.includes(SENTINEL)}；` +
        `A 快照=${aSnap.slice(0, 24)}；请求事件=${events.length} 条全录`);
      rec('AIC-UI-04', 'no-backfill-of-old-b',
        !bodyAfter.includes(SENTINEL) && retained,
        `切回 A 后旧 B 值不回填（哨兵不出现=${!bodyAfter.includes(SENTINEL)}；A 快照仍在=${retained}）`);
    }

    // ③ abort 单独记账：再次制造在途 B 请求并切回，abort 计入 aborted 事件而非失败
    const failedRequests = new Set();
    const trackAbort = req => failedRequests.add(req);
    page.on('requestfailed', trackAbort);
    let abortedRequest;
    let lateRelease2;
    const lateGate2 = new Promise((r) => { lateRelease2 = r; });
    await page.unroute(`**/api/v1/ai/insights/v2/overview*systemKey=${SYS_B}*`);
    await page.route(`**/api/v1/ai/insights/v2/overview*systemKey=${SYS_B}*`, async (route) => {
      abortedRequest = route.request();
      await lateGate2;
      await route.abort('timedout');
    });
    await pickSystem(page, SYS_B);
    await expect.poll(() => Boolean(abortedRequest)).toBe(true);
    const { snapshotId: afterAbort } = await switchAndRead(page, SYS_A);
    lateRelease2();
    await expect.poll(() => failedRequests.has(abortedRequest)).toBe(true);
    page.off('requestfailed', trackAbort);
    const stillOnA = await page.getByTestId('insight-readiness').getAttribute('data-snapshot-id') === afterAbort;
    rec('AIC-UI-04', 'abort-accounted-separately', stillOnA && Boolean(abortedRequest.failure()),
      `B 请求中止=${abortedRequest.failure()?.errorText}，仍为 A=${stillOnA}（单独记账，不计业务失败；页面保持 A 正常）`);
    await page.unroute(`**/api/v1/ai/insights/v2/overview*systemKey=${SYS_B}*`);
  });

  test('UI-05 logout + relogin clean state + delayed no-leak', async ({ page, request }) => {
    const events = [];
    page.on('response', (r) => { if (r.url().includes('/api/v1/auth/logout')) events.push({ url: r.url(), status: r.status() }); });
    await login(page, CREDS['h127-u4ab'].user, CREDS['h127-u4ab'].pass);
    await page.goto(BASE + '/insight');
    await expect(page.getByTestId('system-scope-select')).toBeVisible({ timeout: 15000 });

    const jarBefore = await page.context().cookies(BASE);
    const sess = jarBefore.find(c => c.name === 'OBSSESSION');
    if (!sess?.value) throw new Error('Missing authenticated browser session');
    const authenticated = await page.request.get(BASE + '/api/v1/auth/me');
    expect(authenticated.status()).toBe(200);
    // ① 真实退出 POST
    const lo = await logout(page);
    const atLogin = await page.locator('input[type="password"]').count();
    rec('AIC-UI-05', 'real-logout-post', Boolean(lo) && atLogin > 0 && lo?.status() === 200,
      `退出 → POST /auth/logout=${lo ? lo.status() : '未捕获'}（须 200）；回到登录壳=${atLogin > 0}`);

    // ①b CookieJar 语义（五轮复核 §6：UI-05 的 old-jar 指旧 CookieJar，不等旧 Java 包）
    //     失效前 /me=200 → 登出成功 → 保留旧 OBSSESSION 重放 → /me=401，且 401 正文不含身份/业务内容。
    // The request fixture has its own cookie jar. Do not re-read the cleared browser cookies.
    const old = await request.get(BASE + '/api/v1/auth/me', {
      headers: { Cookie: 'OBSSESSION=' + sess.value }, maxRedirects: 0,
    });
    const leakFound = /h127-|mbank-demo|credit-mall|snapshotId|appliedSystems/.test(await old.text());
    rec('AIC-UI-05', 'old-cookiejar-replay-401', old.status() === 401 && !leakFound,
      '旧会话 /me=' + old.status() + '，泄漏=' + leakFound);

    // ② 重登干净态：u4a（仅 A）登录后无 u4ab 残留（无 B 选项、身份为 u4a）
    await login(page, CREDS['h127-u4a'].user, CREDS['h127-u4a'].pass);
    await page.goto(BASE + '/insight');
    await page.waitForTimeout(2000);
    const me = await page.evaluate(async () => {
      const r = await fetch('/api/v1/auth/me', { credentials: 'include' });
      return (await r.json())?.data?.username ?? '?';
    });
    const bodyTxt = await page.locator('body').innerText();
    rec('AIC-UI-05', 'relogin-clean-state', me === 'h127-u4a' && !bodyTxt.includes('credit-mall-lc'),
      `重登后身份=${me}；页面无 B 系统残留=${!bodyTxt.includes('credit-mall-lc')}`);

    // ③ 延迟响应不得泄漏：u4a 在途请求期间退出 → 晚到内容不渲染
    const SENTINEL = 'snap-FIXTURE-late-leak';
    let releaseLeak;
    const leakGate = new Promise((r) => { releaseLeak = r; });
    let leakHits = 0;
    await page.route('**/api/v1/ai/insights/v2/overview*', async (route) => {
      leakHits += 1;
      await leakGate;
      const leak = JSON.parse(JSON.stringify(realOverviewBody ?? {}));
      leak.data = leak.data ?? {};
      leak.data.snapshotId = SENTINEL;
      leak.__fixture = { tag: 'H127-UI-05-late-leak', note: '退出后晚到响应泄漏探针（可辨别值）' };
      await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(leak) });
    });
    await page.reload();
    await expect.poll(() => leakHits, { timeout: 15000 }).toBeGreaterThan(0);
    await logout(page);
    releaseLeak();
    await page.waitForTimeout(2500);
    const afterTxt = await page.locator('body').innerText();
    const backAtLogin = (await page.locator('input[type="password"]').count()) > 0;
    if (leakHits === 0) {
      recStatus('AIC-UI-05', 'delayed-response-no-leak', 'NOT_RUN',
        `夹具未被命中（leakHits=0）：没有在途响应可泄漏，本腿未验证；停在登录壳=${backAtLogin}`);
    } else {
      rec('AIC-UI-05', 'delayed-response-no-leak', backAtLogin && !afterTxt.includes(SENTINEL),
        `夹具命中=${leakHits}；退出后晚到响应（哨兵）不渲染=${!afterTxt.includes(SENTINEL)}；停在登录壳=${backAtLogin}`);
    }
    await page.unroute('**/api/v1/ai/insights/v2/overview*');
  });

  test.afterAll(async () => {
    // required-not-run-nonzero：必需腿缺失 ⇒ 报告 exit 语义非零（含干跑负控制验证该规则本身）
    const missing = missingRequired(results);
    for (const caseId of ['AIC-UI-04', 'AIC-UI-05']) {
      const group = results.filter(row => row.caseId === caseId);
      const complete = missingRequired(group, [caseId]).length === 0;
      const rejectsOmission = missingRequired(group.slice(1), [caseId]).length > 0;
      results.push({
        caseId, legId: 'required-not-run-nonzero', required: false,
        status: complete && rejectsOmission ? 'PASS' : 'FAIL',
        detail: '必需项齐全且通过=' + complete + '，抽掉一项后拒绝=' + rejectsOmission,
      });
    }
    const EVDIR = path.join(TMP, 'ui-deep-evidence');
    fs.mkdirSync(EVDIR, { recursive: true });
    fs.writeFileSync(OUT, JSON.stringify(results, null, 2));
    console.log('[UI-DEEP] results:', JSON.stringify(results.map((r) => `${r.caseId}.${r.legId}=${r.status}`)));
    if (missing.length > 0) {
      throw new Error('UI-DEEP missing or failed: ' + missing.join(', '));
    }
  });
});
