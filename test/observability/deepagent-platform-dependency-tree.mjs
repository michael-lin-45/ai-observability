import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const TARGET_ARTIFACTS = Object.freeze({
  core: 'agent-core-java',
  runtime: 'agent-service-app',
  ext: 'agent-service-adapters-agentcore-ext',
});

export function verifyDeepAgentDependencyTree(treeText, expectedVersions) {
  const selected = new Map();
  for (const line of treeText.split(/\r?\n/)) {
    if (/\(omitted\b/i.test(line)) continue;
    const match = line.match(/com\.openjiuwen:([^:\s]+):([^:\s]+):([^:\s]+):([^:\s]+)/);
    if (!match) continue;
    const [, artifactId, , version] = match;
    const versions = selected.get(artifactId) ?? new Set();
    versions.add(version);
    selected.set(artifactId, versions);
  }

  const result = {};
  for (const [key, artifactId] of Object.entries(TARGET_ARTIFACTS)) {
    const versions = [...(selected.get(artifactId) ?? [])].sort();
    const expected = expectedVersions[key];
    if (!expected) throw new Error(`Missing expected ${key} source version.`);
    if (versions.length !== 1) {
      throw new Error(`Expected one selected ${artifactId} version, found: ${versions.join(', ') || 'none'}.`);
    }
    if (versions[0] !== expected) {
      throw new Error(`${artifactId} dependency tree version ${versions[0]} does not match source version ${expected}.`);
    }
    result[artifactId] = { version: versions[0], sha256: null };
  }
  return result;
}

function runCli() {
  const [, , treePath, expectedCore, expectedRuntime, expectedExt] = process.argv;
  if (!treePath || !expectedCore || !expectedRuntime || !expectedExt) {
    throw new Error('Usage: deepagent-platform-dependency-tree.mjs <tree-file> <core-version> <runtime-version> <ext-version>');
  }
  const treeText = fs.readFileSync(path.resolve(treePath), 'utf8');
  const selected = verifyDeepAgentDependencyTree(treeText, {
    core: expectedCore,
    runtime: expectedRuntime,
    ext: expectedExt,
  });
  process.stdout.write(`${JSON.stringify(selected)}\n`);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === path.resolve(process.argv[1])) {
  try {
    runCli();
  } catch (error) {
    process.stderr.write(`${error.message}\n`);
    process.exitCode = 1;
  }
}
