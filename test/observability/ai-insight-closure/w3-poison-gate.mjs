/**
 * 毒化回填门（Q4/A126-05 · 精确版）：独立子进程读证据 JSON。
 *
 * 复核要求：不得把「证据缺失 / 启动失败 / 其它非零」当成检出。
 *   exit 3 = 检出回填（唯一"检出"码，且证据必须有效：runId 匹配 + detected===true + hits 非空数组）
 *   exit 0 = 未检出（证据有效且 detected===false）
 *   exit 2 = 证据缺失/不可解析/字段无效/**runId 与期望不符**（不得与检出混淆）
 *
 * 用法：node w3-poison-gate.mjs <poison-evidence.json> --expect-run=<runId>
 */
import fs from 'node:fs';

const file = process.argv[2];
const expectRun = (process.argv.find((a) => a.startsWith('--expect-run=')) || '').split('=')[1] || '';
const invalid = (why) => { console.error('EVIDENCE_INVALID: ' + why); process.exit(2); };

if (!file || !fs.existsSync(file)) invalid('evidence missing: ' + file);
let d;
try { d = JSON.parse(fs.readFileSync(file, 'utf8')); } catch { invalid('bad json'); }
if (typeof d !== 'object' || d === null) invalid('not object');
if (!('runId' in d)) invalid('missing runId');
if (expectRun && String(d.runId) !== String(expectRun)) invalid(`runId mismatch: got=${d.runId} expect=${expectRun}`);
if (typeof d.detected !== 'boolean') invalid('detected must be boolean');
if (!Array.isArray(d.hits)) invalid('hits must be array');
if (d.detected === true && d.hits.length === 0) invalid('detected=true but hits empty (self-contradictory)');

if (d.detected === true) { console.log('POISON_DETECTED runId=' + d.runId + ' hits=' + JSON.stringify(d.hits)); process.exit(3); }
console.log('NO_POISON runId=' + d.runId);
process.exit(0);
