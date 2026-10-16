"""Real callback framework/SQLite contracts. Not a native UI compaction acceptance substitute."""
import asyncio
import os
from pathlib import Path
import sys
from types import SimpleNamespace
from dataclasses import replace

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'adapters/openjiuwen-python'))


def test_physical_context_commit_compaction_next_commit_and_no_owner_are_safe(tmp_path):
    from bank_obs.context_bridge import ContextFactBridge
    from bank_obs.config import load_config
    from bank_obs.session_sink import SessionSink
    from openjiuwen.core.runner.callback import lazy_callback_framework as framework
    from openjiuwen.core.runner.callback.events import LLMCallEvents, ContextEvents
    from openjiuwen.extensions.observability.span_context import set_current_session_id, clear_current_session_id

    cfg = replace(load_config(), ingest_url='http://127.0.0.1:1', ingest_token='')
    sink = SessionSink(cfg, str(tmp_path / 'context.sqlite3'), start_worker=False)
    ctx = SimpleNamespace(session_id='context-real-callback', extra={})
    turn = sink.begin_turn(ctx)
    bridge = ContextFactBridge(sink)
    bridge.enter(ctx, turn, None)
    messages = [{'role': 'user', 'content': 'ordinary context 13800138000 sk-fixtureNOTREAL'}]
    async def run():
        set_current_session_id('context-real-callback')
        try:
            await framework.trigger(LLMCallEvents.LLM_INPUT, messages=messages)
            await framework.trigger(ContextEvents.CONTEXT_COMPRESSION_STATE,
                    session_id='context-real-callback', state=SimpleNamespace(status='completed', operation_id='operation-safe'))
            await framework.trigger(LLMCallEvents.LLM_INPUT, messages=[{'role': 'user', 'content': 'compressed summary'}])
            # No known owner cannot borrow the only active application session.
            clear_current_session_id()
            await framework.trigger(LLMCallEvents.LLM_INPUT, messages=messages)
        finally:
            clear_current_session_id()
    try:
        asyncio.run(run())
        rows = [__import__('json').loads(row[0]) for row in sink._db.execute('SELECT body FROM outbox ORDER BY seq')]
        assert [row['event_type'] for row in rows] == ['CONTEXT_COMMITTED', 'CONTEXT_COMPACTED', 'CONTEXT_COMMITTED']
        assert rows[1]['safe_projection']['caused_by_event_id'] == rows[0]['event_id']
        assert rows[2]['safe_projection']['caused_by_event_id'] == rows[1]['event_id']
        assert rows[2]['safe_projection']['context_version'] != rows[0]['safe_projection']['context_version']
        assert len({row['turn_id'] for row in rows}) == 1
        assert '13800138000' not in str(rows) and 'sk-fixtureNOTREAL' not in str(rows)
        assert all(row['trace_id'] is None for row in rows) # reliable context is not contingent on sampled spans
        bridge.leave(ctx)
    finally:
        bridge.close()
        sink.close()


def test_two_concurrent_owners_for_same_session_do_not_guess_an_operation(tmp_path):
    from bank_obs.context_bridge import ContextFactBridge
    from bank_obs.config import load_config
    from bank_obs.session_sink import SessionSink
    from openjiuwen.core.runner.callback import lazy_callback_framework as framework
    from openjiuwen.core.runner.callback.events import LLMCallEvents
    from openjiuwen.extensions.observability.span_context import set_current_session_id, clear_current_session_id
    sink = SessionSink(replace(load_config(), ingest_url='http://127.0.0.1:1'), str(tmp_path/'parallel.db'), start_worker=False)
    bridge = ContextFactBridge(sink)
    one, two = SimpleNamespace(session_id='same-session'), SimpleNamespace(session_id='same-session')
    bridge.enter(one, 'turn-a', None); bridge.enter(two, 'turn-b', None)
    async def run():
        set_current_session_id('same-session')
        try: await framework.trigger(LLMCallEvents.LLM_INPUT, messages=[{'role':'user','content':'ambiguous'}])
        finally: clear_current_session_id()
    try:
        asyncio.run(run())
        assert sink._db.execute('SELECT COUNT(*) FROM outbox').fetchone()[0] == 0
        assert sink.skip_count > 0
    finally: bridge.close(); sink.close()


def test_actual_tool_hook_metadata_is_reliable_without_persisting_tool_arguments_or_body(tmp_path):
    from bank_obs.context_bridge import ContextFactBridge
    from bank_obs.config import load_config
    from bank_obs.session_sink import SessionSink
    sink = SessionSink(replace(load_config(), ingest_url='http://127.0.0.1:1'), str(tmp_path/'trajectory.db'), start_worker=False)
    bridge = ContextFactBridge(sink)
    origin = SimpleNamespace(session_id='tool-owner')
    bridge.enter(origin, 'turn-tool', None)
    tool = SimpleNamespace(session_id='tool-owner', inputs=SimpleNamespace(tool_name='read_file',
                    tool_args={'Authorization':'sk-fixtureSECRET'}, tool_result='13800138000'))
    try:
        bridge.record_tool(tool)
        raw = sink._db.execute('SELECT body FROM outbox').fetchone()[0]
        body = __import__('json').loads(raw)
        assert body['event_type'] == 'TRAJECTORY_RECORDED'
        assert body['payload_ref'] == 'hook:after_tool_call:read_file'
        assert body['turn_id'] == 'turn-tool'
        assert 'sk-fixtureSECRET' not in raw and '13800138000' not in raw
        assert 'tool_args' not in raw and 'tool_result' not in raw
    finally: bridge.close(); sink.close()


def test_model_lifecycle_binds_owner_before_child_stream_tasks_without_sdk_ambient_session(tmp_path):
    from bank_obs.context_bridge import ContextFactBridge
    from bank_obs.config import load_config
    from bank_obs.session_sink import SessionSink
    from openjiuwen.core.runner.callback import lazy_callback_framework as framework
    from openjiuwen.core.runner.callback.events import LLMCallEvents
    from openjiuwen.extensions.observability.span_context import clear_current_session_id
    sink = SessionSink(replace(load_config(), ingest_url='http://127.0.0.1:1'), str(tmp_path/'model-owner.db'), start_worker=False)
    bridge = ContextFactBridge(sink)
    agent = object()
    # Real DeepAgent routes BEFORE_MODEL_CALL to its distinct inner ReActAgent.
    outer = SimpleNamespace(_react_agent=agent)
    origin = SimpleNamespace(session_id='stream-owner', agent=outer)
    bridge.enter(origin, 'turn-stream', None)
    model_ctx = SimpleNamespace(session_id='stream-owner', agent=agent)
    async def run():
        clear_current_session_id()
        bridge.bind_model(model_ctx)
        await asyncio.create_task(framework.trigger(LLMCallEvents.LLM_INPUT,
                            messages=[{'role':'user','content':'actual child request'}]))
        bridge.clear_model()
        bridge.bind_model(SimpleNamespace(session_id='stream-owner', agent=object()))
        await framework.trigger(LLMCallEvents.LLM_INPUT, messages=[{'role':'user','content':'foreign agent'}])
        bridge.clear_model()
        await framework.trigger(LLMCallEvents.LLM_INPUT, messages=[{'role':'user','content':'unowned'}])
    try:
        asyncio.run(run())
        rows = sink._db.execute('SELECT body FROM outbox').fetchall()
        assert len(rows) == 1
        assert __import__('json').loads(rows[0][0])['turn_id'] == 'turn-stream'
    finally: bridge.close(); sink.close()


def test_explicit_foreign_and_stale_model_bindings_never_borrow_populated_sdk_ambient_sid(tmp_path):
    from bank_obs.context_bridge import ContextFactBridge
    from bank_obs.config import load_config
    from bank_obs.session_sink import SessionSink
    from openjiuwen.core.runner.callback import lazy_callback_framework as framework
    from openjiuwen.core.runner.callback.events import LLMCallEvents
    from openjiuwen.extensions.observability.span_context import set_current_session_id, clear_current_session_id
    sink = SessionSink(replace(load_config(), ingest_url='http://127.0.0.1:1'), str(tmp_path/'ambient.db'), start_worker=False)
    bridge = ContextFactBridge(sink)
    agent = object(); origin = SimpleNamespace(session_id='ambient-owner', agent=agent)
    replacement = SimpleNamespace(session_id='ambient-owner', agent=object())
    bridge.enter(origin, 'turn-owned', None)
    async def run():
        set_current_session_id('ambient-owner')
        try:
            bridge.bind_model(SimpleNamespace(session_id='ambient-owner', agent=object()))
            await framework.trigger(LLMCallEvents.LLM_INPUT, messages=[{'role':'user','content':'foreign'}])
            bridge.clear_model()
            bridge.bind_model(SimpleNamespace(session_id='ambient-owner', agent=agent))
            bridge.leave(origin)
            bridge.enter(replacement, 'turn-new-owner', None)
            await framework.trigger(LLMCallEvents.LLM_INPUT, messages=[{'role':'user','content':'stale binding'}])
        finally: clear_current_session_id(); bridge.clear_model()
    try:
        asyncio.run(run())
        assert sink._db.execute('SELECT COUNT(*) FROM outbox').fetchone()[0] == 0
    finally: bridge.close(); sink.close()


def test_same_session_distinct_exact_agent_owners_have_independent_context_causal_chains(tmp_path):
    from bank_obs.context_bridge import ContextFactBridge
    from bank_obs.config import load_config
    from bank_obs.session_sink import SessionSink
    from openjiuwen.core.runner.callback import lazy_callback_framework as framework
    from openjiuwen.core.runner.callback.events import LLMCallEvents
    sink = SessionSink(replace(load_config(), ingest_url='http://127.0.0.1:1'), str(tmp_path/'owner-chains.db'), start_worker=False)
    bridge = ContextFactBridge(sink)
    class ValueEqualAgent:
        def __hash__(self): return 1
        def __eq__(self, other): return isinstance(other, ValueEqualAgent)
    # WeakKeyDictionary follows value equality, unlike the SDK's exact identity routing.
    agents = [ValueEqualAgent(), ValueEqualAgent()]
    origins = [SimpleNamespace(session_id='same-sid', agent=agent) for agent in agents]
    for index, origin in enumerate(origins): bridge.enter(origin, 'turn-' + str(index), None)
    async def commit(index, content):
        bridge.bind_model(SimpleNamespace(session_id='same-sid', agent=agents[index]))
        try: await framework.trigger(LLMCallEvents.LLM_INPUT, messages=[{'role':'user','content':content}])
        finally: bridge.clear_model()
    async def run():
        await commit(0, 'A first'); await commit(1, 'B first'); await commit(0, 'A next'); await commit(1, 'B next')
    try:
        asyncio.run(run())
        rows = [__import__('json').loads(raw) for (raw,) in sink._db.execute('SELECT body FROM outbox ORDER BY seq')]
        assert len(rows) == 4
        assert 'caused_by_event_id' not in rows[0]['safe_projection']
        assert 'caused_by_event_id' not in rows[1]['safe_projection']
        assert rows[2]['safe_projection']['caused_by_event_id'] == rows[0]['event_id']
        assert rows[3]['safe_projection']['caused_by_event_id'] == rows[1]['event_id']
    finally: bridge.close(); sink.close()


def test_exact_live_agent_context_chain_survives_next_turn_but_never_guesses_after_bridge_restart(tmp_path):
    from bank_obs.context_bridge import ContextFactBridge
    from bank_obs.config import load_config
    from bank_obs.session_sink import SessionSink
    from openjiuwen.core.runner.callback import lazy_callback_framework as framework
    from openjiuwen.core.runner.callback.events import LLMCallEvents, ContextEvents
    class Agent: pass
    agent = Agent()
    sink = SessionSink(replace(load_config(), ingest_url='http://127.0.0.1:1'), str(tmp_path/'next-turn.db'), start_worker=False)
    bridge = ContextFactBridge(sink)
    one = SimpleNamespace(session_id='next-owner', agent=agent)
    two = SimpleNamespace(session_id='next-owner', agent=agent)
    async def run():
        bridge.enter(one, 'turn-before', None)
        await framework.trigger(LLMCallEvents.LLM_INPUT, session_id='next-owner', messages=[{'role':'user','content':'before compression'}])
        bridge.leave(one)
        bridge.enter(two, 'turn-after', None)
        await framework.trigger(ContextEvents.CONTEXT_COMPRESSION_STATE, session_id='next-owner', state=SimpleNamespace(status='completed', operation_id='actual-operation'))
        await framework.trigger(LLMCallEvents.LLM_INPUT, session_id='next-owner', messages=[{'role':'user','content':'after compression'}])
        bridge.leave(two)
    try:
        asyncio.run(run())
        rows = [__import__('json').loads(raw) for (raw,) in sink._db.execute('SELECT body FROM outbox ORDER BY seq')]
        assert [row['event_type'] for row in rows] == ['CONTEXT_COMMITTED','CONTEXT_COMPACTED','CONTEXT_COMMITTED']
        assert rows[1]['turn_id'] == rows[2]['turn_id'] == 'turn-after'
        assert rows[1]['safe_projection']['caused_by_event_id'] == rows[0]['event_id']
        assert rows[2]['safe_projection']['caused_by_event_id'] == rows[1]['event_id']
        bridge.close()
        restarted = ContextFactBridge(sink)
        restarted.enter(two, 'turn-new-process-equivalent', None)
        async def after_restart():
            await framework.trigger(ContextEvents.CONTEXT_COMPRESSION_STATE, session_id='next-owner', state=SimpleNamespace(status='completed', operation_id='cannot-prove-owner'))
            await framework.trigger(LLMCallEvents.LLM_INPUT, session_id='next-owner', messages=[{'role':'user','content':'new owner scope'}])
        asyncio.run(after_restart())
        all_rows = [__import__('json').loads(raw) for (raw,) in sink._db.execute('SELECT body FROM outbox ORDER BY seq')]
        assert len(all_rows) == 4
        assert 'caused_by_event_id' not in all_rows[-1]['safe_projection']
        restarted.close()
    finally: bridge.close(); sink.close()


def test_same_owner_concurrent_physical_callbacks_append_one_atomic_chain(tmp_path):
    from concurrent.futures import ThreadPoolExecutor
    from bank_obs.context_bridge import ContextFactBridge
    from bank_obs.config import load_config
    from bank_obs.session_sink import SessionSink
    sink = SessionSink(replace(load_config(), ingest_url='http://127.0.0.1:1'), str(tmp_path/'atomic-chain.db'), start_worker=False)
    bridge = ContextFactBridge(sink)
    ctx = SimpleNamespace(session_id='atomic-owner')
    bridge.enter(ctx, 'turn-atomic', None)
    def commit(index):
        asyncio.run(ContextFactBridge._on_model_input(session_id='atomic-owner', messages=[{'role':'user','content':str(index)}]))
    try:
        with ThreadPoolExecutor(max_workers=4) as pool: list(pool.map(commit, range(12)))
        rows = [__import__('json').loads(raw) for (raw,) in sink._db.execute('SELECT body FROM outbox ORDER BY seq')]
        assert len(rows) == 12
        assert 'caused_by_event_id' not in rows[0]['safe_projection']
        for previous, current in zip(rows, rows[1:]):
            assert current['safe_projection']['caused_by_event_id'] == previous['event_id']
    finally: bridge.close(); sink.close()
