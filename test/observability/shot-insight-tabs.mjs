/**
 * shot-insight-tabs.mjs — AI 洞察页逐 TAB 截图（UI 验收用，可复跑）
 *
 * 为什么必须有它：本页七个 TAB 是懒加载的，**同一时刻只有一个 TAB 在 DOM 里**，
 * 光看首屏截图无法判断「其余六个 TAB 是不是也变好了」。每次 UI 改动后
 * 逐 TAB 出图，是把「我改了共享件」与「七个 TAB 都受益」区分开的唯一办法。
 *
 * 用法（cwd = 仓库根）：
 *   node test/observability/shot-insight-tabs.mjs [--base http://127.0.0.1:8765] [--out tmp/test/ui-0918]
 *
 * 前置：本机 Vite dev server（8765）与后端（9090）在跑，且 obs 的 AI 洞察开关为开。
 *      若开关关着，`/insight` 会被重定向到 `/dashboard` —— 脚本会明确报错而不是截一张 dashboard 图。
 */
import { chromium } from '@playwright/test';
import fs from 'node:fs';
import path from 'node:path';

function arg(name, dflt) {
  const i = process.argv.indexOf(`--${name}`);
  return i >= 0 && process.argv[i + 1] ? process.argv[i + 1] : dflt;
}

const BASE = arg('base', 'http://127.0.0.1:8765').replace(/\/$/, '');
const OUT = path.resolve(process.cwd(), arg('out', 'tmp/test/ui-0918'));
const VIEWPORT = { width: 1500, height: 1180 };

/* ★ key 与 label 都必须与 `src/pages/aiInsights.tabs.js` 的 TAB_ITEMS 一致 ——
   两处极易写错：`perf` 不是 `agent-perf`；`Token 用量` 不是 `Token 成本`
   （设计 39 §5.1：无批准价格表 ⇒ 入口命名不许暗示有金额）。 */
const TABS = [
  ['diagnosis', '智能诊断'],
  ['accuracy', '准确率分析'],
  ['perf', 'Agent 性能'],
  ['token', 'Token 用量'],
  ['external', '外部调用'],
  ['funnel', '业务转化漏斗'],
  ['satisfaction', '用户满意度'],
];

fs.mkdirSync(OUT, { recursive: true });

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: VIEWPORT, deviceScaleFactor: 1 });

// 收集前端运行时错误：截图好看但控制台报错 = 没改完
const errors = [];
page.on('console', (msg) => {
  if (msg.type() === 'error') errors.push(msg.text().slice(0, 300));
});
page.on('pageerror', (err) => errors.push(`[pageerror] ${String(err).slice(0, 300)}`));

const url = `${BASE}/insight`;
console.log(`[shot] goto ${url}`);
await page.goto(url, { waitUntil: 'domcontentloaded', timeout: 60000 });

// 证明「确实到了 AI 洞察页」——否则截出来的是 dashboard（否决式守卫）
try {
  await page.waitForSelector('[data-testid="governed-findings"], [data-testid="insight-readiness"]', {
    timeout: 30000,
  });
} catch {
  const landed = page.url();
  console.error(`[shot] !! 未进入 AI 洞察页（当前 ${landed}）。检查 obs 的 AI 洞察开关是否开启。`);
  await page.screenshot({ path: path.join(OUT, '00-NOT-INSIGHT.png') });
  await browser.close();
  process.exit(2);
}

// ★ 等**挂点落定**，而不是等一个拍脑袋的秒数。
//   实测（2026-09-18）：`/v2/overview` 经 Vite dev proxy 首次请求约 3.7s
//   （同一时刻用 Python 直连 9090 只要 49ms —— 差额在 dev proxy 与冷态），
//   而后端重启后更慢。之前固定 `waitForTimeout(4000)` 曾拍到「受治理判定加载中…」，
//   那张图会被误读成「这块坏了」。**判据必须是 data-loading=0，不是时间。**
try {
  await page.waitForSelector('[data-testid="governed-findings"][data-loading="0"]', { timeout: 60000 });
} catch {
  console.warn('[shot] !! 受治理判定区 60s 内未落定（仍是加载态），后续截图仅供参考');
}
await page.waitForTimeout(1200);

const report = [];
for (const [key, label] of TABS) {
  const tab = page.locator('.ant-tabs-tab', { hasText: label }).first();
  if ((await tab.count()) === 0) {
    console.log(`[shot] SKIP ${key} —— 未找到 TAB「${label}」`);
    report.push({ key, label, ok: false, note: 'tab-not-found' });
    continue;
  }
  await tab.click();
  // 懒加载 + 取数：给足时间，宁可慢也不要拍到骨架
  await page.waitForTimeout(3500);
  const file = path.join(OUT, `${String(report.length + 1).padStart(2, '0')}-${key}.png`);
  await page.screenshot({ path: file });

  // 顺带量一下「这一屏有多少个文字节点」——密度是本次重设计的核心指标
  const density = await page.evaluate(() => {
    const root = document.querySelector('.ix-scope') || document.body;
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
    let nodes = 0;
    let chars = 0;
    let node;
    while ((node = walker.nextNode())) {
      const t = (node.textContent || '').trim();
      if (!t) continue;
      nodes += 1;
      chars += t.length;
    }
    return { nodes, chars, height: root.scrollHeight };
  });
  report.push({ key, label, ok: true, file: path.relative(process.cwd(), file), ...density });
  console.log(
    `[shot] ${key.padEnd(13)} 文字节点 ${String(density.nodes).padStart(4)}  字符 ${String(density.chars).padStart(5)}  页高 ${density.height}px  -> ${path.relative(process.cwd(), file)}`
  );
}

await browser.close();

console.log('\n[shot] summary');
for (const r of report) {
  console.log(r.ok ? `  ok   ${r.key}` : `  FAIL ${r.key} (${r.note})`);
}
if (errors.length) {
  console.log(`\n[shot] 前端错误 ${errors.length} 条（截图可信度存疑）：`);
  for (const e of errors.slice(0, 10)) console.log(`  - ${e}`);
} else {
  console.log('\n[shot] 无前端控制台错误');
}
console.log(`[shot] 产物目录 ${path.relative(process.cwd(), OUT)}`);
