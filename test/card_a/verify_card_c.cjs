// Real UI clicks, including the original recommendation controls and same-session turns.
const {chromium}=require(process.env.PW_CORE);
const fs=require('node:fs'), path=require('node:path');
const mode=process.argv[2]||'S';
const out=path.join(process.env.CARD_WORK,'evidence-'+mode+'-'+Date.now());
fs.mkdirSync(out);
const questions=[
 ['我的信用卡有哪些权益？','CARD_RIGHTS_QUERY','card_rights'],
 ['附近有什么咖啡优惠券？','LOCAL_DEAL','local_deal'],
 ['最近有哪些信用卡营销活动可以参加？','MARKETING_RECOMMEND','marketing'],
 ['带我逛逛积分商城','POINTS_MALL_BROWSE','points_mall'],
 ['我想用积分兑换咖啡杯，有什么商品推荐？','POINTS_MALL_EXTRACT','points_mall'],
 ['帮我查一下信用卡积分余额','POINTS_MALL_BALANCE','points_mall'],
];
const probes=[['积分商城有体重计可以用积分换吗？','POINTS_MALL_EXTRACT','points_mall'],
 ['最近有什么出行相关的信用卡营销活动？','MARKETING_RECOMMEND','marketing'],
 ['附近有什么茶饮优惠券？','LOCAL_DEAL','local_deal']];
(async()=>{
 const browser=await chromium.launch({headless:true});
 const data={mode,from:new Date().toISOString(),turns:[],events:[],failures:[]};
 console.log(out);
 const save=()=>fs.writeFileSync(path.join(out,'browser.json'),JSON.stringify(data,null,2));
 try {
 const page=await browser.newPage({viewport:{width:480,height:914}});
 page.on('pageerror',e=>data.failures.push(e.name));
 page.on('response',r=>{
   if(!r.url().includes('/api/bank/')) return;
   const req=r.request(), obj=req.postDataJSON()||{};
   data.events.push([new URL(r.url()).pathname,obj.eventType||'',r.status(),obj.answerId||obj.messageId||obj.turnId||'']);
 });
 await page.goto(process.env.CARD_PHONE || 'http://127.0.0.1:29615');
 const btn=name=>page.getByRole('button',{name,exact:true});
 const list=mode==='D'?probes:mode==='F'?questions.slice(0,4):questions;
 for(const [i,[q,intent,domain]] of list.entries()){
   const response=page.waitForResponse(r=>r.url().endsWith('/api/bank/chat/stream'),{timeout:180000});
   if(i===4 || (mode==='D'&&i>0)){
     await page.getByPlaceholder('输入问题，智能解答').fill(q);
     await btn('发送').click();
   }else{
     await btn('更多示例').click();
     await btn(q).first().click();
   }
   const r=await response, body=r.request().postDataJSON();
   const row={session:body.session_id,user:body.userId,clientTurnId:body.clientTurnId,trace:r.headers()['x-trace-id'],intent,domain,city:body.city,status:r.status()};
   data.turns.push(row);save();
   await btn('发送').waitFor({state:'attached',timeout:185000});
   await btn('点赞').nth(i).waitFor({timeout:12000}).catch(()=>{});
   await page.waitForTimeout(800);
   row.ratings=await btn('点赞').count();
   row.cards=await page.locator('[data-result]').count();
   console.log(i+1,JSON.stringify(row));
   await page.screenshot({path:path.join(out,mode+(i+1)+'.png')});
   if(mode==='F' && i===3) {
      for(let attempt=0;attempt<2;attempt++){
        await page.locator('[data-result="POINTS_PRODUCT"] button').first().click({timeout:5000});
        await page.waitForTimeout(600);
        await btn('关闭').first().click({position:{x:10,y:20},timeout:5000});
      }
   }
   if(mode==='F' && i<3 && row.ratings>i){
      await btn(i<2?'点赞':'点踩').nth(i).click();
      await page.waitForTimeout(1300);
   }
   save();
 }
 data.to=new Date().toISOString();
 if(mode==='F'){
   save();
   // Five-minute closed window starting at the actual minute before this run.
   const open=Math.floor(Date.parse(data.from)/60000)*60000-120000;
   const close=open+Math.max(1,Math.ceil((Date.now()-open+2000)/300000))*300000;
   console.log('F01 close',new Date(close).toISOString());
   await page.waitForTimeout(close-Date.now()+18000);
   require('node:child_process').execFileSync('python',['-B','test/card_a/verify_card_b_metrics.py',
     new Date(open).toISOString(),new Date(close).toISOString(),
     '--feedback-only','--out',path.join(out,'f01.json')],{stdio:'inherit'});
   await btn('点赞').first().click();
   await btn('点踩').nth(1).click();
   await page.waitForTimeout(1600);
   data.changeTo=new Date().toISOString();
 }
 }finally{save(); await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
