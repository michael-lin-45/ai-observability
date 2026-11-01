/**
 * T13 最小金丝雀探针（R126-11/A126-11 修正 · node 版）
 *
 * 为什么是 node：本会话 PowerShell 通道无法创建 native 子进程（静默失败），
 * 而 bash 通道的 node 22 可正常 spawn/kill（已实测）。探针本身必须真子进程，
 * 故走 node；纯解析/对账逻辑仍可用内联方式。
 *
 * 口径（写死，不得外扩）：只证明「观察窗口内该自有探针是否存活」与
 * 「本测试能否主动终止它」。不能证明后续窗口安静，不能识别终止者
 * （无 OS 级进程创建/停止链，不认定 JIUWEN）。
 *
 * 用法：node t13-canary-probe.mjs [evidenceDir]
 * 产出：canary-probe.json + alive/victim/bad 三份日志
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const outDir = process.argv[2]
  || path.join(process.cwd(), 'tmp', 'test', 'ai-insight-closure', `canary-${Date.now()}`);
fs.mkdirSync(outDir, { recursive: true });

const aliveSrc = 'setTimeout(()=>{}, 3600_000);';   // 1h 长活，父进程随时可杀
const results = {};

function startProbe(tag, script) {
  const fd = fs.openSync(path.join(outDir, `${tag}.log`), 'a');
  const child = spawn(process.execPath, ['-e', script], { stdio: ['ignore', fd, fd] });
  fs.closeSync(fd);
  return child;
}

// ---- 正对照：无干扰观察 20s，应存活 ----
const alive = startProbe('alive', aliveSrc);
const aliveOk = await new Promise((resolve) => {
  const t0 = Date.now();
  const timer = setInterval(() => {
    if (alive.exitCode !== null || alive.signalCode !== null) { clearInterval(timer); resolve(false); }
    else if (Date.now() - t0 >= 20_000) { clearInterval(timer); resolve(true); }
  }, 1000);
});
results.alive = { ok: aliveOk, pid: alive.pid, windowSec: 20, exited: alive.exitCode !== null };
alive.kill('SIGTERM');
await new Promise((r) => alive.once('exit', (code, sig) => { results.aliveStoppedByTest = { code, signal: sig, classification: 'test-initiated-stop' }; r(); }));

// ---- 负对照：本测试主动终止，须与「外部终止」区分 ----
const victim = startProbe('victim', aliveSrc);
await new Promise((r) => setTimeout(r, 3000));
victim.kill('SIGTERM');
await new Promise((r) => victim.once('exit', (code, sig) => {
  results.killedByTest = { exited: true, code, signal: sig, classification: 'test-initiated-stop' }; r();
}));

// ---- 启动失败对照：非零退出须被判为「启动失败」，不得当作存活 ----
const bad = spawn(process.execPath, ['-e', 'process.exit(42)'], { stdio: 'ignore' });
await new Promise((r) => bad.once('exit', (code) => {
  results.launchFailure = { exited: true, code, classification: 'launch-failure' }; r();
}));

const verdict = (aliveOk && results.killedByTest.exited && results.launchFailure.exited) ? 'PASS' : 'FAIL';
const evidence = {
  generatedAt: new Date().toISOString(),
  runner: `node ${process.version}`,
  scope: 'own-probe-only; no web/h2/shared-port; cannot identify terminator',
  results,
  verdict,
};
fs.writeFileSync(path.join(outDir, 'canary-probe.json'), JSON.stringify(evidence, null, 2), 'utf8');
console.log(`canary-probe: ${verdict} (dir=${outDir})`);
console.log(JSON.stringify(results, null, 2));
process.exit(verdict === 'PASS' ? 0 : 8);
