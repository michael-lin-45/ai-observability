import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';

let assertPostStopEvidence;
let runPostStopReconciliation;
try {
  ({ assertPostStopEvidence, runPostStopReconciliation } = await import('./fixtures/spring-native-poststop-reconciliation.mjs'));
} catch {
  assertPostStopEvidence = undefined;
  runPostStopReconciliation = undefined;
}

const stopTime = '2026-10-15T01:49:18.921Z';
const stoppedState = () => ({
  stoppedAtUtc: stopTime,
  processes: [
    { name: 'spring', pid: 61716, path: 'C:\\apps\\java.exe', startUtc: '2026-10-15T01:44:53.000Z' },
  ],
});
const stoppedSummary = () => ({
  isolation: { nativeProcessesStoppedAfterIdentityValidation: true },
});
const summaryAfterStop = Date.parse('2026-10-15T01:55:11.910Z');

test('blocks reconciliation while the original Spring process identity is still running', () => {
  assert.equal(typeof assertPostStopEvidence, 'function', 'post-stop process gate is implemented');
  assert.throws(() => assertPostStopEvidence({
    state: stoppedState(),
    summary: stoppedSummary(),
    summaryMtimeMs: summaryAfterStop,
    liveProcesses: [{ pid: 61716, path: 'C:\\apps\\java.exe', startedUtc: '2026-10-15T01:44:53.500Z' }],
  }), /original native process is still running/);
});

test('does not mistake a reused PID for the original Spring process', () => {
  assert.equal(typeof assertPostStopEvidence, 'function', 'post-stop process gate is implemented');
  const result = assertPostStopEvidence({
    state: stoppedState(),
    summary: stoppedSummary(),
    summaryMtimeMs: summaryAfterStop,
    liveProcesses: [{ pid: 61716, path: 'C:\\apps\\other.exe', startedUtc: '2026-10-15T02:10:00.000Z' }],
  });
  assert.equal(result.originalProcessCount, 1);
  assert.equal(result.processChecks[0].sameOriginalStillRunning, false);
});

test('rejects a post-stop summary that predates the recorded service stop', () => {
  assert.equal(typeof assertPostStopEvidence, 'function', 'post-stop process gate is implemented');
  assert.throws(() => assertPostStopEvidence({
    state: stoppedState(),
    summary: stoppedSummary(),
    summaryMtimeMs: Date.parse('2026-10-15T01:48:00.000Z'),
    liveProcesses: [],
  }), /summary predates service stop/);
});

test('requires persisted stop time and identity-validated stop evidence', () => {
  assert.equal(typeof assertPostStopEvidence, 'function', 'post-stop process gate is implemented');
  const state = stoppedState();
  delete state.stoppedAtUtc;
  assert.throws(() => assertPostStopEvidence({
    state,
    summary: stoppedSummary(),
    summaryMtimeMs: summaryAfterStop,
    liveProcesses: [],
  }), /missing service stop timestamp/);
  assert.throws(() => assertPostStopEvidence({
    state: stoppedState(),
    summary: { isolation: { nativeProcessesStoppedAfterIdentityValidation: false } },
    summaryMtimeMs: summaryAfterStop,
    liveProcesses: [],
  }), /missing identity-validated process stop proof/);
});

test('accepts an existing phase directory inside the repository tmp/test tree', () => {
  assert.equal(typeof runPostStopReconciliation, 'function', 'post-stop runner is implemented');
  const phaseDir = mkdtempSync(path.resolve('tmp/test/spring-native-poststop-'));
  try {
    assert.throws(() => runPostStopReconciliation({
      phaseDir,
      jdbcUrl: 'jdbc:h2:mem:not-used',
      h2Jar: 'not-used.jar',
    }), /platform URL must target an existing file-backed AUTO_SERVER H2 database/);
  } finally {
    rmSync(phaseDir, { recursive: true, force: true });
  }
});

test('requires IFEXISTS as an H2 URL option, not merely as part of the file path', () => {
  assert.equal(typeof runPostStopReconciliation, 'function', 'post-stop runner is implemented');
  const phaseDir = mkdtempSync(path.resolve('tmp/test/spring-native-poststop-'));
  const fakeFlagPath = path.resolve('tmp/test/IFEXISTS=TRUE').replaceAll('\\', '/');
  try {
    assert.throws(() => runPostStopReconciliation({
      phaseDir,
      jdbcUrl: `jdbc:h2:file:${fakeFlagPath};MODE=MySQL;AUTO_SERVER=TRUE`,
      h2Jar: 'not-used.jar',
    }), /required H2 URL option is missing: IFEXISTS/);
  } finally {
    rmSync(phaseDir, { recursive: true, force: true });
  }
});

test('rejects H2 connection initialization options before starting the H2 runtime', () => {
  assert.equal(typeof runPostStopReconciliation, 'function', 'post-stop runner is implemented');
  const phaseDir = mkdtempSync(path.resolve('tmp/test/spring-native-poststop-init-'));
  const databaseBase = path.join(phaseDir, 'observability').replaceAll('\\', '/');
  try {
    assert.throws(() => runPostStopReconciliation({
      phaseDir,
      jdbcUrl: `jdbc:h2:file:${databaseBase};MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE;IFEXISTS=TRUE;INIT=RUNSCRIPT FROM 'outside.sql'`,
      h2Jar: 'missing.jar',
    }), /unsupported H2 URL option: INIT/);
  } finally {
    rmSync(phaseDir, { recursive: true, force: true });
  }
});

test('rejects a phase-directory junction that resolves outside owned tmp/test', () => {
  assert.equal(typeof runPostStopReconciliation, 'function', 'post-stop runner is implemented');
  const linkRoot = mkdtempSync(path.resolve('tmp/test/spring-native-poststop-phase-link-'));
  const outsideDir = mkdtempSync(path.join(os.tmpdir(), 'spring-native-poststop-outside-'));
  const phaseLink = path.join(linkRoot, 'phase');
  try {
    symlinkSync(outsideDir, phaseLink, 'junction');
    assert.throws(() => runPostStopReconciliation({
      phaseDir: phaseLink,
      jdbcUrl: 'jdbc:h2:mem:not-used',
      h2Jar: 'missing.jar',
    }), /phase directory must remain under owned tmp\/test/);
  } finally {
    rmSync(linkRoot, { recursive: true, force: true });
    rmSync(outsideDir, { recursive: true, force: true });
  }
});

test('rejects an H2 database file symlinked outside owned tmp/test', () => {
  assert.equal(typeof runPostStopReconciliation, 'function', 'post-stop runner is implemented');
  const phaseDir = mkdtempSync(path.resolve('tmp/test/spring-native-poststop-db-link-'));
  const databaseDir = path.join(phaseDir, 'database');
  const outsideDir = mkdtempSync(path.join(os.tmpdir(), 'spring-native-poststop-db-outside-'));
  const outsideFile = path.join(outsideDir, 'observability.mv.db');
  const linkedFile = path.join(databaseDir, 'observability.mv.db');
  mkdirSync(databaseDir);
  writeFileSync(outsideFile, 'outside-owned-database');
  try {
    symlinkSync(outsideFile, linkedFile, 'file');
    const databaseBase = path.join(databaseDir, 'observability').replaceAll('\\', '/');
    assert.throws(() => runPostStopReconciliation({
      phaseDir,
      jdbcUrl: `jdbc:h2:file:${databaseBase};MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE;IFEXISTS=TRUE`,
      h2Jar: 'missing.jar',
    }), /platform H2 database file must remain under owned tmp\/test/);
  } finally {
    rmSync(phaseDir, { recursive: true, force: true });
    rmSync(outsideDir, { recursive: true, force: true });
  }
});

test('rejects a phase state file symlinked outside owned tmp/test before reading it', () => {
  assert.equal(typeof runPostStopReconciliation, 'function', 'post-stop runner is implemented');
  const phaseDir = mkdtempSync(path.resolve('tmp/test/spring-native-poststop-state-link-'));
  const outsideDir = mkdtempSync(path.join(os.tmpdir(), 'spring-native-poststop-state-outside-'));
  const outsideState = path.join(outsideDir, 'state.json');
  const databaseFile = path.join(phaseDir, 'observability.mv.db');
  writeFileSync(outsideState, '{"phase":"outside"}');
  writeFileSync(databaseFile, 'existing-h2-file');
  try {
    symlinkSync(outsideState, path.join(phaseDir, 'state.json'), 'file');
    assert.throws(() => runPostStopReconciliation({
      phaseDir,
      jdbcUrl: `jdbc:h2:file:${path.join(phaseDir, 'observability').replaceAll('\\', '/')};MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE;IFEXISTS=TRUE`,
      h2Jar: process.execPath,
    }), /phase state must remain under owned tmp\/test/);
  } finally {
    rmSync(phaseDir, { recursive: true, force: true });
    rmSync(outsideDir, { recursive: true, force: true });
  }
});

test('rejects an existing reconciliation-output symlink outside owned tmp/test', () => {
  assert.equal(typeof runPostStopReconciliation, 'function', 'post-stop runner is implemented');
  const phaseDir = mkdtempSync(path.resolve('tmp/test/spring-native-poststop-output-link-'));
  const outsideDir = mkdtempSync(path.join(os.tmpdir(), 'spring-native-poststop-output-outside-'));
  const outsideOutput = path.join(outsideDir, 'result.json');
  const databaseFile = path.join(phaseDir, 'observability.mv.db');
  writeFileSync(outsideOutput, 'preserve-me');
  writeFileSync(databaseFile, 'existing-h2-file');
  try {
    symlinkSync(outsideOutput, path.join(phaseDir, 'poststop-readonly-reconciliation.json'), 'file');
    assert.throws(() => runPostStopReconciliation({
      phaseDir,
      jdbcUrl: `jdbc:h2:file:${path.join(phaseDir, 'observability').replaceAll('\\', '/')};MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE;IFEXISTS=TRUE`,
      h2Jar: process.execPath,
    }), /reconciliation output must remain under owned tmp\/test/);
  } finally {
    rmSync(phaseDir, { recursive: true, force: true });
    assert.equal(readFileSync(outsideOutput, 'utf8'), 'preserve-me');
    rmSync(outsideDir, { recursive: true, force: true });
  }
});
