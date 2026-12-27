"""Real SDK callbacks + durable SQLite contracts; no platform fixture injection."""
import asyncio
import json
import sqlite3
import sys
import threading
import uuid
from dataclasses import replace
from pathlib import Path
from types import SimpleNamespace

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from bank_obs.config import load_config
from bank_obs.rail import BankGovernedRail
from bank_obs.session_sink import SessionSink, build_event
from openjiuwen.core.single_agent.agent_callback_manager import AgentCallbackManager
from openjiuwen.core.single_agent.rail.base import AgentCallbackContext, AgentCallbackEvent, InvokeInputs
from openjiuwen.harness.deep_agent import DeepAgent


def _offline(*_args, **_kwargs):
    raise TimeoutError('owned test transport unavailable')


def _rail(tmp_path, monkeypatch):
    monkeypatch.setenv('BANK_OBS_OUTBOX_PATH', str(tmp_path / 'source.sqlite3'))
    monkeypatch.setenv('OTEL_ENABLED', 'false')
    # Only replace construction options: keep real sink, real SQLite and emission.
    import bank_obs.rail as module
    monkeypatch.setattr(module, 'SessionSink', lambda cfg, outbox_path: SessionSink(
        cfg, outbox_path, start_worker=False, urlopen=_offline))
    return BankGovernedRail()


def _stored(rail):
    with sqlite3.connect(rail._cfg.outbox_path) as db:
        return [json.loads(row[0]) for row in db.execute('SELECT body FROM outbox ORDER BY seq')]


async def _invoke(rail, outcome):
    manager = AgentCallbackManager('native-contract', event_namespace=uuid.uuid4().hex)
    agent = SimpleNamespace(agent_callback_manager=manager)
    ctx = AgentCallbackContext(agent=agent, inputs=InvokeInputs(query='无交易验证', conversation_id='native-contract'))
    await manager.register_rail(rail, agent)
    try:
        async with ctx.lifecycle(AgentCallbackEvent.BEFORE_INVOKE, AgentCallbackEvent.AFTER_INVOKE):
            if outcome == 'cancel':
                raise asyncio.CancelledError()
            # Inner model context is separate, exactly as the SDK's inner ReAct boundary.
            model = AgentCallbackContext(agent=agent, inputs={},
                session=SimpleNamespace(get_session_id=lambda: 'native-contract'),
                exception=RuntimeError('model attempt failed'))
            await model.fire(AgentCallbackEvent.ON_MODEL_EXCEPTION)
            if outcome == 'fail':
                raise RuntimeError('terminal invoke failure')
            ctx.inputs.result = {'output': 'retry recovered'}
    finally:
        await manager.clear()


@pytest.mark.parametrize('outcome,event,status', [
    ('recover', 'TURN_COMPLETED', 'COMPLETED'),
    ('fail', 'TURN_FAILED', 'FAILED'),
    ('cancel', 'SESSION_CANCELLED', 'CANCELLED'),
])
def test_real_sdk_invoke_has_only_one_authoritative_terminal(tmp_path, monkeypatch, outcome, event, status):
    rail = _rail(tmp_path, monkeypatch)
    try:
        if outcome == 'recover':
            asyncio.run(_invoke(rail, outcome))
        else:
            with pytest.raises(asyncio.CancelledError if outcome == 'cancel' else RuntimeError):
                asyncio.run(_invoke(rail, outcome))
        events = _stored(rail)
        assert [e['event_type'] for e in events] == ['TURN_STARTED', event]
        assert [e['status'] for e in events] == ['RUNNING', status]
        assert events[0]['turn_id'] == events[1]['turn_id']
        assert [e['sequence'] for e in events] == [1, 2]
    finally:
        rail._sink.close()


def test_explicit_cancel_exception_is_not_ordinary_failure(tmp_path, monkeypatch):
    rail = _rail(tmp_path, monkeypatch)
    ctx = SimpleNamespace(session_id='cancel-exception', extra={}, inputs={}, exception=asyncio.CancelledError())
    try:
        asyncio.run(rail.before_invoke(ctx))
        asyncio.run(rail.after_invoke(ctx))
        assert _stored(rail)[-1]['event_type'] == 'SESSION_CANCELLED'
        assert _stored(rail)[-1]['status'] == 'CANCELLED'
    finally:
        rail._sink.close()


@pytest.mark.parametrize('result_type,output,cancel,event', [
    ('error', 'dependency unavailable', False, 'TURN_FAILED'),
    ('answer', 'The word error is ordinary answer text.', False, 'TURN_COMPLETED'),
    ('error', 'dependency unavailable', True, 'SESSION_CANCELLED'),
])
def test_sdk_structured_stream_result_owns_terminal_without_an_exception(
        tmp_path, monkeypatch, result_type, output, cancel, event):
    rail = _rail(tmp_path, monkeypatch)

    async def stream_boundary():
        manager = AgentCallbackManager('native-stream-result', event_namespace=uuid.uuid4().hex)
        agent = SimpleNamespace(agent_callback_manager=manager)
        ctx = AgentCallbackContext(agent=agent, inputs=InvokeInputs(
            query='No transaction', conversation_id='native-stream-result'))
        await manager.register_rail(rail, agent)
        try:
            async with ctx.lifecycle(AgentCallbackEvent.BEFORE_INVOKE, AgentCallbackEvent.AFTER_INVOKE):
                # This is the real SDK normalizer for ReAct's final answer chunk.
                ctx.inputs.result = DeepAgent._result_from_stream_chunk({
                    'type': 'answer', 'payload': {'result_type': result_type, 'output': output}}, [])
                assert ctx.inputs.result['result_type'] == result_type
                if cancel:
                    raise asyncio.CancelledError()
            assert ctx.exception is None
        finally:
            await manager.clear()

    try:
        if cancel:
            with pytest.raises(asyncio.CancelledError):
                asyncio.run(stream_boundary())
        else:
            asyncio.run(stream_boundary())
        events = _stored(rail)
        assert [item['event_type'] for item in events] == ['TURN_STARTED', event]
        assert [item['sequence'] for item in events] == [1, 2]
        assert events[0]['turn_id'] == events[1]['turn_id']
        assert events[1]['safe_projection']['output_summary'] == output
    finally:
        rail._sink.close()


@pytest.mark.parametrize('outcome,event', [
    ('failed', 'TURN_FAILED'), ('aborted', 'SESSION_CANCELLED'),
])
def test_real_sdk_task_loop_completion_result_owns_terminal(tmp_path, monkeypatch, outcome, event):
    from openjiuwen.harness.task_loop.task_loop_event_handler import TaskLoopEventHandler
    from openjiuwen.core.controller.schema.event import TaskFailedEvent
    rail = _rail(tmp_path, monkeypatch)

    async def run_round():
        manager = AgentCallbackManager('native-round-result', event_namespace=uuid.uuid4().hex)
        agent = SimpleNamespace(agent_callback_manager=manager)
        ctx = AgentCallbackContext(agent=agent, inputs=InvokeInputs(
            query='No transaction', conversation_id='native-round-result'))
        handler = TaskLoopEventHandler(agent)
        await manager.register_rail(rail, agent)
        try:
            async with ctx.lifecycle(AgentCallbackEvent.BEFORE_INVOKE, AgentCallbackEvent.AFTER_INVOKE):
                round_id = handler.prepare_round()
                if outcome == 'aborted':
                    await handler.on_abort()
                else:
                    await handler.handle_task_failed(SimpleNamespace(event=TaskFailedEvent(
                        error_message='LOCAL_DEPENDENCY_FAILURE', metadata={'_handler_round_id': round_id})))
                ctx.inputs.result = await handler.wait_completion(timeout=1)
                assert ctx.inputs.result == {'error': 'aborted' if outcome == 'aborted' else 'LOCAL_DEPENDENCY_FAILURE'}
            assert ctx.exception is None
        finally:
            await manager.clear()
    try:
        asyncio.run(run_round())
        events = _stored(rail)
        assert [item['event_type'] for item in events] == ['TURN_STARTED', event]
        assert [item['sequence'] for item in events] == [1, 2]
        assert events[0]['turn_id'] == events[1]['turn_id']
        if outcome == 'failed':
            assert events[1]['safe_projection']['output_summary'] == 'LOCAL_DEPENDENCY_FAILURE'
        else:
            assert 'output_summary' not in events[1]['safe_projection']
    finally:
        rail._sink.close()


def test_user_visible_model_error_is_the_failed_turn_reply(tmp_path, monkeypatch):
    detail = (
        "[181001] model call failed, reason: openAI API async stream error: "
        "InternalServerError: Error code: 500 - "
        "{'error': {'message': 'LOCAL_DEPENDENCY_FAILURE', 'type': 'server_error'}}"
    )
    rail = _rail(tmp_path, monkeypatch)
    ctx = SimpleNamespace(
        session_id='failure-reply', extra={}, exception=RuntimeError('shorter inner attempt'),
        inputs={'query': 'Please reply with the local verification phrase.', 'result': {'error': detail}})
    try:
        asyncio.run(rail.before_invoke(ctx))
        asyncio.run(rail.after_invoke(ctx))
        terminal = _stored(rail)[-1]
        assert terminal['event_type'] == 'TURN_FAILED'
        assert terminal['safe_projection']['output_summary'] == detail
        assert terminal['safe_projection']['input_summary'].startswith('Please reply')
    finally:
        rail._sink.close()


def test_outer_exception_reply_is_kept_when_the_result_has_no_text(tmp_path, monkeypatch):
    rail = _rail(tmp_path, monkeypatch)
    ctx = SimpleNamespace(
        session_id='exception-reply', extra={}, exception=RuntimeError('model call failed'),
        inputs={'query': 'Please reply', 'result': None})
    try:
        asyncio.run(rail.before_invoke(ctx))
        asyncio.run(rail.after_invoke(ctx))
        terminal = _stored(rail)[-1]
        assert terminal['event_type'] == 'TURN_FAILED'
        assert terminal['safe_projection']['output_summary'] == 'model call failed'
    finally:
        rail._sink.close()


@pytest.mark.parametrize('result', [
    {'result_type': 'answer', 'output': 'normal', 'error': 'business field'},
    {'output': 'normal answer containing error', 'error': 'business field'},
    {'error': ''}, {'error': None}, {'error': 0},
])
def test_business_error_field_or_empty_value_is_not_a_task_loop_failure(tmp_path, monkeypatch, result):
    rail = _rail(tmp_path, monkeypatch)
    ctx = SimpleNamespace(session_id='ordinary-result', extra={}, inputs={'result': result}, exception=None)
    try:
        asyncio.run(rail.before_invoke(ctx))
        asyncio.run(rail.after_invoke(ctx))
        assert _stored(rail)[-1]['event_type'] == 'TURN_COMPLETED'
        if isinstance(result, dict) and result.get('output'):
            assert _stored(rail)[-1]['safe_projection']['output_summary'] == result['output']
            assert 'business field' not in _stored(rail)[-1]['safe_projection']['output_summary']
    finally:
        rail._sink.close()


def test_current_core_roots_are_resolved_by_exact_session_across_tasks(tmp_path, monkeypatch):
    from opentelemetry.sdk.trace import TracerProvider
    from openjiuwen.harness.observability.span_context import (
        register_run_root_span, unregister_run_root_span,
    )
    provider = TracerProvider()
    tracer = provider.get_tracer('bank-source-contract')
    roots = {sid: tracer.start_span(sid) for sid in ('owner-a', 'owner-b')}
    rail = _rail(tmp_path, monkeypatch)
    try:
        for sid, span in roots.items():
            register_run_root_span(span, session_id=sid)
        # Neither coroutine inherits an OTel current span. SDK registry is real.
        async def emit(sid):
            ctx = SimpleNamespace(session=SimpleNamespace(get_session_id=lambda: sid), inputs={})
            await rail.before_invoke(ctx)
            await rail.after_invoke(ctx)
        async def both():
            await asyncio.gather(emit('owner-a'), emit('owner-b'))
        asyncio.run(both())
        events = _stored(rail)
        for sid, span in roots.items():
            own = [e for e in events if e['session_id'] == sid]
            assert len(own) == 2
            assert {e['trace_id'] for e in own} == {format(span.get_span_context().trace_id, '032x')}
        unregister_run_root_span(roots['owner-a'], session_id='owner-a')
        late = SimpleNamespace(session=SimpleNamespace(get_session_id=lambda: 'owner-a'), inputs={})
        assert rail._root_span(late) is None
    finally:
        rail._sink.close()
        for sid, span in roots.items():
            unregister_run_root_span(span, session_id=sid)
            span.end()
        provider.shutdown()


def test_root_stamping_cannot_replace_request_model_or_search_latest_model(tmp_path, monkeypatch, legacy_telemetry):
    from opentelemetry.sdk.trace import TracerProvider
    monkeypatch.setenv('MODEL_NAME', 'different-process-default')
    lookups = []
    def latest(*args, **kwargs):
        lookups.append((args, kwargs))
        raise AssertionError('model ownership cannot be inferred by latest span name')
    if legacy_telemetry is not None:
        monkeypatch.setattr(legacy_telemetry, 'get_telemetry_runtime', lambda: SimpleNamespace(
            span_registry=SimpleNamespace(find_latest=latest)))
    provider = TracerProvider()
    root = provider.get_tracer('source-contract').start_span('observed-root', attributes={
        'gen_ai.request.model': 'actual-request-model'})
    rail = _rail(tmp_path, monkeypatch)
    try:
        rail._stamp_semantics(root)
        assert root.attributes['gen_ai.operation.name'] == 'invoke_agent'
        assert root.attributes['gen_ai.request.model'] == 'actual-request-model'
        assert lookups == []
    finally:
        rail._sink.close()
        root.end()
        provider.shutdown()


def test_unowned_session_uses_only_its_own_host_binding(tmp_path, monkeypatch, legacy_telemetry):
    from opentelemetry.context import Context
    from opentelemetry.sdk.trace import TracerProvider
    provider = TracerProvider()
    tracer = provider.get_tracer('source-contract')
    sid = 'legacy-' + uuid.uuid4().hex
    rail = _rail(tmp_path, monkeypatch)
    try:
        with tracer.start_as_current_span('foreign-owner') as foreign:
            ctx = SimpleNamespace(session_id=sid, inputs={})
            assert rail._root_span(ctx) is None
            asyncio.run(rail.before_invoke(ctx))
            assert _stored(rail)[0]['trace_id'] is None
            assert 'agent.layer' not in foreign.attributes
            if legacy_telemetry is not None:
                from jiuwenswarm.telemetry.request_context import TraceBindingRegistry

                registry = TraceBindingRegistry(max_bindings=4, ttl_seconds=30)
                with tracer.start_span('legacy-bound-owner', context=Context()) as root:
                    sid = 'bound-' + uuid.uuid4().hex
                    ctx = SimpleNamespace(session=SimpleNamespace(get_session_id=lambda: sid), inputs={})
                    registry.bind(sid, 'exact-legacy-request', root)
                    monkeypatch.setattr(legacy_telemetry, 'get_telemetry_runtime',
                                        lambda: SimpleNamespace(trace_bindings=registry))
                    assert rail._root_span(ctx) is root
                    asyncio.run(rail.before_invoke(ctx))
                    assert _stored(rail)[-1]['trace_id'] == format(root.get_span_context().trace_id, '032x')
    finally:
        rail._sink.close()
        provider.shutdown()


@pytest.mark.parametrize('explicit', [False, True])
def test_pii_is_masked_before_durable_projection_not_only_in_browser(tmp_path, explicit):
    raw = '查询手机号13812345678 身份证110101199001011234 银行卡6222021234567890 密钥 sk-nativeABC12345 普通业务余额100元'
    ctx = SimpleNamespace(session_id='masked-source', inputs={'query': raw, 'result': {'output': raw}})
    if explicit:
        ctx.safe_projection = {'input_summary': raw, 'output_summary': raw, 'intent': raw}
    path = tmp_path / 'masked.sqlite3'
    sink = SessionSink(replace(load_config(), otel_enabled=False), str(path), start_worker=False, urlopen=_offline)
    try:
        event = sink.emit('TURN_COMPLETED', ctx, 'turn-mask', None)
    finally:
        sink.close()
    with sqlite3.connect(path) as db:
        stored = json.loads(db.execute('SELECT body FROM outbox').fetchone()[0])
    assert stored == event
    for value in stored['safe_projection'].values():
        for secret in ['13812345678', '110101199001011234', '6222021234567890', 'sk-nativeABC12345']:
            assert secret not in value
        assert '普通业务余额100元' in value
    assert 'tokens' not in stored['safe_projection']


def test_masking_precedes_truncation_at_secret_boundary():
    event = build_event(load_config(), 'TURN_COMPLETED', SimpleNamespace(
        session_id='mask-boundary', inputs={'query': '文' * 501 + ' sk-nativeABC12345'}), 'turn', None, 1)
    assert 'sk-native' not in event['safe_projection']['input_summary']
    assert len(event['safe_projection']['input_summary']) <= 512


def test_governed_mask_keeps_normal_text_email_timestamp_and_order_number():
    raw = '正常业务 余额100元 user@example.com 1791120000123 6222021234567890123'
    event = build_event(load_config(), 'TURN_COMPLETED', SimpleNamespace(
        session_id='normal-source', safe_projection={'input_summary': raw}, inputs={}), 'turn', None, 1)
    assert event['safe_projection']['input_summary'] == raw


def test_restart_does_not_change_persisted_producer_idempotency(tmp_path):
    path = tmp_path / 'producer.sqlite3'
    first_cfg = replace(load_config(), producer='source-A', otel_enabled=False)
    sink = SessionSink(first_cfg, str(path), start_worker=False, urlopen=_offline, retry_base_seconds=0)
    try:
        event = sink.emit('TURN_COMPLETED', SimpleNamespace(session_id='restart-source', inputs={}), 'turn', None)
    finally:
        sink.close()
    requests = []

    def accept(req, **_kwargs):
        requests.append(req)
        body = json.loads(req.data)
        class Receipt:
            status = 200
            def __enter__(self): return self
            def __exit__(self, *_args): return False
            def read(self): return json.dumps({'code': 'SESSION_EVENT_ACCEPTED', 'data': {
                'event_id': body['event_id'], 'ingest_status': 'ACCEPTED'}}).encode()
        return Receipt()

    restarted = SessionSink(replace(first_cfg, producer='source-B'), str(path), start_worker=False, urlopen=accept)
    try:
        assert restarted.retry_pending(force=True) == 1
    finally:
        restarted.close()
    assert json.loads(requests[0].data) == event
    assert requests[0].get_header('Idempotency-key') == 'source-A:' + event['event_id']


def test_close_during_inflight_delivery_keeps_database_until_worker_finishes(tmp_path, monkeypatch):
    entered = threading.Event()
    release = threading.Event()
    worker_errors = []
    monkeypatch.setattr(threading, 'excepthook', lambda args: worker_errors.append(args.exc_value))

    def blocked_ack(req, **_kwargs):
        entered.set()
        if not release.wait(10):
            raise TimeoutError('test did not release transport')
        event = json.loads(req.data)
        class Receipt:
            status = 200
            def __enter__(self): return self
            def __exit__(self, *_args): return False
            def read(self): return json.dumps({'code': 'SESSION_EVENT_ACCEPTED', 'data': {
                'event_id': event['event_id'], 'ingest_status': 'ACCEPTED'}}).encode()
        return Receipt()

    path = tmp_path / 'inflight-close.sqlite3'
    sink = SessionSink(replace(load_config(), otel_enabled=False), str(path), urlopen=blocked_ack)
    try:
        sink.emit('TURN_COMPLETED', SimpleNamespace(session_id='closing-source', inputs={}), 'turn', None)
        assert entered.wait(5), 'actual worker must enter transport before close'
        sink.close()  # bounded shutdown must not close SQLite under the live worker
    finally:
        release.set()
        sink._worker.join(timeout=5)
        sink.close()
    assert not sink._worker.is_alive()
    assert worker_errors == []
    with sqlite3.connect(path) as db:
        assert db.execute('SELECT status FROM outbox').fetchone()[0] == 'SENT'
