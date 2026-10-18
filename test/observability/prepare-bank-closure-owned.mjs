// Synthetic platform fixture preparation, never a native bank graph or receipt.
import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve, sep } from 'node:path';
import { spawnSync } from 'node:child_process';

const root = resolve(process.env.OBS_E2E_OWNED_RUN_ROOT || '');
const allowed = resolve('tmp/test/jiuwen-task6') + sep;
const jdbc = process.env.SPRING_DATASOURCE_URL || '';
const expected = `jdbc:h2:file:${root.replaceAll('\\', '/')}/db/observability;`;
if (!root.startsWith(allowed) || !jdbc.replaceAll('\\', '/').startsWith(expected) || !process.env.OBS_TASK6_FRESH_DATABASE) {
  throw new Error('Only a fresh Task6-owned database is allowed; no shared-database fallback.');
}
const jar = process.env.OBS_E2E_H2_JAR;
if (!jar) throw new Error('Explicit owned H2 runtime is required.');
const out = resolve(root, 'bank-closure');
mkdirSync(out, { recursive: true });
const quote = (text) => `'${text.replaceAll("'", "''")}'`;
function sql(statement) {
  const result = spawnSync('java', ['-cp', jar, 'org.h2.tools.Shell', '-url', jdbc,
    '-user', 'sa', '-sql', statement], { encoding: 'utf8', timeout: 30000, windowsHide: true });
  // H2 Shell can return exit 0 even after an SQL exception.
  if (result.error || result.status !== 0 || /(?:Error:|Exception|SQLState)/.test(result.stdout + result.stderr)) {
    throw new Error('Owned H2 statement failed; no credentials or raw SQL response logged.');
  }
}
for (const [system, service, producer] of [
  ['java-jiuwen', 'bank-closure-java-fixture', 'bank-closure-java-producer'],
  ['native-jiuwen', 'bank-closure-python-fixture', 'bank-closure-python-producer'],
]) {
  sql(`INSERT INTO obs_system (system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at)
    SELECT ${quote(system)},${quote(`SYNTHETIC ${system}`)},'ACTIVE','openjiuwen-v1',${quote(JSON.stringify([service]))},CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
    WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key=${quote(system)});
    INSERT INTO obs_system_producer (producer,system_key,created_at)
    SELECT ${quote(producer)},${quote(system)},CURRENT_TIMESTAMP
    WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer=${quote(producer)});`);
}
function snapshot(label) {
  const result = {};
  for (const table of ['obs_system', 'obs_system_producer']) {
    const file = resolve(out, `${label}-${table}.csv`);
    const key = table === 'obs_system' ? 'system_key' : 'producer';
    const query = `SELECT * FROM ${table} WHERE system_key <> 'mobile-bank-jiuwen-java' ORDER BY ${key}`;
    sql(`CALL CSVWRITE(${quote(file.replaceAll('\\', '/'))},${quote(query)})`);
    result[table] = readFileSync(file, 'utf8');
  }
  return result;
}
const before = snapshot('before');
for (const system of ['mbank-demo', 'jiuwenclaw', 'credit-mall-lc', 'java-jiuwen', 'native-jiuwen']) {
  if (!before.obs_system.includes(`"${system}"`)) throw new Error(`Missing original registry control ${system}`);
}
// Reject a reused database: the before state must genuinely precede bank registration.
const exists = resolve(out, 'bank-before.csv');
sql(`CALL CSVWRITE(${quote(exists.replaceAll('\\', '/'))},'SELECT system_key FROM obs_system WHERE system_key=''mobile-bank-jiuwen-java''')`);
if (readFileSync(exists, 'utf8').includes('"mobile-bank-jiuwen-java"')) throw new Error('Bank system already registered; SEC-10 before-state is invalid.');
sql(readFileSync('test/observability/fixtures/mobile-bank-jiuwen-java-systems.sql', 'utf8'));
const after = snapshot('after');
for (const table of Object.keys(before)) {
  if (before[table] !== after[table]) throw new Error(`Incremental registration changed existing ${table} rows.`);
}
const added = resolve(out, 'bank-after.csv');
sql(`CALL CSVWRITE(${quote(added.replaceAll('\\', '/'))},'SELECT system_key,producer FROM obs_system_producer WHERE system_key=''mobile-bank-jiuwen-java''')`);
const bank = readFileSync(added, 'utf8');
if (!bank.includes('"mobile-bank-jiuwen-java-e2e"')) throw new Error('Bank producer not registered.');
const hash = (text) => createHash('sha256').update(text).digest('hex');
writeFileSync(resolve(out, 'registration-proof.json'), JSON.stringify({
  kind: 'SYNTHETIC_PLATFORM', case: 'SEC-10', pass: true,
  originalSystems: ['mbank-demo', 'jiuwenclaw', 'credit-mall-lc', 'java-jiuwen', 'native-jiuwen'],
  allOldFieldsUnchanged: true,
  tables: Object.fromEntries(Object.keys(before).map((table) => [table, { before: hash(before[table]), after: hash(after[table]) }])),
  bankProducerAdded: true,
}, null, 2));
console.log('SEC-10 owned pre/post registry exports identical for every existing field; bank producer added.');
