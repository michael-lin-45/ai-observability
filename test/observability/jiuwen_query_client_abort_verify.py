"""Read-only D93 cold/source/wire/class qualification; never supplies a business response."""
from pathlib import Path
import argparse,json,hashlib,io,math,sqlite3,sys,os,zipfile
import jiuwen_candidate_build as b
from jiuwen_shadow_first_create import argfile

def main():
 p=argparse.ArgumentParser(description=__doc__);p.add_argument('--config-folder',type=Path,required=True);p.add_argument('--round',required=True);p.add_argument('--evidence',type=Path,required=True);a=p.parse_args();P=a.config_folder;R=P/a.round;out=a.evidence;out.mkdir();read=lambda q:json.loads(Path(q).read_bytes());inputs=read(P/'inputs.json');receipt=read(R/'receipt.json');guard=read(P/('command-'+a.round)/'receipt.json');assert guard['result']['actual_exit']==0 and guard['sourceStable'] and not guard['result']['ownedStillRunning'];assert receipt['error'] is None and not any(receipt['portsAfter'].values());assert read(R/'case-summary.json')['complete']
 for role,item in inputs['artifacts'].items():assert b.sha(Path(item['path']))==item['sha256']
 buildReceipt=read(Path('E:/jd92-1109/cold-reader-build/receipt.json'));assert buildReceipt['result']['actual_exit']==0 and b.sha(Path(buildReceipt['source']))==buildReceipt['sourceSha256'] and b.complete_tree_manifest(Path('E:/jd92-1109/cold-reader-build/classes'))==buildReceipt['classes']
 for path,digest in buildReceipt['libraries'].items():assert b.sha(Path(path))==digest
 for name in inputs['frozenFiles']:assert b.sha(P/name)==b.sha(P/('command-'+a.round)/'config-at-launch'/name)
 assert b.sha(P/'inputs.json')==b.sha(P/('command-'+a.round)/'config-at-launch/inputs.json')
 with zipfile.ZipFile(inputs['backend']) as backend:assert b.sha(R/'h2.jar')==hashlib.sha256(backend.read('BOOT-INF/lib/h2-2.3.232.jar')).hexdigest()
 database=R/'observability.mv.db';before=b.sha(database);java=Path('C:/Program Files/Eclipse Adoptium/jdk-17.0.19.10-hotspot/bin/java.exe');jars=sorted(Path('E:/Jiuwen-d87-transfer-query-1109/fixture-build/deps').glob('*.jar'));cmdfile=out/'cold-java.args';argfile(cmdfile,['-Xmx128m','-XX:ActiveProcessorCount=2','-Dfile.encoding=UTF-8','-cp',';'.join(map(str,[Path('E:/jd92-1109/cold-reader-build/classes'),R/'h2.jar',*jars])),'QueryAdmissionColdRows','jdbc:h2:file:'+str(R/'observability').replace(chr(92),'/')+';MODE=MySQL;DATABASE_TO_LOWER=TRUE;ACCESS_MODE_DATA=r;IFEXISTS=TRUE;DB_CLOSE_ON_EXIT=FALSE',str(out/'cold-rows.json')]);temp=out/'temp';temp.mkdir();cold=b.owned_command([str(java),'@'+str(cmdfile)],out,b.build_environment(dict(os.environ),java,temp),out/'cold.log');assert cold['actual_exit']==0 and before==b.sha(database)
 db=read(out/'cold-rows.json');cases=read(R/'case-summary.json')['cases'];negative=[];positive=cases;assert [x['case'] for x in cases]==['reset-during-working','healthy-gateway']
 reset=read(R/'client-reset.json');beforeReset=read(R/'before-reset.json')['source'];afterReset=read(R/'after-reset-task.json');assert reset['option']['structureBytes']==4 and reset['option']['l_onoff']==1 and reset['option']['l_linger']==0 and reset['explicitCancelTaskCalls']==0
 assert beforeReset['binding']==afterReset['binding'] and beforeReset['task']['id']==afterReset['task']['id']==reset['originalTask'];assert beforeReset['task']['status']['state'].lower() in ['working','task_state_working'] and afterReset['task']['status']['state'].lower() in ['completed','task_state_completed']
 afterAbort=read(R/'phases/reset-settled/metrics.json');assert afterAbort['requests']==afterAbort['rootBirths']==1 and afterAbort['queryCount']==0 and afterAbort['querySumMs']==0
 abortApi=read(R/'phases/reset-settled/api.json');assert abortApi['RUN-002']['status']=='NO_DATA' and not abortApi['RUN-002']['points']
 for item in negative:
  name=item['case'];proof=read(R/(name+'-source-proof.json'));assert proof['before']==proof['after'] and not proof['events'] and proof['noReplayedInput'];assert all(not v for v in proof['before'].values());m=read(R/'phases'/name/'metrics.json');assert all(m[k]==0 for k in ['requests','rootBirths','handoffs','queryCount','modelCalls']);sid=item['session'];assert not [e for e in db['session_fact_events'] if e['session_id']==sid] and not [e for e in db['session_turns'] if e['session_id']==sid]
 final=read(R/'phases/healthy-gateway/metrics.json');assert final['requests']==final['rootBirths']==2 and final['queryCount']==1 and final['handoffs']==0 and final['modelCalls']>0
 for mid,key in [('REL-016','requests'),('AGT-001','rootBirths')]:assert sum(float(x['metric_value']) for x in db['metric_fact'] if x['metric_id']==mid)==final[key]
 facts=[x for x in db['metric_fact'] if x['metric_id']=='RUN-002'];assert facts and sum(float(x['sample_count']) for x in facts)==1 and math.isclose(sum(float(x['sample_sum']) for x in facts),final['querySumMs'],rel_tol=1e-12,abs_tol=1e-6)
 bounds=[5,10,25,50,100,200,500,1000,2000,5000,10000,30000,60000]
 for x in facts:
  assert x['source']=='otlp' and x['system_key']=='mobile-bank-jiuwen-java' and x['instrument_type']=='TIMER' and x['temporality']=='DELTA';assert json.loads(x['explicit_bounds_json'])==bounds;assert sum(json.loads(x['bucket_counts_json']))==float(x['sample_count']);assert set(json.loads(x['tags_json']))=={'agent_id','endpoint','result'}
 api=receipt['metricQuery']['data'] if 'data' in receipt['metricQuery'] else receipt['metricQuery']
 for mid in ['AGT-002','REL-005']:assert api[mid]['status']=='NO_DATA' and not api[mid]['points']
 assert sum(p['count'] for p in api['RUN-002']['points'])==1 and math.isclose(sum(p['sum'] for p in api['RUN-002']['points']),final['querySumMs'],rel_tol=1e-12,abs_tol=1e-6)
 # Parse original AOF, binding positions follow the actual seven-field record, not historic labels.
 def parse(f):
  kind=f.read(1)
  if not kind:return None
  line=f.readline();assert line.endswith(b'\r\n');size=int(line[:-2])
  if kind==b'*':return [parse(f) for _ in range(size)]
  assert kind==b'$';raw=f.read(size);assert f.read(2)==b'\r\n';return raw
 entries=[];tasks=[];ordinal=0
 for path in sorted((R/'redis').rglob('*.incr.aof')):
  with path.open('rb') as f:
   while True:
    c=parse(f)
    if c is None:break
    ordinal+=1
    if len(c)>2 and c[0].upper() in [b'HSET',b'HMSET'] and c[1].startswith(b'a2a:terminal-delivery:v1:'):
     for i in range(2,len(c),2):
      if c[i].startswith(b'entry:'):
       value=json.loads(c[i+1]);binding=json.loads(value['binding'])
       if binding[0]=='mobile-bank-jiuwen-java' and binding[1]=='intent-bank-router':entries.append(dict(ordinal=ordinal,key=c[1].decode(),field=c[i].decode(),binding=binding,record=value,rawSha256=hashlib.sha256(c[i+1]).hexdigest()))
    if len(c)>2 and c[1].startswith(b'a2a:task:'):
     for raw in c[2:]:
      if not raw.startswith(b'{'):continue
      value=json.loads(raw);value=value.get('task',value)
      if isinstance(value,dict) and value.get('id') and isinstance(value.get('status'),dict):tasks.append(dict(ordinal=ordinal,key=c[1].decode(),task=value,rawSha256=hashlib.sha256(raw).hexdigest()))
 births={}
 for e in entries:
  if int(e['record']['generation'])==1:births.setdefault(tuple(e['binding'][:3]),e)
 priorAof=[t for t in tasks if t['rawSha256']==beforeReset['taskSha256'] and t['key']=='a2a:task:'+reset['originalTask']];finalAof=[t for t in tasks if t['rawSha256']==afterReset['taskSha256'] and t['key']=='a2a:task:'+reset['originalTask']];assert priorAof and finalAof and max(t['ordinal'] for t in priorAof)<max(t['ordinal'] for t in finalAof)
 for observed in [beforeReset,afterReset]:assert any(e['key']==observed['journalKey'] and e['field']==observed['journalField'] and e['rawSha256']==observed['journalRecordSha256'] and e['binding']==observed['binding'] for e in entries)
 assert len(births)==2;profile=read(R/'durable-profile.json');events=read(R/'outbox-originals.json');proofs=[]
 for item in positive:
  sid=item['session'];event,=[x['event'] for x in events if x['event']['session_id']==sid and x['status']=='SENT'];fact,=[x for x in db['session_fact_events'] if x['session_id']==sid];turn,=[x for x in db['session_turns'] if x['session_id']==sid];assert event['event_id']==fact['event_id'] and event['turn_id']==fact['turn_id']==turn['turn_id'];assert event['safe_projection']==json.loads(fact['safe_projection_json']);birth,=[x for x in births.values() if x['binding'][4]==sid];binding=birth['binding'];assert binding[3]==sid and binding[5]==event['turn_id'] and binding[6]==profile['owner']==event['producer'];writes=[t for t in tasks if t['task']['id']==binding[2]];working=[t for t in writes if t['task']['status']['state'].lower() in ['working','task_state_working']];assert working and writes[-1]['task']['status']['state'].lower() in ['completed','task_state_completed'];proofs.append(dict(case=item['case'],session=sid,task=binding[2],contextId=binding[3],inputId=binding[5],sourceOwner=binding[6],eventId=event['event_id'],traceId=event['trace_id'],journalBirth=birth,firstDurableWorking=working[0],finalTask=writes[-1]))
 for item in negative:assert not [e for e in entries if item['session'] in e['binding']] and not [t for t in tasks if t['task'].get('contextId')==item['session']]
 loaded=[]
 for role,names in [('intent',['com.openjiuwen.core.foundation.llm.Model','com.bankdemo.jiuwen.result.meter.QueryTurnMetricBinding','com.openjiuwen.service.app.controller.query.QueryTurnObservation$Completion','com.openjiuwen.service.app.controller.query.QueryTurnObservation$RequestClock','com.openjiuwen.service.app.controller.a2a.TerminalDeliveryPipeline$RootTaskStart','com.openjiuwen.service.app.controller.query.QueryMvcController']),('balance',['com.openjiuwen.core.foundation.llm.Model','com.bankdemo.jiuwen.result.meter.GenAiModelMeter'])]:
  item=inputs['artifacts'][role];jar=Path(item['path']);text=(R/role/'class-load.log').read_text('utf-8');
  with zipfile.ZipFile(jar) as z:
   for name in names:
    lines=[l for l in text.splitlines() if '] '+name+' source:' in l];assert len(lines)==1 and jar.name in lines[0],(role,name);line=lines[0];entry='BOOT-INF/lib/'+line.split('!BOOT-INF/lib/',1)[1].split('!/',1)[0];raw=z.read(entry);assert hashlib.sha256(raw).hexdigest()==item['embedded'][entry];cls=zipfile.ZipFile(io.BytesIO(raw)).read(name.replace('.','/')+'.class');loaded.append(dict(role=role,className=name,actualLoadLine=line,outerSha256=item['sha256'],entry=entry,innerSha256=hashlib.sha256(raw).hexdigest(),classSha256=hashlib.sha256(cls).hexdigest()))
 toolProofs=[]
 for item in positive:
  sid=item['session'];spans=[s for s in db['spans'] if json.loads(s['attributes'] or '{}').get('session.id')==sid];tools=[dict(tool=json.loads(s['attributes'])['gen_ai.tool.name'],service=s['service_name'],traceId=s['trace_id'],spanId=s['span_id']) for s in spans if json.loads(s['attributes'] or '{}').get('gen_ai.tool.name')];assert len([t for t in tools if t['tool']=='query_balance' and t['service']=='balance-agent'])==1
  assert not any(t['tool']=='execute_transfer' for t in tools);event,=[e['event'] for e in events if e['event']['session_id']==sid];assert event['trace_id'] in {s['trace_id'] for s in spans};logs=[l for l in db['logs'] if l['trace_id']==event['trace_id']];assert logs;toolProofs.append(dict(case=item['case'],session=sid,eventTraceId=event['trace_id'],tools=tools,spanCount=len(spans),sameTraceLogCount=len(logs)))
 assert read(R/'funds-key-scan.json')['keys']==[]
 report=dict(complete=True,scope='D93 direct original Root/query abort after durable WORKING and independent healthy gateway control; no browser/UI, wholeRoot B or funds signoff',resetProof=dict(session=reset['session'],task=reset['originalTask'],workingSha256=beforeReset['taskSha256'],finalSha256=afterReset['taskSha256'],socket=reset['option'],explicitCancelTaskCalls=0,rawQuerySamples=0),positiveProofs=proofs,toolTraceLogProofs=toolProofs,metrics=dict(queryCount=1,querySumMs=final['querySumMs'],requests=2,rootBirths=2,handoffs=0,modelCalls=final['modelCalls'],perQuestionMetricTraceIdentity='NOT_PROVEN; low-cardinality aggregate only'),actualLoadedClasses=loaded,databaseSha256BeforeAfter=before,coldRead=cold,ratios='NO_DATA',historicalHelperCorrection='D86 analyze-root-start-v2 labels binding[3] as sourceOwner; actual record has contextId at3 and sourceOwner at6. Original helper/results retained; that label is not reused as owner proof. Current proof independently uses field6.',formalNetChange=0)
 b.write(out/'verification.json',report);print(json.dumps(dict(complete=True,queryCount=1,sumMs=final['querySumMs'],rootBirths=2,requests=2,modelCalls=final['modelCalls'],loaded=len(loaded))))
if __name__=='__main__':main()
