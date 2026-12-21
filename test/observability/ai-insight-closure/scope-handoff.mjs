import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const writer = fileURLToPath(new URL('../../../scripts/observability/private_local_file.py', import.meta.url));

export function exportScopeAccounts(directory, counts, metadata, current, names) {
  if (!directory || counts.FAIL || counts.BLOCKED || counts.NOT_RUN) return false;
  if (!names.length || new Set(names).size !== names.length ||
      names.some(name => !Object.hasOwn(current, name) || typeof current[name] !== 'string' || !current[name])) {
    throw new Error('Incomplete scope accounts');
  }
  const accounts = Object.fromEntries(names.map(name => [name, current[name]]));
  fs.mkdirSync(directory, { recursive: true, mode: 0o700 });
  const target = path.resolve(directory, 'scope-creds.json');
  // Send the requested accounts only through stdin. Never forward the admin environment.
  const env = Object.fromEntries(Object.entries(process.env).filter(([name]) =>
    /^(PATH|PATHEXT|SYSTEMROOT|WINDIR|USERPROFILE|HOME|TEMP|TMP|APPDATA|LOCALAPPDATA|PROGRAMFILES|PROGRAMDATA|SYSTEMDRIVE)$/i.test(name)));
  const result = spawnSync(process.platform === 'win32' ? 'python' : 'python3',
    ['-I', '-B', writer, target], {
      input: JSON.stringify({ ...metadata, accounts }, null, 2),
      env, timeout: 45000, windowsHide: true, stdio: ['pipe', 'ignore', 'ignore'],
    });
  if (result.status !== 0) throw new Error('Private export failed. Check Python, file permissions and use a fresh directory.');
  return true;
}
