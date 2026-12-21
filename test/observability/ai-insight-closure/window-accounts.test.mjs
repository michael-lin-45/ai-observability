import { test } from 'node:test';
import assert from 'node:assert/strict';
import { endpointFor, tabAnchors, requiredByCase, validTabEvidence, missingRequired } from './ui23-contract.mjs';
import { randomUUID } from 'node:crypto';
import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { readWindowAccounts, windowEnv, redactWindowLog } from './window-accounts.mjs';

const names = ['admin', 'h127-u4a', 'h127-u4ab'];
const accounts = Object.fromEntries(names.map(user => [user, { user, pass: randomUUID() }]));

test('missing, malformed, incomplete and blank accounts fail without echo', () => {
  for (const value of [undefined, accounts.admin.pass, '{}', JSON.stringify({ admin: accounts.admin }),
    JSON.stringify({ ...accounts, admin: { user: 'a', pass: '  ' } })]) {
    assert.throws(() => readWindowAccounts(names, { H127_WINDOW_ACCOUNTS: value }),
      e => e.message.startsWith('Missing or invalid') && !e.message.includes(accounts.admin.pass));
  }
  const env = { H127_WINDOW_ACCOUNTS: JSON.stringify({ admin: accounts.admin }) };
  assert.deepEqual(readWindowAccounts(['admin'], env).admin, accounts.admin);
});

test('accounts stay off argv and parent environment', () => {
  const before = process.env.H127_WINDOW_ACCOUNTS;
  const env = windowEnv(accounts, 'isolated');
  const child = spawnSync(process.execPath, ['--input-type=module', '-e', [
    "import { readWindowAccounts } from './window-accounts.mjs';",
    "const values = Object.values(readWindowAccounts());",
    "if (values.length !== 3 || process.env.H127_WINDOW_OUTPUT !== 'isolated') process.exit(2);",
    "if (values.some(x => [...process.argv, ...process.execArgv].join(' ').includes(x.pass))) process.exit(3);",
  ].join('\n')], { cwd: new URL('.', import.meta.url), env, encoding: 'utf8' });
  assert.equal(child.status, 0);
  assert.equal(child.stdout + child.stderr, '');
  assert.equal(process.env.H127_WINDOW_ACCOUNTS, before);
});

test('redacts all repeated account passwords in captured child logs', () => {
  const log = Object.values(accounts).map(x => x.pass).join(' ');
  assert.equal(redactWindowLog(log + ' ' + log, accounts), Array(6).fill('[REDACTED]').join(' '));
});

test('driver and consumers cannot fall back to shared credentials or rewrite frozen evidence', () => {
  for (const file of ['ui23-replay.mjs', 'h127-ui-deep.spec.mjs', 'h127-ui-shell-guard.spec.mjs']) {
    const source = readFileSync(new URL(file, import.meta.url), 'utf8');
    assert.doesNotMatch(source, /ui-creds\.json|h127-owned-20261027|mobile-ai-bank-demo/);
  }
});

test('the build runs without window accounts and the bundled probe is present', () => {
  const src = readFileSync(new URL('ui23-replay.mjs', import.meta.url), 'utf8');
  const split = src.indexOf('const creds =');
  assert.ok(split > src.indexOf('const build = spawnSync'));
  assert.doesNotMatch(src.slice(0, split), /windowEnv\(|\bcreds\b/);
  assert.equal(src.match(/windowEnv\(/g).length, 1);
  assert.match(src, /observability\.demo\.seed-systems=true/);
  assert.match(src, /showInsightDiagnostics: true/);
  assert.match(readFileSync(new URL('insight-tabs-probe.mjs', import.meta.url), 'utf8'), /chromium\.launch/);
});

test('the seven tabs require seven matching rendered panels and API slices', () => {
  const sample = {
    url: 'http://127.0.0.1:18765/insight', apiTotal: 7,
    results: Object.entries(tabAnchors).map(([key, panel]) => ({
      key, panel, api: ['200 ' + endpointFor(key)], exists: true, aligned: true,
    })),
  };
  assert.equal(sample.results.length, 7);
  assert.ok(validTabEvidence(sample));
  for (const bad of [{ key: 'accuracy' }, { exists: false }, { aligned: false },
    { panel: 'other' }, { api: [] }, { api: ['200 ' + endpointFor('token')] }]) {
    const changed = structuredClone(sample);
    Object.assign(changed.results[0], bad);
    assert.equal(validTabEvidence(changed), false);
  }
  assert.equal(validTabEvidence({ ...sample, url: 'http://127.0.0.1:18765/login' }), false);
});

test('omission, duplication, NOT_RUN or failure of each required browser case blocks acceptance', () => {
  const rows = Object.entries(requiredByCase).flatMap(([caseId, legs]) =>
    legs.map(legId => ({ caseId, legId, status: 'PASS' })));
  assert.equal(rows.length, 14);
  assert.deepEqual(missingRequired(rows), []);
  for (const item of rows) {
    const remaining = rows.filter(row => row !== item);
    for (const changed of [remaining, [...rows, item], ...['FAIL', 'NOT_RUN'].map(status =>
      [...remaining, { ...item, status }])]) {
      assert.deepEqual(missingRequired(changed), [item.caseId + '.' + item.legId]);
    }
  }
});
