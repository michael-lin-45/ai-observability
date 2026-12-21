"""Run the real Node contract without starting a browser or touching an account."""
import subprocess
from pathlib import Path


def test_ui23_account_handoff():
    case = Path(__file__).resolve().parents[1] / 'observability/ai-insight-closure/window-accounts.test.mjs'
    subprocess.run(['node', '--test', str(case)], check=True, timeout=60)


def test_scope_export(tmp_path):
    import json
    import secrets
    import sys

    scripts = Path(__file__).resolve().parents[2] / 'scripts/observability'
    sys.path.insert(0, str(scripts))
    try:
        from private_local_file import require_private
    finally:
        sys.path.pop(0)
    folder = Path(__file__).resolve().parents[1] / 'observability/ai-insight-closure'
    code = """
        import { exportScopeAccounts as save } from './scope-handoff.mjs';
        import assert from 'node:assert/strict';
        import fs from 'node:fs';
        const dir = process.argv[1];
        const current = { u: fs.readFileSync(0, 'utf8'), ignored: 'not-planned' };
        const names = ['u'];
        assert.equal(save('', {}, {}, current, names), false);
        for (const status of ['FAIL', 'NOT_RUN', 'BLOCKED']) {
          assert.equal(save(dir, { [status]: 1 }, {}, current, names), false);
        }
        assert.throws(() => save(dir, {}, {}, {}, names), /Incomplete/);
        assert.ok(!fs.existsSync(dir));
        assert.ok(save(dir, { PASS: 1 }, { runId: 'test' }, current, names));
        assert.throws(() => save(dir, {}, {}, { u: 'changed' }, names), /Private export failed/);
    """
    value = secrets.token_hex(24)
    dest = tmp_path / '私有 directory'
    result = subprocess.run(['node', '--input-type=module', '-e', code, str(dest)], cwd=folder,
                            input=value.encode(), capture_output=True, timeout=100)
    assert value.encode() not in result.stdout + result.stderr
    assert result.returncode == 0
    target = dest / 'scope-creds.json'
    require_private(target)
    saved = json.loads(target.read_text(encoding='utf-8'))
    assert saved == {'runId': 'test', 'accounts': {'u': value}}
