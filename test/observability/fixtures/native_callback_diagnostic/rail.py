"""Test-only metadata probe; never changes results or emits business events."""
import inspect
import json
import os
from pathlib import Path
from openjiuwen.harness.rails.base import DeepAgentRail


class NativeCallbackDiagnosticRail(DeepAgentRail):
    priority = 30

    async def before_invoke(self, ctx):
        self._record(ctx, 'before_invoke')
        agent_type = type(ctx.agent)
        original = getattr(agent_type, '_result_from_stream_chunk', None)
        if callable(original) and not getattr(original, '_native_probe', False):
            def observe(chunk, parts):
                result = original(chunk, parts)
                payload = chunk.get('payload') if isinstance(chunk, dict) else getattr(chunk, 'payload', None)
                inner = payload.get('type') if isinstance(payload, dict) else getattr(payload, 'type', None)
                self._write({'event': 'stream_chunk', 'chunk_type': chunk.get('type') if isinstance(chunk, dict) else getattr(chunk, 'type', None),
                    'payload_class': type(payload).__name__, 'inner_type': getattr(inner, 'value', inner),
                    'result_type': result.get('result_type') if isinstance(result, dict) else None,
                    'normalizer_file': inspect.getsourcefile(original)})
                return result
            observe._native_probe = True
            agent_type._result_from_stream_chunk = staticmethod(observe)

    async def after_invoke(self, ctx):
        self._record(ctx, 'after_invoke')

    @staticmethod
    def _record(ctx, event):
        inputs = getattr(ctx, 'inputs', None)
        result = inputs.get('result') if isinstance(inputs, dict) else getattr(inputs, 'result', None)
        session = getattr(ctx, 'session', None)
        getter = getattr(session, 'get_session_id', None)
        agent = getattr(ctx, 'agent', None)
        row = {'event': event, 'session_id': getter() if callable(getter) else None,
            'agent_class': type(agent).__module__ + '.' + type(agent).__name__,
            'stream_file': inspect.getsourcefile(type(agent).stream),
            'inputs_class': type(inputs).__name__, 'result_class': type(result).__name__,
            'result_type': result.get('result_type') if isinstance(result, dict) else None,
            'result_keys': sorted(result) if isinstance(result, dict) else [],
            'exception_class': type(ctx.exception).__name__ if getattr(ctx, 'exception', None) is not None else None}
        # The runner validated this owned evidence directory. No prompts,
        # result text, credentials, headers, or arbitrary environment values.
        NativeCallbackDiagnosticRail._write(row)

    @staticmethod
    def _write(row):
        with (Path(os.environ['JIUWEN_NATIVE_EVIDENCE_DIR']) / 'native-callbacks.jsonl').open('a', encoding='utf-8') as out:
            out.write(json.dumps(row) + '\n')
