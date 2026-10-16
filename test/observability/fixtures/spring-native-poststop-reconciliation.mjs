import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { parseH2List } from './h2_fact_reader.mjs';
import { reconcileSpringEvents } from './spring-native-reconciliation.mjs';

const projectRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../..');
const ownedTestRoot = path.resolve(projectRoot, 'tmp/test');

function isWithin(parent, candidate) {
  const relative = path.relative(parent, candidate);
  return relative !== '' && relative !== '..' && !relative.startsWith(`..${path.sep}`) && !path.isAbsolute(relative);
}

function normalizedProcessPath(value) {
  return path.win32.normalize(String(value || '')).replaceAll('/', '\\').toLowerCase();
}

function isOriginalProcessStillRunning(record, live) {
  if (Number(record.pid) !== Number(live.pid)) return false;
  const expectedPath = normalizedProcessPath(record.path);
  const actualPath = normalizedProcessPath(live.path);
  const expectedStart = Date.parse(record.startUtc);
  const actualStart = Date.parse(live.startedUtc);
  if (!expectedPath || !actualPath || !Number.isFinite(expectedStart) || !Number.isFinite(actualStart)) {
    return true;
  }
  return expectedPath === actualPath && Math.abs(expectedStart - actualStart) < 2000;
}

export function assertPostStopEvidence({ state, summary, summaryMtimeMs, liveProcesses }) {
  const stoppedAtMs = Date.parse(state?.stoppedAtUtc || '');
  if (!Number.isFinite(stoppedAtMs)) throw new Error('missing service stop timestamp');
  if (summary?.isolation?.nativeProcessesStoppedAfterIdentityValidation !== true) {
    throw new Error('missing identity-validated process stop proof');
  }
  if (!Number.isFinite(summaryMtimeMs) || summaryMtimeMs <= stoppedAtMs) {
    throw new Error('summary predates service stop');
  }
  if (!Array.isArray(state.processes) || state.processes.length === 0) {
    throw new Error('no recorded native process identities');
  }
  if (!Array.isArray(liveProcesses)) throw new TypeError('liveProcesses must be an array');

  const processChecks = state.processes.map((record) => {
    if (!Number.isSafeInteger(Number(record.pid)) || !record.path || !Number.isFinite(Date.parse(record.startUtc || ''))) {
      throw new Error(`invalid recorded process identity: ${record.name || 'unnamed'}`);
    }
    const sameOriginalStillRunning = liveProcesses.some((live) => isOriginalProcessStillRunning(record, live));
    if (sameOriginalStillRunning) throw new Error(`original native process is still running: ${record.name || record.pid}`);
    return { name: record.name || 'unnamed', pid: Number(record.pid), sameOriginalStillRunning: false };
  });

  return { stoppedAtUtc: state.stoppedAtUtc, originalProcessCount: processChecks.length, processChecks };
}

function parseArgs(argv) {
  const args = {};
  for (let index = 0; index < argv.length; index += 1) {
    const name = argv[index];
    if (!['--phase-dir', '--jdbc-url', '--h2-jar', '--python'].includes(name)) {
      throw new Error(`unsupported argument: ${name}`);
    }
    const value = argv[index + 1];
    if (!value || value.startsWith('--')) throw new Error(`missing value for ${name}`);
    args[name.slice(2)] = value;
    index += 1;
  }
  for (const name of ['phase-dir', 'jdbc-url', 'h2-jar']) {
    if (!args[name]) throw new Error(`required argument: --${name}`);
  }
  return args;
}

function findNamedFiles(directory, name, matches = []) {
  for (const entry of fs.readdirSync(directory, { withFileTypes: true })) {
    const fullPath = path.join(directory, entry.name);
    if (entry.isDirectory()) findNamedFiles(fullPath, name, matches);
    else if (entry.name === name) matches.push(fullPath);
  }
  return matches;
}

function readJson(filePath) {
  return JSON.parse(fs.readFileSync(filePath, 'utf8'));
}

function requireOwnedPath(label, value) {
  const absolute = path.resolve(value);
  if (!isWithin(ownedTestRoot, absolute)) throw new Error(`${label} must remain under owned tmp/test`);
  const canonicalRoot = fs.realpathSync(ownedTestRoot);
  const canonicalCandidate = realpathWithMissingTail(absolute);
  if (!isWithin(canonicalRoot, canonicalCandidate)) throw new Error(`${label} must remain under owned tmp/test`);
  return absolute;
}

function realpathWithMissingTail(candidate) {
  let existing = path.resolve(candidate);
  const missingParts = [];
  while (!fs.existsSync(existing)) {
    const parent = path.dirname(existing);
    if (parent === existing) throw new Error('cannot resolve owned path');
    missingParts.unshift(path.basename(existing));
    existing = parent;
  }
  return path.resolve(fs.realpathSync(existing), ...missingParts);
}

function parseSafeH2Options(options) {
  const allowed = new Map([
    ['AUTO_SERVER', 'TRUE'],
    ['IFEXISTS', 'TRUE'],
    ['MODE', 'MYSQL'],
    ['DATABASE_TO_LOWER', 'TRUE'],
  ]);
  const seen = new Set();
  for (const option of options) {
    const separator = option.indexOf('=');
    if (separator < 1) throw new Error('malformed H2 URL option');
    const key = option.slice(0, separator).trim().toUpperCase();
    const value = option.slice(separator + 1).trim().toUpperCase();
    if (!allowed.has(key)) throw new Error(`unsupported H2 URL option: ${key}`);
    if (seen.has(key)) throw new Error(`duplicate H2 URL option: ${key}`);
    if (allowed.get(key) !== value) throw new Error(`unsafe H2 URL option value: ${key}`);
    seen.add(key);
  }
  for (const required of ['AUTO_SERVER', 'IFEXISTS']) {
    if (!seen.has(required)) throw new Error(`required H2 URL option is missing: ${required}`);
  }
}

function probeProcess(record, powershell = 'powershell.exe') {
  const pid = Number(record.pid);
  if (!Number.isSafeInteger(pid) || pid < 1) throw new Error('invalid process PID');
  const command = `$p=Get-CimInstance Win32_Process -Filter 'ProcessId = ${pid}' -ErrorAction SilentlyContinue; if($p){$started=[Management.ManagementDateTimeConverter]::ToDateTime($p.CreationDate).ToUniversalTime().ToString('o'); [pscustomobject]@{pid=$p.ProcessId;path=$p.ExecutablePath;startedUtc=$started}|ConvertTo-Json -Compress}`;
  const result = spawnSync(powershell, ['-NoProfile', '-Command', command], { encoding: 'utf8', timeout: 10000 });
  if (result.error || result.status !== 0) throw new Error(`process identity probe failed for ${record.name || pid}`);
  const output = result.stdout.trim();
  if (!output) return null;
  return JSON.parse(output);
}

function sqlLiteral(value) {
  return `'${String(value).replaceAll("'", "''")}'`;
}

function readPlatformRows({ table, columns, identity, jdbcUrl, h2Jar }) {
  if (!['session_event_inbox', 'session_fact_events'].includes(table)) throw new Error('unexpected platform event table');
  const sql = `SELECT ${columns} FROM ${table} WHERE system_key=${sqlLiteral(identity.systemKey)} `
    + `AND producer=${sqlLiteral(identity.producer)} AND session_id=${sqlLiteral(identity.sessionId)} ORDER BY sequence_no`;
  const result = spawnSync('java', ['-cp', h2Jar, 'org.h2.tools.Shell', '-url', jdbcUrl,
    '-user', 'sa', '-sql', sql, '-list'], { encoding: 'utf8', timeout: 20000, maxBuffer: 1024 * 1024 });
  if (result.error || result.status !== 0 || /^Error:/m.test(result.stdout || '')) {
    throw new Error(`platform SQL SELECT failed for ${table}`);
  }
  return parseH2List(result.stdout);
}

export function runPostStopReconciliation({ phaseDir, jdbcUrl, h2Jar, python = 'python', powershell = 'powershell.exe' }) {
  const phasePath = requireOwnedPath('phase directory', phaseDir);
  if (!fs.statSync(phasePath).isDirectory()) throw new Error('phase directory is not a directory');
  const outputPath = requireOwnedPath('reconciliation output', path.join(phasePath, 'poststop-readonly-reconciliation.json'));
  const jdbcParts = typeof jdbcUrl === 'string' && jdbcUrl.startsWith('jdbc:h2:file:')
    ? jdbcUrl.slice('jdbc:h2:file:'.length).split(';') : [];
  const databaseName = jdbcParts.shift() || '';
  const jdbcOptions = jdbcParts.map((option) => option.trim().toUpperCase());
  if (!databaseName) throw new Error('platform URL must target an existing file-backed AUTO_SERVER H2 database');
  parseSafeH2Options(jdbcOptions);
  if (/;(?:USER|PASSWORD|CIPHER)=/i.test(jdbcUrl)) throw new Error('credentials must not be embedded in the platform URL');
  const databaseBase = databaseName.replaceAll('/', path.sep);
  requireOwnedPath('platform H2 database', databaseBase);
  const databaseFiles = [`${databaseBase}.mv.db`, `${databaseBase}.h2.db`].filter((file) => fs.existsSync(file));
  if (databaseFiles.length === 0) throw new Error('an existing platform H2 database file is required');
  for (const databaseFile of databaseFiles) requireOwnedPath('platform H2 database file', databaseFile);
  const h2Path = path.resolve(h2Jar);
  if (!fs.existsSync(h2Path)) throw new Error('H2 runtime jar is unavailable');

  const statePath = requireOwnedPath('phase state', path.join(phasePath, 'state.json'));
  const summaryPath = requireOwnedPath('phase summary', path.join(phasePath, 'native-reconciliation-summary.json'));
  const state = readJson(statePath);
  const summary = readJson(summaryPath);
  const liveProcesses = state.processes.map((record) => probeProcess(record, powershell)).filter(Boolean);
  const stopEvidence = assertPostStopEvidence({
    state,
    summary,
    summaryMtimeMs: fs.statSync(summaryPath).mtimeMs,
    liveProcesses,
  });

  const sourceFiles = findNamedFiles(phasePath, 'native-source.json');
  const replayFiles = findNamedFiles(phasePath, 'native-replay.json');
  if (sourceFiles.length !== 1 || replayFiles.length !== 1) throw new Error('expected exactly one native source and replay artifact');
  const native = readJson(sourceFiles[0]);
  const replay = readJson(replayFiles[0]);
  if (native.systemKey !== 'mbank-demo' || native.producer !== 'mobile-ai-bank-agent'
      || replay.sessionId !== native.sessionId || replay.systemKey !== native.systemKey
      || replay.producer !== native.producer) throw new Error('native source and Replay identities differ');
  const traces = [...new Set((replay.turns || []).map((turn) => turn.traceId).filter(Boolean))];
  if (traces.length !== 1) throw new Error('expected exactly one same-session Replay trace');

  const readerPath = path.resolve(projectRoot, 'test/observability/fixtures/spring_native_reconciliation.py');
  const sourceDb = requireOwnedPath('source SQLite database', path.join(phasePath, 'memory.db'));
  const sourceResult = spawnSync(python, [readerPath, '--sqlite-path', sourceDb,
    '--session-id', native.sessionId, '--producer', native.producer], { encoding: 'utf8', timeout: 15000 });
  if (sourceResult.error || sourceResult.status !== 0) throw new Error('source SQLite read failed');
  const sourceRows = JSON.parse(sourceResult.stdout);
  const identity = { systemKey: native.systemKey, producer: native.producer, sessionId: native.sessionId };
  const inboxRows = readPlatformRows({ table: 'session_event_inbox',
    columns: 'event_id,producer,session_id,sequence_no,status,system_key', identity, jdbcUrl, h2Jar: h2Path });
  const factRows = readPlatformRows({ table: 'session_fact_events',
    columns: 'event_id,producer,session_id,sequence_no,event_type,status,system_key,trace_id', identity, jdbcUrl, h2Jar: h2Path });
  const reconciliation = reconcileSpringEvents({
    expectedSystemKey: identity.systemKey,
    expectedProducer: identity.producer,
    expectedSessionId: identity.sessionId,
    expectedTraceId: traces[0],
    sourceRows,
    inboxRows,
    factRows,
  });
  const result = {
    phase: state.phase,
    stoppedAtUtc: stopEvidence.stoppedAtUtc,
    reconciliationReadAfterStop: true,
    processChecks: stopEvidence.processChecks,
    accessMode: 'SELECT only through existing AUTO_SERVER H2; IFEXISTS prevents database creation',
    eventIdentity: {
      systemKey: reconciliation.systemKey,
      producer: reconciliation.producer,
      sequence: reconciliation.sequenceNumbers[0],
      eventCount: reconciliation.eventCount,
      eventIdSha256: createHash('sha256').update(reconciliation.eventIds[0]).digest('hex'),
      sourceStatus: reconciliation.sourceStatus,
      inboxStatus: reconciliation.inboxStatus,
      factStatus: reconciliation.factStatus,
      traceIdMatches: factRows[0]?.trace_id === traces[0],
    },
  };
  fs.writeFileSync(outputPath, `${JSON.stringify(result, null, 2)}\n`, 'utf8');
  return { ...result, outputPath };
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  try {
    const args = parseArgs(process.argv.slice(2));
    const result = runPostStopReconciliation({
      phaseDir: args['phase-dir'],
      jdbcUrl: args['jdbc-url'],
      h2Jar: args['h2-jar'],
      python: args.python,
    });
    console.log(JSON.stringify(result, null, 2));
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
