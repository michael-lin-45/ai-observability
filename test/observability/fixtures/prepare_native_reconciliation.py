"""Use upstream workspace/Rail APIs in a fresh, owned test directory only."""
import argparse
import json
import os
import sqlite3
from pathlib import Path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--snapshot')
    args = parser.parse_args()
    project = Path(__file__).resolve().parents[3]
    root = Path(os.environ['JIUWENSWARM_DATA_DIR']).resolve()
    allowed = (project / 'tmp/test/jiuwen-task6').resolve()
    if not root.is_relative_to(allowed) or root == allowed:
        raise ValueError('Only a fresh owned Task6 workspace is allowed')
    if args.snapshot:
        database = Path(os.environ['BANK_OBS_OUTBOX_PATH']).resolve()
        if not database.is_relative_to(root) or not database.exists():
            print(json.dumps({'events': []}))
            return
        with sqlite3.connect(f'{database.as_uri()}?mode=ro', uri=True) as db:
            rows = db.execute('SELECT body,status,attempt FROM outbox WHERE session_id=? ORDER BY seq', (args.snapshot,)).fetchall()
        print(json.dumps({'events': [{'body': json.loads(body), 'status': status, 'attempt': attempt} for body, status, attempt in rows]}))
        return
    if root.exists():
        raise ValueError('Refuse to overwrite an initialized workspace')
    from jiuwenswarm.common.utils import prepare_workspace, get_user_workspace_dir, get_env_file
    from jiuwenswarm.common.config import get_config, set_config
    from jiuwenswarm.agents.harness.common.plugins.rail_manager import RailManager
    if get_user_workspace_dir().resolve() != root:
        raise ValueError('Upstream workspace resolver disagrees with requested isolation')
    prepare_workspace(overwrite=False)
    # Runtime-only fixture config, no real model/provider or external credentials.
    get_env_file().write_text('API_BASE=http://127.0.0.1:19310/v1\nAPI_KEY=local-fixture-not-a-secret\nMODEL_NAME=native-local-model\nMODEL_PROVIDER=OpenAI\n', encoding='utf-8')
    config = get_config()
    config['extensions'] = {'extension_dirs': str(project / 'adapters/openjiuwen-python')}
    config['setup_guide'] = {'enabled': False}
    set_config(config)
    manager = RailManager()
    manager.import_extension(str(project / 'adapters/openjiuwen-python/bank_obs'))
    manager.toggle_extension('bank_obs', True)
    from jiuwenswarm.telemetry.config import load_telemetry_config
    telemetry = load_telemetry_config()
    for signal in ('traces', 'metrics', 'logs'):
        if getattr(telemetry, signal + '_exporter') != 'otlp' or getattr(telemetry, signal + '_protocol') != 'http':
            raise ValueError('Effective native exporter must be OTLP using upstream protocol http')
    print('Prepared isolated native workspace and enabled real bank_obs Rail')


if __name__ == '__main__':
    main()
