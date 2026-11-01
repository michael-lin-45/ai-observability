import { test, expect, request } from '@playwright/test';
import { randomBytes } from 'node:crypto';
import { writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { assertOwnedPlatformFixtureEnvironment } from './fixtures/owned_platform_guard.mjs';
import { openAdminPage, absoluteAppUrl } from './auth.setup.mjs';

// EVT-09 platform fixtures only. No LLM, native graph, financial receipt or shared DB writes.
const systems=['mobile-bank-jiuwen-java','java-jiuwen'];
const producers=['mobile-bank-jiuwen-java-e2e','bank-closure-java-producer'];
const services=['intent-bank-router','bank-closure-java-fixture'];
const id=(size=16)=>randomBytes(size).toString('hex');
const attr=(key,value)=>({key,value:{stringValue:String(value)}});
test.setTimeout(240000);

test('EVT-09: two systems each have ten nonempty replays and traces with consistent absence reasons',async({browser})=>{
  assertOwnedPlatformFixtureEnvironment(process.env,process.cwd());
  const expectedState=process.env.OBS_EVT09_EXPECTED_STATE || 'NOT_RECEIVED';
  const expectedReason=process.env.OBS_EVT09_EXPECTED_REASON || 'SAMPLE_NOT_RECEIVED';
  expect(['NOT_IMPLEMENTED','NOT_RECEIVED','WAITING_SOURCE']).toContain(expectedState);
  const machine=await request.newContext({baseURL:process.env.OBS_UI_BASE_URL,
    extraHTTPHeaders:{Authorization:'Bearer '+process.env.OBS_E2E_INGEST_TOKEN}});
  const context=await browser.newContext({baseURL:process.env.OBS_UI_BASE_URL,viewport:{width:1560,height:1050}});
  const rows=[],matrix=[];
  try{
    for(let source=0;source<2;source++)for(let index=0;index<10;index++){
      const traceId=id(),sessionId='evt09-fixture-'+source+'-'+index+'-'+id(5);
      const attributes=[attr('gen_ai.operation.name','chat'),attr('gen_ai.request.model','explicit-fixture-model'),attr('session.id',sessionId)];
      if(index===1)attributes.push(attr('gen_ai.usage.input_tokens',0),attr('gen_ai.usage.output_tokens',0));
      if(index===2)attributes.push(attr('gen_ai.usage.input_tokens',7));
      const nanos=BigInt(Date.now())*1000000n;
      const trace=await machine.post('/api/v1/traces',{data:{resourceSpans:[{
        resource:{attributes:[attr('service.name',services[source])]},scopeSpans:[{scope:{name:'EVT09_SYNTHETIC'},spans:[{
          traceId,spanId:id(8),name:'llm.explicit-fixture',kind:1,startTimeUnixNano:String(nanos),endTimeUnixNano:String(nanos+4000000n),attributes,status:{code:1},
        }]}],
      }]}});
      expect(trace.status()).toBe(200);expect((await trace.json()).data).toMatchObject({parsed:1,failed:0});
      const event=await machine.post('/api/v1/sessions/events',{data:{schema_version:'1.0',event_id:id(),event_type:'TURN_COMPLETED',
        occurred_at:new Date().toISOString(),producer:producers[source],session_id:sessionId,turn_id:'fixture-turn',sequence:1,
        trace_id:traceId,status:'COMPLETED',safe_projection:{input_summary:'EVT09 synthetic input',output_summary:'EVT09 synthetic output',
          ...(index===1?{tokens:0,duration_ms:0}:{})}}});
      expect(event.status()).toBe(202);rows.push({source,index,traceId,sessionId,systemKey:systems[source],producer:producers[source]});
    }
    expect(rows).toHaveLength(20);
    const page=await context.newPage();await openAdminPage(page);
    for(const row of rows){
      const query=new URLSearchParams({systemKey:row.systemKey,producer:row.producer});
      let detail;
      await expect.poll(async()=>{
        const response=await context.request.get('/api/v1/sessions/'+row.sessionId+'?'+query);
        if(response.status()!==200)return 0;detail=(await response.json()).data;return detail?.turnCount;
      }).toBe(1);
      expect(detail.systemKey).toBe(row.systemKey);expect(detail.turns).toHaveLength(1);
      expect(detail.fieldEvidence.tokens).toMatchObject({status:expectedState,reason:expectedReason});
      if(row.index===1)expect(detail.turns[0].tokens).toBe(0);else expect(detail.turns[0].tokens).toBeNull();
      await page.goto(absoluteAppUrl('/session?'+query+'&sessionId='+row.sessionId),{waitUntil:'domcontentloaded'});
      const replay=page.getByRole('dialog',{name:'会话回放',exact:true});await expect(replay).toBeVisible();
      await expect(replay.getByText('EVT09 synthetic output',{exact:true})).toBeVisible();
      const token=replay.getByTestId('evidence-session.tokens');
      if(row.index===1){await expect(token).toHaveText('0 tokens');await expect(token).not.toHaveAttribute('data-evidence-state');}
      else {await expect(token).toHaveAttribute('data-evidence-state',expectedState);await expect(token).toHaveAttribute('data-evidence-reason',expectedReason);}
      if(row.index!==1)await expect(replay.getByTestId('evidence-turn.duration.0')).toHaveAttribute('data-evidence-state',expectedState);
      const observed=async locator=>({status:await locator.getAttribute('data-evidence-state'),reason:await locator.getAttribute('data-evidence-reason'),text:await locator.innerText()});
      const replayTokens=await observed(token),turnDuration=await observed(replay.getByTestId('evidence-turn.duration.0'));
      await page.goto(absoluteAppUrl('/trace?traceId='+row.traceId+'&systemKey='+row.systemKey),{waitUntil:'domcontentloaded'});
      await expect(page.getByTestId('tvd-dtab-mt')).toBeVisible();await page.getByTestId('tvd-dtab-mt').click();
      const input=page.getByTestId('evidence-trace.tokenInput'),output=page.getByTestId('evidence-trace.tokenOutput'),total=page.getByTestId('evidence-trace.tokenTotal');
      if(row.index===1){for(const field of [input,output,total])await expect(field).toHaveText('0');}
      else if(row.index===2){await expect(input).toHaveText('7');await expect(output).toHaveAttribute('data-evidence-state',expectedState);await expect(total).toHaveAttribute('data-evidence-state',expectedState);}
      else for(const field of [input,output,total]){await expect(field).toHaveAttribute('data-evidence-state',expectedState);await expect(field).toHaveAttribute('data-evidence-reason',expectedReason);}
      await expect(page.getByTestId('evidence-trace.cost')).toHaveAttribute('data-evidence-state','NOT_IMPLEMENTED');
      await expect(page.getByTestId('evidence-trace.ttft')).toHaveAttribute('data-evidence-state',expectedState);
      await expect(page.getByTestId('evidence-trace.ttft')).toHaveAttribute('data-evidence-reason',expectedReason);
      const metrics={tokenInput:await observed(input),tokenOutput:await observed(output),tokenTotal:await observed(total),
        cost:await observed(page.getByTestId('evidence-trace.cost')),ttft:await observed(page.getByTestId('evidence-trace.ttft'))};
      await page.getByTestId('tvd-tabgraph').click();
      await expect(page.getByTestId('tvd-business-graph-status')).toContainText('WAITING_SOURCE');
      matrix.push({systemKey:row.systemKey,index:row.index,replayTokens,turnDuration,metrics,graph:'WAITING_SOURCE'});
      if(row.index<3)await page.screenshot({path:test.info().outputPath('source-'+row.source+'-sample-'+row.index+'.png'),fullPage:true});
    }
    for(let index=0;index<10;index++){
      const [a,b]=matrix.filter(row=>row.index===index).map(({systemKey,...rest})=>rest);expect(a).toEqual(b);
    }
    writeFileSync(join(process.env.OBS_E2E_OWNED_RUN_ROOT,'evt09-matrix.json'),JSON.stringify({pass:true,fixture:true,expectedState,expectedReason,systems:2,sessions:20,traces:20,matrix},null,2));
  }finally{await machine.dispose();await context.close();}
});
