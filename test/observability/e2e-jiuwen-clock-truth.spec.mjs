import fs from 'node:fs';
import { randomBytes } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';
import { postMachineMetrics } from './fixtures/machine_metric_ingest.mjs';

const attr=(key,value)=>({key,value:{stringValue:value}});
const nano=ms=>String(BigInt(ms)*1000000n);
const flatten=nodes=>(nodes||[]).flatMap(n=>[n,...flatten(n.children)]);
function stored(trace) {
  expect(trace).toMatch(/^[a-f0-9]{32}$/);
  const epoch=column=>`CAST(EXTRACT(EPOCH FROM PARSEDATETIME(FORMATDATETIME(${column}, 'yyyy-MM-dd HH:mm:ss.SSS'), 'yyyy-MM-dd HH:mm:ss.SSS', 'en', 'Asia/Shanghai')) * 1000 AS BIGINT)`;
  const output=execFileSync('java',['-cp',process.env.JIUWEN_NATIVE_H2_JAR,'org.h2.tools.Shell',
    '-url',process.env.SPRING_DATASOURCE_URL,'-user','sa','-sql',
    `SELECT span_id,parent_span_id,duration_ms,clock_skew_reason,${epoch('start_time')} AS start_ms,${epoch('end_time')} AS end_ms FROM spans WHERE trace_id='${trace}' ORDER BY span_id`,'-list'],{encoding:'utf8'});
  expect(output).not.toMatch(/^Error:/m);return parseH2List(output,{requireEventId:false});
}
async function ingest(spans) {
  expect(process.env.OBS_E2E_INGEST_TOKEN).toBeTruthy();
  let response;
  try {response=await fetch(new URL('/v1/traces',process.env.OBS_T0_BACKEND_URL),{method:'POST',
    headers:{Authorization:`Bearer ${process.env.OBS_E2E_INGEST_TOKEN}`,'Content-Type':'application/json'},
    body:JSON.stringify({resourceSpans:[{resource:{attributes:[attr('service.name','native-jiuwen-e2e')]},scopeSpans:[{spans}]}]}),signal:AbortSignal.timeout(20000)});}
  catch {throw new Error('Clock contract intake transport failed; credentials omitted');}
  expect(response.status).toBe(200);expect((await response.json()).data.parsed).toBe(spans.length);
}

for(const shape of ['negative','outside-parent'])test(`OJ-TRACE-04 ${shape}: raw time and parent survive SQL/API/real UI; E2E is unavailable, never repaired zero`,async({page,request})=>{
  test.setTimeout(90000);
  const traceId=randomBytes(16).toString('hex'),root=randomBytes(8).toString('hex'),child=randomBytes(8).toString('hex'),at=Date.now()-5000;
  const build=(spanId,start,end,parentSpanId)=>({traceId,spanId,name:'clock-truth-'+shape,kind:1,status:{code:1},
    startTimeUnixNano:nano(start),endTimeUnixNano:nano(end),...(parentSpanId?{parentSpanId}:{}),attributes:[attr('gen_ai.span.type','agent')]});
  const raw=shape==='negative'?[build(root,at+1000,at)]:[build(root,at,at+1000),build(child,at+500,at+2000,root)];
  await ingest(raw);const sql=stored(traceId);expect(sql).toHaveLength(raw.length);
  for(const s of raw){const row=sql.find(r=>r.span_id===s.spanId);
    expect(Number(row.start_ms)).toBe(Number(BigInt(s.startTimeUnixNano)/1000000n));
    expect(Number(row.end_ms)).toBe(Number(BigInt(s.endTimeUnixNano)/1000000n));
    expect(Number(row.duration_ms)).toBe(Number(row.end_ms)-Number(row.start_ms));
    if(s.parentSpanId)expect(row.parent_span_id).toBe(s.parentSpanId);
  }
  const response=await request.get('/api/v1/traces/'+traceId);expect(response.status()).toBe(200);
  const data=(await response.json()).data;
  expect(data).toMatchObject({durationMs:null,totalDurationMs:null,durationStatus:'UNAVAILABLE',durationReason:'CLOCK_SKEW'});
  const nodes=flatten(data.spanTree);expect(nodes).toHaveLength(raw.length);
  const selected=shape==='negative'?root:child,want=shape==='negative'?-1000:1500;
  expect(nodes.find(n=>n.spanId===selected).durationMs).toBe(want);
  expect(nodes.find(n=>n.spanId===selected).clockSkewReason).toContain(shape==='negative'?'CLOCK_SKEW_NEGATIVE_DURATION':'CLOCK_SKEW_OUT_OF_ORDER');
  const listResponse=await request.get('/api/v1/traces',{params:{traceId,systemKey:'native-jiuwen'}});
  expect(listResponse.status()).toBe(200);const list=(await listResponse.json()).data;
  expect(list.content).toHaveLength(1);expect(list.content[0]).toMatchObject({durationMs:null,durationStatus:'UNAVAILABLE',durationReason:'CLOCK_SKEW'});
  await page.goto(absoluteAppUrl('/trace?traceId='+traceId+'&systemKey=native-jiuwen'),{waitUntil:'domcontentloaded'});
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(traceId,{timeout:30000});
  await expect(page.getByTestId('tvd-stat-total')).toContainText('不可用');
  await page.locator(`.tvd-row[data-id="${selected}"] .tvd-structure-cell`).click();
  await expect(page.getByTestId('tvd-clock-skew')).toContainText('时钟疑似偏移');
  const displayed=shape==='negative'?'-1000ms':'1.50s'; // actual duration formatter, independent literals
  await expect(page.getByTestId('tvd-dmeta')).toContainText(displayed);
  await page.screenshot({path:test.info().outputPath('clock-'+shape+'-waterfall.png'),fullPage:true});
  await page.getByTestId('tvd-tabgraph').click();
  await expect(page.locator(`g.g-node[data-nodeid="${selected}"]`)).toContainText(displayed);
  await expect(page.getByTestId('tvd-business-graph-status')).toContainText('WAITING_SOURCE');
  if(shape==='outside-parent')await expect(page.locator(`path.g-edge[data-from="${root}"][data-to="${child}"]`)).toHaveAttribute('data-edge-state','COLLECTED_PARENT');
  expect(stored(traceId)).toEqual(sql);
  fs.writeFileSync(test.info().outputPath('clock-'+shape+'.json'),JSON.stringify({evidenceKind:'platform-contract-not-native-clock-fault',traceId,raw,sql,data,list,rawPreserved:true},null,2));
  await page.screenshot({path:test.info().outputPath('clock-'+shape+'-forest.png'),fullPage:true});
});

test('CLOCK-1013-01 deployed Timer rejects negative sibling, retains real zero and scopes SQL/query/ledger',async({request})=>{
  const model='clock-'+randomBytes(10).toString('hex'),name='gen_ai.client.operation.duration';
  const at=Math.floor(Date.now()/300000)*300000-60000;
  const count=async()=>{
    const r=await request.get('/api/v1/admin/metric-rejections',{params:{systemKey:'native-jiuwen'}});
    expect(r.status()).toBe(200);const body=await r.json();
    expect(body.data.applied_systems).toEqual(['native-jiuwen']);
    return body.data.rows.filter(row=>row.source_metric_name===name&&row.reason==='CLOCK_SKEW_NEGATIVE_DURATION')
      .reduce((n,row)=>n+Number(row.count_value),0);
  };
  const before=await count();
  await postMachineMetrics(process.env.OBS_T0_BACKEND_URL,process.env.OBS_E2E_INGEST_TOKEN,{
    resourceMetrics:[{resource:{attributes:[attr('service.name','native-jiuwen-e2e')]},scopeMetrics:[{metrics:[{
      name,unit:'ms',histogram:{aggregationTemporality:1,dataPoints:[1200,-1000,0].map((sum,i)=>({
        startTimeUnixNano:nano(at-30000),timeUnixNano:nano(at+i),count:'1',sum,
        bucketCounts:['1','0'],explicitBounds:[1200],attributes:[attr('model',model)],
      }))},
    }]}]}],
  });
  const output=execFileSync('java',['-cp',process.env.JIUWEN_NATIVE_H2_JAR,'org.h2.tools.Shell',
    '-url',process.env.SPRING_DATASOURCE_URL,'-user','sa','-sql',
    `SELECT metric_id,metric_value,sample_count,sample_sum FROM metric_fact WHERE system_key='native-jiuwen' AND tags_json LIKE '%${model}%' ORDER BY window_end`,'-list'],{encoding:'utf8'});
  expect(output).not.toMatch(/^Error:/m);
  const rows=parseH2List(output,{requireEventId:false});
  expect(rows).toHaveLength(2);expect(rows.map(row=>Number(row.metric_value))).toEqual([1200,0]);
  const after=await count();expect(after-before).toBe(1);
  const response=await request.get('/api/v1/metrics/query',{params:{metricId:'RUN-005',systemKey:'native-jiuwen',
    'tag.model':model,step:'5m',from:new Date(at-240000).toISOString(),to:new Date(at+60000).toISOString()}});
  expect(response.status()).toBe(200);const result=await response.json();
  expect(result.data.status).toBe('FRESH');expect(result.data.points).toHaveLength(1);
  expect(result.data.points[0]).toMatchObject({count:2,sum:1200,value:600});
  fs.writeFileSync(test.info().outputPath('clock-deployed-timer.json'),JSON.stringify({evidenceKind:'platform-contract-not-native-metric',model,rows,before,after,result},null,2));
});
