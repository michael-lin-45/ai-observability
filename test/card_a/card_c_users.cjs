// Run only against the isolated, in-memory MOCK_DEMO_POOL.
const {chromium}=require(process.env.PW_CORE);
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const out=path.join(process.env.CARD_WORK,'users-'+Date.now());
fs.mkdirSync(out);
const base='http://127.0.0.1:29615';
const report={turns:[],events:[],users:[]};
(async()=>{
 if(process.env.MOCK_DEMO_POOL!=='true') throw Error('Requires isolated demo pool');
 const b=await chromium.launch({headless:true});
 console.log(out);
 try{
 const p=await b.newPage({viewport:{width:390,height:844}});
 p.on('response',r=>{
   const url=new URL(r.url());
   if(!url.pathname.startsWith('/api/'))return;
   const req=r.request(), data=req.postDataJSON()||{};
   if(url.pathname.endsWith('chat/stream')) report.turns.push([data.userId,data.session_id,r.headers()['x-trace-id']]);
   report.events.push([url.pathname,r.status(),data.userId||data.user_id||url.searchParams.get('user_id')]);
 });
 const btn=name=>p.getByRole('button',{name,exact:true});
 const user=async id=>{
   await p.getByText(new RegExp('观测演示.*'+id)).waitFor();report.users.push(id);
 };
 async function balance(id){
   const r=await p.request.get('http://127.0.0.1:29629/api/points/balance?user_id='+id);
   const v=await r.json();
   assert.equal(v.total_balance,v.cards.reduce((s,x)=>s+x.point_balance,0));
   return v.total_balance;
 }
 async function sample(q){
   const prev=await btn('点赞').count();
   await btn('更多示例').click();
   await btn(q).first().click();
   await btn('点赞').nth(prev).waitFor({timeout:130000});
   await p.waitForTimeout(800);
 }
 const query='帮我查一下信用卡积分余额';
 await p.goto(base);
 await user('00001');
 report.before=[await balance('00001'),await balance('00002')];
 assert.deepEqual(report.before,[12000,13000]);
 await sample(query);
 await p.screenshot({path:path.join(out,'before.png')});
 await sample('带我逛逛积分商城');
 const card=p.locator('[data-result="POINTS_PRODUCT"] button').first();
 await card.click();
 await btn('确认兑换').waitFor();
 await p.screenshot({path:path.join(out,'price.png')});
 const exchanged=p.waitForResponse(r=>r.url().endsWith('/api/exchange'));
 await btn('确认兑换').click();
 const res=await (await exchanged).json();
 report.deducted=res.deducted;
 await btn('完成').click();
 report.after=[await balance('00001'),await balance('00002')];
 assert.deepEqual(report.after,[12000-report.deducted,13000]);
 await sample(query);
 await p.screenshot({path:path.join(out,'after.png')});
 await btn('回到首页').click();await user('00001');
 await p.reload();await user('00002');await sample(query);
 await p.screenshot({path:path.join(out,'second.png')});
 await p.reload();await user('00003');
 await btn('切换用户').click();await user('00001');
 assert.equal(report.turns.length,4);
 assert.equal(new Set(report.turns.slice(0,3).map(t=>t[1])).size,1);
 assert.notEqual(report.turns[3][1],report.turns[0][1]);
 console.log(report.users, report.before,report.deducted,report.after);
 }finally{fs.writeFileSync(path.join(out,'users.json'),JSON.stringify(report,null,2));await b.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
