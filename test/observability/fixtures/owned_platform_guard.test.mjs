import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs';
import { resolve, join, basename } from 'node:path';
import { assertOwnedPlatformFixtureEnvironment } from './owned_platform_guard.mjs';

const parent = resolve('tmp/test/jiuwen-task6'); mkdirSync(parent, { recursive: true });
const root = mkdtempSync(join(parent, 'guard-test-')); mkdirSync(join(root, 'db'));
const proofFile = join(root, 'owned-launch-proof.json');
const jdbc = `jdbc:h2:file:${root.replaceAll('\\','/')}/db/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE`;
const good = { OBS_E2E_OWNED_RUN_ROOT: root, OBS_TASK6_FRESH_DATABASE: basename(root), SPRING_DATASOURCE_URL: jdbc,
  OBS_UI_BASE_URL: 'http://127.0.0.1:18769', OBS_API_PROXY_TARGET: 'http://127.0.0.1:19094' };
writeFileSync(proofFile, JSON.stringify({ runId: basename(root), runRoot: root, jdbc,
  uiUrl: good.OBS_UI_BASE_URL, backendUrl: good.OBS_API_PROXY_TARGET, backendPid: 101, uiPid: 102 }));
test.after(() => rmSync(root, { recursive: true, force: true }));
test('fresh owned environment and matching launch proof are accepted', () => {
  assert.doesNotThrow(() => assertOwnedPlatformFixtureEnvironment(good, process.cwd()));
});
for (const [name, patch] of [
  ['stale run marker', { OBS_TASK6_FRESH_DATABASE: 'older-run' }],
  ['shared UI', { OBS_UI_BASE_URL: 'http://127.0.0.1:8765' }],
  ['direct shared backend', { OBS_UI_BASE_URL: 'http://127.0.0.1:9090' }],
  ['UI proxy to shared backend', { OBS_API_PROXY_TARGET: 'http://127.0.0.1:9090' }],
  ['missing proxy binding', { OBS_API_PROXY_TARGET: undefined }],
  ['shared H2', { SPRING_DATASOURCE_URL: 'jdbc:h2:file:./data/observability;AUTO_SERVER=TRUE' }],
  ['run root outside owned directory', { OBS_E2E_OWNED_RUN_ROOT: resolve('tmp/test') }],
  ['different launch target', { OBS_API_PROXY_TARGET: 'http://127.0.0.1:19095' }],
]) test('reject '+name, () => assert.throws(() => assertOwnedPlatformFixtureEnvironment({ ...good, ...patch }, process.cwd())));
