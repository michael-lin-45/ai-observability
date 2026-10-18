// Post-stop, read-only SQL corroboration of synthetic platform browser evidence.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { copyFileSync, existsSync, mkdirSync, readFileSync, realpathSync, writeFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { basename, resolve, sep } from 'node:path';
import { homedir } from 'node:os';

const root = realpathSync(resolve(process.argv[2] || ''));
const allowed = realpathSync(resolve('tmp/test/jiuwen-task6')) + sep;
assert.ok(root.startsWith(allowed), 'Only an existing owned Task6 run is permitted');
assert.match(basename(root), /^\d{8}-\d{6}-[a-f0-9]{8}$/, 'Only generated Task6 run names are permitted');
assert.ok(existsSync(resolve(root, 'db/observability.mv.db')), 'Existing owned database is required');
const jar = resolve(process.argv[3] || `${homedir()}/.m2/repository/com/h2database/h2/2.3.232/h2-2.3.232.jar`);
assert.ok(existsSync(jar), 'Explicit cached H2 runtime is required');
const startup = readFileSync(resolve(root, 'backend.log'), 'utf8').match(/Starting ObservabilityBackendApplication[^\r\n]*PID (\d+)/);
assert.ok(startup, 'Owned application PID must be evidenced by its startup log');
let alive = false;
try { process.kill(Number(startup[1]), 0); alive = true; } catch (error) { if (error.code !== 'ESRCH') throw error; }
assert.equal(alive, false, 'Owned application must actually have stopped before a database copy');
const source = resolve(root, 'db/observability.mv.db');
assert.equal(realpathSync(source).toLowerCase(), source.toLowerCase(), 'Database junctions/symlinks are not permitted');
const hash = (file) => createHash('sha256').update(readFileSync(file)).digest('hex');
const before = hash(source);
const copyRoot = resolve(root, `poststop-readonly-${Date.now()}`);
mkdirSync(copyRoot);
const copy = resolve(copyRoot, 'observability.mv.db');
copyFileSync(source, copy);
assert.equal(hash(copy), before); assert.equal(hash(source), before);
// Forced process-tree shutdown can leave a stale AUTO_SERVER lock file. Do not remove
// it or open the source for recovery writes: inspect a hash-equal copy without that lock.
const jdbc = `jdbc:h2:file:${copyRoot.replaceAll('\\', '/')}/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;IFEXISTS=TRUE;ACCESS_MODE_DATA=r`;
function rows(name, query) {
  const file = resolve(root, 'bank-closure', `${name}.csv`);
  const quote = (text) => `'${text.replaceAll("'", "''")}'`;
  const sql = `CALL CSVWRITE(${quote(file.replaceAll('\\', '/'))},${quote(query)})`;
  const output = execFileSync('java', ['-cp', jar, 'org.h2.tools.Shell', '-url', jdbc, '-user', 'sa', '-sql', sql],
    { encoding: 'utf8', windowsHide: true, timeout: 30000 });
  assert.ok(!/(?:Error:|Exception|SQLState)/.test(output), 'Read-only owned H2 query must succeed');
  // These aggregate exports contain only synthetic IDs, system keys and integers, never commas in values.
  return readFileSync(file, 'utf8').trim().split(/\r?\n/).slice(1)
    .map((line) => line.split(',').map((value) => value.replace(/^"|"$/g, '')));
}
const graphs = rows('poststop-graph-counts', `SELECT trace_id,system_key,COUNT(*) AS span_count,
  SUM(CASE WHEN attributes LIKE '%graph.definition%' THEN 1 ELSE 0 END) AS definition_count,
  SUM(CASE WHEN attributes LIKE '%grf-probe-bank-owned-closure%' THEN 1 ELSE 0 END) AS marker_count
  FROM spans WHERE attributes LIKE '%grf-probe-bank-owned-closure%'
  GROUP BY trace_id,system_key ORDER BY system_key,trace_id`);
assert.equal(graphs.length, 5, 'Two negative and three positive-control traces must be persisted');
const negative = graphs.filter((row) => Number(row[3]) === 0);
assert.equal(negative.length, 2);
assert.deepEqual(negative.map((row) => row[1]).sort(), ['java-jiuwen', 'mobile-bank-jiuwen-java']);
for (const row of negative) assert.deepEqual(row.slice(2).map(Number), [3, 0, 3]);
for (const row of graphs.filter((item) => Number(item[3]) !== 0)) assert.deepEqual(row.slice(2).map(Number), [4, 1, 4]);
const sessions = rows('poststop-session-counts', `SELECT system_key,producer,COUNT(*) FROM sessions
  WHERE session_id LIKE 'bank-owned-%' GROUP BY system_key,producer ORDER BY system_key,producer`);
assert.deepEqual(sessions, [
  ['java-jiuwen', 'bank-closure-java-producer', '10'],
  ['mobile-bank-jiuwen-java', 'mobile-bank-jiuwen-java-e2e', '10'],
]);
const shared = rows('poststop-same-session', `SELECT session_id,COUNT(DISTINCT system_key),COUNT(DISTINCT producer)
  FROM sessions WHERE session_id LIKE 'bank-owned-shared-%' GROUP BY session_id`);
assert.equal(shared.length, 1); assert.deepEqual(shared[0].slice(1).map(Number), [2, 2]);
assert.equal(hash(source), before, 'Source file must remain unchanged through post-stop verification');
writeFileSync(resolve(root, 'bank-closure/poststop-proof.json'), JSON.stringify({
  kind: 'SYNTHETIC_PLATFORM', databaseAccess: 'READ_ONLY_COPY_IFEXISTS', pass: true,
  sourceApplicationStopped: true, sourceDatabaseUnchanged: hash(source) === before, sourceDatabaseSha256: before,
  graphRows: graphs.map(([traceId, systemKey, spanCount, definitionCount, markerCount]) => ({
    traceId, systemKey, spanCount: Number(spanCount), definitionCount: Number(definitionCount), markerCount: Number(markerCount),
  })),
  sessionRows: sessions, sameSessionCompositeIdentities: 2,
  nativeBankGraphOrReceiptClaimed: false,
}, null, 2));
console.log('Owned post-stop SQL: 5 traces, 2x3 no-definition nodes, 20 sessions and shared sid/2 identities PASS.');
