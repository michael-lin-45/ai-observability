"""Fresh-process default-off probe; no app, credentials, network or environment mutation outside this process."""
import json
import os
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'adapters/openjiuwen-python'))
os.environ.pop('OTEL_ENABLED', None)
from bank_obs.config import load_config
from bank_obs.preflight import assess

config = load_config()
report = assess(config)
assert config.otel_enabled is False
assert report['blocked'] is True
assert report['switch'] == 'OTEL_ENABLED'
assert 'OTEL_ENABLED' in report['message']
assert report['platform_has_no_data'] is False
print(json.dumps({'case': 'OJ-PY-01', 'fresh_process': True, 'explicit_switch_present': 'OTEL_ENABLED' in os.environ,
                  'report': report, 'python': sys.executable}, ensure_ascii=False, indent=2))
