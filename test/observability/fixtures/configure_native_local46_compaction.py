"""Configure only an owned acceptance workspace through the original Swarm config API."""
import json
import os
import argparse
from pathlib import Path
from copy import deepcopy

project = Path(__file__).resolve().parents[3]
workspace = Path(os.environ['JIUWENSWARM_DATA_DIR']).resolve()
allowed = (project / 'tmp/test/jiuwen-task6').resolve()
assert workspace.is_relative_to(allowed) and workspace != allowed and workspace.exists()
from jiuwenswarm.common.utils import get_user_workspace_dir
from jiuwenswarm.common.config import get_config, set_config
assert get_user_workspace_dir().resolve() == workspace
config = deepcopy(get_config())
react = config.setdefault('react', {})
context = react.setdefault('context_engine_config', {})
parser = argparse.ArgumentParser()
parser.add_argument('--restore', action='store_true')
args = parser.parse_args()
backup = workspace / 'local46-compaction-settings-before.json'
keys = ('enabled', 'context_window_tokens', 'enable_openrouter_model_context_window_tokens')
ratio_keys = ('trigger_context_ratio', 'min_target_context_ratio')
if args.restore:
    original = json.loads(backup.read_text(encoding='utf-8'))
    for key in keys:
        if original[key]['present']:
            context[key] = original[key]['value']
        else:
            context.pop(key, None)
    compressor = context.setdefault('dialogue_compressor_config', {})
    for key in ratio_keys:
        if original[key]['present']:
            compressor[key] = original[key]['value']
        else:
            compressor.pop(key, None)
    set_config(config)
    print(json.dumps({'fixture_only': True, 'workspace': str(workspace), 'restored_selected_settings': True}))
    raise SystemExit(0)
if backup.exists():
    raise RuntimeError('Refuse to overwrite existing acceptance-setting backup; restore it first.')
compressor = context.get('dialogue_compressor_config', {})
original = {key: {'present': key in context, 'value': context.get(key)} for key in keys}
original.update({key: {'present': key in compressor, 'value': compressor.get(key)} for key in ratio_keys})
# Only non-secret acceptance settings, never the complete model/provider config.
with backup.open('x', encoding='utf-8') as handle:
    json.dump(original, handle, indent=2)
context['enabled'] = True
context['context_window_tokens'] = 8192
context['enable_openrouter_model_context_window_tokens'] = False
context.setdefault('dialogue_compressor_config', {}).update({
    'trigger_context_ratio': 0.05, 'min_target_context_ratio': 0.01,
})
set_config(config)
print(json.dumps({'fixture_only': True, 'workspace': str(workspace), 'context_window_tokens': 8192,
                  'processor': 'original forked DialogueCompressor', 'trigger_context_ratio': 0.05,
                  'model': 'existing loopback deterministic provider', 'source_callback_injection': False}, indent=2))
