"""Trusted, loopback-only credit-card event producer. No browser-supplied outcomes."""
from datetime import datetime, timezone
import json
import re
import time

USER = 'card_demo'
PRODUCER = 'card-gateway'
SAFE_ID = re.compile(r'[A-Za-z0-9_-]{1,80}')
INFERENCE = {'ENTERED', 'NOT_ENTERED', 'CONTEXT_LIMIT_FAILURE'}


def valid(value):
    return isinstance(value, str) and SAFE_ID.fullmatch(value) is not None


def handoff(text):
    # Same Chinese intent as the bank demo. Count at most once per accepted message.
    target = r'(?:转(?:接)?(?:到|给)?人工(?:客服|服务)?|转(?:接)?客服|人工(?:客服|服务)?(?!智能))'
    filtered = re.sub(r'(?:不要|不用|不必|无需|不需要|不想|别|取消|如何|怎么|不)(?:再|现在|帮我|给我|才能|可以)*' + target
                      + '|' + target + r'(?:先)?(?:不需要|不用了?|不要了)', '', text)
    return bool(re.search(target, filtered))


def insert(db, key, kind, payload):
    db.execute('insert into pending(trace,kind,payload) values (?,?,?)',
               (key, kind, json.dumps(payload, ensure_ascii=False)))


def business(db, system, session, name, event_id, trace=None, **fields):
    body = dict(system_key=system, producer=PRODUCER, session_id=session, user_id=USER,
                channel='mobile', agent='card_rights_query', event_type='mbank_' + name,
                event_id=event_id, **fields)
    if trace:
        body.update(turn_id=trace, trace_id=trace)
    insert(db, trace or event_id, 'business', body)


def initialize(db):
    db.executescript("""
        create table if not exists card_visits (
          event text primary key, session text not null, created real not null);
        create index if not exists card_session on card_visits(session);
        create table if not exists card_prompts (
          exposure text primary key, session text, suggestion text, created real);
        create table if not exists card_requests (
          session text, client text, trace text unique, admitted real, result text,
          reason text, painted text, primary key(session,client));
    """)


def has_visit(db, session):
    return db.execute('select 1 from card_visits where session=? limit 1', (session,)).fetchone() is not None


def browser(db, system, route, data):
    session = data.get('sessionId')
    if not valid(session):
        return 400
    db.execute('begin immediate')
    if route == '/api/bank/suggestion-impressions':
        sid, exposure = data.get('suggestionId'), data.get('exposureId')
        if not (valid(sid) and valid(exposure) and has_visit(db, session)):
            return 400
        if db.execute('insert or ignore into card_prompts values (?,?,?,?)',
                      (exposure, session, sid, time.time())).rowcount:
            business(db, system, session, 'suggestion_impression', 'imp-' + exposure,
                     page='chat', exposure_id=exposure, suggestion_id=sid)
        return 204
    kind = data.get('eventType')
    if kind == 'mbank_page_view' and data.get('page') == 'chat' and valid(data.get('eventId')):
        key = data['eventId']
        if db.execute('insert or ignore into card_visits values (?,?,?)', (key, session, time.time())).rowcount:
            business(db, system, session, 'page_view', 'visit-' + key, page='chat')
        return 204
    if kind != 'mbank_turn_client_timing':
        return 403
    client, ms, result = data.get('turnId'), data.get('durationMs'), data.get('result')
    if not valid(client) or type(ms) is not int or not 0 <= ms <= 3600000 or result not in ('completed','error','cancelled'):
        return 400
    row = db.execute('select trace,result,reason,painted from card_requests where session=? and client=?',
                     (session, client)).fetchone()
    if not row:
        return 409
    trace, terminal, reason, prior = row
    if prior:
        return 204 if prior == result else 409
    if result != 'cancelled' and not terminal:
        return 409
    db.execute('update card_requests set painted=? where trace=?', (result, trace))
    business(db, system, session, 'turn_client_timing', 'time-' + trace, trace, duration_ms=ms,
             result=result, endpoint='/api/bank/chat')
    # Receipt can confirm display, but cannot promote failure to success or supply a reason.
    if result == 'cancelled':
        latest = db.execute('select trace from card_requests where session=? order by rowid desc limit 1',
                            (session,)).fetchone()
        if latest == (trace,):
            business(db, system, session, 'session_interrupted', 'stop-' + trace, trace, result='cancelled')
    elif result == 'completed' or terminal in ('error', 'fallback'):
        business(db, system, session, 'turn_outcome', 'answer-' + trace, trace, result=terminal,
                 outcome_reason=reason)
    return 204


def admit(db, system, session, data, trace, start):
    client = data.get('turnId') or trace
    if not valid(client):
        return 400
    db.execute('begin immediate')
    if not db.execute('insert or ignore into card_requests(session,client,trace,admitted) values (?,?,?,?)',
                      (session, client, trace, start / 1e9)).rowcount:
        return 409
    if has_visit(db, session):
        attribution = {}
        sid, exposure = data.get('suggestionId'), data.get('exposureId')
        if valid(sid) and valid(exposure) and db.execute(
                'select 1 from card_prompts where session=? and suggestion=? and exposure=? and created>=?',
                (session, sid, exposure, time.time()-300)).fetchone():
            attribution.update(suggestion_id=sid, exposure_id=exposure)
        business(db, system, session, 'question_submit', 'ask-' + trace, trace, **attribution)
    return 200


def classify(done, failed, intent, receipt, answer, count):
    if not done or failed:
        return 'error', 'UPSTREAM_ERROR'
    if receipt.get('card_result') in ('DEPENDENCY_UNAVAILABLE','UNABLE_TO_ANSWER'):
        return 'fallback', receipt['card_result']
    if intent in ('CHAT','CHITCHAT') and answer:
        return 'chitchat', None
    if intent == 'CARD_RIGHTS_QUERY' and (count or (answer and receipt.get('card_result') in ('ANSWER','UNBOUND'))):
        return 'completed', None
    return 'fallback', 'OUT_OF_SCOPE' if intent not in ('UNKNOWN','CARD_RIGHTS_QUERY') else 'UNABLE_TO_ANSWER'


def settle(db, system, session, trace, start, result, reason, receipt, disconnected):
    db.execute('begin immediate')
    if not db.execute('update card_requests set result=?,reason=? where trace=? and result is null',
                      (result, reason, trace)).rowcount:
        return
    cancelled = disconnected or db.execute('select painted from card_requests where trace=?',
                                            (trace,)).fetchone() == ('cancelled',)
    technical = 'CANCELLED' if cancelled else 'FAILURE' if result in ('fallback','error') else 'SUCCESS'
    inference = receipt.get('card_inference')
    # Never assert NOT_ENTERED just because a response was lost.
    if inference not in INFERENCE:
        print(trace, 'technical settlement missing inference receipt', flush=True)
        return cancelled
    if inference == 'CONTEXT_LIMIT_FAILURE' and technical != 'FAILURE':
        inference = 'ENTERED'
    business(db, system, session, 'turn_outcome', 'settled-' + trace, trace,
             result='cancelled' if cancelled else result, outcome_reason=reason,
             admitted_at=datetime.fromtimestamp(start / 1e9, timezone.utc).isoformat(),
             technical_outcome=technical, inference_status=inference)
    return cancelled
