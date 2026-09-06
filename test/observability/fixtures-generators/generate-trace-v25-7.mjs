import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(scriptDir, '..');
const specsDir = path.join(repoRoot, 'docs', 'specs');
const hostPath = path.join(specsDir, '可观测DEMO-v25.5-WorkBuddy-0826.html');
const fragmentPath = path.join(specsDir, 'trace-detail-v3.fragment.html');
const outputPath = path.join(specsDir, '可观测DEMO-v25.7-WorkBuddy-0828.html');
const standalonePath = path.join(specsDir, 'trace-detail-standalone-v3.html');

const host = fs.readFileSync(hostPath, 'utf8');
const fragment = fs.readFileSync(fragmentPath, 'utf8').trim();

const traceStartMarker = '<div class="page" id="p-trace">';
const nextPageMarker = '<div class="page" id="p-insight">';
const traceStart = host.indexOf(traceStartMarker);
const traceEnd = host.indexOf(nextPageMarker, traceStart);

if (traceStart < 0 || traceEnd < 0 || traceEnd <= traceStart) {
  throw new Error('Unable to locate the V25.5 Trace page boundaries.');
}
if (!fragment.includes('<!--TVD-FRAGMENT-START-->') || !fragment.includes('<!--TVD-FRAGMENT-END-->')) {
  throw new Error('Trace detail fragment markers are incomplete.');
}
if ((host.match(/<!--TVD-FRAGMENT-START-->/g) || []).length) {
  throw new Error('V25.5 host already contains a Trace detail fragment.');
}

const tracePage = `<div class="page" id="p-trace">
  <div class="filter-bar">
    <input class="filter-input" placeholder="user.id"><input class="filter-input" placeholder="session.id"><input class="filter-input" placeholder="trace.id">
    <select class="filter-select"><option>全部层级</option><option>L0</option><option>L1</option><option>L2</option></select>
    <select class="filter-select"><option>全部状态</option><option>正常</option><option>异常</option><option>WAITING_SOURCE</option></select>
    <button class="btn-primary">查询</button>
    <span class="text-muted" style="margin-left:auto;font-size:11px">静态 DEMO · 仅首行提供完整详情，其余行等待数据源</span>
  </div>
  <div class="card" style="padding:0;overflow-x:auto">
    <table class="tbl" style="table-layout:fixed;min-width:980px;font-size:11px"><colgroup><col style="width:78px"><col style="width:68px"><col style="width:96px"><col style="width:112px"><col style="width:112px"><col style="width:62px"><col style="width:72px"><col style="width:64px"><col style="width:112px"><col style="width:60px"></colgroup><thead><tr><th>Trace ID</th><th>User ID</th><th>Session ID</th><th>Agents 链</th><th>意图链</th><th>耗时</th><th title="E2E 首响：Agent 入口收到请求至首次返回用户的时间；不是单次模型首 token">E2E 首响</th><th>Token</th><th>状态</th><th>操作</th></tr></thead><tbody>
      <tr onclick="openTraceDetail('c3d4e5f6')"><td class="mono">c3d4e5f6</td><td class="mono">u_8821</td><td class="mono link" onclick="sw('session');event.stopPropagation()">s_3f09a1b2</td><td class="mono">L0→WEALTH</td><td class="mono">WEALTH_CONSULT</td><td>11.52s</td><td>9.40s</td><td>7,448</td><td><span class="badge badge-warning">成功 · 含重试</span></td><td><button class="trace-view-btn" onclick="openTraceDetail('c3d4e5f6');event.stopPropagation()">查看</button></td></tr>
      <tr><td class="mono">a1b2c3d4</td><td class="mono">u_8821</td><td class="mono">s_3f09a1b2</td><td class="mono">L0→TRANSFER</td><td class="mono">TRANSFER</td><td>UNAVAILABLE</td><td>UNAVAILABLE</td><td>UNAVAILABLE</td><td><span class="badge badge-info">WAITING_SOURCE</span></td><td><button class="trace-view-btn" disabled title="后端数据未接入" style="opacity:.45;cursor:not-allowed">待接入</button></td></tr>
      <tr><td class="mono">d5e6f7a8</td><td class="mono">u_8821</td><td class="mono">s_3f09a1b2</td><td class="mono">L0→TRANSFER</td><td class="mono">FOLLOW_UP</td><td>UNAVAILABLE</td><td>UNAVAILABLE</td><td>UNAVAILABLE</td><td><span class="badge badge-info">WAITING_SOURCE</span></td><td><button class="trace-view-btn" disabled title="后端数据未接入" style="opacity:.45;cursor:not-allowed">待接入</button></td></tr>
      <tr><td class="mono">test3r2</td><td class="mono">test3</td><td class="mono">test3</td><td class="mono">L0→CHAT</td><td class="mono">CHAT</td><td>UNAVAILABLE</td><td>UNAVAILABLE</td><td>UNAVAILABLE</td><td><span class="badge badge-error">异常 · 无详情源</span></td><td><button class="trace-view-btn" disabled title="后端数据未接入" style="opacity:.45;cursor:not-allowed">待接入</button></td></tr>
    </tbody></table>
  </div>
</div>

<!-- V25.7：旧三视图弹窗已移除，链路详情由 TraceDetailV3 全屏抽屉接管。 -->

`;

let output = host.slice(0, traceStart) + tracePage + host.slice(traceEnd);
output = output.replace(
  /<title>[^<]*<\/title>/,
  '<title>Bank AI Observability — V25.7 · Trace 详情补全版</title>'
);
output = output.replace('</body>', `${fragment}\n</body>`);
output = output
  .replaceAll('模型首 Token 延迟 TTFT', '模型首 Token 延迟')
  .replaceAll('TTFT', '模型首 Token');

const startCount = (output.match(/<!--TVD-FRAGMENT-START-->/g) || []).length;
const pageIds = [...output.matchAll(/<div class="page(?: active)?" id="([^"]+)"/g)].map((match) => match[1]);
if (startCount !== 1) throw new Error(`Expected one Trace fragment, found ${startCount}.`);
if (new Set(pageIds).size !== 8) throw new Error(`Expected eight unique demo pages, found ${pageIds.join(', ')}.`);

fs.writeFileSync(outputPath, output, 'utf8');
const standalone = `<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width,initial-scale=1.0">
  <title>Trace 详情 · 独立路由 V3</title>
  <style>html,body{margin:0;width:100%;height:100%;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI","PingFang SC","Microsoft YaHei",sans-serif;background:#f5f6f8}</style>
</head>
<body>
${fragment}
</body>
</html>
`;
fs.writeFileSync(standalonePath, standalone, 'utf8');
console.log(JSON.stringify({ outputPath, standalonePath, bytes: Buffer.byteLength(output), pageIds }, null, 2));
