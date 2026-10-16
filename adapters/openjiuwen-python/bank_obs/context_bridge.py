"""Opt-in physical-request/context callbacks -> reliable facts, never sampled-span reconstruction.

cv1 versions identify request message content, not upstream trajectory-v2 window ids.
Callbacks persist only bounded references; raw messages are hashed in memory and discarded.
"""
from __future__ import annotations

import base64
import hashlib
import json
import threading
import weakref
from types import SimpleNamespace
from contextvars import ContextVar

from .session_sink import _session_id


class ContextFactBridge:
    _lock = threading.RLock()
    _installed = False
    _owners: dict[str, dict[tuple[int, int], tuple]] = {}
    _model_owner = ContextVar('bank_obs_physical_model_owner', default=None)
    _MODEL_REJECTED = object()

    def __init__(self, sink):
        self.sink = sink
        self._chain_lock = threading.RLock()
        self._agent_chains = {}
        self._active_chains = {}
        with self._lock:
            if not type(self)._installed:
                from openjiuwen.core.runner.callback import lazy_callback_framework as framework
                from openjiuwen.core.runner.callback.events import LLMCallEvents, ContextEvents
                framework.register_sync(LLMCallEvents.LLM_INPUT, type(self)._on_model_input,
                                        namespace='bank_obs.context', priority=-100)
                framework.register_sync(ContextEvents.CONTEXT_COMPRESSION_STATE, type(self)._on_compression,
                                        namespace='bank_obs.context', priority=-100)
                type(self)._installed = True

    def enter(self, ctx, turn_id, span):
        sid = _session_id(ctx)
        with self._lock:
            chain = {}
            agent = getattr(ctx, 'agent', None)
            if agent is not None:
                try:
                    # Exact live SDK instance, not its display name. Weak ownership cannot
                    # retain retired agents or let a reused Python object id inherit a chain.
                    agent_key = id(agent)
                    entry = self._agent_chains.get(agent_key)
                    if entry is None or entry[0]() is not agent:
                        bridge_ref = weakref.ref(self)
                        def forget(reference, key=agent_key):
                            bridge = bridge_ref()
                            if bridge is not None:
                                with bridge._lock:
                                    current = bridge._agent_chains.get(key)
                                    if current is not None and current[0] is reference:
                                        bridge._agent_chains.pop(key, None)
                        entry = (weakref.ref(agent, forget), {})
                        self._agent_chains[agent_key] = entry
                    chain = entry[1].setdefault(sid, {})
                except TypeError:
                    # Unsupported/non-weak-referenceable owners only retain this invoke's
                    # chain. No session-global or cross-process previous-event fallback.
                    pass
            self._active_chains[id(ctx)] = chain
            self._owners.setdefault(sid, {})[(id(self), id(ctx))] = (self, ctx, turn_id, span)

    def leave(self, ctx):
        sid = _session_id(ctx)
        with self._lock:
            owners = self._owners.get(sid, {})
            owners.pop((id(self), id(ctx)), None)
            self._active_chains.pop(id(ctx), None)
            if not owners:
                self._owners.pop(sid, None)

    def close(self):
        with self._lock:
            for sid, owners in list(self._owners.items()):
                for key, owner in list(owners.items()):
                    if owner[0] is self:
                        owners.pop(key, None)
                if not owners:
                    self._owners.pop(sid, None)
            self._active_chains.clear()
            self._agent_chains.clear()

    def record_tool(self, tool_ctx):
        owner = self._owner({'session_id': _session_id(tool_ctx)})
        if owner is None:
            return
        bridge, origin, turn, span = owner
        from .masking import mask_text
        inputs = getattr(tool_ctx, 'inputs', None)
        name = getattr(inputs, 'tool_name', '')
        if not isinstance(name, str) or not name or len(name) > 64 or mask_text(name) != name:
            bridge.sink.count_skip('trajectory_tool_name_invalid')
            return
        # This is an observed SDK hook marker, not a copy of a trajectory-v2 payload or a terminal outcome.
        ctx = SimpleNamespace(session_id=_session_id(origin), safe_projection={},
                              payload_ref='hook:after_tool_call:' + name)
        bridge.sink.emit('TRAJECTORY_RECORDED', ctx, turn, span)

    def bind_model(self, model_ctx):
        sid = _session_id(model_ctx)
        with self._lock:
            candidates = list(self._owners.get(sid, {}).items())
            agent = getattr(model_ctx, 'agent', None)
            if agent is not None:
                # Harness bridges model hooks to its owned inner ReActAgent, whereas
                # invoke hooks carry the outer DeepAgent. Match actual object identity,
                # never agent names, span order, or a globally sole active operation.
                candidates = [(key, owner) for key, owner in candidates
                              if getattr(owner[1], 'agent', None) is agent
                              or getattr(getattr(owner[1], 'agent', None), '_react_agent', None) is agent]
            if len(candidates) == 1:
                self._model_owner.set((sid, candidates[0][0]))
            else:
                self._model_owner.set(self._MODEL_REJECTED)
                self.sink.count_skip('context_model_owner_unresolved')

    def clear_model(self):
        # A stream may finalize in a different task: rebind, do not reset a foreign ContextVar token.
        self._model_owner.set(None)

    @classmethod
    def _owner(cls, kwargs):
        sid = kwargs.get('session_id')
        bound = cls._model_owner.get()
        if bound is cls._MODEL_REJECTED:
            return None
        if bound is not None:
            with cls._lock:
                owner = cls._owners.get(bound[0], {}).get(bound[1])
            # An explicit stale/foreign binding must not borrow ambient or supplied SID.
            if owner is None or (isinstance(sid, str) and sid.strip() and sid.strip() != bound[0]):
                return None
            return owner
        if not isinstance(sid, str) or not sid.strip():
            # SDK execution context, not a trace/span search or a global sole-owner guess.
            from openjiuwen.extensions.observability.span_context import get_current_session_id
            sid = get_current_session_id()
        if not isinstance(sid, str) or not sid.strip():
            return None
        with cls._lock:
            owners = list(cls._owners.get(sid.strip(), {}).values())
            if len(owners) == 1:
                return owners[0]
            for bridge, *_ in owners:
                bridge.sink.count_skip('context_owner_ambiguous')
        return None

    @classmethod
    async def _on_model_input(cls, *args, **kwargs):
        owner = cls._owner(kwargs)
        messages = kwargs.get('messages')
        if owner is None or not isinstance(messages, (list, tuple)) or not messages:
            return
        bridge, ctx, turn, span = owner
        try:
            digest = hashlib.sha256()
            length = 0
            # No default=str fallback: unsupported message objects are not silently reinterpreted.
            for fragment in json.JSONEncoder(sort_keys=True, ensure_ascii=False, allow_nan=False).iterencode(messages):
                encoded = fragment.encode('utf-8')
                length += len(encoded)
                if length > 1_048_576:
                    bridge.sink.count_skip('context_snapshot_budget')
                    return
                digest.update(encoded)
            version = 'cv1_' + base64.urlsafe_b64encode(digest.digest()).decode('ascii').rstrip('=')
            bridge._emit('CONTEXT_COMMITTED', ctx, turn, span, version)
        except Exception:
            bridge.sink.count_skip('context_snapshot_unsupported')

    @classmethod
    async def _on_compression(cls, *args, **kwargs):
        owner = cls._owner(kwargs)
        state = kwargs.get('state')
        if owner is None or getattr(state, 'status', None) != 'completed':
            return
        bridge, ctx, turn, span = owner
        operation = getattr(state, 'operation_id', None)
        try:
            bridge._emit('CONTEXT_COMPACTED', ctx, turn, span, None, operation)
        except Exception:
            bridge.sink.count_skip('context_outbox_write_error')

    def _emit(self, kind, origin, turn, span, version, operation=None):
        # Transport references are not copied from arbitrary headers/path/query/body.
        from .masking import mask_text
        import re
        safe_operation = (operation if isinstance(operation, str) and len(operation) <= 128
                          and re.fullmatch(r'[A-Za-z0-9_.:-]+', operation)
                          and mask_text(operation) == operation else None)
        # One owner-scoped read/append critical section. Only a successful durable
        # SessionSink.emit advances the cursor; telemetry and ACKs never own this chain.
        with self._chain_lock:
            chain = self._active_chains.get(id(origin))
            if chain is None:
                self.sink.count_skip('context_owner_retired')
                return
            previous = chain.get('last_event')
            if kind == 'CONTEXT_COMPACTED':
                if not previous:
                    self.sink.count_skip('context_compaction_without_commit')
                    return
                version = previous['safe_projection']['context_version']
            projection = {'context_version': version}
            if previous:
                projection['caused_by_event_id'] = previous['event_id']
            ctx = SimpleNamespace(session_id=_session_id(origin), safe_projection=projection, payload_ref=safe_operation)
            body = self.sink.emit(kind, ctx, turn, span)
            chain['last_event'] = body
