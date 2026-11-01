import assert from 'node:assert/strict';
import { readFileSync, realpathSync, lstatSync } from 'node:fs';
import { resolve, join, sep, dirname } from 'node:path';

// Inputs come from the attested owned runner. Never create/import credentials or READY state here.
export function jiuwenOwnedLaunchArgs({ workspace, ownedRoot, statePath, backendPort, collectorPort, expectedValue }) {
  const root = resolve(ownedRoot);
  const allowed = resolve(workspace, 'tmp/test');
  assert.ok(root.startsWith(allowed + sep), 'Owned root must remain in tmp/test');
  assert.ok(statePath, 'OBS_P161_PLATFORM_STATE is required from the owned runner');
  const state = resolve(statePath), credential = join(root, 'credentials', 'ingest-token.txt');
  assert.ok(state.startsWith(root + sep), 'Owned READY state must remain in the same run');
  for (const file of [state, credential]) {
    for (let path = file; path !== dirname(path); path = dirname(path)) {
      assert.equal(lstatSync(path).isSymbolicLink(), false, 'Owned inputs cannot traverse a link');
      if (path === root) break;
    }
    assert.equal(realpathSync(file).toLowerCase(), file.toLowerCase(), 'Owned input path must be direct');
  }
  const ready = JSON.parse(readFileSync(state, 'utf8').replace(/^\uFEFF/, ''));
  assert.equal(ready.phase, 'READY', 'Owned target must be READY');
  assert.equal(ready.backendPort, Number(backendPort));
  assert.equal(ready.collectorPort, Number(collectorPort));
  const value = readFileSync(credential, 'utf8').replace(/^\uFEFF/, '').trim();
  assert.ok(value.length >= 32 && value.length <= 512 && /^[\x21-\x7e]+$/.test(value), 'Owned credential invalid');
  // Never let assert print actual/expected credential values.
  assert.ok(typeof expectedValue === 'string' && value === expectedValue.trim(), 'Owned credential differs from attested backend/collector value');
  return ['-CredentialMode', 'Owned', '-OwnedRunRoot', root,
          '-ObservabilityStatePath', state, '-OwnedPlatformRunRoot', root];
}
