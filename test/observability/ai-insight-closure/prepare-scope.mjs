#!/usr/bin/env node
/**
 * R3 范围夹具准备（完整版）：按正常认证流程创建 U-A / U-AB / U-0 / U-N + 专用 ACTION 对照账号。
 *
 * 约束（主计划 §13.5 / 审核意见）：
 *   - 只用管理 API，**禁止直接改表**创建账号或改范围；
 *   - 首次改密走真实流程；默认不导出；仅整轮成功且指定 --creds-out 时向独立私有文件交接测试账号；
 *   - 结果用 PASS / FAIL / NOT_RUN / BLOCKED；NOT_RUN 不计 PASS；
 *   - 必跑项未完成时整体非零退出。
 *
 * 接口（源码实证）：
 *   POST /api/v1/auth/login               表单编码
 *   GET  /api/v1/security/users           OBS_USER_READ
 *   POST /api/v1/security/users           OBS_USER_WRITE，body {username,displayName,password,roles}
 *   POST /api/v1/admin/system-scope       OBS_ROLE_WRITE，body {userId,systemKey}
 *   GET  /api/v1/admin/system-scope        OBS_ROLE_READ，?userId=
 *
 * 用法：
 *   OBS_BASE=... OBS_E2E_ADMIN_USERNAME=... OBS_E2E_ADMIN_PASSWORD=... \
 *   node prepare-scope.mjs --out <dir> [--system-a mbank-demo] [--system-b credit-mall-lc]
 */

import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { exportScopeAccounts } from './scope-handoff.mjs';

const BASE = (process.env.OBS_BASE || 'http://127.0.0.1:19090').replace(/\/+$/, '');
const ADMIN_USER = process.env.OBS_E2E_ADMIN_USERNAME || '';
const ADMIN_PASS = process.env.OBS_E2E_ADMIN_PASSWORD || '';

const argv = process.argv.slice(2);
const argOf = (name, dflt) => {
  const i = argv.indexOf(name);
  return i >= 0 && argv[i + 1] ? argv[i + 1] : dflt;
};
const RUN_ID = process.env.R3_RUN_ID || ('run-' + new Date().toISOString().replace(/[:.]/g,'-'));
const OUT = argOf('--out', path.join(process.cwd(), 'tmp', 'test', 'ai-insight-r3'));
const SYSTEM_A = argOf('--system-a', 'mbank-demo');
const SYSTEM_B = argOf('--system-b', 'credit-mall-lc');
// R127：把夹具账号口令交给**同窗口的下一环节**（probe-scope.py）。
// 旧版"只记用户名不记密码"导致跨进程断链：夹具建完号，下一环节登录不了，
// AIC-AUTH-04 永远停在 NOT_RUN。凭据只写 run 私有目录，不进仓库、不进证据精选。
const CREDS_OUT = argOf('--creds-out', '');

if (CREDS_OUT && fs.existsSync(path.join(CREDS_OUT, 'scope-creds.json'))) {
  console.error('Refusing to overwrite scope accounts. Use a fresh directory.');
  process.exit(2);
}

if (!ADMIN_USER || !ADMIN_PASS) {
  console.error('ERR: 需要 OBS_E2E_ADMIN_USERNAME / OBS_E2E_ADMIN_PASSWORD（不落盘）');
  process.exit(2);
}

// ---------- cookie jar ----------
const jar = new Map();
function store(res) {
  const raw = res.headers.getSetCookie ? res.headers.getSetCookie() : [];
  for (const line of raw) {
    const [pair] = line.split(';');
    const eq = pair.indexOf('=');
    if (eq > 0) jar.set(pair.slice(0, eq).trim(), pair.slice(eq + 1).trim());
  }
}
const cookieHeader = () => [...jar.entries()].map(([k, v]) => `${k}=${v}`).join('; ');
const xsrf = () => jar.get('XSRF-TOKEN') || '';

async function req(method, p, { body, form } = {}) {
  const h = { Cookie: cookieHeader() };
  let payload;
  if (form) {
    payload = new URLSearchParams(form).toString();
    h['Content-Type'] = 'application/x-www-form-urlencoded';
    h['X-XSRF-TOKEN'] = xsrf();
  } else if (body !== undefined) {
    payload = JSON.stringify(body);
    h['Content-Type'] = 'application/json';
    h['X-XSRF-TOKEN'] = xsrf();
  }
  const res = await fetch(`${BASE}${p}`, { method, headers: h, body: payload, redirect: 'manual' });
  store(res);
  const text = await res.text();
  let json = null;
  try { json = JSON.parse(text); } catch { /* 非 JSON */ }
  return { status: res.status, json, text };
}

// ---------- 结果 ----------
const results = [];
const STATE = { PASS: 'PASS', FAIL: 'FAIL', NOT_RUN: 'NOT_RUN', BLOCKED: 'BLOCKED' };
function record(id, state, detail, extra = {}) {
  results.push({ id, state, detail, at: new Date().toISOString(), ...extra });
  console.log(`[${state}] ${id} — ${detail}`);
}

function randomPassword() {
  // 12-128 字符，含大小写/数字/符号；只在内存使用
  return `R3${crypto.randomBytes(9).toString('base64url')}#9a`;
}

async function login(user, pass) {
  await req('GET', '/api/v1/auth/csrf');
  const r = await req('POST', '/api/v1/auth/login', { form: { username: user, password: pass } });
  const data = r.json?.data || {};
  return { status: r.status, mustChange: !!data.mustChangePassword, data };
}

async function changePassword(oldPass, newPass) {
  const r = await req('POST', '/api/v1/auth/change-password',
    { body: { oldPassword: oldPass, newPassword: newPass } });
  return r;
}

async function createUser(username, password, role) {
  return req('POST', '/api/v1/security/users',
    { body: { username, displayName: username, password, roles: [role] } });
}

async function listUser(username) {
  const r = await req('GET', `/api/v1/security/users?page=0&size=50&username=${encodeURIComponent(username)}`);
  const content = r.json?.data?.content || [];
  return { status: r.status, user: content.find((u) => u.username === username) || null, raw: r.json };
}

async function grantScope(userId, systemKey) {
  return req('POST', '/api/v1/admin/system-scope', { body: { userId, systemKey } });
}

async function ensureRole(code, name, permissionCodes) {
  const want = [...permissionCodes].sort();
  const readRole = async () => {
    const list = await req('GET', `/api/v1/security/roles?page=0&size=50&code=${encodeURIComponent(code)}`);
    return (list.json?.data?.content || []).find((r) => r.code === code) || null;
  };
  const sameAsWant = (role) => {
    // RoleResponse 返回 permissions（已排序）+ permissionCount
    const got = [...(role?.permissions || [])].sort();
    return JSON.stringify(got) === JSON.stringify(want);
  };

  let role = await readRole();
  let created = false;
  let changed = false;

  if (!role) {
    const c = await req('POST', '/api/v1/security/roles',
      { body: { code, name, description: `R3 fixture role ${code}`, permissionCodes } });
    created = true;
    if (c.status !== 200) {
      return { ok: false, created, changed, status: c.status, code: c.json?.code, exact: false };
    }
    role = await readRole();
  }

  // 权限不符（含「创建接口不回填」的情况）→ PUT 一次
  if (role && !sameAsWant(role)) {
    await req('PUT', `/api/v1/security/roles/${role.id}/permissions`,
      { body: { permissionCodes, version: role.version } });
    changed = true;
    role = await readRole();
  }

  return {
    ok: !!role && sameAsWant(role),
    id: role?.id,
    created,
    changed,
    exact: sameAsWant(role),
    count: role?.permissionCount ?? (role?.permissions || []).length,
    got: role?.permissions || [],
  };
}

async function readScope(userId) {
  return req('GET', `/api/v1/admin/system-scope?userId=${userId}`);
}

const credentials = {};   // 只在内存；写入结果文件时脱敏（仅用户名）
let plannedNames = [];
const loginPass = {};     // 每个账号「当前真正可用的密码」：新建=pwd，复用=pwd+T（reset 后）

async function main() {
  fs.mkdirSync(OUT, { recursive: true });

  // 0) 管理员登录；新库首次登录必须走真实改密流程，否则后续接口一律被 MustChangePasswordFilter 拦成 403
  let adminCurrent = ADMIN_PASS;
  let admin = await login(ADMIN_USER, adminCurrent);
  record('R3-PREP-00 csrf+login', admin.status === 200 ? STATE.PASS : STATE.FAIL,
    `status=${admin.status} mustChange=${admin.mustChange}`);
  if (admin.status !== 200) return finish();

  if (admin.mustChange) {
    const adminNewPass = process.env.OBS_E2E_ADMIN_NEW_PASSWORD || randomPassword();
    const cp = await changePassword(ADMIN_PASS, adminNewPass);
    const okChange = cp.status === 200;
    record('R3-PREP-00b admin first change', okChange ? STATE.PASS : STATE.FAIL,
      `改密 status=${cp.status} code=${cp.json?.code}`);
    if (!okChange) return finish();
    adminCurrent = adminNewPass;
    admin = await login(ADMIN_USER, adminCurrent);
    record('R3-PREP-00c admin relogin',
      admin.status === 200 && !admin.mustChange ? STATE.PASS : STATE.FAIL,
      `status=${admin.status} mustChange=${admin.mustChange}`);
    if (admin.status !== 200) return finish();
  }

  // 0.1) 用户 API 可达（正确路径）
  const probe = await req('GET', '/api/v1/security/users?page=0&size=1');
  record('R3-PREP-01 user api readable', probe.status === 200 ? STATE.PASS : STATE.FAIL,
    `GET /api/v1/security/users -> ${probe.status}`);
  if (probe.status !== 200) return finish();

  // 0.2) 两个系统必须已登记（否则范围授予会 400）
  const scopeProbe = await req('GET', '/api/v1/admin/system-scope?userId=1');
  record('R3-PREP-02 scope api', scopeProbe.status === 200 ? STATE.PASS : STATE.FAIL,
    `GET /api/v1/admin/system-scope -> ${scopeProbe.status}`);

  // 0.3) 先建「缺洞察读」专用角色：监控读齐全但没有 OBS_INSIGHT_READ
  const NO_INSIGHT_PERMS = [
    'OBS_DASHBOARD_READ', 'OBS_METRICS_READ', 'OBS_SESSION_READ',
    'OBS_TRACE_READ', 'OBS_LOG_READ', 'OBS_DISPLAY_CONFIG_READ',
  ];
  const roleRes = await ensureRole('R3_NO_INSIGHT', 'R3 no-insight-read', NO_INSIGHT_PERMS);
  record('R3-PREP-02b role R3_NO_INSIGHT', roleRes.ok ? STATE.PASS : STATE.FAIL,
    `created=${roleRes.created} changed=${roleRes.changed || false} id=${roleRes.id} `
    + `exact=${roleRes.exact} count=${roleRes.count} got=${JSON.stringify(roleRes.got)}`);

  // 1) 建账号（VIEWER 含 OBS_INSIGHT_READ；R3_NO_INSIGHT 不含）
  const plan = [
    { name: 'r3-ua', scope: [SYSTEM_A], role: 'VIEWER', note: 'U-A 只授权 A' },
    { name: 'r3-uab', scope: [SYSTEM_A, SYSTEM_B], role: 'VIEWER', note: 'U-AB 授权 A+B' },
    { name: 'r3-u0', scope: [], role: 'VIEWER', note: 'U-0 无范围（隔离范围门）' },
    { name: 'r3-un', scope: [SYSTEM_A], role: 'R3_NO_INSIGHT', note: 'U-N 有 A 范围但缺 OBS_INSIGHT_READ（功能门）' },
    { name: 'r3-opa', scope: [SYSTEM_A], role: 'OPERATOR', note: 'U-OP-A 有 OBS_INSIGHT_ACTION 但仅授权 A（验证 refresh 成功路径 + 范围）' },
  ];

  // 账号初始密码：优先用环境变量（便于后续探针复用），否则随机生成
  const sharedPassword = process.env.R3_ACCOUNT_PASSWORD || '';
  plannedNames = plan.map(item => item.name);
  for (const item of plan) {
    // The first-change paths must start with a distinct temporary password.
    const mustRotate = item.name === 'r3-ua' || item.name === 'r3-un';
    const pwd = mustRotate ? randomPassword() : sharedPassword || randomPassword();
    credentials[item.name] = pwd;
    const c = await createUser(item.name, pwd, item.role || 'VIEWER');
    if (c.status === 200 || c.status === 201) {
      const found = await listUser(item.name);
      record(`R3-PREP-03 create ${item.name}`, found.user ? STATE.PASS : STATE.FAIL,
        `create=${c.status} listed=${!!found.user} id=${found.user?.id}`);
      if (found.user) {
        loginPass[item.name] = pwd;   // 新建账号的密码就是 pwd，没有 reset
        let roles = found.user.roles || [];
        if (!roles.includes(item.role)) {
          // 角色不符：走 PUT /{id}/roles 修正（仍走 API，不改表）
          // reset-password 会推进 version，必须重新取最新值再改角色
          const fresh = await listUser(item.name);
          const ur = await req('PUT', `/api/v1/security/users/${found.user.id}/roles`,
            { body: { roleCodes: [item.role], version: fresh.user?.version } });
          const relisted = await listUser(item.name);
          roles = relisted.user?.roles || [];
          record(`R3-PREP-03b roles ${item.name}`,
            roles.includes(item.role) ? STATE.PASS : STATE.FAIL,
            `已改角色 put=${ur.status} code=${ur.json?.code} msg=${ur.json?.message} want=${item.role} got=${JSON.stringify(roles)}`);
        } else {
          record(`R3-PREP-03b roles ${item.name}`, STATE.PASS,
            `want=${item.role} got=${JSON.stringify(roles)}`);
        }
      }
      if (found.user) {
        credentials[`${item.name}.id`] = found.user.id;
        for (const sys of item.scope) {
          const g = await grantScope(found.user.id, sys);
          record(`R3-PREP-04 grant ${item.name}->${sys}`, g.status === 200 ? STATE.PASS : STATE.FAIL,
            `status=${g.status} code=${g.json?.code}`);
        }
        const s = await readScope(found.user.id);
        const keys = s.json?.data?.systemKeys || [];
        const want = JSON.stringify([...item.scope].sort());
        const got = JSON.stringify([...keys].sort());
        record(`R3-PREP-05 scope ${item.name}`, got === want ? STATE.PASS : STATE.FAIL,
          `${item.note} want=${want} got=${got}`);
      }
    } else {
      // 已存在时按 409/400 处理，继续（幂等）
      const found = await listUser(item.name);
      if (found.user) {
        credentials[`${item.name}.id`] = found.user.id;
        // 已存在：把密码重置成「约定值+T」；reset 失败必须 FAIL，不能继续假装可用
        const tempPwd = (item.name === 'r3-ua' ? credentials['r3-ua'] : pwd) + 'T';
        const rp = await req('POST', `/api/v1/security/users/${found.user.id}/reset-password`,
          { body: { temporaryPassword: tempPwd, version: found.user.version } });
        const resetOk = rp.status === 200 && (rp.json?.code === 0 || rp.json?.code === undefined);
        record(`R3-PREP-03 create ${item.name}`, resetOk ? STATE.PASS : STATE.FAIL,
          `已存在 id=${found.user.id}；reset=${rp.status} code=${rp.json?.code}（create=${c.status}）`);
        if (!resetOk) continue;   // 重置失败：该账号本轮不可用
        loginPass[item.name] = tempPwd;
        let roles = found.user.roles || [];
        if (!roles.includes(item.role)) {
          // 角色不符：走 PUT /{id}/roles（字段是 roleCodes，不是 roles）
          // reset-password 会推进 version，必须重新取最新值再改角色
          const fresh = await listUser(item.name);
          const ur = await req('PUT', `/api/v1/security/users/${found.user.id}/roles`,
            { body: { roleCodes: [item.role], version: fresh.user?.version } });
          const relisted = await listUser(item.name);
          roles = relisted.user?.roles || [];
          record(`R3-PREP-03b roles ${item.name}`,
            roles.includes(item.role) ? STATE.PASS : STATE.FAIL,
            `已改角色 put=${ur.status} code=${ur.json?.code} want=${item.role} got=${JSON.stringify(roles)}`);
        } else {
          record(`R3-PREP-03b roles ${item.name}`, STATE.PASS,
            `want=${item.role} got=${JSON.stringify(roles)}`);
        }

        // 已存在分支同样要授权范围并核对（否则 U-N 会没有 readableSystemKeys）
        for (const sys of item.scope) {
          const g = await grantScope(found.user.id, sys);
          record(`R3-PREP-04 grant ${item.name}->${sys}`, g.status === 200 ? STATE.PASS : STATE.FAIL,
            `（复用路径）status=${g.status} code=${g.json?.code}`);
        }
        const s2 = await readScope(found.user.id);
        const keys2 = s2.json?.data?.systemKeys || [];
        const want2 = JSON.stringify([...item.scope].sort());
        const got2 = JSON.stringify([...keys2].sort());
        record(`R3-PREP-05 scope ${item.name}`, got2 === want2 ? STATE.PASS : STATE.FAIL,
          `${item.note}（复用路径）want=${want2} got=${got2}`);
      } else {
        record(`R3-PREP-03 create ${item.name}`, STATE.FAIL,
          `create=${c.status} code=${c.json?.code} msg=${c.json?.message}`);
      }
    }
  }

  // 2) 首次改密（真实流程）
  const first = credentials['r3-ua'];
  if (first) {
    await req('GET', '/api/v1/auth/csrf');
    // 用该账号「当前真正可用的密码」登录：新建=pwd，复用=pwd+T
    const uaPass = loginPass['r3-ua'] || first;
    const l1 = await login('r3-ua', uaPass);
    record('R3-PREP-06 first login flags change', l1.mustChange ? STATE.PASS : STATE.FAIL,
      `status=${l1.status} mustChange=${l1.mustChange}`);

    if (l1.mustChange) {
      // 改密后的密码也走约定值，保证探针能复用；未提供时才随机
      const newPwd = process.env.R3_ACCOUNT_PASSWORD || randomPassword();
      const cp = await changePassword(uaPass, newPwd);
      record('R3-PREP-07 change password', cp.status === 200 ? STATE.PASS : STATE.FAIL,
        `status=${cp.status} code=${cp.json?.code}`);
      if (cp.status === 200) {
        credentials['r3-ua'] = newPwd;
        loginPass['r3-ua'] = newPwd;
        const l2 = await login('r3-ua', newPwd);
        record('R3-PREP-08 relogin with new password',
          l2.status === 200 && !l2.mustChange ? STATE.PASS : STATE.FAIL,
          `status=${l2.status} mustChange=${l2.mustChange}`);
      }
    }
  }

  // 4) 功能门断言：U-N 的角色权限集合必须精确等于预期（含监控读、不含洞察读）
  const unId = credentials['r3-un.id'];
  if (unId) {
    // 06-08 段的登录已把当前会话换成 U-A，读角色前必须切回 admin（需要 OBS_ROLE_READ）
    const adminRe = await login(ADMIN_USER, adminCurrent);
    record('R3-PREP-08b admin relogin for role read', adminRe.status === 200 ? STATE.PASS : STATE.FAIL,
      `status=${adminRe.status}`);

    // 与 ensureRole 相同的读取方式（含编码），并打印诊断避免再次读空
    const rr = await req('GET', `/api/v1/security/roles?page=0&size=50&code=${encodeURIComponent('R3_NO_INSIGHT')}`);
    const content = rr.json?.data?.content || [];
    const role = content.find((r) => r.code === 'R3_NO_INSIGHT');
    const perms = [...(role?.permissions || [])].sort();
    const expect = [...NO_INSIGHT_PERMS].sort();
    const exact = JSON.stringify(perms) === JSON.stringify(expect);
    const hasInsight = perms.includes('OBS_INSIGHT_READ');
    record('R3-PREP-09 U-N role perms exact', exact && !hasInsight ? STATE.PASS : STATE.FAIL,
      `http=${rr.status} listed=${content.length} found=${!!role} exact=${exact} count=${perms.length} `
      + `hasInsightRead=${hasInsight} got=${JSON.stringify(perms)}`);

    // 4.1 分别验证「允许」与「拒绝」两个接口（登录 U-N 后用同一会话）
    await req('GET', '/api/v1/auth/csrf');
    let unl = await login('r3-un', loginPass['r3-un'] || credentials['r3-un']);
    record('R3-PREP-10 U-N login', unl.status === 200 ? STATE.PASS : STATE.FAIL,
      `status=${unl.status} mustChange=${unl.mustChange}`);

    // U-N 首次登录需改密（reset 后的临时密码），改完再用最终密码重登
    if (unl.status === 200 && unl.mustChange) {
      const unTemp = loginPass['r3-un'] || credentials['r3-un'];
      // R127：未设 R3_ACCOUNT_PASSWORD 时旧代码把空串当新口令 -> 400 code=400001，
      // 看起来像产品拒绝，其实是夹具自己发了个非法新密码。改为从临时口令派生出合法终值。
      const unFinal = process.env.R3_ACCOUNT_PASSWORD || (unTemp + 'T');
      const cpUn = await changePassword(unTemp, unFinal);
      record('R3-PREP-10b U-N change password', cpUn.status === 200 ? STATE.PASS : STATE.FAIL,
        `status=${cpUn.status} code=${cpUn.json?.code}`);
      if (cpUn.status === 200) {
        loginPass['r3-un'] = unFinal;
        await req('GET', '/api/v1/auth/csrf');
        unl = await login('r3-un', unFinal);
        record('R3-PREP-10c U-N relogin', unl.status === 200 && !unl.mustChange ? STATE.PASS : STATE.FAIL,
          `status=${unl.status} mustChange=${unl.mustChange}`);
      }
    }

    if (unl.status === 200 && !unl.mustChange) {
      const allow = await req('GET', '/api/v1/sessions?page=0&size=1');
      record('R3-PREP-11 U-N sessions allowed', allow.status === 200 ? STATE.PASS : STATE.FAIL,
        `GET /sessions -> ${allow.status}（应 200，证明其他权限仍在）`);

      const deny = await req('GET', '/api/v1/ai/insights/v2/overview?range=6h');
      record('R3-PREP-12 U-N insights denied', deny.status === 403 ? STATE.PASS : STATE.FAIL,
        `GET /ai/insights/v2/overview -> ${deny.status}（应 403，缺 OBS_INSIGHT_READ）`);

      const meRes = await req('GET', '/api/v1/auth/me');
      const meData = meRes.json?.data || {};
      const readable = meData.readableSystemKeys || [];
      record('R3-PREP-13 U-N me has A scope', readable.includes(SYSTEM_A) ? STATE.PASS : STATE.FAIL,
        `readable=${JSON.stringify(readable)}`);
      await req('POST', '/api/v1/auth/logout');
    }
  }

  finish();
}

function finish() {
  const counts = { PASS: 0, FAIL: 0, NOT_RUN: 0, BLOCKED: 0 };
  for (const r of results) counts[r.state] = (counts[r.state] || 0) + 1;
  try {
    if (exportScopeAccounts(CREDS_OUT, counts, {
      runId: RUN_ID, base: BASE, systems: { A: SYSTEM_A, B: SYSTEM_B },
    }, loginPass, plannedNames)) console.log('测试账号已写入指定私有目录。');
  } catch {
    record('R3-PREP-EXPORT', STATE.FAIL, '私有交接失败。请核对 Python、目录权限并使用全新目录。');
    counts.FAIL++;
  }
  const failed = counts.FAIL > 0 || counts.BLOCKED > 0;
  fs.writeFileSync(path.join(OUT, `prepare-scope-results-${RUN_ID}.json`), JSON.stringify({
    runId: RUN_ID,
    generatedAt: new Date().toISOString(),
    base: BASE,
    systems: { A: SYSTEM_A, B: SYSTEM_B },
    counts,
    results,
    // 只记用户名，不记密码
    accounts: Object.keys(credentials).filter((k) => !k.endsWith('.id')),
  }, null, 2), 'utf8');
  console.log(`\n合计 ${results.length} 项：PASS=${counts.PASS} FAIL=${counts.FAIL} NOT_RUN=${counts.NOT_RUN} BLOCKED=${counts.BLOCKED}`);
  console.log(`结果 -> ${path.join(OUT, 'prepare-scope-results.json')}`);
  process.exit(failed ? 1 : (counts.NOT_RUN > 0 ? 4 : 0));
}

main().catch((e) => {
  record('R3-PREP-99 unexpected', STATE.FAIL, e?.message || String(e));
  finish();
});
