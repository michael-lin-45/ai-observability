// Source-side switch control only. The HTTP seam is a test receipt fixture, never the native platform.
import assert from 'node:assert/strict';
import http from 'node:http';
import { spawn } from 'node:child_process';
import { randomBytes, createHash } from 'node:crypto';
import { readFileSync, writeFileSync, mkdirSync, existsSync } from 'node:fs';
import { resolve, join } from 'node:path';

const out=resolve(process.env.P161_SWITCH_OUT),allowed=resolve('tmp/test/p161-source-switch')+'\\';
assert.ok(out.startsWith(allowed));assert.equal(existsSync(out),false);mkdirSync(out,{recursive:true});
const manifest=JSON.parse(readFileSync(process.env.OBS_P161_TEST_CLASSPATH_MANIFEST,'utf8').replace(/^\uFEFF/,''));
for(const jar of manifest)assert.equal(createHash('sha256').update(readFileSync(jar.file)).digest('hex'),jar.sha256);
const token=randomBytes(32).toString('hex'),events=[];let fixtureError;
const server=http.createServer(async(req,res)=>{
  try{
    assert.equal(req.method,'POST');assert.equal(req.url,'/api/v1/sessions/events');assert.equal(req.headers.authorization,'Bearer '+token);
    let raw='';for await(const chunk of req)raw+=chunk;const event=JSON.parse(raw);
    assert.equal(event.producer,'mobile-bank-jiuwen-java-e2e');assert.ok(event.session_id.startsWith('owned-source-mode-rollback-'));
    assert.equal(req.headers['idempotency-key'],event.producer+':'+event.event_id);
    events.push(event);res.writeHead(202,{'Content-Type':'application/json'});
    res.end(JSON.stringify({code:'SESSION_EVENT_ACCEPTED',data:{event_id:event.event_id,ingest_status:'ACCEPTED'}}));
  }catch(error){fixtureError=error.name;res.writeHead(400);res.end();}
});
try{
  await new Promise(done=>server.listen(0,'127.0.0.1',done));
  const child=spawn('jshell.exe',['--class-path',manifest.map(x=>x.file).join(';'),'test/observability/jiuwen_p161_mixed_mode.jsh'],{
    windowsHide:true,env:{...process.env,P161_MODE_SWITCH_DB:join(out,'outbox.db'),OBS_API_PROXY_TARGET:'http://127.0.0.1:'+server.address().port,OBS_E2E_INGEST_TOKEN:token},stdio:['ignore','pipe','pipe']});
  let log='';child.stdout.on('data',v=>log+=v);child.stderr.on('data',v=>log+=v);
  const exit=await new Promise((done,reject)=>{const timer=setTimeout(()=>{child.kill();reject(new Error('Source control budget'));},90000);child.on('exit',code=>{clearTimeout(timer);done(code)});child.on('error',reject)});
  assert.equal(exit,0);assert.ok(log.includes('P161_MIXED_MODE_PASS'));assert.ok(!/Error:|Exception java[.]/.test(log));assert.equal(fixtureError,undefined);
  assert.equal(events.length,2);assert.deepEqual(events.map(e=>e.schema_version),['1.1','1.0']);assert.deepEqual(events.map(e=>e.status),['WAITING_USER','COMPLETED']);
  assert.deepEqual(events.map(e=>e.sequence),[1,2]);assert.equal(events[0].session_id,events[1].session_id);assert.notEqual(events[0].turn_id,events[1].turn_id);
  assert.equal(events[0].safe_projection.outcome_reason,'WAITING_USER');
  writeFileSync(join(out,'events.json'),JSON.stringify(events,null,2));writeFileSync(join(out,'source.log'),log);
  writeFileSync(join(out,'result.json'),JSON.stringify({pass:true,componentControl:true,receiptFixture:true,realPlatformIngest:false,nativeBusinessFactsWritten:0,sourceSwitchObserved:true,outboxReopened:true,sentEvents:2,schemas:['1.1','1.0'],sequences:[1,2],noLlmRerun:true},null,2));
  console.log('Source switch control PASS: real source/outbox/transport, receipt fixture only, no native platform writes');
}catch(error){console.error('Source switch control failed: '+error.name);process.exitCode=1;}finally{server.closeAllConnections();await new Promise(done=>server.close(done));}
