#!/usr/bin/env node
/**
 * GRF-03 / GRF-06 / GRF-09 的**页面腿**探针（用例判据：布局分流、非法定义不画半截图、缺记录节点标"未知"）。
 *
 * 为什么要它：这三行的判据都写着"在真实页面核对 DOM 与截图"，而 10-17 之前只证到接口与
 * 前端函数那一层（`grf03_grf06_probe_fixtures.py` 14/14、`grf09_partial_execution_probe.py` 22/22、
 * `grfProbeCanvasFixtures.test.js` 喂真报文给 `selectRunCanvas`）。组件级绿灯不算 E2E。
 *
 * 认法（读 `GraphRunView.jsx` 与 `tvdModel.js` 的实际渲染分支，不是猜类名）：
 *   - 复合布局：`[data-testid="tvd-inference-note"]`（`composite && …`，:470）⇒ 只在顶层 GRAPH_RUN ≥ 2 时出现
 *   - 已采集调用：`[data-testid="tvd-collected-title"]`；无定义：`tvd-graph-no-definition`；空态：`tvd-graph-empty`
 *   - 节点：`g.g-node`，缺执行证据时带 `data-unknown` / `data-unexecuted` / `data-observed`（:943-945），
 *     而"未执行"这一支要求 `executionListComplete === true`（`absentNodeLabel:612-620`）
 *     ⇒ GRF-09 那 2 个缺记录节点**只可能**渲染成"未知"，页面若出现"未执行"就是判据的反向被踩。
 *
 * 跑法（口令只从 gitignore 的账号文件读进进程，绝不打印、绝不入库）：
 *   node test/observability/grf_dom_probe_1017.mjs --out tmp/test/jiuwen-grf-dom-1017 \
 *     --case grf09=5cf9… --case grf03-single=5bf0… --case grf03-composite=5bf0… \
 *     --case grf06-valid=5bf0… --case grf06-malformed=5bf0…
 * 退出码 0 = 每条判据全中；1 = 有不过；2 = 用法或登录问题。
 */

import { readFileSync, mkdirSync, writeFileSync } from 'node:fs';
import { chromium } from '@playwright/test';

const UI_BASE = (process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765').replace(/\/+$/, '');
const ACCOUNTS = 'tmp/test/jiuwen-manual-durable/accounts.local.txt';
const USER = process.env.OBS_E2E_ADMIN_USERNAME || 'jiuwen-admin';
const MALFORMED_MARK = '一半';               // 非法定义夹具里的节点 label，出现即"画了半截图"

/** 每个标签一套判据；两条 grf03 用例的期望**相反**，这就是"结论不得互相迁移"的差分。 */
const PROFILES = {
  grf09: { nodes: 6, unknown: 2, unknownIds: ['n5', 'n6'], unexecuted: 0, inferenceNote: 0, forbidText: ['未执行'] },
  'grf03-single': { inferenceNote: 0, nodesMin: 1, collectedOrDefinition: true },
  'grf03-composite': { inferenceNote: 1, nodesMin: 2 },
  'grf06-valid': { nodesMin: 4, emptyNodes: 0, forbidText: ['无图定义'] },
  'grf06-malformed': { collectedTitleMin: 1, forbidText: [MALFORMED_MARK] },
};

function readPassword() {
  const line = readFileSync(ACCOUNTS, 'utf-8').split(/\r?\n/).map((l) => l.trim())
    .find((l) => l.startsWith(`${USER} `));
  if (!line) throw new Error(`账号文件里没有 ${USER} 这一行`);
  const parts = line.split(/\s+/);
  if (parts.length < 3) throw new Error(`${USER} 这一行缺口令字段`);
  return parts[2];
}

function parseCases(argv) {
  const cases = [];
  for (let i = 0; i < argv.length; i += 1) {
    if (argv[i] === '--case' && argv[i + 1]) {
      const idx = argv[i + 1].indexOf('=');
      if (idx > 0) cases.push({ label: argv[i + 1].slice(0, idx), traceId: argv[i + 1].slice(idx + 1) });
    }
  }
  return cases;
}

async function login(page, password) {
  const api = page.context().request;
  const origin = new URL(UI_BASE).origin;
  if ((await api.get(`${origin}/api/v1/auth/me`)).status() === 200) return;
  await page.goto(`${UI_BASE}/dashboard`, { waitUntil: 'domcontentloaded', timeout: 90000 });
  const user = page.getByLabel('用户名', { exact: true });
  await user.waitFor({ state: 'visible', timeout: 60000 });
  await user.fill(USER);
  await page.getByLabel('密码', { exact: true }).fill(password);
  await page.getByRole('button', { name: /登录/ }).first().click();
  await page.locator('[data-testid="tvd-tabgraph"], .app-shell, main').first()
    .waitFor({ state: 'visible', timeout: 90000 }).catch(() => {});
  const err = await page.locator('#login-error').innerText().catch(() => '');
  if (err) throw new Error(`登录失败：${err}`);
}

async function probe(page, traceId, outDir, label) {
  const exp = PROFILES[label] || {};
  await page.goto(`${UI_BASE}/trace?traceId=${encodeURIComponent(traceId)}`,
    { waitUntil: 'domcontentloaded', timeout: 90000 });
  const tab = page.locator('[data-testid="tvd-tabgraph"]').first();
  await tab.waitFor({ state: 'visible', timeout: 90000 });
  await tab.click();
  const graph = page.locator('[data-testid="tvd-graphview"]').first();
  await graph.waitFor({ state: 'visible', timeout: 90000 });
  await page.waitForTimeout(2500);

  const textOf = async (sel) => (((await page.locator(sel).first().innerText().catch(() => '')) || '')).trim();
  const nodes = await page.locator('g.g-node').count();
  const unknownIds = await page.locator('g.g-node[data-unknown]').evaluateAll(
    (els) => els.map((e) => e.getAttribute('data-nodeid') || ''));
  const unexecuted = await page.locator('g.g-node[data-unexecuted]').count();
  const observed = await page.locator('g.g-node[data-observed]').count();
  const inferenceNote = await page.locator('[data-testid="tvd-inference-note"]').count();
  const collectedTitle = await page.locator('[data-testid="tvd-collected-title"]').count();
  const emptyNodes = await page.locator('[data-testid="tvd-graph-empty"]').count();
  const noDefinition = await page.locator('[data-testid="tvd-graph-no-definition"]').count();
  const graphText = (await graph.innerText().catch(() => '')).replace(/\s+/g, ' ');

  const checks = [];
  const add = (name, expect, actual, ok) => checks.push({ name, expect, actual, ok });
  if (exp.nodes !== undefined) add('节点总数', exp.nodes, nodes, nodes === exp.nodes);
  if (exp.nodesMin !== undefined) add('节点数不少于', `>=${exp.nodesMin}`, nodes, nodes >= exp.nodesMin);
  if (exp.unknown !== undefined) {
    add('标"未知"的节点数', exp.unknown, unknownIds.length, unknownIds.length === exp.unknown);
    if (exp.unknownIds) add('是哪几个节点', exp.unknownIds.join(','), unknownIds.join(','),
      exp.unknownIds.join(',') === unknownIds.join(','));
  }
  if (exp.unexecuted !== undefined) add('标"未执行"的节点数', exp.unexecuted, unexecuted, unexecuted === exp.unexecuted);
  if (exp.inferenceNote !== undefined) add('复合布局推断提示出现数', exp.inferenceNote, inferenceNote,
    inferenceNote === exp.inferenceNote);
  if (exp.collectedTitleMin !== undefined) add('走已采集调用', `>=${exp.collectedTitleMin}`, collectedTitle,
    collectedTitle >= exp.collectedTitleMin);
  if (exp.emptyNodes !== undefined) add('图空态数', exp.emptyNodes, emptyNodes, emptyNodes === exp.emptyNodes);
  if (exp.collectedOrDefinition) add('单图走内联定义或已采集调用', '二者之一',
    `collected=${collectedTitle} noDefinition=${noDefinition} nodes=${nodes}`,
    collectedTitle >= 1 || noDefinition >= 1 || nodes >= 1);
  if (exp.observedMin !== undefined) add('有执行证据的节点', `>=${exp.observedMin}`, observed, observed >= exp.observedMin);
  for (const bad of (exp.forbidText || [])) {
    add(`页面不得出现"${bad}"`, 0, (graphText.match(new RegExp(bad, 'g')) || []).length,
      !graphText.includes(bad));
  }

  await page.screenshot({ path: `${outDir}/grfdom-${label}.png`, fullPage: false });
  return { label, traceId, nodes, unknownIds, unexecuted, observed, inferenceNote, collectedTitle,
    noDefinition, emptyNodes, 图状态说明: await textOf('[data-testid="tvd-business-graph-status"]'),
    运行视图全文: graphText.slice(0, 700), checks };
}

const argv = process.argv.slice(2);
const outIdx = argv.indexOf('--out');
const outDir = outIdx > 0 && argv[outIdx + 1] ? argv[outIdx + 1] : 'tmp/test/jiuwen-grf-dom-1017';
mkdirSync(outDir, { recursive: true });
const cases = parseCases(argv);
if (!cases.length) { console.error('至少给一条 --case 标签=<traceId>'); process.exit(2); }
const unknown = cases.filter((c) => !PROFILES[c.label]);
if (unknown.length) { console.error(`没有这些标签的判据档案：${unknown.map((c) => c.label).join(',')}`); process.exit(2); }

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1500, height: 950 } });
const rows = [];
let exitCode = 0;
try {
  await login(page, readPassword());
  for (const c of cases) {
    const row = await probe(page, c.traceId, outDir, c.label);
    rows.push(row);
    for (const chk of row.checks) {
      console.log(`${chk.ok ? 'PASS' : 'FAIL'} [${row.label}] ${chk.name} ｜ 期望 ${chk.expect} 实到 ${chk.actual}`);
      if (!chk.ok) exitCode = 1;
    }
  }
} catch (err) {
  console.error(`RESULT BLOCKED：${err.message}`);
  exitCode = 2;
} finally {
  await browser.close();
}
writeFileSync(`${outDir}/grfdom-result.json`, JSON.stringify({ uiBase: UI_BASE, cases: rows }, null, 1), 'utf-8');
console.log(`RESULT ${exitCode === 0 ? 'PASS' : 'FAIL'}（用例 ${rows.length} 条，产物 ${outDir}/）`);
process.exit(exitCode);
