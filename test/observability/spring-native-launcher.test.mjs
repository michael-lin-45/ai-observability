import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';

const mobileConfigUrl = pathToFileURL(resolve(
  'tmp/test/jiuwen-next13-20261014/mobile-copy.config.mjs',
)).href;
const copyLauncherPath = resolve('tmp/test/jiuwen-next13-20261014/start-copy.ps1');
const nativeLauncherPath = resolve('tmp/test/jiuwen-next13-20261014/start-spring-native.ps1');
const modelOverrideFixturePath = resolve('test/observability/fixtures/spring-native-model-override.ps1');

function runModelOverrideHelper(value) {
  const escapedPath = modelOverrideFixturePath.replaceAll("'", "''");
  const command = `. '${escapedPath}'; try { $arg = Get-SpringNativeModelOverrideArgument -ModelOverride $env:MODEL_OVERRIDE; if ($null -ne $arg) { Write-Output $arg } } catch { exit 9 }`;
  const env = { ...process.env, MODEL_OVERRIDE: value };
  return spawnSync('powershell.exe', ['-NoProfile', '-Command', command], {
    env,
    encoding: 'utf8',
    timeout: 5000,
  });
}

for (const name of ['OBS_INGEST_TOKEN', 'OBS_E2E_INGEST_TOKEN']) {
  test(`refuses to load the original mobile UI when ${name} is inherited`, () => {
    const sentinel = `not-a-real-credential-${name}`;
    const env = { ...process.env };
    delete env.OBS_INGEST_TOKEN;
    delete env.OBS_E2E_INGEST_TOKEN;
    env[name] = sentinel;
    const code = `import(${JSON.stringify(mobileConfigUrl)}).catch(error => { console.error(error.message); process.exit(7); });`;
    const result = spawnSync(process.execPath, ['--input-type=module', '-e', code], {
      env,
      encoding: 'utf8',
      timeout: 5000,
    });

    assert.equal(result.status, 7);
    assert.match(result.stderr, /machine ingestion credentials are forbidden in the mobile UI process/);
    assert.equal(result.stderr.includes(sentinel), false);
  });
}

test('isolated platform copy explicitly allows the original native UI origin', () => {
  const source = readFileSync(copyLauncherPath, 'utf8');
  assert.match(
    source,
    /--app\.cors\.allowed-origins=http:\/\/127\.0\.0\.1:19465,http:\/\/127\.0\.0\.1:18882/,
  );
});

test('Spring Micrometer metrics use the registered native resource service name', () => {
  const source = readFileSync(nativeLauncherPath, 'utf8');
  assert.match(source, /--spring\.application\.name=mobile-ai-bank-agent/);
});

test('native Spring launcher forwards only an explicit, validated model override', () => {
  const source = readFileSync(nativeLauncherPath, 'utf8');
  assert.match(source, /spring-native-model-override\.ps1/);
  assert.match(source, /Get-SpringNativeModelOverrideArgument/);
});

test('model override helper emits the intended Spring property for an explicit model', () => {
  const result = runModelOverrideHelper('codex-rel018-nonexistent-model');
  assert.equal(result.status, 0);
  assert.equal(result.stdout.trim(), '--models.wealth-interpret.model=codex-rel018-nonexistent-model');
});

test('model override helper leaves the normal provider configuration untouched when omitted', () => {
  const result = runModelOverrideHelper('');
  assert.equal(result.status, 0);
  assert.equal(result.stdout.trim(), '');
});

test('model override helper rejects shell metacharacters before launch', () => {
  const result = runModelOverrideHelper('bad model; echo should-not-run');
  assert.equal(result.status, 9);
  assert.equal(result.stdout.trim(), '');
});
