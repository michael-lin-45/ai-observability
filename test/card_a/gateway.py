"""Loopback-only adapter for the credit-card demo. Emit one session settlement per observed turn."""
import json, re, secrets, sqlite3, threading, time, urllib.request, urllib.parse
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from stack import addr, base, private, system

collector='http://127.0.0.1:29608'
auth={'Authorization':'Bearer '+(private/'ingest').read_text().strip()}
http=urllib.request.build_opener(urllib.request.ProxyHandler({}))
producer='card-gateway'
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
        db.execute('create table if not exists turns (session text primary key, seq integer)')
        db.execute('create table if not exists pending (id integer primary key, trace text, kind text, payload text, attempts integer default 0)')

def queue(trace,session,event,signals):
    with connect() as db:
        db.execute('insert into turns values (?,1) on conflict(session) do update set seq=seq+1',(session,))
        event['sequence']=db.execute('select seq from turns where session=?',(session,)).fetchone()[0]
        for kind,body in [('sessions',event),*signals.items()]:
            db.execute('insert into pending(trace,kind,payload) values (?,?,?)',(trace,kind,json.dumps(body)))

def deliver():
    while True:
        with connect() as db:
            rows=db.execute('select id,trace,kind,payload,attempts from pending where attempts<4 order by id limit 16').fetchall()
        for i,trace,kind,payload,attempts in rows:
            try:
                url=base+'/api/v1/sessions/events' if kind=='sessions' else collector+'/v1/'+kind
                with post(url,json.loads(payload),auth if kind=='sessions' else {}) as r:
                    receipt=json.load(r)
                    if kind=='sessions' and ('QUARANTINED' in str(receipt) or 'REJECTED' in str(receipt)):
                        raise ValueError('session refused')
                    if any(v not in (None, 0, '', '0') for v in receipt.get('partialSuccess',{}).values()): raise ValueError('partial export')
                with connect() as db:db.execute('delete from pending where id=?',(i,))
                print(trace,kind,'accepted',flush=True)
            except Exception as exc:
                print(trace,kind,type(exc).__name__,getattr(exc,'code',''),flush=True)
                # Counter deltas are not replay-safe after uncertain delivery.
                with connect() as db: db.execute('update pending set attempts=? where id=?',(attempts+1 if kind=='sessions' else 4,i))
        time.sleep(.6 if not rows else 1)

def summarize(text):
    return re.sub(r'https?://\S+|(?:sk|ak)-[\w-]+|[\w.%-]+@[\w.-]+|\d{5,}', '[已隐藏]',text,flags=re.I)[:480]

def observe(session,trace,span,start,end,question,answer,intent,ok,count,usage):
    duration=(end-start)//1_000_000
    status='COMPLETED' if ok else 'FAILED'
    summary=summarize(answer)
    projection=dict(input_summary=summarize(question),output_summary=summary,intent=intent,
                    duration_ms=duration,channel='mobile',user_id_token='card_demo')
    if ok:
        projection['agent_path']='L2:card_rights'
        if len(usage)==1: projection['tokens']=usage[0]
    event=dict(schema_version='1.0',producer=producer,event_id=trace,event_type='TURN_'+status,status=status,
               occurred_at=datetime.fromtimestamp(end/1e9,timezone.utc).isoformat(),session_id=session,
               turn_id=trace,trace_id=trace,safe_projection=projection)
    meta={'http.request.method':'POST','url.path':'/api/bank/chat','ai.span.kind':'HTTP',
          'session.id':session,'session_id':session,'turn.id':trace,'turn_id':trace,
          'intent':intent,'ai.intent':intent,'user_id':'card_demo','ai.agent.name':'card-gateway',
          'card.result':status,'card.benefit.count':count}
    root=dict(traceId=trace,spanId=span,name='POST /api/bank/chat',kind=2,startTimeUnixNano=str(start),
              endTimeUnixNano=str(end),status={'code':1 if ok else 2},attributes=attrs(meta))
    log=dict(timeUnixNano=str(end),traceId=trace,spanId=span,severityText='INFO' if ok else 'ERROR',
             severityNumber=9 if ok else 17,attributes=attrs(meta),
             body={'stringValue':f'{intent} {status} | benefits={count} | elapsed_ms={duration}'})
    point=dict(asInt='1',startTimeUnixNano=str(start),timeUnixNano=str(end),
               attributes=attrs({'endpoint':'/api/bank/chat','agent_id':producer,'ai.metric.id':'REL-016'}))
    metric=dict(name='ai.agent.http.request.count',unit='1',sum=dict(dataPoints=[point],aggregationTemporality=1,isMonotonic=True))
    outcome_attrs = attrs({'endpoint':'/api/bank/chat', 'agent_id':producer,
                           'outcome':'success' if ok else 'error', 'modality':'text'})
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
                                    'result':'completed' if ok else 'error', 'modality':'text'}))
    elapsed = dict(name='ai.agent.turn.server.duration', unit='ms',
                   histogram=dict(dataPoints=[timing], aggregationTemporality=1))
    queue(trace,session,event,{'traces':resource('Spans',[root]),'logs':resource('Logs',[log]),
                               'metrics':resource('Metrics',[metric,outcome,elapsed])})

def groups(frame):
    result=[]
    raw=frame.get('bfz_card_benefits') or {'信用卡权益':frame.get('card_benefits',[])}
    for title,items in raw.items():
        entries=[dict(name=str(v['svc_tp_nm'])[:80],remaining=str(v.get('sel_avlbl_tms') or '')[:10])
                 for v in items if v.get('svc_tp_nm')]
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
        if parsed.path!='/api/bank/chat':return self.send_error(404)
        if self.headers.get('Origin') not in (None,'http://127.0.0.1:29615'):return self.send_error(403)
        session=urllib.parse.parse_qs(parsed.query).get('sessionId',[''])[0]
        size=int(self.headers.get('Content-Length',0))
        if not re.fullmatch('[a-zA-Z0-9_-]{1,80}',session) or not 0<size<16384:return self.send_error(400)
        try:
            question=json.loads(self.rfile.read(size))['message'].strip()
            if not 0<len(question)<=300 or summarize(question)!=question:return self.send_error(400)
        except (KeyError,TypeError,ValueError,AttributeError):return self.send_error(400)
        self.send_response(200)
        self.send_header('Content-Type','text/event-stream;charset=utf-8')
        self.send_header('Cache-Control','no-store')
        self.end_headers()
        def send(event):
            self.wfile.write(('data: '+(json.dumps(event,ensure_ascii=False) if event!='[DONE]' else event)+'\n\n').encode())
            self.wfile.flush()
        trace,span=secrets.token_hex(16),secrets.token_hex(8)
        start=time.time_ns()
        done=failed=False
        intent='UNKNOWN'
        answer=''
        benefits=[]
        usage=[]
        try:
            req=urllib.request.Request('http://127.0.0.1:29611/api/bank/chat/stream',
                json.dumps(dict(session_id=session,message=question,userId='card_demo')).encode(),
                headers={'Content-Type':'application/json','Accept':'text/event-stream','traceparent':f'00-{trace}-{span}-01'})
            with http.open(req,timeout=165) as resp:
                for line in resp:
                    if not line.startswith(b'data:'):continue
                    raw=line[5:].strip()
                    if raw==b'[DONE]':done=True;break
                    event=json.loads(raw)
                    kind=event.get('type')
                    if kind=='DONE':done=True;break
                    if kind=='message':answer+=str(event.get('content') or '')
                    elif kind=='info' and type(event.get('card_llm_tokens')) is int and 0<=event['card_llm_tokens']<=2147483647:
                        usage.append(event['card_llm_tokens'])
                    elif kind=='query_result':benefits.extend(groups(event))
                    elif kind in ('STEP_RESULT','COMPLETE'):
                        intent=event.get('intent') or intent
                        answer=answer or event.get('content') or ''
                    elif kind in ('error','ERROR'):failed=True
                    elif kind=='action' and event.get('action_type')=='BIND_CARD':
                        intent='CARD_RIGHTS_QUERY'
        except Exception as exc:
            print(trace,type(exc).__name__,flush=True)
            failed=True
        count=sum(len(g['items']) for g in benefits)
        ok=bool(done and not failed and count and intent=='CARD_RIGHTS_QUERY')
        if not ok:
            answer=answer if done and answer and not failed else '本次未能查到信用卡权益，请稍后重试。'
        answer=answer or '已查询到以下权益。'
        try:observe(session,trace,span,start,time.time_ns(),question,answer,intent,ok,count,usage)
        except Exception as exc:print(trace,'recording failed',type(exc).__name__,flush=True)
        send(dict(type='COMPLETE' if ok else 'ERROR',intent=intent,content=answer,benefitGroups=benefits,traceId=trace))
        send('[DONE]')

if __name__=='__main__':
    initialize()
    threading.Thread(target=deliver,daemon=True).start()
    ThreadingHTTPServer((addr,29614),Handler).serve_forever()
