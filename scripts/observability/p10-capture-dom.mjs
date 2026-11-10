#!/usr/bin/env node
/**
 * P10 两栈原 UI「真实渲染后」的 DOM 抓取（纯 Node，无第三方依赖）。
 *
 * 目的：FE-11 需要「同一夹具、同一请求下两栈原 UI 的实际渲染结果」，不能只用接口响应。
 * 本脚本用本机 Edge/Chrome 的 CDP（Chrome DevTools Protocol）打开 UI → 输入问题 → 等渲染稳定
 * → 取 innerText/结构化字段/整页 PNG 截图，写一份可核原件（含 sha256）。
 *
 * 关键约束：
 *   - 不占用任何已声明端口：浏览器用 --remote-debugging-port=0，实际端口从
 *     <user-data-dir>/DevToolsActivePort 读取（文件两行：端口、浏览器 ws 路径）。
 *   - 只连 127.0.0.1；不访问外网。
 *   - 浏览器进程在 finally 中回收，回收结果写进 receipt；--keep-profile 时保留 profile 目录。
 *   - --dry-run 只做参数解析与计划输出，不启动浏览器、不连任何端口。
 *
 * 用法：
 *   node scripts/observability/p10-capture-dom.mjs --url http://127.0.0.1:18180/ \
 *     --tag legacy --out tmp/test/p10-dual-stack-window-1108/dom/legacy-ui.json
 *   node scripts/observability/p10-capture-dom.mjs --url http://127.0.0.1:15173/ \
 *     --tag jiuwen --out .../dom/jiuwen-ui.json
 *   node scripts/observability/p10-capture-dom.mjs --url http://127.0.0.1:18180/ \
 *     --tag legacy --out ... --dry-run
 *
 * 退出码：0 抓到并落盘；1 抓取失败（仍会落盘 verdict=FAIL 的 receipt）；2 参数/环境错误。
 */

import { spawn } from 'node:child_process';
import { mkdir, readFile, writeFile, rm } from 'node:fs/promises';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const REPO = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');
const BROWSER_CANDIDATES = [
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
  'C:/Program Files/Microsoft/Edge/Application/msedge.exe',
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  'C:/Program Files (x86)/Google/Chrome/Application/chrome.exe',
];

function parseArgs(argv) {
  const out = {
    url: '', out: '', tag: '', plan: '', browser: '',
    userDataDir: '', timeoutSec: 120, viewport: '1280x900',
    dryRun: false, headed: false, keepProfile: false,
  };
  for (let i = 2; i < argv.length; i++) {
    const a = argv[i];
    const need = () => {
      const v = argv[++i];
      if (v === undefined || v.startsWith('--')) throw new Error(`参数 ${a} 缺少取值`);
      return v;
    };
    switch (a) {
      case '--url': out.url = need(); break;
      case '--out': out.out = need(); break;
      case '--tag': out.tag = need(); break;
      case '--plan': out.plan = need(); break;
      case '--browser': out.browser = need(); break;
      case '--user-data-dir': out.userDataDir = need(); break;
      case '--timeout-sec': out.timeoutSec = Number(need()); break;
      case '--viewport': out.viewport = need(); break;
      case '--dry-run': out.dryRun = true; break;
      case '--headed': out.headed = true; break;
      case '--keep-profile': out.keepProfile = true; break;
      case '--help': case '-h': out.help = true; break;
      default: throw new Error(`未知参数：${a}`);
    }
  }
  return out;
}

/** 默认交互计划：先等首屏渲染，再问余额，再问理财推荐。 */
const DEFAULT_PLAN = {
  schema: 'p10-dom-capture-plan-v1',
  note: '快捷提示短语在两栈都未必被夹具识别，这里直接输入完整问句；waitText 只用于确认渲染推进。',
  steps: [
    { action: 'waitReady', timeoutSec: 45 },
    { action: 'prompt', text: '查询余额', waitText: '余额', timeoutSec: 90 },
    { action: 'snapshot', name: 'balance' },
    { action: 'prompt', text: '推荐理财产品', waitText: '理财', timeoutSec: 120 },
    { action: 'snapshot', name: 'wealth' },
  ],
};

function sha256(buf) {
  return createHash('sha256').update(buf).digest('hex');
}

function detectBrowser(explicit) {
  if (explicit) {
    if (!existsSync(explicit)) throw new Error(`指定的浏览器不存在：${explicit}`);
    return explicit;
  }
  const hit = BROWSER_CANDIDATES.find((p) => existsSync(p));
  if (!hit) throw new Error(`未找到 Edge/Chrome；请用 --browser 指定可执行文件`);
  return hit;
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function waitFor(fn, timeoutMs, intervalMs = 500, label = 'condition') {
  const deadline = Date.now() + timeoutMs;
  let last;
  while (Date.now() < deadline) {
    last = await fn();
    if (last) return last;
    await sleep(intervalMs);
  }
  throw new Error(`等待超时：${label}`);
}

class Cdp {
  constructor(ws) {
    this.ws = ws;
    this.nextId = 0;
    this.pending = new Map();
    this.events = [];
    ws.addEventListener('message', (ev) => {
      const msg = JSON.parse(ev.data);
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id);
        this.pending.delete(msg.id);
        if (msg.error) reject(new Error(`${msg.error.message} (${msg.error.code})`));
        else resolve(msg.result);
      } else if (msg.method) {
        this.events.push(msg);
      }
    });
  }

  send(method, params = {}, timeoutMs = 30000) {
    const id = ++this.nextId;
    const payload = JSON.stringify({ id, method, params });
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        if (this.pending.has(id)) {
          this.pending.delete(id);
          reject(new Error(`CDP 超时：${method}`));
        }
      }, timeoutMs);
      this.pending.set(id, {
        resolve: (v) => { clearTimeout(timer); resolve(v); },
        reject: (e) => { clearTimeout(timer); reject(e); },
      });
      this.ws.send(payload);
    });
  }
}

const EXTRACT_FN = `(() => {
  const body = document.body;
  const text = (body && body.innerText) || '';
  const lines = text.split('\\n').map((s) => s.trim()).filter(Boolean);
  const pairs = [];
  for (let i = 0; i < lines.length; i++) {
    const label = lines[i];
    const value = lines[i + 1] || '';
    if (/^(总资产|可用余额|冻结|持仓|账户余额|本月|收入|支出|年化|起购|风险等级)/.test(label) && /[\\d.,%]/.test(value)) {
      pairs.push({ label, value });
    }
  }
  const amounts = [];
  const re = /[\\d,]+\\.[\\d]{2}/g;
  let m;
  while ((m = re.exec(text)) !== null && amounts.length < 60) {
    amounts.push({ text: m[0], context: text.slice(Math.max(0, m.index - 24), m.index + m[0].length + 12) });
  }
  const cards = [];
  for (const el of document.querySelectorAll('[class*="card"],[class*="Card"]')) {
    const t = (el.innerText || '').trim();
    if (t && t.length < 400) cards.push({ tag: el.tagName, cls: String(el.className).slice(0, 120), text: t });
    if (cards.length >= 40) break;
  }
  const buttons = [...document.querySelectorAll('button')].map((b) => ({ text: (b.innerText || '').trim().slice(0, 40), disabled: b.disabled })).slice(0, 40);
  return {
    title: document.title, url: location.href, readyState: document.readyState,
    chars: text.length, innerText: text, labelValuePairs: pairs, amounts, cards, buttons,
  };
})()`;

const SET_VALUE_FN = `(txt) => {
  const el = document.querySelector('textarea, input[type="text"], input:not([type])');
  if (!el) return { ok: false, reason: 'NO_INPUT' };
  const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  const setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
  el.focus();
  setter.call(el, txt);
  el.dispatchEvent(new Event('input', { bubbles: true }));
  el.dispatchEvent(new Event('change', { bubbles: true }));
  return { ok: true, tag: el.tagName, length: el.value.length };
}`;

const CLICK_SEND_FN = `() => {
  const rx = /发送|提交|查询|搜索|确定|确认/;
  const btns = [...document.querySelectorAll('button')].filter((b) => !b.disabled && rx.test(b.innerText || b.getAttribute('aria-label') || ''));
  if (btns.length === 0) return { ok: false, reason: 'NO_SEND_BUTTON' };
  btns[0].click();
  return { ok: true, text: (btns[0].innerText || '').trim().slice(0, 40) };
}`;

const PRESS_ENTER_FN = `() => {
  const el = document.querySelector('textarea, input[type="text"], input:not([type])');
  if (!el) return { ok: false, reason: 'NO_INPUT' };
  const opts = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true };
  el.dispatchEvent(new KeyboardEvent('keydown', opts));
  el.dispatchEvent(new KeyboardEvent('keyup', opts));
  return { ok: true };
}`;

// 按可见文案点击（Tab 是内存态、无 URL 路由，只能点导航按钮切换页面）
const CLICK_TEXT_FN = `(txt) => {
  const target = String(txt || '').trim();
  if (!target) return { ok: false, reason: 'EMPTY_TEXT' };
  const nodes = [...document.querySelectorAll('button, [role="tab"], a, li, div, span')];
  const hit = nodes.find((el) => (el.innerText || '').trim() === target && el.children.length <= 2);
  if (!hit) return { ok: false, reason: 'NO_MATCH' };
  hit.click();
  return { ok: true, text: (hit.innerText || '').trim().slice(0, 40), tag: hit.tagName };
}`;

async function main() {
  let args;
  try {
    args = parseArgs(process.argv);
  } catch (err) {
    console.error(`参数错误：${err.message}`);
    return 2;
  }
  if (args.help) {
    console.log('p10-capture-dom.mjs --url <url> --out <file> [--tag legacy|jiuwen] [--plan file] [--dry-run]');
    return 0;
  }
  if (!args.url) { console.error('缺少 --url'); return 2; }
  if (!args.out) { console.error('缺少 --out'); return 2; }
  if (!/^http:\/\/127\.0\.0\.1:(\d{2,5})/.test(args.url)) {
    console.error(`--url 必须是 127.0.0.1 回环地址：${args.url}`);
    return 2;
  }

  const tag = args.tag || (args.url.includes(':18180') ? 'legacy' : args.url.includes(':15173') ? 'jiuwen' : 'unknown');
  const outPath = path.resolve(args.out);
  const outDir = path.dirname(outPath);
  const stamp = new Date().toISOString();

  let plan = DEFAULT_PLAN;
  let planSource = 'builtin';
  if (args.plan) {
    plan = JSON.parse(await readFile(path.resolve(args.plan), 'utf8'));
    planSource = path.resolve(args.plan);
  }
  if (!Array.isArray(plan.steps) || plan.steps.length === 0) throw new Error('plan.steps 必须非空数组');

  const userDataDir = path.resolve(
    args.userDataDir || path.join(REPO, 'tmp', 'test', 'p10-dom-profile', `${tag}-${Date.now()}`),
  );
  const browserPath = args.browser || BROWSER_CANDIDATES.find((p) => existsSync(p)) || '';

  const receiptBase = {
    schema: 'p10-dom-capture-v1',
    tag,
    url: args.url,
    capturedAt: stamp,
    plan: { source: planSource, steps: plan.steps },
    launch: {
      browserPath,
      headless: !args.headed,
      viewport: args.viewport,
      userDataDir,
      remoteDebuggingPort: 0,
      note: '端口 0 = 由浏览器分配，实际端口只从 DevToolsActivePort 读取，不占用任何声明端口',
    },
  };

  if (args.dryRun) {
    const dry = {
      ...receiptBase,
      mode: 'dry-run',
      verdict: 'DRY_RUN',
      executed: { browserLaunched: false, portsTouched: [], network: 'none' },
      resolved: { outPath, outDir, browserExists: browserPath ? existsSync(browserPath) : false },
      steps: plan.steps.map((s) => ({ action: s.action, wouldRun: true, timeoutSec: s.timeoutSec ?? null })),
    };
    await mkdir(outDir, { recursive: true });
    await writeFile(`${outPath}.dryrun.json`, JSON.stringify(dry, null, 2), 'utf8');
    console.log(JSON.stringify({ verdict: 'DRY_RUN', out: `${outPath}.dryrun.json`, steps: plan.steps.length, browserPath: browserPath || null }, null, 2));
    return browserPath ? 0 : 2;
  }

  if (!browserPath) { console.error('未找到 Edge/Chrome，请用 --browser 指定'); return 2; }

  await mkdir(outDir, { recursive: true });
  await mkdir(userDataDir, { recursive: true });

  const [vw, vh] = args.viewport.split('x').map((n) => Number(n));
  const browserArgs = [
    headlessFlag(args.headed),
    '--disable-gpu',
    '--no-first-run',
    '--no-default-browser-check',
    '--disable-extensions',
    '--disable-background-networking',
    '--disable-sync',
    `--window-size=${vw},${vh}`,
    `--user-data-dir=${userDataDir}`,
    '--remote-debugging-port=0',
    'about:blank',
  ];

  const receipt = { ...receiptBase, mode: 'capture', verdict: 'FAIL', error: null, steps: [], snapshots: [], browser: {}, page: {}, startedAt: stamp };
  let child = null;
  let ws = null;
  const deadline = Date.now() + args.timeoutSec * 1000;

  try {
    child = spawn(browserPath, browserArgs, { stdio: ['ignore', 'pipe', 'pipe'], windowsHide: !args.headed });
    const stderrChunks = [];
    child.stderr.on('data', (d) => stderrChunks.push(String(d)));
    child.on('error', (e) => { receipt.error = `浏览器启动失败：${e.message}`; });

    const portFile = path.join(userDataDir, 'DevToolsActivePort');
    const portInfo = await waitFor(async () => {
      if (!existsSync(portFile)) {
        if (receipt.error) throw new Error(receipt.error);
        return null;
      }
      const raw = await readFile(portFile, 'utf8').catch(() => '');
      const [port, wsPath] = raw.split(/\r?\n/).map((s) => s.trim());
      return port && wsPath ? { port: Number(port), wsPath } : null;
    }, 30000, 200, 'DevToolsActivePort');

    const version = await fetch(`http://127.0.0.1:${portInfo.port}/json/version`).then((r) => r.json());
    receipt.browser = {
      pid: child.pid,
      path: browserPath,
      version: version.Browser,
      devToolsPort: portInfo.port,
      devToolsProtocol: version['Protocol-Version'],
      stderrTail: stderrChunks.join('').slice(-800) || null,
    };

    const target = await fetch(
      `http://127.0.0.1:${portInfo.port}/json/new?${encodeURIComponent(args.url)}`,
      { method: 'PUT' },
    ).then((r) => r.json());

    ws = new WebSocket(target.webSocketDebuggerUrl);
    await new Promise((resolve, reject) => {
      ws.addEventListener('open', resolve, { once: true });
      ws.addEventListener('error', () => reject(new Error('CDP WebSocket 连接失败')), { once: true });
    });
    const cdp = new Cdp(ws);

    await cdp.send('Page.enable');
    await cdp.send('Runtime.enable');
    await cdp.send('Emulation.setDeviceMetricsOverride', {
      width: vw, height: vh, deviceScaleFactor: 1, mobile: false,
    });

    const evaluate = async (expression) => {
      const res = await cdp.send('Runtime.evaluate', {
        expression, returnByValue: true, awaitPromise: true,
      }, Math.max(5000, deadline - Date.now()));
      if (res.exceptionDetails) throw new Error(`页面执行失败：${res.exceptionDetails.text}`);
      return res.result.value;
    };

    await evaluate(`location.href`).catch(() => null);

    const waitReady = async (timeoutSec) => {
      const ms = Math.min(timeoutSec * 1000, Math.max(5000, deadline - Date.now()));
      const v = await waitFor(async () => {
        const state = await evaluate(`({ s: document.readyState, n: document.body ? document.body.innerText.trim().length : 0 })`);
        return state && state.s !== 'loading' && state.n > 0 ? state : null;
      }, ms, 500, '首屏渲染');
      return v;
    };

    const waitText = async (needle, timeoutSec) => {
      const ms = Math.min(timeoutSec * 1000, Math.max(5000, deadline - Date.now()));
      const started = Date.now();
      let stable = 0;
      let last = -1;
      while (Date.now() < deadline) {
        const probe = await evaluate(`({ has: document.body ? document.body.innerText.includes(${JSON.stringify(needle)}) : false, n: document.body ? document.body.innerText.length : 0 })`);
        if (probe.has && probe.n === last) {
          stable += 1;
          if (stable >= 3) return { waitedMs: Date.now() - started, chars: probe.n };
        } else {
          stable = 0;
        }
        last = probe.n;
        if (Date.now() - started > ms) throw new Error(`等待文本超时：${needle}`);
        await sleep(500);
      }
      throw new Error(`等待文本超时：${needle}`);
    };

    const snapshot = async (name, index) => {
      const data = await evaluate(EXTRACT_FN);
      const shot = await cdp.send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: true }, 60000);
      const pngBuf = Buffer.from(shot.data, 'base64');
      const pngPath = outPath.replace(/\.json$/i, '') + `-${name}.png`;
      await writeFile(pngPath, pngBuf);
      return {
        name,
        at: new Date().toISOString(),
        chars: data.chars,
        innerText: data.innerText,
        structured: {
          title: data.title, url: data.url, readyState: data.readyState,
          labelValuePairs: data.labelValuePairs, amounts: data.amounts,
          cards: data.cards, buttons: data.buttons,
        },
        screenshot: { path: pngPath, bytes: pngBuf.length, sha256: sha256(pngBuf) },
      };
    };

    for (const step of plan.steps) {
      const entry = { action: step.action, at: new Date().toISOString(), ok: false };
      if (Date.now() > deadline) throw new Error(`总超时 ${args.timeoutSec}s`);
      if (step.action === 'waitReady') {
        entry.ready = await waitReady(step.timeoutSec ?? 45);
        entry.ok = true;
      } else if (step.action === 'prompt') {
        const typed = await evaluate(`(${SET_VALUE_FN})(${JSON.stringify(step.text)})`);
        if (!typed.ok) throw new Error(`找不到输入框（${typed.reason}）`);
        const clicked = await evaluate(`(${CLICK_SEND_FN})()`);
        if (!clicked.ok) {
          await evaluate(`(${PRESS_ENTER_FN})()`);
          entry.trigger = 'enter-key';
        } else {
          entry.trigger = `button:${clicked.text}`;
        }
        entry.text = step.text;
        if (step.waitText) entry.render = await waitText(step.waitText, step.timeoutSec ?? 90);
        entry.ok = true;
      } else if (step.action === 'snapshot') {
        const snap = await snapshot(step.name, receipt.snapshots.length);
        receipt.snapshots.push(snap);
        entry.name = step.name;
        entry.chars = snap.chars;
        entry.ok = true;
      } else if (step.action === 'sleep') {
        await sleep((step.ms ?? 1000));
        entry.ok = true;
      } else if (step.action === 'click') {
        const clicked = await evaluate(`(${CLICK_TEXT_FN})(${JSON.stringify(step.text)})`);
        if (!clicked.ok) throw new Error(`点击失败（${clicked.reason}）：${step.text}`);
        entry.text = step.text;
        entry.clicked = clicked;
        if (step.waitText) entry.render = await waitText(step.waitText, step.timeoutSec ?? 30);
        entry.ok = true;
      } else {
        throw new Error(`未知 step：${step.action}`);
      }
      entry.finishedAt = new Date().toISOString();
      receipt.steps.push(entry);
    }

    const finalData = await evaluate(EXTRACT_FN);
    receipt.page = {
      title: finalData.title, url: finalData.url, readyState: finalData.readyState, chars: finalData.chars,
    };
    receipt.finalText = finalData.innerText;
    receipt.finalStructured = {
      labelValuePairs: finalData.labelValuePairs,
      amounts: finalData.amounts,
      cards: finalData.cards,
    };
    receipt.verdict = 'PASS';
    receipt.finishedAt = new Date().toISOString();
  } catch (err) {
    receipt.error = String(err && err.message ? err.message : err);
    receipt.verdict = 'FAIL';
    receipt.finishedAt = new Date().toISOString();
  } finally {
    try { if (ws) ws.close(); } catch { /* ignore */ }
    const killInfo = { pid: child ? child.pid : null, killed: false };
    if (child) {
      try { child.kill(); killInfo.killed = true; } catch { /* ignore */ }
      await sleep(300);
      try {
        child.kill('SIGKILL');
      } catch { /* ignore */ }
    }
    receipt.browser = { ...(receipt.browser || {}), recycle: killInfo };
    if (!args.keepProfile) {
      try { await rm(userDataDir, { recursive: true, force: true }); receipt.browser.profileRemoved = true; }
      catch { receipt.browser.profileRemoved = false; }
    }
    receipt.receiptSha256 = sha256(Buffer.from(JSON.stringify(receipt)));
    await writeFile(outPath, JSON.stringify(receipt, null, 2), 'utf8');
    console.log(JSON.stringify({
      verdict: receipt.verdict, tag, out: outPath, error: receipt.error,
      snapshots: receipt.snapshots.map((s) => ({ name: s.name, chars: s.chars, png: s.screenshot.path })),
    }, null, 2));
  }
  return receipt.verdict === 'PASS' ? 0 : 1;
}

function headlessFlag(headed) {
  return headed ? '--headless=false' : '--headless=new';
}

main().then((code) => process.exit(code)).catch((err) => {
  console.error(`未捕获错误：${err && err.stack ? err.stack : err}`);
  process.exit(2);
});
