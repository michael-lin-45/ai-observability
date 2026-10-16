import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { test, expect } from './legacy.auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';
import { reconcileSpringEvents } from './fixtures/spring-native-reconciliation.mjs';
import {
  hasCompleteNativeRagMetricEvidence,
  traceBelongsToNativeSession,
} from './fixtures/spring-native-evidence.mjs';

const mobile=process.env.SPRING_NATIVE_MOBILE_URL;
const agent=process.env.SPRING_NATIVE_AGENT_URL;
const sqlitePath=process.env.SPRING_NATIVE_SQLITE_PATH;
const python=process.env.JIUWEN_NATIVE_PYTHON;
const h2Jar=process.env.JIUWEN_NATIVE_H2_JAR;
const jdbcUrl=process.env.SPRING_DATASOURCE_URL;
for(const value of [mobile,agent]){
 const url=new URL(value);
 if(url.hostname!=='127.0.0.1'||!['18880','18882'].includes(url.port))throw Error('Explicit owned native origins required');
}
for(const [name,value] of Object.entries({SPRING_NATIVE_SQLITE_PATH:sqlitePath,JIUWEN_NATIVE_PYTHON:python,
 JIUWEN_NATIVE_H2_JAR:h2Jar,SPRING_DATASOURCE_URL:jdbcUrl})){
 if(!value)throw Error(`${name} is required for source-to-platform event reconciliation`);
}
if(!path.isAbsolute(sqlitePath))throw Error('SPRING_NATIVE_SQLITE_PATH must be an absolute owned tmp/test path');
if(!jdbcUrl.startsWith('jdbc:h2:file:'))throw Error('Spring event reconciliation requires an owned file-backed H2 database');
const h2Base=jdbcUrl.slice('jdbc:h2:file:'.length).split(';',1)[0].replaceAll('\\','/');
const h2Absolute=path.resolve(h2Base);
const ownedTemp=path.resolve('tmp/test');
const h2Relative=path.relative(ownedTemp,h2Absolute);
if(h2Relative==='..'||h2Relative.startsWith(`..${path.sep}`)||path.isAbsolute(h2Relative))
 throw Error('Spring H2 database must be under the owned tmp/test tree');
const flatten=(nodes,out=[])=>{for(const node of nodes||[]){out.push(node);flatten(node.children,out);}return out;};
const sqlLiteral=(value)=>`'${String(value).replaceAll("'","''")}'`;
function readSourceOutbox(sessionId,producer){
 const script=path.resolve('test/observability/fixtures/spring_native_reconciliation.py');
 const output=execFileSync(python,[script,'--sqlite-path',sqlitePath,'--session-id',sessionId,'--producer',producer],
  {encoding:'utf8',timeout:10000,maxBuffer:1024*1024});
 return JSON.parse(output);
}
function readPlatformRows(table,columns,systemKey,producer,sessionId){
 if(!['session_event_inbox','session_fact_events'].includes(table))throw new Error('Unexpected platform event table');
 const sql=`SELECT ${columns} FROM ${table} WHERE system_key=${sqlLiteral(systemKey)} `
  +`AND producer=${sqlLiteral(producer)} AND session_id=${sqlLiteral(sessionId)} ORDER BY sequence_no`;
 const output=execFileSync('java',['-cp',h2Jar,'org.h2.tools.Shell','-url',jdbcUrl,'-user','sa','-sql',sql,'-list'],
  {encoding:'utf8',timeout:10000,maxBuffer:1024*1024});
 expect(output,'H2 query errors must not look like an empty event set').not.toMatch(/^Error:/m);
 return parseH2List(output);
}
let native;
test.describe.serial('Original Spring mobile UI to real native business and unified platform',()=>{
 test('real product interpretation emits RAG retrieve/rerank and governed metrics without mocked chat',async({browser,request},info)=>{
  test.setTimeout(180000);
  const context=await browser.newContext({storageState:{cookies:[],origins:[]},viewport:{width:430,height:932}});
  const page=await context.newPage();
  const started=Date.now();
  try {
   await page.goto(mobile,{waitUntil:'domcontentloaded'});
   const phone=page.locator('[data-phone]');
   await expect(phone).toBeVisible();
   const response=page.waitForResponse(r=>new URL(r.url()).pathname==='/api/bank/chat'&&r.request().method()==='POST',{timeout:120000});
   await phone.locator('textarea').fill('解读一下朝朝盈这款产品');
   await phone.getByRole('button',{name:'发送',exact:true}).click();
   const chat=await response;
   expect(chat.status()).toBe(200);
   const raw=await chat.text();
   expect(raw).toContain('WEALTH_INTERPRET');
   const sessionId=new URL(chat.url()).searchParams.get('sessionId');
   expect(sessionId).toBeTruthy();
   const events=raw.split('\n').filter(line=>line.startsWith('data:')).map(line=>line.slice(5).trim()).filter(line=>line&&line!=='[DONE]').map(line=>JSON.parse(line));
   expect(events.some(e=>e.type==='COMPLETE'||e.status==='COMPLETED')).toBe(true);
   native={systemKey:'mbank-demo',producer:'mobile-ai-bank-agent',sessionId,started,chatHttp:chat.status(),events:events.length};
   fs.writeFileSync(info.outputPath('native-source.json'),JSON.stringify(native,null,2));
   let detail;
   await expect.poll(async()=>{
    const list=await (await request.get('/api/v1/traces?size=100&systemKey=mbank-demo')).json();
    for(const row of list.data?.content||[]){
     if(!traceBelongsToNativeSession(row,native))continue;
     if(!/Wealth|WEALTH/.test(String(row.intent)+' '+String(row.agentChain)))continue;
     const d=(await (await request.get('/api/v1/traces/'+row.traceId+'?systemKey=mbank-demo')).json()).data;
     if(d?.sessionId!==native.sessionId||d?.systemKey!==native.systemKey)continue;
     const operations=flatten(d?.spanTree).map(s=>s.operationName);
     if(operations.includes('RAG:retrieve')&&operations.includes('RAG:rerank')){detail=d;return true;}
    }
    return false;
   },{timeout:60000,intervals:[1000,2000,5000]}).toBe(true);
   native.traceId=detail.traceId;
   expect(detail.sessionId).toBe(native.sessionId);
   const graphDefinition=typeof detail.graphDefinition==='string'
    ? JSON.parse(detail.graphDefinition)
    : detail.graphDefinition;
   expect(graphDefinition?.nodes?.length,'stored graph.definition nodes').toBeGreaterThan(0);
   expect(graphDefinition?.edges?.length,'stored graph.definition edges').toBeGreaterThan(0);
   const allSpans=flatten(detail.spanTree);
   const graphRunIds=new Set(allSpans.filter(s=>s.spanKind==='GRAPH_RUN'&&s.graphRunId).map(s=>s.graphRunId));
   const graphExecutions=allSpans
    .filter(s=>s.spanKind==='GRAPH_NODE'&&graphRunIds.has(s.graphRunId)&&s.nodeId)
    .map(s=>({graphRunId:s.graphRunId,nodeId:s.nodeId,outcome:s.outcome}));
   expect(graphExecutions.length,'explicit GRAPH_NODE execution facts').toBeGreaterThan(0);
   native.graph={graphId:graphDefinition.graphId,definitionNodeCount:graphDefinition.nodes.length,
    definitionEdgeCount:graphDefinition.edges.length,executions:graphExecutions};
   let metrics;
   let metricStatus;
   let metricMeta;
   await expect.poll(async()=>{
    const result=await request.post('/api/v1/metrics/query/batch',{data:{metricIds:['RUN-006','RUN-007','QLT-011'],from:new Date(started).toISOString(),to:new Date(Date.now()+360000).toISOString(),step:'5m',systemKey:'mbank-demo'}});
    metricStatus=result.status();
    const response=metricStatus===200?await result.json():null;
    metrics=response?.data||null;
    metricMeta=response?.meta||null;
    fs.writeFileSync(info.outputPath('native-metrics.json'),JSON.stringify({source:native,http:metricStatus,meta:metricMeta,metrics},null,2));
    return metricStatus===200&&metricMeta?.applied_systems?.includes(native.systemKey)
     &&hasCompleteNativeRagMetricEvidence(metrics,started);
   },{timeout:30000,intervals:[1000,2000,5000]}).toBe(true);
   expect(hasCompleteNativeRagMetricEvidence(metrics,started),'fresh SQL-backed RAG facts after this native request').toBe(true);
   expect(metricMeta?.applied_systems).toContain(native.systemKey);
   fs.writeFileSync(info.outputPath('native-rag.json'),JSON.stringify({source:native,operations:flatten(detail.spanTree).map(s=>s.operationName),metrics},null,2));
   await page.screenshot({path:info.outputPath('original-mobile-rag.png'),fullPage:true});
  }finally{await context.close();}
 });

 test('same real native session reaches Replay through authenticated source outbox',async({request},info)=>{
  test.setTimeout(50000);
  expect(native?.sessionId).toBeTruthy();
  let result;
  await expect.poll(async()=>{
   result=await request.get('/api/v1/sessions/'+encodeURIComponent(native.sessionId)+'?systemKey=mbank-demo&producer=mobile-ai-bank-agent');
   return result.status();
  },{timeout:30000,intervals:[1000,2000,5000]}).toBe(200);
  const body=await result.json();
  expect(body.data.sessionId).toBe(native.sessionId);
  expect(body.data.systemKey).toBe(native.systemKey);
  expect(body.data.producer).toBe(native.producer);
  const turns=body.data.turns||[];
  expect(turns.some(turn=>turn.traceId===native.traceId),'Replay turn references the same native Trace').toBe(true);
  const sourceRows=readSourceOutbox(native.sessionId,native.producer);
  const inboxRows=readPlatformRows('session_event_inbox',
   'event_id,producer,session_id,sequence_no,status,system_key',native.systemKey,native.producer,native.sessionId);
  const factRows=readPlatformRows('session_fact_events',
   'event_id,producer,session_id,sequence_no,event_type,status,system_key,trace_id',
   native.systemKey,native.producer,native.sessionId);
  const reconciliation=reconcileSpringEvents({expectedSystemKey:native.systemKey,expectedProducer:native.producer,
   expectedSessionId:native.sessionId,expectedTraceId:native.traceId,sourceRows,inboxRows,factRows});
  expect(reconciliation.eventCount).toBe(1);
  fs.writeFileSync(info.outputPath('native-replay.json'),JSON.stringify({sessionId:native.sessionId,http:result.status(),systemKey:body.data.systemKey,
   producer:body.data.producer,turns:turns.map(turn=>({turnId:turn.turnId,traceId:turn.traceId,sequence:turn.sequence}))},null,2));
  fs.writeFileSync(info.outputPath('native-event-reconciliation.json'),JSON.stringify(reconciliation,null,2));
 });
});
