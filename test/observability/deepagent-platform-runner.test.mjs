import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import net from 'node:net';
import { fileURLToPath } from 'node:url';
import { verifyDeepAgentDependencyTree } from './deepagent-platform-dependency-tree.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const RUNNER = path.join(ROOT, 'test/observability/run-deepagent-platform-e2e.ps1');
const TASK6_RUNNER = path.join(ROOT, 'scripts/observability/run-b1-task6.ps1');
const LIVE_RUNNER = path.join(ROOT, 'test/observability/run-deepagent-platform-live.ps1');
const CORE_ROOT = 'D:/GitHub/agent-core-java';
const RUNTIME_ROOT = 'D:/GitHub/agent-runtime-java';
const SOLUTION_ROOT = 'D:/GitHub/agent-solution';
const DEFAULT_SOURCE_ROOTS = {
  core: CORE_ROOT,
  runtime: RUNTIME_ROOT,
  solution: SOLUTION_ROOT,
};
const scratchRoots = [];

function scratchRoot() {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'deepagent-platform-contract-'));
  scratchRoots.push(root);
  return root;
}

function runRunner(args, extraEnv = {}, sourceRoots = DEFAULT_SOURCE_ROOTS) {
  return spawnSync('pwsh', [
    '-NoLogo', '-NoProfile', '-NonInteractive', '-File', RUNNER,
    '-AgentCoreJavaRoot', sourceRoots.core,
    '-AgentRuntimeJavaRoot', sourceRoots.runtime,
    '-AgentSolutionRoot', sourceRoots.solution,
    ...args,
  ], {
    cwd: ROOT,
    encoding: 'utf8',
    timeout: 30_000,
    env: { ...process.env, ...extraEnv },
  });
}

function runGit(repo, args) {
  const result = spawnSync('git', ['-C', repo, ...args], { encoding: 'utf8' });
  assert.equal(result.status, 0, result.stdout + result.stderr);
}

function initFixtureRepo(repo, files) {
  fs.mkdirSync(repo, { recursive: true });
  for (const [relativePath, content] of Object.entries(files)) {
    const filePath = path.join(repo, relativePath);
    fs.mkdirSync(path.dirname(filePath), { recursive: true });
    fs.writeFileSync(filePath, content, 'utf8');
  }
  runGit(repo, ['init', '--quiet']);
  runGit(repo, ['add', '-A']);
  runGit(repo, ['-c', 'user.name=Contract Test', '-c', 'user.email=contract@example.invalid', 'commit', '--quiet', '-m', 'fixture']);
}

function buildFixtureSourceRoots(base) {
  const core = path.join(base, 'agent-core-java');
  const runtime = path.join(base, 'agent-runtime-java');
  const solution = path.join(base, 'agent-solution');
  initFixtureRepo(core, {
    'pom.xml': '<project><modelVersion>4.0.0</modelVersion><groupId>com.openjiuwen</groupId><artifactId>agent-core-java-reactor</artifactId><version>0.1.17</version></project>',
  });
  initFixtureRepo(runtime, {
    'pom.xml': '<project><modelVersion>4.0.0</modelVersion><groupId>com.openjiuwen</groupId><artifactId>agent-runtime-java</artifactId><version>${revision}</version><properties><revision>0.1.3</revision><agent-core.version>0.1.17</agent-core.version></properties></project>',
  });
  initFixtureRepo(solution, {
    'pom.xml': '<project><modelVersion>4.0.0</modelVersion><groupId>com.openjiuwen</groupId><artifactId>agent-solution</artifactId><version>0.1.2</version></project>',
    'common/agent-runtime-ext-java/pom.xml': '<project><modelVersion>4.0.0</modelVersion></project>',
    'common/example/agentcore-ext-deepagent-remote-a2a-demo/pom.xml': '<project><modelVersion>4.0.0</modelVersion><groupId>com.openjiuwen</groupId><artifactId>deepagent-e2e</artifactId><version>0.1.2</version><properties><agent-runtime-java.version>0.1.3</agent-runtime-java.version><agent-runtime-ext-java.version>0.1.2</agent-runtime-ext-java.version><agent-core-java.version>0.1.17</agent-core-java.version></properties></project>',
  });
  return { core, runtime, solution };
}

function listenLoopback() {
  return new Promise((resolve, reject) => {
    const server = net.createServer();
    server.once('error', reject);
    server.listen(0, '127.0.0.1', () => resolve(server));
  });
}

before(() => {
  assert.equal(process.platform, 'win32', 'this runner is a Windows PowerShell 7 contract');
  assert.ok(fs.existsSync(CORE_ROOT), 'current Java Core checkout must exist');
  assert.ok(fs.existsSync(RUNTIME_ROOT), 'current Java Runtime checkout must exist');
  assert.ok(fs.existsSync(SOLUTION_ROOT), 'current agent-solution checkout must exist');
});

after(() => {
  for (const root of scratchRoots) fs.rmSync(root, { recursive: true, force: true });
});

test('rejects a reused run id without changing the existing evidence directory', () => {
  const base = scratchRoot();
  const runId = 'already-used-run';
  const runRoot = path.join(base, runId);
  fs.mkdirSync(runRoot);
  fs.writeFileSync(path.join(runRoot, 'sentinel.txt'), 'preserve-me', 'utf8');

  const result = runRunner([
    '-RunRootBase', base,
    '-RunId', runId,
    '-ManifestOnly',
  ]);

  assert.notEqual(result.status, 0, result.stdout + result.stderr);
  assert.match(result.stderr, /run root already exists/i, result.stderr);
  assert.equal(fs.readFileSync(path.join(runRoot, 'sentinel.txt'), 'utf8'), 'preserve-me');
  assert.deepEqual(fs.readdirSync(runRoot).sort(), ['sentinel.txt']);
});

test('rejects an occupied additional listener before starting services and leaves it alive', async () => {
  const base = scratchRoot();
  const listener = await listenLoopback();
  const { port } = listener.address();
  try {
    const result = runRunner([
      '-RunRootBase', base,
      '-RunId', 'occupied-port-run',
      '-AdditionalForbiddenPorts', String(port),
      '-PreflightOnly',
    ]);

    assert.notEqual(result.status, 0, result.stdout + result.stderr);
    assert.match(result.stderr, new RegExp(`Port ${port} is already in use`, 'i'), result.stderr);
    assert.doesNotMatch(result.stdout + result.stderr, /Starting isolated DeepAgent services/i);
    assert.deepEqual(fs.readdirSync(path.join(base, 'occupied-port-run')).sort(), ['source-manifest.json']);
    await new Promise((resolve, reject) => {
      const socket = net.createConnection({ host: '127.0.0.1', port });
      socket.once('connect', () => { socket.destroy(); resolve(); });
      socket.once('error', reject);
    });
  } finally {
    await new Promise((resolve) => listener.close(resolve));
  }
});

test('rejects a Core source version mismatch before any service start', () => {
  const base = scratchRoot();
  const result = runRunner([
    '-RunRootBase', base,
    '-RunId', 'mismatched-core-run',
    '-ExpectedCoreVersion', '0.0.0-contract-mismatch',
    '-ValidateSourceOnly',
  ]);

  assert.notEqual(result.status, 0, result.stdout + result.stderr);
  assert.match(result.stderr, /Core source version mismatch/i, result.stderr);
  assert.doesNotMatch(result.stdout + result.stderr, /Starting isolated DeepAgent services/i);
  assert.deepEqual(fs.readdirSync(path.join(base, 'mismatched-core-run')).sort(), ['source-manifest.json']);
});

test('writes a source manifest without credentials or starting services', () => {
  const base = scratchRoot();
  const runId = 'manifest-contract-run';
  const adminSentinel = 'contract-admin-secret-do-not-record';
  const ingestSentinel = 'contract-ingest-secret-do-not-record';
  const result = runRunner([
    '-RunRootBase', base,
    '-RunId', runId,
    '-ManifestOnly',
  ], {
    OBS_E2E_ADMIN_PASSWORD: adminSentinel,
    OBS_E2E_INGEST_TOKEN: ingestSentinel,
  });

  assert.equal(result.status, 0, result.stdout + result.stderr);
  assert.doesNotMatch(result.stdout + result.stderr, /Starting isolated DeepAgent services/i);
  const manifestPath = path.join(base, runId, 'source-manifest.json');
  const manifestText = fs.readFileSync(manifestPath, 'utf8');
  const manifest = JSON.parse(manifestText);
  assert.ok(manifest.repositories?.agentCoreJava?.revision);
  assert.ok(manifest.repositories?.agentRuntimeJava?.revision);
  assert.ok(manifest.repositories?.agentSolution?.revision);
  assert.doesNotMatch(manifestText, new RegExp(adminSentinel));
  assert.doesNotMatch(manifestText, new RegExp(ingestSentinel));
  assert.doesNotMatch(result.stdout + result.stderr, new RegExp(adminSentinel));
  assert.doesNotMatch(result.stdout + result.stderr, new RegExp(ingestSentinel));
});

test('verifies selected Core, Runtime, and Ext versions from Maven dependency tree', () => {
  const tree = [
    'com.openjiuwen:deepagent-remote-a2a-agent-a:jar:0.1.2:compile',
    '+- com.openjiuwen:agent-service-app:jar:0.1.3:compile',
    '+- com.openjiuwen:agent-service-adapters-agentcore-ext:jar:0.1.2:compile',
    '\\- com.openjiuwen:agent-core-java:jar:0.1.17:compile',
    '\\- com.openjiuwen:agent-core-java:jar:0.1.16:compile (omitted for conflict with 0.1.17)',
  ].join('\n');

  assert.deepEqual(verifyDeepAgentDependencyTree(tree, {
    core: '0.1.17', runtime: '0.1.3', ext: '0.1.2',
  }), {
    'agent-core-java': { version: '0.1.17', sha256: null },
    'agent-service-app': { version: '0.1.3', sha256: null },
    'agent-service-adapters-agentcore-ext': { version: '0.1.2', sha256: null },
  });
});

test('rejects a dependency tree whose selected source artifact differs from the pinned source', () => {
  const tree = [
    '+- com.openjiuwen:agent-service-app:jar:0.1.3:compile',
    '+- com.openjiuwen:agent-service-adapters-agentcore-ext:jar:0.1.2:compile',
    '\\- com.openjiuwen:agent-core-java:jar:0.1.16:compile',
  ].join('\n');

  assert.throws(() => verifyDeepAgentDependencyTree(tree, {
    core: '0.1.17', runtime: '0.1.3', ext: '0.1.2',
  }), /agent-core-java dependency tree version 0\.1\.16 does not match source version 0\.1\.17/);
});

test('dependency-tree verifier CLI emits machine-readable selected coordinates', () => {
  const base = scratchRoot();
  const treePath = path.join(base, 'dependency-tree.txt');
  const verifierPath = path.join(ROOT, 'test/observability/deepagent-platform-dependency-tree.mjs');
  fs.writeFileSync(treePath, [
    '+- com.openjiuwen:agent-service-app:jar:0.1.3:compile',
    '+- com.openjiuwen:agent-service-adapters-agentcore-ext:jar:0.1.2:compile',
    '\\- com.openjiuwen:agent-core-java:jar:0.1.17:compile',
  ].join('\n'), 'utf8');

  const result = spawnSync(process.execPath, [verifierPath, treePath, '0.1.17', '0.1.3', '0.1.2'], {
    encoding: 'utf8',
    timeout: 10_000,
  });

  assert.equal(result.status, 0, result.stdout + result.stderr);
  assert.deepEqual(JSON.parse(result.stdout), {
    'agent-core-java': { version: '0.1.17', sha256: null },
    'agent-service-app': { version: '0.1.3', sha256: null },
    'agent-service-adapters-agentcore-ext': { version: '0.1.2', sha256: null },
  });
});

test('builds and hashes a version-aligned source closure without touching occupied service ports', async () => {
  const fixtureBase = scratchRoot();
  const runBase = fs.mkdtempSync(path.join(ROOT, 'tmp/test/deepagent-platform-contract-runs-'));
  scratchRoots.push(runBase);
  const sourceRoots = buildFixtureSourceRoots(path.join(fixtureBase, 'sources'));
  const fakeBin = path.join(fixtureBase, 'fake-bin');
  fs.mkdirSync(fakeBin, { recursive: true });
  fs.writeFileSync(path.join(fakeBin, 'fake-mvn.mjs'), [
    "import fs from 'node:fs';",
    "import path from 'node:path';",
    'const args = process.argv.slice(2);',
    'const callsPath = process.env.DEEPAGENT_FAKE_MVN_CALLS;',
    "fs.appendFileSync(callsPath, JSON.stringify(args) + '\\n');",
    "const repoArg = args.find((arg) => arg.startsWith('-Dmaven.repo.local='));",
    "if (!repoArg) throw new Error('missing isolated Maven repository');",
    'const repo = repoArg.slice(repoArg.indexOf("=") + 1);',
    "const artifacts = [['agent-core-java', '0.1.17'], ['agent-service-app', '0.1.3'], ['agent-service-adapters-agentcore-ext', '0.1.2']];",
    'for (const [artifact, version] of artifacts) {',
    "  const jar = path.join(repo, 'com', 'openjiuwen', artifact, version, artifact + '-' + version + '.jar');",
    "  fs.mkdirSync(path.dirname(jar), { recursive: true });",
    "  fs.writeFileSync(jar, 'fixture:' + artifact + ':' + version, 'utf8');",
    '}',
    "if (args.some((arg) => arg.includes('maven-dependency-plugin:3.8.1:tree'))) {",
    "  const outputArg = args.find((arg) => arg.startsWith('-DoutputFile='));",
    "  if (!outputArg) throw new Error('missing dependency tree output path');",
    '  const output = outputArg.slice(outputArg.indexOf("=") + 1);',
    "  fs.writeFileSync(output, ['com.openjiuwen:agent-core-java:jar:0.1.17:compile', '+- com.openjiuwen:agent-service-app:jar:0.1.3:compile', '\\\\- com.openjiuwen:agent-service-adapters-agentcore-ext:jar:0.1.2:compile'].join('\\n'), 'utf8');",
    '}',
  ].join('\n'), 'utf8');
  fs.writeFileSync(path.join(fakeBin, 'mvn.cmd'), '@echo off\r\nnode "%~dp0fake-mvn.mjs" %*\r\nexit /b %ERRORLEVEL%\r\n', 'utf8');

  const listener = await listenLoopback();
  const { port } = listener.address();
  const runId = 'mock-source-closure-run';
  try {
    const result = runRunner([
      '-RunRootBase', runBase,
      '-RunId', runId,
      '-AdditionalForbiddenPorts', String(port),
      '-BuildSourceClosure',
    ], {
      PATH: `${fakeBin}${path.delimiter}${process.env.PATH}`,
      DEEPAGENT_FAKE_MVN_CALLS: path.join(fakeBin, 'calls.jsonl'),
    }, sourceRoots);

    assert.equal(result.status, 0, result.stdout + result.stderr);
    assert.match(result.stdout, /Source and DeepAgent E2E artifacts were built in the run-owned Maven repository/i);
    const runRoot = path.join(runBase, runId);
    const manifest = JSON.parse(fs.readFileSync(path.join(runRoot, 'source-manifest.json'), 'utf8'));
    const closure = manifest.artifactClosure;
    assert.equal(manifest.sourceClosureStatus, 'SOURCE_AND_ARTIFACT_CLOSURE_BUILT');
    assert.equal(manifest.serviceStart, 'NOT_STARTED');
    assert.match(closure.dependencyTree.sha256, /^[a-f0-9]{64}$/);
    for (const artifact of Object.values(closure.dependencyTree.selectedSourceArtifacts)) {
      assert.match(artifact.sha256, /^[a-f0-9]{64}$/);
    }
    assert.ok(closure.artifacts.length >= 3);
    const calls = fs.readFileSync(path.join(fakeBin, 'calls.jsonl'), 'utf8').trim().split(/\r?\n/).map(JSON.parse);
    const egressInstall = calls.find((args) => args.includes('egress-e2e-test') && args.includes('install'));
    assert.ok(egressInstall, 'the egress reactor install must be recorded');
    assert.ok(egressInstall.includes('-Dspring-boot.repackage.skip=true'),
      'Agent A/B dependencies must remain regular classpath JARs for egress testCompile');
    assert.ok(egressInstall.includes('clean'),
      'the egress reactor must remove stale executable JARs before repackage is skipped');
    const sourceInstalls = calls.filter((args) => args.includes('install') && !args.includes('egress-e2e-test'));
    assert.ok(sourceInstalls.every((args) => !args.includes('-Dspring-boot.repackage.skip=true')),
      'only the egress dependency reactor should skip Boot repackage');
    await new Promise((resolve, reject) => {
      const socket = net.createConnection({ host: '127.0.0.1', port });
      socket.once('connect', () => { socket.destroy(); resolve(); });
      socket.once('error', reject);
    });
  } finally {
    await new Promise((resolve) => listener.close(resolve));
  }
});

test('full-run mode refuses a missing closed Maven repository before starting services', () => {
  const base = scratchRoot();
  const sourceRoots = {
    core: 'D:/GitHub/agent-core-java-deepagent-e2e-core-016-20261016',
    runtime: RUNTIME_ROOT,
    solution: SOLUTION_ROOT,
  };
  const result = runRunner([
    '-RunRootBase', base,
    '-RunId', 'missing-closure-run',
    '-RunFullE2E',
    '-ExpectedCoreVersion', '0.1.16',
    '-SourceClosureRepository', path.join(base, 'missing-maven-repository'),
  ], {}, sourceRoots);

  assert.notEqual(result.status, 0, result.stdout + result.stderr);
  assert.match(result.stderr, /source closure Maven repository is missing/i, result.stderr);
  assert.doesNotMatch(result.stdout + result.stderr, /Starting isolated DeepAgent services/i);
  const manifest = JSON.parse(fs.readFileSync(path.join(base, 'missing-closure-run', 'source-manifest.json'), 'utf8'));
  assert.equal(manifest.serviceStart, 'NOT_STARTED');
});

test('full-run mode leaves an already-owned extra listener alive and does not start the isolated stack', async () => {
  const base = scratchRoot();
  const closure = path.join(base, 'source-closure');
  fs.mkdirSync(closure);
  const listener = await listenLoopback();
  const { port } = listener.address();
  try {
    const result = runRunner([
      '-RunRootBase', base,
      '-RunId', 'occupied-full-run',
      '-RunFullE2E',
      '-ExpectedCoreVersion', '0.1.16',
      '-SourceClosureRepository', closure,
      '-AdditionalForbiddenPorts', String(port),
    ], {}, {
      core: 'D:/GitHub/agent-core-java-deepagent-e2e-core-016-20261016',
      runtime: RUNTIME_ROOT,
      solution: SOLUTION_ROOT,
    });
    assert.notEqual(result.status, 0, result.stdout + result.stderr);
    assert.match(result.stderr, new RegExp(`Port ${port} is already in use`, 'i'), result.stderr);
    assert.doesNotMatch(result.stdout + result.stderr, /Starting isolated DeepAgent services/i);
    await new Promise((resolve, reject) => {
      const socket = net.createConnection({ host: '127.0.0.1', port });
      socket.once('connect', () => { socket.destroy(); resolve(); });
      socket.once('error', reject);
    });
  } finally {
    await new Promise((resolve) => listener.close(resolve));
  }
});

test('Task6 DeepAgent mode parses fully and rejects an unowned run root before service startup', () => {
  const invalidRunRoot = path.join(ROOT, 'tmp/test/java-deepagent-platform', `missing-contract-${process.pid}-${Date.now()}`);
  const result = spawnSync('pwsh', [
    '-NoLogo', '-NoProfile', '-NonInteractive', '-File', TASK6_RUNNER,
    '-DeepAgentPlatform',
    '-DeepAgentPlatformRunRoot', invalidRunRoot,
    '-MavenRepositoryPath', path.join(os.tmpdir(), 'nonexistent-maven-repository'),
    '-BackendPort', '0',
    '-UiPort', '1',
    '-RedisPort', '2',
  ], {
    cwd: ROOT,
    encoding: 'utf8',
    timeout: 15_000,
    env: {
      ...process.env,
      OBS_E2E_ADMIN_USERNAME: 'task6-parse-contract',
      OBS_E2E_ADMIN_PASSWORD: 'not-used-task6-parse-contract',
    },
  });

  assert.notEqual(result.status, 0, result.stdout + result.stderr);
  assert.match(result.stderr, /DeepAgentPlatformRunRoot must be an existing unique directory/i, result.stderr);
  assert.doesNotMatch(result.stderr, /ParserError/i, result.stderr);
  assert.doesNotMatch(result.stdout + result.stderr, /Starting isolated DeepAgent services/i);
  assert.equal(fs.existsSync(invalidRunRoot), false, 'invalid run root must not be created');
});

test('live DeepAgent runner parses fully and rejects an unowned root before Collector startup', () => {
  const invalidRunRoot = path.join(ROOT, 'tmp/test/java-deepagent-platform', `missing-live-contract-${process.pid}-${Date.now()}`);
  const result = spawnSync('pwsh', [
    '-NoLogo', '-NoProfile', '-NonInteractive', '-File', LIVE_RUNNER,
    '-RunRoot', invalidRunRoot,
    '-PlatformStackRoot', path.join(invalidRunRoot, 'platform-stack'),
    '-MavenRepositoryPath', path.join(invalidRunRoot, 'maven-repository'),
    '-AgentSolutionRoot', SOLUTION_ROOT,
  ], {
    cwd: ROOT,
    encoding: 'utf8',
    timeout: 15_000,
    env: process.env,
  });

  assert.notEqual(result.status, 0, result.stdout + result.stderr);
  assert.match(result.stderr, /RunRoot must be a fresh directory/i, result.stderr);
  assert.doesNotMatch(result.stderr, /ParserError/i, result.stderr);
  assert.doesNotMatch(result.stdout + result.stderr, /otelcol-contrib/i);
  assert.equal(fs.existsSync(invalidRunRoot), false, 'invalid run root must not be created');
});
