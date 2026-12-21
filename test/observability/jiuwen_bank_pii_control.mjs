// Synthetic canaries only. Extends the real HTTP/SDK + authenticated-query evidence, not native bank behavior.
import assert from 'node:assert/strict';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { spawnSync } from 'node:child_process';

export const pii = Object.freeze({
  phone: '13800138000', identity: '110101199001011234', card: '6222021234567890',
  secret: 'sk-FAKE000000000000000000000000', name: '张三', order: '2026101712345678901',
});
export const canary = `姓名${pii.name} phone=${pii.phone} identity=${pii.identity} card=${pii.card} secret=${pii.secret} normal-label order=${pii.order}`;
export function assertPiiControl(value) {
  const text = typeof value === 'string' ? value : JSON.stringify(value);
  for (const key of ['phone', 'identity', 'card', 'secret']) assert.ok(!text.includes(pii[key]), `Raw ${key} must be absent`);
  for (const key of ['name', 'order']) assert.ok(text.includes(pii[key]), `Ordinary ${key} must survive`);
  assert.ok(text.includes('normal-label'));
}
export function sendSdkNameControl(sessionId) {
  const report = process.env.OBS_E2E_SDK_TEST_XML;
  assert.ok(report, 'Explicit verified fresh XML classpath is mandatory');
  const xml = readFileSync(report, 'utf8');
  const encoded = xml.match(/<property name="java.class.path" value="([^"]*)"\s*\/>/)?.[1];
  assert.ok(encoded, 'Do not dump other XML properties or credentials');
  const cp = encoded.replaceAll('&quot;', '"').replaceAll('&apos;', "'").replaceAll('&lt;', '<').replaceAll('&gt;', '>').replaceAll('&amp;', '&');
  const file = resolve(process.env.OBS_E2E_OWNED_RUN_ROOT, 'bank-closure/pii-sdk.args');
  const quote = (text) => `"${text.replaceAll('\\', '/').replaceAll('"', '\\"')}"`;
  writeFileSync(file, `-cp\n${quote(cp)}\n${quote(resolve('test/observability/JiuwenBankPiiSdk.java'))}\n`);
  const result = spawnSync('java', ['@' + file], { encoding: 'utf8', windowsHide: true, timeout: 45000,
    env: { ...process.env, OBS_E2E_PII_SESSION: sessionId, OBS_E2E_PII_CANARY: canary } });
  assert.equal(result.status, 0, 'Official SDK exporter must actually succeed; raw logs are not published');
  const traceId = result.stdout.trim(); assert.match(traceId, /^[a-f0-9]{32}$/);
  return traceId;
}
