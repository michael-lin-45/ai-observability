"""Loopback-only adapter for the credit-card demo. Emit one session settlement per observed turn."""
import card_events as events
import card_graph
import turn_usage
import hashlib, json, re, secrets, sqlite3, threading, time, urllib.error, urllib.request, urllib.parse
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from stack import addr, base, private, system

collector='http://127.0.0.1:29608'
auth={'Authorization':'Bearer '+(private/'ingest').read_text().strip()}
http=urllib.request.build_opener(urllib.request.ProxyHandler({}))
producer='card-gateway'

RECOMMENDATIONS = {
    'local_coupon': ('local_deal', '本地优惠', 'coupons', ('coupon_name', 'shop_name', 'name')),
    'activity': ('marketing', '营销活动', 'activities', ('act_name', 'name')),
    'point_product': ('points_mall', '积分商城', 'point_products', ('name', 'spu_name')),
}


def result_domain(intent):
    if intent == 'LOCAL_DEAL':
        return 'local_deal'
    if intent.startswith('MARKETING_'):
        return 'marketing'
    if intent.startswith('POINTS_MALL_'):
        return 'points_mall'
    return None


_SECRET_OR_PII = re.compile(
    r'https?://\S+|(?:sk|ak)-[\w-]+|[\w.%-]+@[\w.-]+|\b(?:1[3-9]\d{9}|\d{6,})\b', re.I)


def safe_text(value, limit=180):
    if not isinstance(value, str):
        return None
    cleaned = _SECRET_OR_PII.sub('[已隐藏]', value.strip())
    return cleaned[:limit] if cleaned else None


def safe_num_text(value, limit=32):
    if type(value) in (int, float):
        text = str(value).strip()
    elif isinstance(value, str):
        text = value.strip()
    else:
        return None
    if re.fullmatch(r'[¥￥]?[0-9]{1,10}(?:\.[0-9]{1,2})?(?:\s*(?:折|元|km|m|公里|米|%|积分))?', text):
        return text[:limit]
    return None


def safe_card_names(row):
    names = []
    for key in ('applicable_cards', 'applicable_card_names', 'card_names', 'card_name', 'crd_nm'):
        raw = row.get(key)
        if isinstance(raw, list):
            for entry in raw:
                cleaned = safe_text(entry, 60)
                if cleaned and cleaned not in names:
                    names.append(cleaned)
        elif isinstance(raw, str):
            for part in re.split(r'[,，、;；/]', raw):
                cleaned = safe_text(part, 60)
                if cleaned and cleaned not in names:
                    names.append(cleaned)
    return names[:8]


def _opaque_card_id(domain, raw_key):
    digest = hashlib.sha256(f'{domain}:{raw_key}'.encode('utf-8')).hexdigest()[:16]
    return 'card-' + digest


def collect_recommendations(frame, tables):
    contract = RECOMMENDATIONS.get(frame.get('recommend_type'))
    if contract is None:
        return
    domain, title, field, fields = contract
    rows = frame.get(field, [])
    if not isinstance(rows, list):
        return
    items = tables.setdefault(domain, dict(title=title, items=[]))['items']
    for row in rows:
        if not isinstance(row, dict):
            continue
        name = next((row[k].strip() for k in fields
                     if isinstance(row.get(k), str) and row[k].strip()), '')
        if not name:
            continue
        item = dict(name=name[:120])
        detail_fields = {}
        if domain == 'local_deal':
            shop = safe_text(row.get('shop_name'), 100)
            if shop and shop != name:
                item['detail'] = shop
            if shop:
                detail_fields['shopName'] = shop
            for src, dst in (('brand_name', 'brandName'), ('category', 'category')):
                val = safe_text(row.get(src), 80)
                if val:
                    detail_fields[dst] = val
            for src, dst in (('face_price', 'facePrice'), ('current_price', 'currentPrice'),
                             ('discount', 'discount'), ('distance', 'distance')):
                val = safe_num_text(row.get(src))
                if val:
                    detail_fields[dst] = val
            item['cardType'] = 'LOCAL_DEAL'
            item['hasDetail'] = True
            item['_cardKey'] = str(row.get('coupon_id') or row.get('shop_name') or name)
        elif domain == 'marketing':
            for src, dst, lim in (('type_name', 'typeName', 60), ('summary', 'summary', 240),
                                  ('prize_name', 'prizeName', 100), ('tips', 'tips', 240)):
                val = safe_text(row.get(src), lim)
                if val:
                    detail_fields[dst] = val
            item['cardType'] = 'MARKETING_ACTIVITY'
            item['hasDetail'] = True
            item['_cardKey'] = str(row.get('act_id') or row.get('id') or name)
        elif domain == 'points_mall':
            price = point_value(row.get('point_price'))
            if price is not None:
                item['points'] = price
                detail_fields['pointPrice'] = price
            for src, dst, lim in (('brand_name', 'brandName', 60), ('category', 'category', 60),
                                  ('subtitle', 'subtitle', 160), ('summary', 'subtitle', 160),
                                  ('spec', 'spec', 80), ('stock_status', 'stockStatus', 40)):
                val = safe_text(row.get(src), lim)
                if val and dst not in detail_fields:
                    detail_fields[dst] = val
            raw_id = next((str(row[k]).strip() for k in ('sku_id', 'spu_id')
                           if row.get(k) not in (None, '')), '')
            item['cardType'] = 'POINTS_PRODUCT'
            item['hasDetail'] = True
            item['_cardKey'] = raw_id or name
        if detail_fields:
            item['detailFields'] = detail_fields
        items.append(item)


def attach_result_card_identities(group_list):
    """Assign opaque server-owned searchId/cardId/exposureId/position ONLY to qualified items."""
    registered = []
    search_id = None
    seen_cards = set()
    position = 0
    for group in group_list:
        for item in group.get('items', []):
            raw_key = item.pop('_cardKey', None)
            card_type = item.get('cardType')
            if (item.get('hasDetail') is not True
                    or card_type not in events.QUALIFIED_CARD_TYPES
                    or card_type in events.STATIC_CARD_TYPES):
                for forbidden in ('searchId', 'cardId', 'exposureId', 'position'):
                    item.pop(forbidden, None)
                item['hasDetail'] = False
                continue
            if search_id is None:
                search_id = 'srch-' + secrets.token_hex(8)
            card_id = _opaque_card_id(card_type, raw_key or item.get('name', ''))
            if card_id in seen_cards:
                card_id = f'{card_id}-{position}'
            seen_cards.add(card_id)
            exposure_id = 'exp-' + secrets.token_hex(8)
            item['searchId'] = search_id
            item['cardId'] = card_id
            item['exposureId'] = exposure_id
            item['position'] = position
            registered.append(dict(
                cardId=card_id,
                exposureId=exposure_id,
                cardType=card_type,
                position=position,
            ))
            position += 1
    return search_id, registered


def point_value(value):
    if type(value) in (int, float, str):
        text = str(value).strip()
        if re.fullmatch(r'[0-9]{1,12}(?:\.[0-9]{1,2})?', text):
            return text
    return None


def balance_group(frame):
    items = []
    rows = frame.get('points')
    if not isinstance(rows, list):
        return None
    for row in rows:
        if not isinstance(row, dict):
            continue
        points = point_value(row.get('point_balance'))
        if points is None:
            continue
        name = row.get('name')
        masked = row.get('masked_no')
        suffix = f' · 尾号 {masked}' if isinstance(masked, str) and re.fullmatch(r'[0-9]{4}', masked) else ''
        items.append(dict(name=(name[:80] if isinstance(name, str) and name else '信用卡') + suffix,
                          points=points, hasDetail=False))
    return dict(title='积分余额', items=items) if items else None

def post(url,payload,headers=None):
    req=urllib.request.Request(url,json.dumps(payload,ensure_ascii=False).encode(),
            headers={'Content-Type':'application/json',**(headers or {})})
    return http.open(req,timeout=8)

def attrs(values):
    return [{'key':k,'value':{'stringValue':str(v)}} for k,v in values.items() if v is not None]

def resource(kind,records):
    field={'Spans':'spans','Metrics':'metrics','Logs':'logRecords'}[kind]
    return {'resource'+kind:[{'resource':{'attributes':attrs({'service.name':producer,
        'deployment.environment.name':'demo','system_key':system})},
        'scope'+kind:[{'scope':{'name':'card.gateway'},field:records}]}]}

def connect():
    return sqlite3.connect(private/'delivery.db',timeout=5)

def initialize():
    with connect() as db:
        events.initialize(db)
        db.execute('create table if not exists turns (session text primary key, seq integer)')
        db.execute('create table if not exists pending (id integer primary key, trace text, kind text, payload text, attempts integer default 0)')

def queue(trace,session,event,signals):
    with connect() as db:
        db.execute('insert into turns values (?,1) on conflict(session) do update set seq=seq+1',(session,))
        event['sequence']=db.execute('select seq from turns where session=?',(session,)).fetchone()[0]
        for kind,body in [('sessions',event),*signals.items()]:
            db.execute('insert into pending(trace,kind,payload) values (?,?,?)',(trace,kind,json.dumps(body)))

def submit_graph(path, payload):
    with post(base+'/api/v1/'+path, payload, auth) as response:
        return json.load(response)


delivery_lock = threading.Lock()


def _deliver_row(i, trace, kind, payload, attempts):
    try:
        if kind == 'graph':
            card_graph.publish(json.loads(payload), system, submit_graph)
        else:
            path = {'sessions': 'sessions/events', 'business': 'business-events'}.get(kind)
            url = base + '/api/v1/' + path if path else collector + '/v1/' + kind
            with post(url, json.loads(payload), auth if path else {}) as r:
                receipt = json.load(r)
                if kind == 'business' and receipt.get('code') != 0:
                    raise ValueError('ingest rejected', receipt.get('code'))
                if kind == 'sessions' and receipt.get('data', {}).get('ingest_status') not in ('ACCEPTED', 'DUPLICATE'):
                    raise ValueError('session refused')
                if any(v not in (None, 0, '', '0') for v in receipt.get('partialSuccess', {}).values()):
                    raise ValueError('partial export')
        with connect() as db:
            db.execute('delete from pending where id=?', (i,))
        print(trace, kind, 'accepted', flush=True)
        return True
    except Exception as exc:
        print(trace, kind, type(exc).__name__, getattr(exc, 'code', ''), flush=True)
        # Counter deltas are not replay-safe after uncertain delivery.
        with connect() as db:
            db.execute('update pending set attempts=? where id=?',
                       (attempts + 1 if kind in ('sessions', 'business', 'graph') else 4, i))
        return False


def flush_pending_business(target_event_id, max_attempts=3):
    """Synchronously flush queued business events up to and including target_event_id (F05)."""
    def has_target():
        with connect() as db:
            rows = db.execute("select id,payload from pending where kind='business' order by id").fetchall()
        for row_id, raw in rows:
            try:
                if json.loads(raw).get('event_id') == target_event_id:
                    return row_id
            except Exception:
                continue
        return None

    for attempt in range(max_attempts):
        with delivery_lock:
            target_row_id = has_target()
            if target_row_id is None:
                return True
            with connect() as db:
                rows = db.execute(
                    "select id,trace,kind,payload,attempts from pending "
                    "where kind='business' and id<=? and attempts<4 order by id",
                    (target_row_id,),
                ).fetchall()
            if not rows:
                return False
            all_ok = True
            for row in rows:
                if not _deliver_row(*row):
                    all_ok = False
                    break
            if all_ok and has_target() is None:
                return True
        if attempt + 1 < max_attempts:
            time.sleep(0.1 * (attempt + 1))
    return has_target() is None


def forward_answer_feedback(session_id, message_id, rating, reason=None):
    """Forward validated answer feedback to platform POST /api/v1/public/answer-feedback."""
    payload = {'sessionId': session_id, 'messageId': message_id, 'rating': rating}
    if reason:
        payload['reason'] = reason
    url = base + '/api/v1/public/answer-feedback'
    delays = (0.0, 0.12, 0.3)
    last_status = 503
    last_body = {'code': 503, 'message': 'feedback service unavailable'}
    for delay in delays:
        if delay:
            time.sleep(delay)
        try:
            with post(url, payload) as r:
                body = json.loads(r.read().decode('utf-8'))
                if r.status == 200 and isinstance(body, dict) and body.get('code') == 0:
                    return 200, body
                last_status = r.status
                last_body = body if isinstance(body, dict) else {'code': r.status, 'message': 'feedback rejected'}
                if r.status not in (404, 503):
                    return last_status, last_body
        except urllib.error.HTTPError as err:
            raw = err.read()
            try:
                parsed = json.loads(raw.decode('utf-8'))
                last_body = parsed if isinstance(parsed, dict) else {'code': err.code, 'message': 'feedback rejected'}
            except Exception:
                last_body = {'code': err.code, 'message': 'feedback rejected'}
            last_status = err.code
            if err.code not in (404, 503):
                return last_status, last_body
        except Exception:
            last_status = 503
            last_body = {'code': 503, 'message': 'feedback service unavailable'}
    return last_status, last_body


def deliver():
    while True:
        with delivery_lock:
            with connect() as db:
                rows = db.execute('select id,trace,kind,payload,attempts from pending where attempts<4 order by id limit 16').fetchall()
            for row in rows:
                ok = _deliver_row(*row)
                if not ok and row[2] == 'business':
                    break  # preserve visit -> exposure -> question -> outcome -> presentation order
        time.sleep(.15 if not rows else .1)

active_lock=threading.Lock()
active=0

def counter(name, start, end, labels):
    pt=dict(asInt='1',startTimeUnixNano=str(start),timeUnixNano=str(end),attributes=attrs(labels))
    return dict(name=name,unit='1',sum=dict(dataPoints=[pt],aggregationTemporality=1,isMonotonic=True))

def activity(trace, delta):
    global active
    with active_lock:
        active+=delta
        now=time.time_ns()
        gauge=dict(name='ai.agent.run.concurrency',unit='1',gauge=dict(dataPoints=[
            dict(asInt=str(active),timeUnixNano=str(now),attributes=attrs({
                'ai.metric.id':'RUN-017','ai.metric.kind':'gauge','agent_id':producer}))]))
        with connect() as db:
            events.insert(db,trace,'metrics',resource('Metrics',[gauge]))

def sample_active():
    while True:
        time.sleep(5)
        if active: activity('active',0)

def extra_metrics(start,end,visible,receipt):
    out=[]
    if visible is not None:
        ms=(visible-start)/1_000_000
        bounds=[5,10,25,50,100,200,500,1000,2000,5000,10000,30000,60000]
        buckets=['0']*(len(bounds)+1)
        buckets[sum(ms>limit for limit in bounds)]='1'
        pt=dict(startTimeUnixNano=str(start),timeUnixNano=str(visible),count='1',sum=ms,
                explicitBounds=bounds,bucketCounts=buckets,min=ms,max=ms,
                attributes=attrs({'ai.metric.id':'RUN-003','ai.metric.kind':'timer',
                                  'agent_id':producer,'modality':'text'}))
        out.append(dict(name='ai.agent.turn.first.visible.content.duration',unit='ms',
                        histogram=dict(dataPoints=[pt],aggregationTemporality=1)))
    if receipt.get('card_retrieval') in ('HIT','EMPTY'):
        tags={'source_type':'business','business_type':'card_rights','modality':'text','channel':'mobile'}
        out.append(counter('ai.business.retrieval.total',start,end,tags))
        if receipt['card_retrieval']=='EMPTY':
            out.append(counter('ai.business.retrieval.empty.total',start,end,tags))
    return out

def summarize(text):
    return re.sub(r'https?://\S+|(?:sk|ak)-[\w-]+|[\w.%-]+@[\w.-]+|\d{5,}', '[已隐藏]',text,flags=re.I)[:480]

def observe(session,trace,span,start,end,question,answer,intent,ok,count,usage,visible,receipt,cancelled,domain=None):
    duration=(end-start)//1_000_000
    status='CANCELLED' if cancelled else 'COMPLETED' if ok else 'FAILED'
    if cancelled:
        visible=None
    summary='' if cancelled else summarize(answer)
    projection=dict(input_summary=summarize(question),output_summary=summary,intent=intent,
                    duration_ms=duration,channel='mobile',user_id_token=events.USER)
    if ok and not cancelled:
        if domain or intent == 'CARD_RIGHTS_QUERY':
            projection['agent_path']='L2:'+(domain or 'card_rights')
    split = receipt.get('_turn_usage', {})
    if 'total' in split:
        projection['tokens'] = split['total']
    event=dict(schema_version='1.0',producer=producer,event_id=trace,event_type='SESSION_CANCELLED' if cancelled else 'TURN_'+status,status=status,
               occurred_at=datetime.fromtimestamp(end/1e9,timezone.utc).isoformat(),session_id=session,
               turn_id=trace,trace_id=trace,safe_projection=projection)
    meta={'http.request.method':'POST','url.path':'/api/bank/chat','ai.span.kind':'HTTP',
          'session.id':session,'session_id':session,'turn.id':trace,'turn_id':trace,
          'intent':intent,'ai.intent':intent,'user_id':events.USER,'ai.agent.name':'card-gateway',
          'card.result':status,'business.result.count':count,'business_type':domain}
    if domain == 'card_rights':
        meta['card.benefit.count']=count
    meta.update(turn_usage.attributes(split))
    root=dict(traceId=trace,spanId=span,name='POST /api/bank/chat',kind=2,startTimeUnixNano=str(start),
              endTimeUnixNano=str(end),status={'code':1 if ok else 2},attributes=attrs(meta))
    log=dict(timeUnixNano=str(end),traceId=trace,spanId=span,severityText='INFO' if ok else 'ERROR',
             severityNumber=9 if ok else 17,attributes=attrs(meta),
             body={'stringValue':f'{intent} {status} | '+
                   (f'benefits={count}' if domain == 'card_rights' else f'results={count}')+
                   f' | elapsed_ms={duration}'})
    point=dict(asInt='1',startTimeUnixNano=str(start),timeUnixNano=str(end),
               attributes=attrs({'endpoint':'/api/bank/chat','agent_id':producer,'ai.metric.id':'REL-016',
                                 'business_type':domain}))
    metric=dict(name='ai.agent.http.request.count',unit='1',sum=dict(dataPoints=[point],aggregationTemporality=1,isMonotonic=True))
    outcome_attrs = attrs({'endpoint':'/api/bank/chat', 'agent_id':producer,
                           'outcome':'success' if ok else 'error', 'modality':'text', 'business_type':domain})
    outcome = dict(name='ai.request.outcome.total', unit='1',
                   sum=dict(dataPoints=[dict(point, attributes=outcome_attrs)], aggregationTemporality=1,
                            isMonotonic=True))
    bounds = [5,10,25,50,100,200,500,1000,2000,5000,10000,30000,60000]
    buckets = ['0'] * (len(bounds) + 1)
    buckets[sum(duration > bound for bound in bounds)] = '1'
    timing = dict(startTimeUnixNano=str(start), timeUnixNano=str(end), count='1', sum=duration,
                  explicitBounds=bounds, bucketCounts=buckets, min=duration, max=duration,
                  attributes=attrs({'ai.metric.id':'RUN-002', 'ai.metric.kind':'timer',
                                    'endpoint':'/api/bank/chat', 'agent_id':producer,
                                    'result':'completed' if ok else 'error', 'modality':'text', 'business_type':domain}))
    elapsed = dict(name='ai.agent.turn.server.duration', unit='ms',
                   histogram=dict(dataPoints=[timing], aggregationTemporality=1))
    queue(trace,session,event,{'traces':resource('Spans',[root]),'logs':resource('Logs',[log]),
                               'metrics':resource('Metrics',[metric,outcome,elapsed,*extra_metrics(start,end,visible,receipt)])})

def groups(frame):
    result=[]
    raw=frame.get('bfz_card_benefits') or {'信用卡权益':frame.get('card_benefits',[])}
    for title,items in raw.items():
        entries=[]
        for v in items:
            if not isinstance(v, dict) or not v.get('svc_tp_nm'):
                continue
            entry=dict(name=str(v['svc_tp_nm'])[:80],remaining=str(v.get('sel_avlbl_tms') or '')[:10])
            rmk3=safe_text(v.get('rmk3'), 300)
            card_names=safe_card_names(v)
            if rmk3 or card_names:
                detail_fields={}
                if rmk3:
                    detail_fields['rmk3']=rmk3
                if card_names:
                    detail_fields['applicableCards']=card_names
                entry['cardType']='CARD_RIGHTS'
                entry['hasDetail']=True
                entry['detailFields']=detail_fields
                entry['_cardKey']=str(v.get('svc_tp_cd') or v.get('svc_tp_nm'))
            else:
                entry['hasDetail']=False
            entries.append(entry)
        if entries:result.append(dict(title=title,items=entries))
    return result

class Handler(BaseHTTPRequestHandler):
    def log_message(self,*args): pass
    def do_GET(self):
        if self.path!='/api/bank/runtime-info':return self.send_error(404)
        self.send_response(200)
        self.send_header('Content-Type','application/json')
        self.end_headers()
        self.wfile.write(json.dumps(dict(system_key=system)).encode())

    def do_POST(self):
        parsed=urllib.parse.urlsplit(self.path)
        if parsed.path not in ('/api/bank/chat','/api/bank/track','/api/bank/suggestion-impressions','/api/bank/answer-feedback'):
            return self.send_error(404)
        if self.headers.get('Origin') not in (None,'http://127.0.0.1:29615'):return self.send_error(403)
        try:
            size=int(self.headers.get('Content-Length',0))
            if not 0<size<16384:return self.send_error(400)
            data=json.loads(self.rfile.read(size))
            if not isinstance(data,dict):return self.send_error(400)
            if parsed.path=='/api/bank/answer-feedback':
                session=data.get('sessionId')
                message_id=data.get('messageId')
                rating=data.get('rating')
                reason=data.get('reason')
                if (not events.valid(session) or not events.valid(message_id)
                        or rating not in ('satisfied','unsatisfied')
                        or (reason is not None and (not isinstance(reason,str) or len(reason)>512))):
                    return self.send_error(400)
                with connect() as db:
                    check=events.can_accept_feedback(db,session,message_id)
                if check!=200:
                    return self.send_error(check)
                if not flush_pending_business('ap-'+message_id):
                    self.send_response(503)
                    self.send_header('Content-Type','application/json')
                    self.end_headers()
                    self.wfile.write(json.dumps(dict(code=503,message='answer presentation pending')).encode())
                    return
                status,body=forward_answer_feedback(session,message_id,rating,reason.strip() if isinstance(reason,str) and reason.strip() else None)
                self.send_response(status)
                self.send_header('Content-Type','application/json')
                self.end_headers()
                self.wfile.write(json.dumps(body,ensure_ascii=False).encode())
                return
            if parsed.path!='/api/bank/chat':
                with connect() as db:
                    status=events.browser(db,system,parsed.path,data)
                self.send_response(status)
                self.end_headers()
                return
            session=urllib.parse.parse_qs(parsed.query).get('sessionId',[''])[0]
            question=data['message'].strip()
            if not events.valid(session) or not 0<len(question)<=300 or summarize(question)!=question:
                return self.send_error(400)
        except (KeyError,TypeError,ValueError,AttributeError):return self.send_error(400)
        trace,span=secrets.token_hex(16),secrets.token_hex(8)
        start=time.time_ns()
        with connect() as db:
            status=events.admit(db,system,session,data,trace,start)
            if status!=200:return self.send_error(status)
            now=time.time_ns()
            counters=[counter('ai.agent.question.total.count',start,now,
                        {'ai.metric.id':'USG-003','ai.metric.kind':'counter','agent_id':producer,'modality':'text'})]
            if events.handoff(question):
                counters.append(counter('ai.agent.handoff.user.initiated.count',start,now,
                                {'ai.metric.id':'BUS-001','ai.metric.kind':'counter','handoff_reason':'keyword'}))
            events.insert(db,trace,'metrics',resource('Metrics',counters))
        activity(trace,1)
        try:
            self.run_chat(session,trace,span,start,question)
        finally:
            activity(trace,-1)

    def run_chat(self,session,trace,span,start,question):
        self.send_response(200)
        self.send_header('Content-Type','text/event-stream;charset=utf-8')
        self.send_header('X-Trace-Id',trace)
        self.send_header('Cache-Control','no-store')
        self.end_headers()
        def send(event):
            self.wfile.write(('data: '+(json.dumps(event,ensure_ascii=False) if event!='[DONE]' else event)+'\n\n').encode())
            self.wfile.flush()
        receipt={}
        graphs=[]
        done=failed=False
        intent='UNKNOWN'
        answer=''
        benefits=[]
        recommendations={}
        balance=None
        usage=[]
        control=[]
        expected=False
        try:
            req=urllib.request.Request('http://127.0.0.1:29611/api/bank/chat/stream',
                json.dumps(dict(session_id=session,message=question,userId=events.USER)).encode(),
                headers={'Content-Type':'application/json','Accept':'text/event-stream','X-Card-Usage-Version':'1','traceparent':f'00-{trace}-{span}-01'})
            with http.open(req,timeout=165) as resp:
                expected=resp.headers.get('X-Card-Usage-Version')=='1'
                for line in resp:
                    if not line.startswith(b'data:'):continue
                    raw=line[5:].strip()
                    if raw==b'[DONE]':done=True;break
                    event=json.loads(raw)
                    kind=event.get('type')
                    if kind=='DONE':done=True;break
                    if kind=='message':answer+=str(event.get('content') or '')
                    elif kind=='info' and 'card_control_usage' in event:
                        control.append(event['card_control_usage'])
                    elif kind=='info' and type(event.get('card_llm_tokens')) is int and 0<=event['card_llm_tokens']<=2147483647:
                        # Legacy receipts without an explicit domain were emitted only by card rights.
                        usage.append((event.get('card_llm_domain', None if expected else 'card_rights'), event['card_llm_tokens']))
                    elif kind=='info' and 'card_graph' in event:
                        try:
                            validated, rejections = card_graph.validate_envelope_with_report(event['card_graph'])
                            if rejections:
                                print(trace, 'isolated graph children', len(rejections), flush=True)
                            graphs.append(validated)
                        except (ValueError,TypeError,KeyError,AttributeError):
                            graphs.append(None)
                            print(trace,'invalid graph receipt',flush=True)
                    elif kind=='info' and event.get('card_inference') in events.INFERENCE:
                        receipt={key:event.get(key) for key in ('card_result','card_inference','card_retrieval')}
                    elif kind=='query_result':
                        if event.get('query_type') == 'point_balance':
                            balance=balance_group(event)
                        elif event.get('query_type') in ('card_benefit', 'bfz_card_benefit'):
                            benefits.extend(groups(event))
                    elif kind=='recommend':collect_recommendations(event,recommendations)
                    elif kind in ('STEP_RESULT','COMPLETE'):
                        intent=event.get('intent') or intent
                        answer=answer or event.get('content') or ''
                    elif kind in ('error','ERROR'):failed=True
                    elif kind=='action' and event.get('action_type')=='BIND_CARD':
                        intent='CARD_RIGHTS_QUERY'
        except Exception as exc:
            print(trace,type(exc).__name__,flush=True)
            failed=True
        domain='card_rights' if intent == 'CARD_RIGHTS_QUERY' else result_domain(intent)
        if domain and domain != 'card_rights':
            group=balance if intent == 'POINTS_MALL_BALANCE' else recommendations.get(domain)
            benefits=[group] if group and group['items'] and done and not failed else []
        count=sum(len(g['items']) for g in benefits)
        receipt['_turn_usage']=turn_usage.reconcile(
            domain, usage, control, expected, done,
            failed_domains={'card_rights', *(r[0] for r in RECOMMENDATIONS.values())}
            if failed and intent == 'UNKNOWN' else ())
        result,reason=events.classify(done,failed,intent,receipt,answer,count)
        if done and not failed and domain and domain != 'card_rights':
            if count or (domain == 'marketing' and answer and intent in (
                    'MARKETING_RULE_GENERAL','MARKETING_RULE_SPECIFIC','MARKETING_PROGRESS')):
                result,reason='completed',None
            else:
                result,reason='fallback','UNABLE_TO_ANSWER'
        ok=result in ('completed','chitchat')
        if not ok:
            answer=answer if done and answer and not failed else ('本次查询未能完成，请稍后重试。' if domain != 'card_rights' else '本次未能查到信用卡权益，请稍后重试。')
        answer=answer or ('已查询到以下结果。' if domain != 'card_rights' else '已查询到以下权益。')
        visible=None
        disconnected=False
        search_id=None
        registered_cards=[]
        if ok and intent != 'POINTS_MALL_BALANCE':
            search_id,registered_cards=attach_result_card_identities(benefits)
        else:
            for g in benefits:
                for item in g.get('items',[]):
                    item.pop('_cardKey',None)
                    for forbidden in ('searchId','cardId','exposureId','position'):
                        item.pop(forbidden,None)
                    item['hasDetail']=False
        if ok:
            with connect() as db:
                events.register_answer(db,session,trace,intent=intent)
                if search_id and registered_cards:
                    events.register_result_cards(db,session,trace,search_id,registered_cards)
        try:
            complete_payload=dict(type='COMPLETE' if ok else 'ERROR',intent=intent,content=answer,
                                  benefitGroups=benefits,traceId=trace,turn_id=trace)
            if ok:
                complete_payload['answerId']=trace
            send(complete_payload)
            visible=time.time_ns()
            send('[DONE]')
        except (BrokenPipeError,ConnectionResetError,ConnectionAbortedError):
            disconnected=True
        end=time.time_ns()
        with connect() as db:
            cancelled=events.settle(db,system,session,trace,start,result,reason,receipt,disconnected,intent=intent)
        if done and len(graphs) == 1 and graphs[0]:
            try:
                checked, _ = card_graph.validate_envelope_with_report(graphs[0], expected_root=domain)
                with connect() as db:
                    events.insert(db,trace,'graph',checked)
            except (ValueError,TypeError,KeyError,AttributeError):
                print(trace,'graph root domain mismatch',flush=True)
        try:observe(session,trace,span,start,end,question,answer,intent,ok,count,usage,visible,receipt,cancelled,domain)
        except Exception as exc:print(trace,'recording failed',type(exc).__name__,flush=True)

if __name__=='__main__':
    initialize()
    threading.Thread(target=sample_active,daemon=True).start()
    threading.Thread(target=deliver,daemon=True).start()
    ThreadingHTTPServer((addr,29614),Handler).serve_forever()
