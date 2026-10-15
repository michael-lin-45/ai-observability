#!/usr/bin/env node
/**
 * GRF-02 的浏览器探针：载体这类"完全没图定义"的 trace，在**运行视图**里到底画成什么。
 *
 * 判据（用例 GRF-02）：页面显示"无图定义"或走已采集调用；**反向**：不得由 span 瀑布顺序反推业务路径、
 * 不得画回退链（`77` v1.3 现行口径）。载体侧实测完全不产图运行身份（79 §13-P-70），
 * 所以这半条只能靠真实渲染定案 —— 组件级测试不能替代它。
 *
 * 认法（读 `GraphRunView.jsx:440-475` 的降级分支，不是猜类名）：
 *   - `tvd-graph-empty` 文本 = "无图定义"（items 为空且 missingDefinition）
 *   - `tvd-collected-title` = "已采集调用"、`tvd-business-graph-status` = 无定义说明（collected 模式）
 *   - `tvd-graph-no-definition` = "无图定义"（missingDefinition 且非 collected）
 *   - `tvd-replay`（观测回放按钮）**只在非 collected 模式**渲染 ⇒ 它出现在无定义链路上就是"画了业务路径"
 *   - `tvd-inference-note` = 虚线推断展示 ⇒ 出现即记为"画了推断关系"，按判据要挑出来
 *
 * 跑法（口令只从 gitignore 的账号文件读进进程，绝不打印、绝不入库；产物落 tmp/）：
 *   node test/observability/grf02_no_definition_probe.mjs \
 *     --case carrier=d68f61c09fa9aec4d7b284d723b19ae6 \
 *     --case mbank=ffd57cc5dc0db088b964cf57596f4f5e \
 *     --out tmp/test/jiuwen-grf02
 * `--case 对照系统=<traceId>` 那条是**正对照**：带图身份的链路应当真画出业务图并有回放按钮，
 *  用来证明这个探针不是"永远看到无定义"。
 */

import { readFileSync, mkdirSync } from 'node:fs';
import { chromium } from '@playwright/test';

// 实测这个 SPA 挂在**根路径**（访问 `/obs/dashboard` 会自己跳成 `/dashboard`），所以默认不带 /obs 前缀；
// 也别用 networkidle 等页面 —— 列表页有轮询，networkidle 永远不满足（实测 30s 超时）。
const UI_BASE = (process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765').replace(/\/+$/, '');
const ACCOUNTS = 'tmp/test/jiuwen-manual-durable/accounts.local.txt';
const USER = process.env.OBS_E2E_ADMIN_USERNAME || 'jiuwen-admin';

function readPassword() {
  // 账号文件形状：`<用户名> <角色> <口令>`；这里只取值、不打印。
  const line = readFileSync(ACCOUNTS, 'utf-8')
    .split(/\r?\n/)
    .map((l) => l.trim())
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
      const [label, traceId] = argv[i + 1].split('=');
      if (label && traceId) cases.push({ label, traceId });
    }
  }
  return cases;
}

async function login(page, password) {
  const api = page.context().request;
  const origin = new URL(UI_BASE).origin;
  if ((await api.get(`${origin}/api/v1/auth/me`)).status() === 200) return;   // 已有会话就别再登一遍
  await page.goto(`${UI_BASE}/dashboard`, { waitUntil: 'domcontentloaded', timeout: 90000 });
  // 坑（本轮实测）：`domcontentloaded` 时这个 React 应用常常还没渲染出登录卡片，
  // 用 `isVisible()` 拍一次快照就会当成"已登录"跳过填表，最后 /auth/me 恒 401。
  // 必须等元素出现，而不是拍一次可见性。
  await page.getByRole('heading', { name: '登录管理台' }).waitFor({ state: 'visible', timeout: 60000 });
  await page.getByLabel('用户名').fill(USER);
  await page.getByLabel('密码', { exact: true }).fill(password);
  await page.getByRole('button', { name: '登录', exact: true }).click();

  let status = 0;
  for (let i = 0; i < 60; i += 1) {
    status = (await api.get(`${origin}/api/v1/auth/me`)).status();
    if (status === 200) break;
    await page.waitForTimeout(500);
  }
  if (status !== 200) {
    const err = (await page.locator('#login-error').innerText().catch(() => '')) || '(页面上没有 #login-error)';
    throw new Error(`登录后 /auth/me 仍不是 200（最后 ${status}），页面提示：${err}`);
  }
}

async function probe(page, traceId, outDir, label) {
  await page.goto(`${UI_BASE}/trace?traceId=${encodeURIComponent(traceId)}`,
    { waitUntil: 'domcontentloaded', timeout: 90000 });
  // 深链打开的是详情抽屉，**默认停在瀑布页**（实测 URL 尾巴 `&view=wf`）；运行视图要点 `tvd-tabgraph` 才渲染，
  // 所以直接等 `tvd-graphview` 会白等 90s 超时。
  await page.locator('[data-testid="tvd-tabgraph"]').first().waitFor({ state: 'visible', timeout: 90000 });
  await page.locator('[data-testid="tvd-tabgraph"]').first().click();
  const graph = page.locator('[data-testid="tvd-graphview"]').first();
  await graph.waitFor({ state: 'visible', timeout: 90000 });
  await page.waitForTimeout(2500);      // 图渲染与二次取数（详情接口按 traceId 单独请求）

  const textOf = async (sel) => ((await page.locator(sel).first().innerText().catch(() => '')) || '').trim();
  const countOf = async (sel) => await page.locator(sel).count();

  const result = {
    label,
    traceId,
    空态文本: await textOf('[data-testid="tvd-graph-empty"]'),
    空态节点数: await countOf('[data-testid="tvd-graph-empty"]'),
    已采集调用: await countOf('[data-testid="tvd-collected-title"]'),
    无图定义标记: await countOf('[data-testid="tvd-graph-no-definition"]'),
    图状态说明: await textOf('[data-testid="tvd-business-graph-status"]'),
    推断虚线提示: await countOf('[data-testid="tvd-inference-note"]'),
    观测回放按钮: await countOf('[data-testid="tvd-replay"]'),
    运行视图全文: (await graph.innerText().catch(() => '')).replace(/\s+/g, ' ').slice(0, 600),
  };
  await page.screenshot({ path: `${outDir}/grf02-${label}.png`, fullPage: false });
  return result;
}

const outDir = (() => {
  const i = process.argv.indexOf('--out');
  return i > 0 && process.argv[i + 1] ? process.argv[i + 1] : 'tmp/test/jiuwen-grf02';
})();
mkdirSync(outDir, { recursive: true });

const cases = parseCases(process.argv.slice(2));
if (cases.length === 0) {
  console.error('至少给一条 --case 标签=<traceId>');
  process.exit(2);
}

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1500, height: 950 } });
const rows = [];
try {
  await login(page, readPassword());
  for (const c of cases) rows.push(await probe(page, c.traceId, outDir, c.label));
} finally {
  await browser.close();
}

console.log(JSON.stringify({ uiBase: UI_BASE, cases: rows }, null, 1));
process.exit(0);
