// Read-only continuation of a frozen native batch. No agent, provider or ingest calls.
import assert from 'node:assert/strict';
import { chromium, expect } from '@playwright/test';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve, join } from 'node:path';
import { createHash } from 'node:crypto';
import { loginAs, absoluteAppUrl } from './auth.setup.mjs';

const approved=resolve('D:/GitHub/p161-obs/tmp/test/jiuwen-task6/20261019-113822-39524146');
assert.equal(resolve(process.env.P161_TAIL_ROOT),approved);
const out=resolve(process.env.P161_TAIL_OUT),native=join(approved,'p161-native');
assert.ok(out.startsWith(approved+'\\'));
assert.equal(process.env.OBS_UI_BASE_URL,'http://127.0.0.1:18771');
const original=JSON.parse(readFileSync(join(native,'api.json'),'utf8'));
const manifest=JSON.parse(readFileSync(join(native,'inputs.json'),'utf8'));
const files=['api.json','inputs.json','facts-utf8.csv','reconciliation-utf8.json','outbox/intent-bank-router.db'];
const fingerprints=()=>Object.fromEntries(files.map(f=>[f,createHash('sha256').update(readFileSync(join(native,f))).digest('hex')]));
const before=fingerprints();let browser,stage='launch';
const stable=detail=>({sessionId:detail.sessionId,systemKey:detail.systemKey,producer:detail.producer,status:detail.status,turnCount:detail.turnCount,
  turns:detail.turns.map(t=>Object.fromEntries(['turnId','turnNumber','status','outcomeReason','userMessage','aiMessage','durationMs','duration','tokens','traceId'].map(k=>[k,t[k]])))});
try{
  browser=await chromium.launch({headless:true});
  const context=await browser.newContext({baseURL:process.env.OBS_UI_BASE_URL,viewport:{width:1440,height:1100}});
  const blocked=[];
  const refuse=route=>{const r=route.request(),u=new URL(r.url());blocked.push({method:r.method(),origin:u.origin,path:u.pathname});writeFileSync(join(out,'blocked-requests.json'),JSON.stringify(blocked,null,2));return route.abort();};
  await context.route('**/*',async route=>{
    const request=route.request(),u=new URL(request.url());
    if(u.origin!=='http://127.0.0.1:18771'||u.pathname.includes('/sessions/events')||u.pathname.startsWith('/api/bank/'))return refuse(route);
    if(!['GET','HEAD'].includes(request.method())&&!['/api/v1/auth/login','/api/v1/metrics/query/batch'].includes(u.pathname))return refuse(route);
    return route.continue();
  });
  const page=await context.newPage();stage='login';
  await loginAs(page,'p161-owned-admin',process.env.P161_TAIL_PASSWORD);
  stage='api-readback';const readback={};
  for(const s of manifest.sessions){
    const q=new URLSearchParams({systemKey:manifest.systemKey,producer:manifest.producer});
    const response=await context.request.get('/api/v1/sessions/'+s.sessionId+'?'+q);assert.equal(response.status(),200);
    const detail=(await response.json()).data;assert.deepEqual(stable(detail),stable(original[s.sessionId]),'Original 35 input API semantics changed');readback[s.sessionId]=detail;
  }
  writeFileSync(join(out,'api-tail.json'),JSON.stringify(readback,null,2));
  stage='replay-pages';const pages=[];
  for(const s of manifest.sessions.slice(0,2)){
    const q=new URLSearchParams({sessionId:s.sessionId,systemKey:manifest.systemKey,producer:manifest.producer});
    await page.goto(absoluteAppUrl('/session?'+q),{waitUntil:'domcontentloaded'});
    const dialog=page.getByRole('dialog',{name:'会话回放',exact:true});await expect(dialog).toBeVisible({timeout:30000});
    await expect(dialog.getByTestId('session-identity')).toContainText(manifest.systemKey);
    await expect(dialog.getByTestId('session-identity')).toContainText(manifest.producer);
    const waiting=dialog.getByText('等待用户补充',{exact:true});await expect(waiting).toHaveCount(1);
    await waiting.scrollIntoViewIfNeeded();await expect(waiting).toBeVisible();
    const text=(await dialog.innerText()).replace(/\s+/g,' ');
    for(const turn of original[s.sessionId].turns.filter(t=>t.status==='waiting_user')){
      assert.equal(turn.outcomeReason,'WAITING_USER');assert.ok(text.includes(turn.aiMessage.replace(/\s+/g,' ')),'Actual waiting question summary absent from replay');
    }
    const badges=await dialog.locator('[data-status-tone][title]').evaluateAll(nodes=>nodes.map(n=>n.getAttribute('title')));
    assert.deepEqual(badges.slice(1),original[s.sessionId].turns.map(t=>t.status.toUpperCase()),'Visible per-turn order/status differs from frozen API');
    await page.screenshot({path:join(out,'replay-'+s.sessionId+'.png'),fullPage:true});
    writeFileSync(join(out,'replay-'+s.sessionId+'.txt'),await dialog.innerText());
    pages.push({sessionId:s.sessionId,turnCount:s.terminals.length,waitingBadges:1,explicitWaitingReason:true,actualSummaryVisible:true,statusOrder:badges});
  }
  stage='preservation';assert.deepEqual(fingerprints(),before,'Frozen native evidence/source Outbox changed');
  assert.equal(blocked.length,0,'UI attempted a foreign endpoint or a forbidden write');
  writeFileSync(join(out,'browser-result.json'),JSON.stringify({pass:true,noLlmRerun:true,noIngest:true,apiInputs:35,apiSessions:manifest.sessions.length,originalEvidenceUnchanged:true,pages},null,2));
  console.log('Original 35 API semantics and both native replay UI legs PASS; no LLM/ingest calls');
}catch(error){
  const message=stage==='login'||String(error.message).includes(process.env.P161_TAIL_PASSWORD)?'Sensitive-stage diagnostic withheld':String(error.message);
  writeFileSync(join(out,'browser-failure.json'),JSON.stringify({pass:false,stage,errorType:error.name,message},null,2));
  console.error('Replay tail failed at '+stage+'; credential-safe diagnostic recorded');process.exitCode=1;
}finally{if(browser)await browser.close();}
