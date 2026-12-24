const assert = require('node:assert/strict');
const fs = require('fs'), path=require('path');
const {chromium}=require(process.env.PW_CORE);
const at='http://127.0.0.1:', w=process.env.CARD_WORK || path.resolve(__dirname,'../../../run');
(async()=>{
 const b=await chromium.launch({headless:true,executablePath:process.env.CARD_CHROME || undefined});
 try{
 const p=await b.newPage({viewport:{width:1536,height:960},locale:'zh-CN'});
 p.on('requestfailed',r=>console.log('failed',new URL(r.url()).pathname,r.failure()?.errorText));
 p.on('pageerror',e=>console.log('pageerror',e.name,e.message.slice(0,110)));
 p.on('response',r=>{if(r.status()>=400)console.log('http',r.status(),new URL(r.url()).pathname.slice(0,80))});
 const save=async n=>{
  await p.screenshot({path:path.join(w,n+'.png')});
  const t=await p.locator('body').innerText();
  fs.writeFileSync(path.join(w,n+'.txt'),t);console.log(n,t.length,t.slice(0,100).replaceAll('\n',' '));
 }
 if(process.argv[2]==='phone'){
  await p.goto(at+'29615',{waitUntil:'networkidle'}); await save('phone-home');
  const turns=[];
  for(const [n,s] of [['phone-all','我的信用卡有哪些权益？'],['phone-airport','我能用机场贵宾厅吗？']]){
   const res=p.waitForResponse(r=>r.url().includes('/api/bank/chat?'),{timeout:145000});
   await p.getByText(s,{exact:true}).first().click({timeout:8000});
   const response=await res;
   const sid=new URL(response.url()).searchParams.get('sessionId');
   const raw=await response.text();const evt=JSON.parse(raw.split('\n').find(l=>l.startsWith('data:')).slice(5));
   console.log(evt.type,evt.traceId,evt.benefitGroups?.length);
   await p.waitForTimeout(2900);await save(n);
   assert.equal(evt.type,'COMPLETE');
   assert.equal(evt.intent,'CARD_RIGHTS_QUERY');
   const count=evt.benefitGroups.reduce((v,g)=>v+g.items.length,0);
   assert.ok(count>0 && await p.locator('details').count()>0);
   turns.push({session:sid,trace:evt.traceId,count});
  }
  assert.equal(turns[0].session,turns[1].session);
  assert.notEqual(turns[0].trace,turns[1].trace);
  fs.writeFileSync(path.join(w,'ui-turns.json'),JSON.stringify(turns));

 } else {
  await p.goto(at+'29605/login',{waitUntil:'networkidle'});
  await p.locator('#login-username').fill('cardadmin');await p.locator('#login-password').fill(fs.readFileSync(path.join(w,'private','admin'),'utf8').trim());
  await p.locator('#login-password').press('Enter');await p.waitForURL(u=>u.pathname!='/login',{timeout:15000});
  const turns=JSON.parse(fs.readFileSync(path.join(w,'ui-turns.json'),'utf8'));
  for(const name of process.argv.slice(2)){
   await p.goto(at+'29605/'+name);
   await p.waitForLoadState('networkidle',{timeout:20000}).catch(()=>{});
   await p.waitForTimeout(1600);
   if(name==='catalog') await p.getByText('RUN-005',{exact:true}).first().evaluate(el=>el.scrollIntoView({block:'center'}));
   await save('obs-'+name);
   const pageText=await p.locator('body').innerText();
   if(name==='catalog'){
     assert.match(pageText,/RUN-005\s+数据新鲜/);
     await p.getByText('REL-018',{exact:true}).first().evaluate(el=>el.scrollIntoView({block:'center'}));
     await save('obs-reliability');
     assert.match(pageText,/REL-018\s+(?:数据新鲜|正常|预警|告警|异常)\s+模型调用错误率\s+[\d.]+\s+%/);
   }
   if(name==='logs'){
     for(const turn of turns)assert.ok(pageText.includes(turn.session) && pageText.includes('benefits='+turn.count));
     const last=turns[1];
     const target=service=>p.locator('span').filter({hasText:'['+service+']'}).filter({
       has:p.getByRole('button',{name:'查看Trace '+last.trace,exact:true})
     }).first();
     for(const service of ['card-intent','card-rights','card-mock']){
       assert.ok(await target(service).getByRole('button',{name:'查看会话 '+last.session,exact:true}).isVisible());
     }
     await target('card-mock').getByRole('button',{name:'查看Trace '+last.trace,exact:true}).click();
     await p.waitForURL(u=>u.pathname==='/trace' && u.hash.includes(last.trace));
     await p.getByTestId('tvd-rows').waitFor({timeout:12000});
     await save('obs-log-to-trace');
     await p.goto(at+'29605/logs?sessionId='+last.session+'&systemKey=credit-card-jiuwen-java');
     await target('card-rights').getByRole('button',{name:'查看会话 '+last.session,exact:true}).click({timeout:12000});
     await p.waitForURL(u=>u.pathname==='/session' && u.searchParams.get('sessionId')===last.session);
     await p.getByText('我能用机场贵宾厅吗？',{exact:true}).first().waitFor({timeout:12000});
     await save('obs-log-to-session');
   }
   if(name==='session'||name==='trace'){
     const row=p.locator('tr').filter({hasText:name==='session'?turns[0].session:turns[1].trace});
     await row.getByText('查看',{exact:true}).first().click({timeout:8000});
     await p.waitForTimeout(1900); await save('obs-'+name+'-detail');
     const detail=await p.locator('body').innerText();
     if(name==='session') assert.ok(detail.includes('我的信用卡有哪些权益？') && detail.includes('我能用机场贵宾厅吗？'));
     if(name==='trace'){
       assert.ok(detail.includes(turns[1].trace) && detail.includes('sensenova-6.8-flash-lite') && detail.includes('LLM 调用'));
       const rows=p.getByTestId('tvd-rows');
       assert.match(await rows.innerText(),/query_cards/);
       assert.match(await rows.innerText(),/query_benefits/);
       const calls=rows.getByText('LLM 调用',{exact:true});
       assert.equal(await calls.count(),2);
       for(const n of [0,1]){
         await calls.nth(n).click({timeout:5000});
         for(const side of ['in','out']){
           await p.getByTestId('tvd-dtab-'+side).click();
           const body=await p.getByTestId('tvd-dbody').innerText();
           await save('obs-llm-'+n+'-'+side);
           assert.ok(body.length>8 && !/无输入内容|无输出内容|未采集正文/.test(body));
           if(side==='in')assert.match(body,/机场贵宾厅/);
         }
       }
     }
   }
   if(name==='insight'){
     await p.getByText('Agent 性能',{exact:true}).first().click({timeout:6000});
     await p.waitForTimeout(2100); await save('obs-insight-performance');
     assert.ok((await p.locator('body').innerText()).includes('card_rights_query'));
     assert.match(await p.getByTestId('perf-error-rate-source').innerText(),/Span.*ERROR.*REL-018/);
     await p.getByText('Token 用量',{exact:true}).first().click({timeout:6000});
     await p.waitForTimeout(2000);await save('obs-insight-token');
     assert.ok((await p.locator('body').innerText()).includes('sensenova-6.8-flash-lite'));
   }
  }
 }
 }finally{await b.close()}
})().catch(e=>{console.log(e.message.slice(0,320));process.exitCode=1})
