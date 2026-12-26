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
 if(process.argv[2]==='points-vector'){
  const output=process.argv[3];
  const question=process.argv[4];
  assert.ok(output && question, 'points-vector requires an output path and a question');
  await p.goto(at+'29615',{waitUntil:'networkidle'});
  const reply=p.waitForResponse(r=>r.request().method()==='POST' &&
    new URL(r.url()).pathname==='/api/bank/chat' &&
    r.request().postDataJSON().message===question,{timeout:160000});
  const painted=p.waitForResponse(r=>r.url().endsWith('/api/bank/track') &&
    r.request().postDataJSON().eventType==='mbank_turn_client_timing',{timeout:165000});
  const [response,ack]=await Promise.all([reply,painted,p.getByRole('button',{name:question,exact:true}).first().click()]);
  const trace=response.headers()['x-trace-id'];
  const session=new URL(response.url()).searchParams.get('sessionId');
  const request=response.request().postDataJSON();
  const timing=ack.request().postDataJSON();
  assert.equal(response.status(),200);
  assert.match(trace,/^[0-9a-f]{32}$/);
  assert.ok(session && request.suggestionId, 'submit from the recommendation button');
  assert.equal(ack.status(),204);
  assert.equal(timing.sessionId,session);
  assert.equal(timing.turnId,request.turnId);
  assert.equal(timing.result,'completed');
  const group=p.locator('details').filter({has:p.locator('summary').filter({hasText:/^积分商城/})});
  const cards=group.locator('li');
  await cards.first().waitFor({timeout:10000});
  const names=await cards.allInnerTexts();
  await group.first().scrollIntoViewIfNeeded();
  await p.screenshot({path:path.join(path.dirname(output),'points-vector-cards.png')});
  fs.writeFileSync(output,JSON.stringify({question,session,trace,names,suggestionId:request.suggestionId,
    completedAt:new Date().toISOString()},null,2)+'\n');
  console.log('points-vector phone',trace,names.length);
 } else if(process.argv[2]==='domains'){
  await p.goto(at+'29615',{waitUntil:'networkidle'});
  const cases=[
   {domain:'card_rights',intent:'CARD_RIGHTS_QUERY',question:'我的信用卡有哪些权益？'},
   {domain:'local_deal',intent:'LOCAL_DEAL',question:'附近有什么咖啡优惠券？',title:'本地优惠'},
   {domain:'marketing',intent:'MARKETING_RECOMMEND',question:'最近有哪些信用卡营销活动可以参加？',title:'营销活动'},
   {domain:'points_mall',intent:'POINTS_MALL_BROWSE',question:'带我逛逛积分商城',title:'积分商城'},
   {domain:'points_mall',intent:'POINTS_MALL_EXTRACT',question:'我想用积分兑换咖啡杯，有什么商品推荐？',title:'积分商城',typed:true},
   {domain:'points_mall',intent:'POINTS_MALL_BALANCE',question:'帮我查一下信用卡积分余额',title:'积分余额'},
  ];
  const turns=[];
  for(const [index,item] of cases.entries()){
   const prior=await p.locator('details li').count();
   const response=p.waitForResponse(r=>r.url().includes('/api/bank/chat?'),{timeout:160000});
   const painted=p.waitForResponse(r=>r.url().endsWith('/api/bank/track') &&
     r.request().postDataJSON().eventType==='mbank_turn_client_timing',{timeout:165000});
   const submit=async()=>{
    if(item.typed){
     await p.locator('textarea').fill(item.question);
     await p.locator('textarea').press('Enter');
    }else{
     await p.getByText(item.question,{exact:true}).last().click({timeout:10000});
    }
   }
   const [reply,ack]=await Promise.all([response,painted,submit()]);
   const trace=reply.headers()['x-trace-id'];
   const session=new URL(reply.url()).searchParams.get('sessionId');
   assert.match(trace,/^[0-9a-f]{32}$/);
   assert.equal(ack.status(),204);
   assert.equal(ack.request().postDataJSON().result,'completed',item.question);
   await p.waitForFunction(total=>document.querySelectorAll('details li').length>total,prior);
   const count=await p.locator('details li').count()-prior;
   const lastGroup=p.locator('details').last();
   if(item.title) assert.match(await lastGroup.locator('summary').innerText(),new RegExp(item.title));
   if(item.intent==='POINTS_MALL_BALANCE'){
    assert.equal(count,1);
    assert.match(await lastGroup.innerText(),/12000(?:\.0)? 积分/);
   }
   await p.screenshot({path:path.join(w,'four-domains-'+(index+1)+'.png')});
   turns.push({session,trace,count,domain:item.domain,intent:item.intent,question:item.question});
   console.log('phone',item.intent,trace,count);
   fs.writeFileSync(path.join(w,'four-domains-turns.json'),JSON.stringify(turns,null,2)+'\n');
  }
  assert.equal(new Set(turns.map(turn=>turn.session)).size,1);
  assert.equal(new Set(turns.map(turn=>turn.trace)).size,cases.length);
 } else if(process.argv[2]==='phone'){
  await p.goto(at+'29615',{waitUntil:'networkidle'}); await save('phone-home');
  const turns=[];
  for(const [n,s] of [['phone-all','我的信用卡有哪些权益？'],['phone-airport','我能用机场贵宾厅吗？']]){
   const prior=await p.locator('details li').count();
   const painted=p.waitForResponse(r=>r.url().endsWith('/api/bank/track') &&
     r.request().postDataJSON().eventType==='mbank_turn_client_timing',{timeout:165000});
   const res=p.waitForResponse(r=>r.url().includes('/api/bank/chat?'),{timeout:145000});
   await p.getByText(s,{exact:true}).first().click({timeout:8000});
   const response=await res;
   const sid=new URL(response.url()).searchParams.get('sessionId');
   const trace=response.headers()['x-trace-id'];
   assert.match(trace,/^[0-9a-f]{32}$/);
   const ack=await painted;
   const client=ack.request().postDataJSON();
   assert.equal(ack.status(),204);
   assert.equal(client.sessionId,sid);
   assert.equal(client.result,'completed');
   assert.equal(client.turnId,response.request().postDataJSON().turnId);
   await p.waitForTimeout(800);await save(n);
   const count=await p.locator('details li').count()-prior;
   assert.ok(count>0);
   turns.push({session:sid,trace,count});
  }
  assert.equal(turns[0].session,turns[1].session);
  assert.notEqual(turns[0].trace,turns[1].trace);
  fs.writeFileSync(path.join(w,'ui-turns.json'),JSON.stringify(turns));

 } else {
  await p.goto(at+'29605/login',{waitUntil:'networkidle'});
  await p.locator('#login-username').fill('cardadmin');await p.locator('#login-password').fill(fs.readFileSync(path.join(w,'private','admin'),'utf8').trim());
  await p.locator('#login-password').press('Enter');await p.waitForURL(u=>u.pathname!='/login',{timeout:15000});
  if (process.argv[2] === 'domains-obs') {
   const report=JSON.parse(fs.readFileSync(path.join(w,'four-domains-verified.json'),'utf8'));
   const api=report.system, session=report.session;
   const points=report.turns.find(turn=>turn.intent==='POINTS_MALL_BALANCE');
   await p.goto(at+'29605/logs?systemKey='+api+'&sessionId='+session);
   const serviceLog=p.locator('span').filter({hasText:'[card-points-mall]'}).filter({
    has:p.getByRole('button',{name:'查看Trace '+points.trace,exact:true}),
   }).first();
   await serviceLog.getByRole('button',{name:'查看会话 '+session,exact:true}).waitFor({timeout:20000});
   await save('four-domains-obs-logs');
   await serviceLog.getByRole('button',{name:'查看Trace '+points.trace,exact:true}).click();
   await p.waitForURL(u=>u.pathname==='/trace' && u.hash.includes(points.trace));
   await p.getByTestId('tvd-rows').waitFor({timeout:15000});
   await save('four-domains-obs-trace');
   await p.goto(at+'29605/logs?systemKey='+api+'&sessionId='+session);
   await serviceLog.getByRole('button',{name:'查看会话 '+session,exact:true}).click();
   await p.waitForURL(u=>u.pathname==='/session' && u.searchParams.get('sessionId')===session);
   for(const turn of report.turns) await p.getByText(turn.question,{exact:true}).first().waitFor({timeout:15000});
   await save('four-domains-obs-session');
   await p.goto(at+'29605/catalog');
   const scope=p.getByTestId('system-scope-selector').locator('.ant-select').first();
   await scope.click({timeout:15000});
   await p.locator('.ant-select-item-option').filter({hasText:'信用卡服务'}).first().click({timeout:10000});
   await p.getByText('RUN-004',{exact:true}).first().click({timeout:15000});
   const domainTable=p.getByTestId('metric-business-domain-series');
   await domainTable.getByRole('row').nth(1).waitFor({timeout:25000});
   const domains=new Set();
   for(let page=0;page<12;page++){
    for(const row of await domainTable.locator('tbody tr').all()){
     const domain=await row.getByRole('cell').first().innerText();
     domains.add(domain);
    }
    await save(page===0?'four-domains-obs-metrics':'four-domains-obs-metrics-'+(page+1));
    const next=p.getByRole('dialog').locator('.ant-pagination-next:not(.ant-pagination-disabled):not([aria-disabled=true])');
    if(!await next.count()) break;
    const current=p.getByRole('dialog').locator('.ant-pagination-item-active');
    const before=await current.innerText();
    await next.click();
    await current.getByText(before,{exact:true}).waitFor({state:'hidden',timeout:5000});
   }
   for(const domain of ['card_rights','local_deal','marketing','points_mall']) assert.ok(domains.has(domain),domain);
   await p.goto(at+'29605/insight');
   await p.getByText('Agent 性能',{exact:true}).first().click({timeout:10000});
   for(const agent of ['card_rights_query','local_deal','marketing_recommend','points_mall_extract']){
    await p.getByRole('row',{name:new RegExp(agent)}).first().waitFor({timeout:20000});
   }
   await save('four-domains-obs-insight');
   return;
  }
  if (process.argv[2] === 'first22') {
   const report=JSON.parse(fs.readFileSync(path.join(w,'first22.json'),'utf8'));
   const ids=Object.keys(report.metrics);
   assert.equal(ids.length,22);
   await p.goto(at+'29605/catalog');
   await p.getByTestId('system-scope-selector').locator('.ant-select').first().click();
   const scoped=p.waitForResponse(r=>r.url().endsWith('/metrics/query/batch') &&
     r.request().method()==='POST' && r.request().postDataJSON().systemKey===report.systemKey,{timeout:45000});
   await p.locator('.ant-select-item-option').filter({hasText:'信用卡服务'}).first().click({timeout:12000});
   assert.ok((await scoped).ok());
   await p.getByText('全量字典',{exact:true}).first().click();
   await p.getByText('USG-014',{exact:true}).first().waitFor();
   await p.waitForFunction(()=>document.body.innerText.includes('已查询 99/99'));
   const cards={};
   for(const id of ids){
    const card=p.getByText(id,{exact:true}).first();
    const lines=await card.evaluate(el=>el.closest('[role="button"], button')?.innerText || el.parentNode.parentNode.innerText);
    cards[id]=lines.split('\n').filter(line=>line!=='低优先级').slice(0,5);
    assert.match(cards[id][1],/^(数据新鲜|数据陈旧|正常|预警|告警|异常)$/,cards[id].join(' '));
    assert.match(cards[id][3],/^[0-9,.]+$/,id);
   }
   fs.writeFileSync(path.join(w,'first22-ui.json'),JSON.stringify(cards,null,2)+'\n');
   console.log('full catalog',Object.keys(cards).length,'stale',ids.filter(id=>cards[id][1]==='数据陈旧'));
   return;
  }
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
