import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';

const jar = process.env.JIUWEN_NATIVE_H2_JAR;
assert.ok(jar && fs.existsSync(jar), 'An existing H2 JAR is required; no install or shared database fallback');
const folder = fs.mkdtempSync(path.resolve('tmp/test/ledger-visibility-'));
const url = `jdbc:h2:file:${path.join(folder, 'probe').replaceAll('\\', '/')};MODE=MySQL;DATABASE_TO_LOWER=TRUE`;
const name = `t0.admission.${randomUUID()}.one`;
execFileSync('java', ['-cp', jar, 'org.h2.tools.Shell', '-url', url, '-user', 'sa', '-sql',
  `CREATE TABLE obs_metric_rejection(system_key VARCHAR(64),source_metric_name VARCHAR(192),reason VARCHAR(64),count_value BIGINT);`
  + `INSERT INTO obs_metric_rejection VALUES('native-jiuwen','${name}','UNMAPPED',3);`
  + `INSERT INTO obs_metric_rejection VALUES('other-system','${name}','UNMAPPED',99);`], { timeout: 15000 });

function probe(count, startedAt = Date.now(), budget = 5000, override = name) {
  return JSON.parse(execFileSync('java', ['--class-path', jar,
    'test/observability/fixtures/LedgerVisibilityProbe.java', 'native-jiuwen', String(startedAt), String(budget), `${override}=${count}`],
  { env: { ...process.env, SPRING_DATASOURCE_URL: url }, encoding: 'utf8', timeout: 15000 }));
}

test('one read-only JDBC process sees exact scoped committed rows within original deadline', () => {
  const result = probe(3);
  assert.equal(result.visible, true);
  assert.deepEqual(result.rows, [{ system_key: 'native-jiuwen', source_metric_name: name, reason: 'UNMAPPED', count_value: 3 }]);
  assert.ok(result.elapsedMs <= 5000);
  assert.ok(result.observations.length >= 1);
});
test('existing but wrong counts must not satisfy the requested visibility contract', () => {
  const result = probe(4, Date.now(), 5000);
  assert.equal(result.visible, false);
  assert.ok(result.observations.length >= 1);
  assert.equal(result.rows[0].count_value, 3);
  assert.ok(result.elapsedMs >= 5000);
});
test('already expired first-send deadline must never pass even if rows already exist', () => {
  const result = probe(3, Date.now() - 10000, 1000);
  assert.equal(result.visible, false);
  assert.equal(result.observations.length, 0);
});
test('names cannot inject SQL into the read-only probe', () => {
  assert.throws(() => probe(3, Date.now(), 5000, "x' OR 1=1 --"));
});
