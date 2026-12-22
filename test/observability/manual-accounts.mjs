import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

export function readManualAccounts() {
  const file = fileURLToPath(new URL('../../tmp/test/jiuwen-manual-durable/accounts.local.txt', import.meta.url));
  const guard = fileURLToPath(new URL('../../scripts/observability/private_local_file.py', import.meta.url));
  const checked = spawnSync(process.platform === 'win32' ? 'python' : 'python3',
    ['-I', '-B', guard, '--check', file], { stdio: 'ignore', windowsHide: true, timeout: 45000 });
  if (checked.status !== 0) throw new Error('A private manual account file owned by this user is required.');
  return readFileSync(file, 'utf8');
}
