import assert from 'node:assert/strict';
import { test } from 'node:test';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { resolve, join } from 'node:path';
import { jiuwenOwnedLaunchArgs } from './jiuwen_owned_launch_args.mjs';
function fixture(run) {
  const base = resolve('tmp/test/merge-launch-args'); mkdirSync(base, {recursive:true});
  const root = mkdtempSync(join(base, 'owned-'));
  const state = join(root, 'state.json'), credential = join(root, 'credentials', 'ingest-token.txt');
  mkdirSync(join(root, 'credentials'));
  const value = 'x'.repeat(48);
  writeFileSync(credential, value);
  writeFileSync(state, JSON.stringify({phase:'READY', backendPort:19490, collectorPort:19328}));
  const input = {workspace:process.cwd(), ownedRoot:root, statePath:state,
    backendPort:19490, collectorPort:19328, expectedValue:value};
  try { run(input, credential); } finally { rmSync(root, {recursive:true, force:true}); }
}
test('explicit Owned arguments bind the same platform, credential and READY state', () => fixture(input => {
  assert.deepEqual(jiuwenOwnedLaunchArgs(input), ['-CredentialMode','Owned','-OwnedRunRoot',input.ownedRoot,
    '-ObservabilityStatePath',input.statePath,'-OwnedPlatformRunRoot',input.ownedRoot]);
}));
test('missing READY state cannot silently fall back to Shared', () => fixture(input => {
  assert.throws(() => jiuwenOwnedLaunchArgs({...input,statePath:undefined}), /PLATFORM_STATE/);
}));
test('wrong port and not-ready target are rejected', () => fixture(input => {
  assert.throws(() => jiuwenOwnedLaunchArgs({...input,backendPort:19491}));
  writeFileSync(input.statePath, JSON.stringify({phase:'FAILED',backendPort:19490,collectorPort:19328}));
  assert.throws(() => jiuwenOwnedLaunchArgs(input), /READY/);
}));
test('credential mismatch is rejected without exposing either value', () => fixture(input => {
  const another = 'y'.repeat(48);
  assert.throws(() => jiuwenOwnedLaunchArgs({...input,expectedValue:another}), error =>
    !error.message.includes(input.expectedValue) && !error.message.includes(another));
}));
test('missing canonical credential is never created from the environment', () => fixture((input, credential) => {
  rmSync(credential);
  assert.throws(() => jiuwenOwnedLaunchArgs(input), /ENOENT/);
}));
