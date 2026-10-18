import assert from 'node:assert/strict';
import { readFileSync, realpathSync } from 'node:fs';
import { resolve, join, sep, basename } from 'node:path';

const normalized = value => resolve(value).toLowerCase();
function isolatedUrl(value) {
  const url = new URL(value);
  assert.equal(url.protocol, 'http:'); assert.equal(url.hostname, '127.0.0.1');
  assert.ok(url.port && !['8080','8765','9090'].includes(url.port), 'Shared service target is forbidden');
  assert.ok(!url.username && !url.password && !url.search && !url.hash && url.pathname === '/');
  return url.origin;
}
export function assertOwnedPlatformFixtureEnvironment(env, workspace) {
  assert.ok(env.OBS_E2E_OWNED_RUN_ROOT && env.OBS_TASK6_FRESH_DATABASE && env.SPRING_DATASOURCE_URL);
  assert.ok(env.OBS_UI_BASE_URL && env.OBS_API_PROXY_TARGET);
  const root = resolve(env.OBS_E2E_OWNED_RUN_ROOT), allowed = resolve(workspace, 'tmp/test/jiuwen-task6');
  assert.ok(normalized(root).startsWith(normalized(allowed) + sep), 'Not an owned fixture root');
  assert.ok(normalized(realpathSync(root)).startsWith(normalized(realpathSync(allowed)) + sep));
  assert.equal(normalized(realpathSync(join(root, 'db'))), normalized(join(root, 'db')), 'Database directory must not escape through a link');
  assert.equal(env.OBS_TASK6_FRESH_DATABASE, basename(root));
  const jdbc = `jdbc:h2:file:${root.replaceAll('\\','/')}/db/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE`;
  assert.equal(env.SPRING_DATASOURCE_URL, jdbc, 'Fresh database binding does not match this run');
  const ui = isolatedUrl(env.OBS_UI_BASE_URL), backend = isolatedUrl(env.OBS_API_PROXY_TARGET);
  assert.notEqual(ui, backend);
  const launch = JSON.parse(readFileSync(join(root, 'owned-launch-proof.json'), 'utf8').replace(/^\uFEFF/, ''));
  assert.equal(launch.runId, basename(root)); assert.equal(normalized(launch.runRoot), normalized(root));
  assert.equal(launch.jdbc, jdbc); assert.equal(isolatedUrl(launch.uiUrl), ui); assert.equal(isolatedUrl(launch.backendUrl), backend);
  assert.ok(Number.isInteger(launch.backendPid) && launch.backendPid > 0 && Number.isInteger(launch.uiPid) && launch.uiPid > 0);
}
