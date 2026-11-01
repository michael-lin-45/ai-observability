// Original bank UI and real model only; fixture graphs/receipts never enter this native manifest.
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { spawn, spawnSync } from 'node:child_process';
import { createWriteStream, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { resolve, join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import { StringDecoder } from 'node:string_decoder';
import { chromium, expect } from '@playwright/test';
import { loginAs, absoluteAppUrl } from './auth.setup.mjs';
import { assertOwnedPlatformFixtureEnvironment } from './fixtures/owned_platform_guard.mjs';
import { jiuwenOwnedLaunchArgs } from './fixtures/jiuwen_owned_launch_args.mjs';

assertOwnedPlatformFixtureEnvironment(process.env, process.cwd());
for (const name of ['OBS_P161_BANK_BUILD_PROOF','OBS_P161_SNAPSHOT_REPORT','OBS_P161_VENDOR_ARCHIVE','OBS_P161_REPOSITORY','OBS_P161_MODEL_ENV','OBS_P161_COLLECTOR'])
  assert.ok(process.env[name], `Missing ${name}`);
const owned = resolve(process.env.OBS_E2E_OWNED_RUN_ROOT), out = join(owned, 'p161-native');
mkdirSync(out,{recursive:true});
const originalUi = resolve(process.env.OBS_P161_MOBILE_UI || '../mobile-ai-bank-ui');
const children=[], streams=[];let browser, bankLog='', bankRunRoot='', stopManifest;
const startedUtc=new Date().toISOString();
const observedInputs=[];
const manifest={systemKey:'mobile-bank-jiuwen-java',producer:'mobile-bank-jiuwen-java-e2e',sessions:[]};
const proof={pass:false,originalUi:true,realModel:true,fixtureUsed:false,model:process.env.OBS_P161_MODEL || 'qwen3.7-flash'};
function start(name,executable,args,cwd,environment={}) {
  const child=spawn(executable,args,{cwd,env:{...process.env,...environment},windowsHide:true,stdio:['ignore','pipe','pipe']});
  const stream=createWriteStream(join(out,name+'.log'));child.stdout.pipe(stream);child.stderr.pipe(stream);
  child.on('error',error=>stream.write(error.name));children.push(child);streams.push(stream);return child;
}
async function ready(url,child,budget=60000) {
  const until=Date.now()+budget;
  while(Date.now()<until){assert.equal(child.exitCode,null,'Owned process exited');try{if((await fetch(url,{signal:AbortSignal.timeout(1000)})).ok)return;}catch{}await delay(300);}
  throw new Error('Owned readiness timeout');
}
function parse(raw) {
  const events=raw.split(/\r?\n/).filter(line=>line.startsWith('data:')&&!line.includes('[DONE]')).map(line=>JSON.parse(line.slice(5).trim()));
  const terminal=events.filter(e=>['COMPLETE','INTERRUPTED','DISAMBIGUATION','ERROR','CANCELLED'].includes(e.type));
  assert.equal(terminal.length,1,'Each UI input has exactly one visible terminal');return terminal[0];
}
async function send(page,message,label,expected,selector) {
  const incoming=page.waitForResponse(r=>r.url().includes('/api/bank/chat?')&&r.request().method()==='POST',{timeout:180000});
  if(selector)await selector.click();else{await page.locator('textarea').fill(message);await page.locator('textarea').press('Enter');}
  const response=await incoming;assert.equal(response.status(),200);
  const raw=await response.text();writeFileSync(join(out,label+'.sse'),raw);
  const event=parse(raw);observedInputs.push({label,sessionId:new URL(response.url()).searchParams.get('sessionId'),terminal:event.type});
  writeFileSync(join(out,'observed-inputs.json'),JSON.stringify(observedInputs,null,2));
  assert.equal(event.type,expected,label+' must have the planned native terminal');
  return {sid:new URL(response.url()).searchParams.get('sessionId'),event,body:response.request().postDataJSON()};
}
function sql(query) {
  const result=spawnSync('java',['-cp',process.env.OBS_E2E_H2_JAR,'org.h2.tools.Shell','-url',process.env.SPRING_DATASOURCE_URL,'-user','sa','-sql',query],{encoding:'utf8',timeout:30000,windowsHide:true});
  assert.equal(result.status,0,'Owned SQL exited unsuccessfully');assert.ok(!/Error:|Exception|SQLState/.test(result.stdout+result.stderr),'Owned SQL rejected query');return result.stdout;
}
function scalar(query,label) {
  const file=join(out,label+'.csv').replaceAll('\\','/').replaceAll("'","''");
  sql(`CALL CSVWRITE('${file}','${query.replaceAll("'","''")}','charset=UTF-8')`);
  const rows=readFileSync(file,'utf8').trim().split(/\r?\n/);assert.equal(rows.length,2);
  const value=Number(rows[1].replaceAll('"',''));assert.ok(Number.isFinite(value));return value;
}
try {
  const credentialArgs=jiuwenOwnedLaunchArgs({workspace:process.cwd(),ownedRoot:owned,
    statePath:process.env.OBS_P161_PLATFORM_STATE, backendPort:new URL(process.env.OBS_API_PROXY_TARGET).port,
    collectorPort:19328, expectedValue:process.env.OBS_E2E_INGEST_TOKEN});
  const unknownQuery="SELECT COUNT(*) FROM sessions WHERE system_key IS NULL OR TRIM(system_key)='' OR UPPER(system_key)='UNKNOWN'";
  const unknownBefore=scalar(unknownQuery,'unknown-before');
  // These exact names are set by the attested native runner, not inferred from spans.
  const nativeServices=['intent-bank-router','balance-agent','transfer-agent','wealth-advisor-agent','wealth-purchase-agent','general-assistant-agent','debit-agent','credit-agent'];
  sql("UPDATE obs_system SET resource_service_names='"+JSON.stringify(nativeServices)+"' WHERE system_key='mobile-bank-jiuwen-java'");
  const collectorConfig=join(out,'collector.yaml');
  let yaml=readFileSync('test/observability/fixtures/native-reconciliation-collector.yaml','utf8').replaceAll('19318','19328').replaceAll('19320','19330');
  writeFileSync(collectorConfig,yaml);
  start('collector',process.env.OBS_P161_COLLECTOR,['--config',collectorConfig],process.cwd(),{OBS_NATIVE_PLATFORM_URL:process.env.OBS_API_PROXY_TARGET});
  const script=resolve('scripts/observability/run-jiuwen-java-carrier-bank.ps1');
  const bank=start('bank','pwsh',['-NoProfile','-File',script,'-AllAgents','-PortOffset','1000','-RerankerPort','19199',
    '-CollectorPort','19328','-BackendPort',new URL(process.env.OBS_API_PROXY_TARGET).port,'-ModelName',proof.model,
    '-ModelEnvironmentFile',process.env.OBS_P161_MODEL_ENV,'-SessionEventAgents','intent-bank-router','-InputTurns',
    ...credentialArgs,'-WaitCatalogSec','90','-ExpectMatchable','10',
    '-M2Repo',process.env.OBS_P161_REPOSITORY,'-RerankerSnapshotReport',process.env.OBS_P161_SNAPSHOT_REPORT,
    '-RerankerCarrierDirectory',process.env.OBS_P161_VENDOR_ARCHIVE,
    '-BankBuildProof',process.env.OBS_P161_BANK_BUILD_PROOF,'-OutboxDir',join(out,'outbox'),'-FlushWaitSec','5','-Keep'],process.cwd(),{INTENT_DISAMBIGUATION_STRATEGY:'USER'});
  const stdoutDecoder=new StringDecoder('utf8'),stderrDecoder=new StringDecoder('utf8');
  bank.stdout.on('data',chunk=>{bankLog+=stdoutDecoder.write(chunk)});bank.stderr.on('data',chunk=>{bankLog+=stderrDecoder.write(chunk)});
  const exit=await new Promise((done,reject)=>{const timer=setTimeout(()=>reject(new Error('Native startup budget exceeded')),720000);bank.on('exit',code=>{clearTimeout(timer);done(code)});bank.on('error',reject)});
  await delay(300); // Allow the parent's final log chunk to drain; kept services need not close inherited handles.
  assert.equal(exit,0,'Native startup failed; inspect owned bank.log');
  const summaryMatch=bankLog.match(/(?:[A-Za-z]:[^\r\n]*[\\/])run-summary\.json/);
  assert.ok(summaryMatch,'Missing native launch summary');bankRunRoot=resolve(summaryMatch[0],'..');
  const keep=bankLog.match(/-Keep[^\r\n]*pid[：:]([\d, ]+)/);assert.ok(keep,'Missing owned process identities');
  stopManifest=join(out,'owned-bank-processes.json');writeFileSync(stopManifest,JSON.stringify({bankRunRoot,startedUtc,pids:keep[1].split(',').map(Number)}));
  assert.equal(exit,0,'Native startup/warmup must succeed');
  const gateway=start('gateway',process.env.OBS_P161_PYTHON || 'C:/Python312/python.exe',[resolve('demo/mobile-bank-jiuwen-java/adapter/chat-gateway/gateway.py'),'--upstream','http://127.0.0.1:19200/query','--port','18312','--system-key',manifest.systemKey],process.cwd());
  await ready('http://127.0.0.1:18312/api/bank/runtime-info',gateway);
  const mobile=start('mobile-ui',process.execPath,[join(originalUi,'node_modules/vite/bin/vite.js'),'--host','127.0.0.1','--port','18475','--strictPort','--mode','balance'],originalUi,{VITE_BACKEND_PORT:'18312'});
  await ready('http://127.0.0.1:18475',mobile);
  browser=await chromium.launch({headless:true});
  const chatContext=await browser.newContext({viewport:{width:1280,height:900}});
  await chatContext.route('**/obs-api/**',route=>route.abort()); // public telemetry is not a reliable input owner
  const page=await chatContext.newPage();await page.goto('http://127.0.0.1:18475',{waitUntil:'domcontentloaded'});
  await expect(page.getByRole('status',{name:'业务系统归属',exact:true})).toContainText(manifest.systemKey);
  const first=await send(page,'查我的余额','turn-1','COMPLETE');
  const waiting=await send(page,'给张三转100元','turn-2','INTERRUPTED');assert.equal(waiting.sid,first.sid);
  const final=await send(page,'确认','turn-3','COMPLETE');assert.equal(final.sid,first.sid);
  manifest.sessions.push({sessionId:first.sid,terminals:['COMPLETE','INTERRUPTED','COMPLETE']});
  await page.screenshot({path:join(out,'original-ui-three-inputs.png'),fullPage:true});
  const candidateContext=await browser.newContext({viewport:{width:1280,height:900}});await candidateContext.route('**/obs-api/**',route=>route.abort());
  const candidate=await candidateContext.newPage();await candidate.goto('http://127.0.0.1:18475',{waitUntil:'domcontentloaded'});
  // Same deterministic ranking precondition as upstream MC-C1; agent execution still uses the real model.
  const rankingScores={'借记卡':0.90,'信用卡':0.88};
  const ranking=await fetch('http://127.0.0.1:19199/set_scores',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({scores:rankingScores}),signal:AbortSignal.timeout(5000)});
  assert.equal(ranking.status,200);const rankingProof=await ranking.json();assert.deepEqual(rankingProof.scores,rankingScores);
  writeFileSync(join(out,'candidate-ranking-precondition.json'),JSON.stringify({controlledReranker:true,realModel:true,...rankingProof},null,2));
  const choice=await send(candidate,'我想换卡','candidate-1','DISAMBIGUATION');
  const expectedIds=['a2a:debit-agent:replace_debit_card','a2a:credit-agent:replace_credit_card'];assert.deepEqual(choice.event.candidateIntents,expectedIds);
  const resumed=await send(candidate,null,'candidate-2','COMPLETE',candidate.getByRole('button').filter({hasText:'debit-agent'}).first());
  assert.equal(resumed.sid,choice.sid);assert.equal(resumed.body.message,expectedIds[0]);
  manifest.sessions.push({sessionId:choice.sid,terminals:['DISAMBIGUATION','COMPLETE']});
  await candidate.screenshot({path:join(out,'original-ui-candidate-resume.png'),fullPage:true});
  const clearRanking=await fetch('http://127.0.0.1:19199/clear_scores',{method:'POST',headers:{'Content-Type':'application/json'},body:'{}',signal:AbortSignal.timeout(5000)});assert.equal(clearRanking.status,200);await clearRanking.text();
  // Contract requires 30 additional inputs, not one 30-input context-window stress session.
  // Ten real three-input sessions also exercise per-session sequence restart and identity isolation.
  let batchSid;
  for(let index=0;index<30;index++) {
    if(index%3===0){batchSid='p161-thirty-'+randomUUID();manifest.sessions.push({sessionId:batchSid,terminals:[]});}
    const response=await fetch('http://127.0.0.1:18312/api/bank/chat?sessionId='+batchSid,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({...first.body,message:'查我的余额'}),signal:AbortSignal.timeout(180000)});
    assert.equal(response.status,200);const raw=await response.text();writeFileSync(join(out,'batch-'+index+'.sse'),raw);
    const terminal=parse(raw).type;observedInputs.push({label:'batch-'+index,sessionId:batchSid,terminal});writeFileSync(join(out,'observed-inputs.json'),JSON.stringify(observedInputs,null,2));
    assert.equal(terminal,'COMPLETE');manifest.sessions.at(-1).terminals.push(terminal);
  }
  writeFileSync(join(out,'inputs.json'),JSON.stringify(manifest,null,2));
  await delay(15000);
  const probe={schema_version:'1.1',event_id:'f'.repeat(64),event_type:'TURN_WAITING_USER',occurred_at:new Date().toISOString(),producer:manifest.producer,session_id:'owned-contract-not-native-'+randomUUID(),turn_id:randomUUID(),sequence:1,status:'WAITING_USER',safe_projection:{outcome_reason:'WAITING_USER'}};
  const machine=(body,extra={})=>fetch(process.env.OBS_API_PROXY_TARGET+'/api/v1/sessions/events',{method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+process.env.OBS_E2E_INGEST_TOKEN,...extra},body:JSON.stringify(body),signal:AbortSignal.timeout(30000)});
  const future=await machine({...probe,schema_version:'1.2'});assert.equal(future.status,422);await future.text();
  const missingReason=await machine({...probe,event_id:'e'.repeat(64),safe_projection:{}});assert.equal(missingReason.status,400);await missingReason.text();
  const unknownOwner=await machine({...probe,event_id:'d'.repeat(64),producer:'p161-owned-unregistered'});assert.ok(unknownOwner.status>=400&&unknownOwner.status<500);await unknownOwner.text();
  const rootCancel={...probe,schema_version:'1.0',event_id:'c'.repeat(64),event_type:'SESSION_CANCELLED',status:'CANCELLED',safe_projection:{}};
  const registeredCancel=await machine(rootCancel,{'X-OpenJiuwen-Root-Cancel':'1'});assert.equal(registeredCancel.status,202);await registeredCancel.text();
  const unregisteredCancel=await machine({...rootCancel,event_id:'b'.repeat(64),producer:'p161-owned-unregistered'},{'X-OpenJiuwen-Root-Cancel':'1'});assert.equal(unregisteredCancel.status,400);await unregisteredCancel.text();
  const unsignedCancel=await machine({...rootCancel,event_id:'a'.repeat(64)},{'X-OpenJiuwen-Root-Cancel':'1',Authorization:'Bearer invalid-placeholder'});assert.equal(unsignedCancel.status,401);await unsignedCancel.text();
  const unknownAfter=scalar(unknownQuery,'unknown-after');assert.equal(unknownAfter,unknownBefore,'Rejections/quarantine/native waiting cannot create UNKNOWN sessions');
  assert.deepEqual(readdirSync(join(out,'outbox')).filter(name=>name.endsWith('.db')),['intent-bank-router.db'],'Non-owner leaves must not create Outbox databases');
  const consoleContext=await browser.newContext({baseURL:process.env.OBS_UI_BASE_URL,viewport:{width:1400,height:1000}});
  const consolePage=await consoleContext.newPage();await loginAs(consolePage,process.env.OBS_E2E_ADMIN_USERNAME,process.env.OBS_E2E_ADMIN_PASSWORD);
  const details={};for(const scenario of manifest.sessions){const query=new URLSearchParams({systemKey:manifest.systemKey,producer:manifest.producer});const response=await consoleContext.request.get('/api/v1/sessions/'+scenario.sessionId+'?'+query);assert.equal(response.status(),200);details[scenario.sessionId]=(await response.json()).data;}
  writeFileSync(join(out,'api.json'),JSON.stringify(details,null,2));
  const ids=manifest.sessions.map(s=>"'"+s.sessionId.replaceAll("'","''")+"'").join(',');
  const file=join(out,'facts.csv').replaceAll('\\','/').replaceAll("'","''");
  const query=`SELECT f.*,i.status AS inbox_status FROM session_fact_events f JOIN session_event_inbox i ON f.producer=i.producer AND f.event_id=i.event_id WHERE f.producer='${manifest.producer}' AND f.session_id IN (${ids}) ORDER BY f.session_id,f.sequence_no`;
  sql(`CALL CSVWRITE('${file}','${query.replaceAll("'","''")}')`);
  const reconciled=spawnSync(process.env.OBS_P161_PYTHON || 'C:/Python312/python.exe',['-X','utf8','test/observability/jiuwen_p161_reconciliation.py','--manifest',join(out,'inputs.json'),'--outbox-dir',join(out,'outbox'),'--facts',join(out,'facts.csv'),'--api',join(out,'api.json'),'--output',join(out,'reconciliation.json')],{encoding:'utf8',timeout:30000,windowsHide:true});
  writeFileSync(join(out,'reconciliation.log'),reconciled.stdout+reconciled.stderr);assert.equal(reconciled.status,0,'Durable per-input reconciliation failed');
  for(const scenario of manifest.sessions.slice(0,2)) {
    const query=new URLSearchParams({sessionId:scenario.sessionId,systemKey:manifest.systemKey,producer:manifest.producer});
    await consolePage.goto(absoluteAppUrl('/session?'+query),{waitUntil:'domcontentloaded'});
    await expect(consolePage.getByTestId('session-identity')).toContainText(manifest.systemKey);
    await expect(consolePage.getByText('等待用户补充',{exact:true}).first()).toBeVisible();
    await consolePage.screenshot({path:join(out,'replay-'+scenario.sessionId+'.png'),fullPage:true});
  }
  Object.assign(proof,{mainNativeLegsPassed:true,inputCount:35,originalUiLegs:2,sourceToPlatformReconciled:true,unknownBefore,unknownAfter,ownedProtocolControls:6,onlyRootOutbox:true});
  writeFileSync(join(out,'main-native-proof.json'),JSON.stringify(proof,null,2));
  assert.ok(process.env.OBS_P161_TEST_CLASSPATH_MANIFEST,'Mixed-mode control needs an explicit tested dependency manifest');
  const compatibility=join(out,'source-mode-rollback');
  const rollback=spawnSync('pwsh',['-NoProfile','-File','test/observability/jiuwen_p161_mixed_mode.ps1','-ClasspathManifest',process.env.OBS_P161_TEST_CLASSPATH_MANIFEST,'-OutputDirectory',compatibility],{encoding:'utf8',timeout:90000,windowsHide:true});
  writeFileSync(join(out,'mixed-mode.log'),rollback.stdout+rollback.stderr);assert.equal(rollback.status,0,'Source feature-switch compatibility control failed');
  const rollbackProof=JSON.parse(readFileSync(join(compatibility,'source-proof.json'),'utf8').replace(/^\uFEFF/,''));
  const rollbackQuery=new URLSearchParams({systemKey:manifest.systemKey,producer:manifest.producer});
  const rollbackRead=await consoleContext.request.get('/api/v1/sessions/'+rollbackProof.sessionId+'?'+rollbackQuery);assert.equal(rollbackRead.status(),200);
  const rollbackDetail=(await rollbackRead.json()).data;assert.equal(rollbackDetail.turnCount,2);assert.equal(rollbackDetail.status,'completed');
  assert.deepEqual(rollbackDetail.turns.map(turn=>turn.status),['waiting_user','completed']);assert.equal(rollbackDetail.turns[0].outcomeReason,'WAITING_USER');
  writeFileSync(join(compatibility,'platform-readback.json'),JSON.stringify({pass:true,componentControl:true,sessionId:rollbackProof.sessionId,turnCount:2,status:rollbackDetail.status},null,2));
  assert.equal(scalar(unknownQuery,'unknown-after-compatibility'),unknownBefore);
  Object.assign(proof,{pass:true,sourceFeatureSwitchReadback:true});
} finally {
  if(browser)await browser.close();
  for(const child of children.reverse()){if(child.exitCode===null)child.kill();}
  if(!stopManifest) {
    const launched=bankLog.match(/([A-Za-z]:[^\r\n]*[\\/]jiuwen-bank-run[\\/][\d-]+)[\\/]work/);
    if(launched){stopManifest=join(out,'owned-bank-processes.json');writeFileSync(stopManifest,JSON.stringify({bankRunRoot:launched[1],startedUtc,pids:[],discoverRootServices:true}));}
  }
  if(stopManifest){const stopped=spawnSync('pwsh',['-NoProfile','-File','test/observability/jiuwen_p161_stop_owned.ps1','-ManifestFile',stopManifest],{encoding:'utf8',windowsHide:true});writeFileSync(join(out,'cleanup.log'),stopped.stdout+stopped.stderr);proof.bankCleanupExit=stopped.status;}
  for(const stream of streams)stream.end();writeFileSync(join(out,'result.json'),JSON.stringify(proof,null,2));
}
assert.ok(proof.pass && proof.bankCleanupExit===0);console.log('P161 original UI and durable reconciliation PASS inputs=35');
