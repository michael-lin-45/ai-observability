"""Trusted, loopback-only credit-card event producer. No browser-supplied outcomes."""
from datetime import datetime, timezone
import json
import re
import time

USER = 'card_demo'
PRODUCER = 'card-gateway'
SAFE_ID = re.compile(r'[A-Za-z0-9_-]{1,80}')
INFERENCE = {'ENTERED', 'NOT_ENTERED', 'CONTEXT_LIMIT_FAILURE'}
STATIC_CARD_TYPES = {'POINTS_MALL_BALANCE', 'account', 'balance', 'spec'}
QUALIFIED_CARD_TYPES = {'LOCAL_DEAL', 'MARKETING_ACTIVITY', 'POINTS_PRODUCT', 'CARD_RIGHTS'}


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
                channel='mobile', agent=PRODUCER, event_type='mbank_' + name,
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
        create table if not exists card_answers (
          session text not null,
          answer_id text not null,
          turn_id text not null,
          client_turn_id text,
          server_status text,
          evaluable integer not null default 0,
          presented_ack integer not null default 0,
          presented_emitted integer not null default 0,
          intent text,
          created real not null,
          primary key (session, answer_id));
        create table if not exists card_result_cards (
          session text not null,
          turn_id text not null,
          search_id text not null,
          card_id text not null,
          exposure_id text not null,
          card_type text not null,
          position integer not null,
          impressed integer not null default 0,
          clicked integer not null default 0,
          created real not null,
          primary key (session, search_id, card_id, exposure_id));
        create index if not exists card_result_cards_turn on card_result_cards(session, turn_id);
    """)


def has_visit(db, session):
    return db.execute('select 1 from card_visits where session=? limit 1', (session,)).fetchone() is not None


def _emit_answer_presented_if_ready(db, system, session, answer_id):
    row = db.execute(
        'select turn_id, server_status, evaluable, presented_ack, presented_emitted, intent '
        'from card_answers where session=? and answer_id=?',
        (session, answer_id),
    ).fetchone()
    if not row:
        return False
    turn_id, server_status, evaluable, ack, emitted, intent = row
    if server_status != 'COMPLETED' or not evaluable or not ack or emitted:
        return False
    updated = db.execute(
        'update card_answers set presented_emitted=1 '
        'where session=? and answer_id=? and presented_emitted=0',
        (session, answer_id),
    ).rowcount
    if not updated:
        return False
    extra = {'intent': intent} if isinstance(intent, str) and intent.strip() else {}
    business(db, system, session, 'answer_presented', 'ap-' + answer_id, turn_id,
             answer_id=answer_id, answer_status='COMPLETED', presentation_version=1, **extra)
    return True


def register_answer(db, session, trace, client_turn_id=None, intent=None):
    """Register server-issued answer identity before SSE COMPLETE is sent (never sets COMPLETED)."""
    if not (valid(session) and valid(trace)):
        return False
    if not db.in_transaction:
        db.execute('begin immediate')
    if client_turn_id is None:
        req = db.execute('select client from card_requests where session=? and trace=?',
                         (session, trace)).fetchone()
        client_turn_id = req[0] if req else None
    db.execute(
        'insert into card_answers(session,answer_id,turn_id,client_turn_id,server_status,evaluable,intent,created) '
        'values (?,?,?,?,null,0,?,?) '
        'on conflict(session,answer_id) do update set '
        'intent=coalesce(excluded.intent, card_answers.intent), '
        'client_turn_id=coalesce(excluded.client_turn_id, card_answers.client_turn_id)',
        (session, trace, trace, client_turn_id, intent if intent else None, time.time()),
    )
    return True


def register_result_cards(db, session, trace, search_id, cards):
    """Register server-owned qualified search result cards bound to (session, turn_id=trace)."""
    if not (valid(session) and valid(trace) and valid(search_id)):
        return 0
    if not cards:
        return 0
    if not db.in_transaction:
        db.execute('begin immediate')
    now = time.time()
    count = 0
    for card in cards:
        card_id = card.get('cardId')
        exposure_id = card.get('exposureId')
        card_type = card.get('cardType')
        position = card.get('position')
        if (not valid(card_id) or not valid(exposure_id)
                or card_type not in QUALIFIED_CARD_TYPES
                or card_type in STATIC_CARD_TYPES
                or type(position) is not int or position < 0):
            continue
        inserted = db.execute(
            'insert or ignore into card_result_cards'
            '(session,turn_id,search_id,card_id,exposure_id,card_type,position,impressed,clicked,created) '
            'values (?,?,?,?,?,?,?,0,0,?)',
            (session, trace, search_id, card_id, exposure_id, card_type, position, now),
        ).rowcount
        count += inserted
    return count


def can_accept_feedback(db, session, answer_id):
    """Validate answer belongs to session and was completed, evaluable, and visibly presented.

    Returns HTTP status (200 ok, 403 wrong session, 404 unknown/unpresented, 409 non-evaluable).
    """
    if not (valid(session) and valid(answer_id)):
        return 400
    row = db.execute(
        'select server_status, evaluable, presented_ack, presented_emitted '
        'from card_answers where session=? and answer_id=?',
        (session, answer_id),
    ).fetchone()
    if not row:
        other = db.execute('select 1 from card_answers where answer_id=? limit 1', (answer_id,)).fetchone()
        return 403 if other else 404
    server_status, evaluable, ack, emitted = row
    if server_status != 'COMPLETED' or not evaluable:
        return 409
    if not ack or not emitted:
        return 404
    return 200


def _handle_answer_presented(db, system, session, data):
    answer_id = data.get('answerId') or data.get('messageId')
    if not valid(answer_id):
        return 400
    row = db.execute(
        'select server_status, evaluable, presented_ack, presented_emitted '
        'from card_answers where session=? and answer_id=?',
        (session, answer_id),
    ).fetchone()
    if not row:
        # Check if answer_id belongs to another session (tampering).
        other = db.execute('select 1 from card_answers where answer_id=? limit 1', (answer_id,)).fetchone()
        if other:
            return 403
        # Check if turn is admitted in card_requests for this session but not registered yet.
        req = db.execute('select client, result from card_requests where session=? and trace=?',
                         (session, answer_id)).fetchone()
        if not req:
            other_req = db.execute('select 1 from card_requests where trace=? limit 1', (answer_id,)).fetchone()
            return 403 if other_req else 404
        client_turn_id, req_result = req
        if req_result is not None and req_result not in ('completed', 'chitchat'):
            return 409
        db.execute(
            'insert into card_answers(session,answer_id,turn_id,client_turn_id,server_status,evaluable,presented_ack,created) '
            'values (?,?,?,?,null,0,1,?)',
            (session, answer_id, answer_id, client_turn_id, time.time()),
        )
        return 202
    server_status, evaluable, ack, emitted = row
    if emitted:
        return 204
    if server_status is None:
        # Render-before-settlement (F04): record pending visible-ack; DO NOT elevate status!
        if not ack:
            db.execute('update card_answers set presented_ack=1 where session=? and answer_id=?',
                       (session, answer_id))
        return 202
    if server_status != 'COMPLETED' or not evaluable:
        # Browser can NEVER promote a failed/cancelled/fallback/unverified turn to COMPLETED.
        return 409
    db.execute('update card_answers set presented_ack=1 where session=? and answer_id=?',
               (session, answer_id))
    _emit_answer_presented_if_ready(db, system, session, answer_id)
    return 204


def _handle_result_card_event(db, system, session, kind, data):
    turn_id = data.get('turnId')
    search_id = data.get('searchId')
    card_id = data.get('cardId')
    exposure_id = data.get('exposureId')
    card_type = data.get('cardType')
    if not (valid(turn_id) and valid(search_id) and valid(card_id)
            and valid(exposure_id) and isinstance(card_type, str)):
        return 400
    if card_type in STATIC_CARD_TYPES or card_type not in QUALIFIED_CARD_TYPES:
        return 403
    row = db.execute(
        'select turn_id, card_type, position, impressed, clicked '
        'from card_result_cards where session=? and search_id=? and card_id=? and exposure_id=?',
        (session, search_id, card_id, exposure_id),
    ).fetchone()
    if not row:
        return 403
    reg_turn, reg_type, reg_pos, impressed, clicked = row
    if reg_turn != turn_id or reg_type != card_type:
        return 403
    if kind == 'mbank_result_card_impression':
        position = data.get('position')
        if type(position) is not int or position < 0:
            return 400
        if position != reg_pos:
            return 403
        if impressed:
            return 204
        if db.execute(
            'update card_result_cards set impressed=1 '
            'where session=? and search_id=? and card_id=? and exposure_id=? and impressed=0',
            (session, search_id, card_id, exposure_id),
        ).rowcount:
            business(db, system, session, 'result_card_impression', 'rc-imp-' + exposure_id,
                     reg_turn, search_id=search_id, card_id=card_id, exposure_id=exposure_id,
                     card_type=reg_type, position=reg_pos, page='chat')
        return 204
    # mbank_result_card_click
    action_type = data.get('actionType')
    if action_type != 'open':
        return 400
    if not impressed:
        # Strict impression-before-click: reject orphan clicks.
        return 409
    if clicked:
        return 204
    if db.execute(
        'update card_result_cards set clicked=1 '
        'where session=? and search_id=? and card_id=? and exposure_id=? and clicked=0',
        (session, search_id, card_id, exposure_id),
    ).rowcount:
        business(db, system, session, 'result_card_click', 'rc-clk-' + exposure_id,
                 reg_turn, search_id=search_id, card_id=card_id, exposure_id=exposure_id,
                 card_type=reg_type, action_type='open', page='chat')
    return 204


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
    if kind == 'mbank_answer_presented':
        return _handle_answer_presented(db, system, session, data)
    if kind in ('mbank_result_card_impression', 'mbank_result_card_click'):
        return _handle_result_card_event(db, system, session, kind, data)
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


def settle(db, system, session, trace, start, result, reason, receipt, disconnected, intent=None):
    db.execute('begin immediate')
    if not db.execute('update card_requests set result=?,reason=? where trace=? and result is null',
                      (result, reason, trace)).rowcount:
        return
    cancelled = disconnected or db.execute('select painted from card_requests where trace=?',
                                            (trace,)).fetchone() == ('cancelled',)
    technical = 'CANCELLED' if cancelled else 'FAILURE' if result in ('fallback','error') else 'SUCCESS'
    inference = receipt.get('card_inference')
    status = 'CANCELLED' if cancelled else ('COMPLETED' if result in ('completed', 'chitchat') else 'FAILED')
    # Evaluable depends on server-settled COMPLETED status, NOT card_inference (only card_rights emits card_inference).
    evaluable = 1 if status == 'COMPLETED' else 0
    if valid(session) and valid(trace):
        req = db.execute('select client from card_requests where session=? and trace=?',
                         (session, trace)).fetchone()
        client_turn_id = req[0] if req else None
        db.execute(
            'insert into card_answers(session,answer_id,turn_id,client_turn_id,server_status,evaluable,intent,created) '
            'values (?,?,?,?,?,?,?,?) '
            'on conflict(session,answer_id) do update set '
            'server_status=excluded.server_status, '
            'evaluable=excluded.evaluable, '
            'intent=coalesce(excluded.intent, card_answers.intent), '
            'client_turn_id=coalesce(excluded.client_turn_id, card_answers.client_turn_id)',
            (session, trace, trace, client_turn_id, status, evaluable, intent if intent else None, time.time()),
        )
    if evaluable:
        _emit_answer_presented_if_ready(db, system, session, trace)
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
