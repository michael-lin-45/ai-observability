const {chromium}=require(process.env.PW_CORE);
const fs=require('node:fs'),path=require('node:path');
const out=path.join(process.env.CARD_WORK,'compat-'+Date.now());
fs.mkdirSync(out);
console.log(out);
(async()=>{
 const b=await chromium.launch({headless:true});
 try{
 for(const port of (process.argv.length>2 ? process.argv.slice(2).map(Number) : [29649,29647,29645,29615])){
  const p=await b.newPage({viewport:{width:390,height:844}});
  const sample={events:[],errors:[],checks:[]};
  const save=()=>fs.writeFileSync(path.join(out,port+'.json'),JSON.stringify(sample,null,2));
  p.on('pageerror',e=>sample.errors.push(e.name));
  p.on('response',r=>{
    const url=new URL(r.url());if(!url.pathname.startsWith('/api/')) return;
    sample.events.push([url.pathname,r.status(),r.headers()['x-trace-id']||'']);
  });
  const btn=name=>p.getByRole('button',{name,exact:true});
  const send=async(q)=>{
    await btn(q).first().click();
    await btn('发送').waitFor({state:'attached',timeout:140000});
    await p.waitForTimeout(1800);
  };
  try{
   await p.goto('http://127.0.0.1:'+port);
   await btn('我的积分能换什么').waitFor();
   await p.screenshot({path:path.join(out,port+'-home.png')});
   if(port===29615){
     await btn('更多示例').click();
     await send('帮我查一下信用卡积分余额');
     const follow=p.getByRole('button',{name:/推荐.*兑换好物/}).first();
     if(await follow.count()) {
       await send((await follow.innerText()).trim());
       sample.checks.push('follow-up');
     }
     await p.screenshot({path:path.join(out,port+'-flow.png')});
   }else{
    for(const q of ['我的积分能换什么','推荐几个热门活动呗','帮我找咖啡优惠','有没有接送机权益']){
     await send(q);
     const text=await p.locator('body').innerText();
     const check={q,characters:text.length,error:/失败|异常|暂时无法|稍后再试/.test(text)};
     if(q.startsWith('我的积分')){
       const product=p.locator('button').filter({hasText:/[0-9] 积分/}).first();
       if(await product.count()) {await product.click();await p.waitForTimeout(600);check.balance=!!await btn('确认兑换').count()}
     }
     if(q.startsWith('推荐')){
       const activity=btn('去参加').first();
       if(await activity.count()){await activity.click();check.details=true}
     }
     sample.checks.push(check);
     await p.screenshot({path:path.join(out,port+'-'+q+'.png')});
     if(await btn('关闭').count())await btn('关闭').first().click({position:{x:8,y:20},timeout:1200}).catch(()=>{});
     await btn('回到首页').first().click({timeout:2000}).catch(()=>p.reload());
     save();
    }
    if(port!==29645) {
      await btn('有没有接送机权益').click();
      await btn('停止').click({timeout:2500});
      await btn('发送').waitFor({state:'attached'});
      sample.checks.push('stop');
    }
   }
  } catch(err){sample.errors.push(err.message.slice(0,120))}
  console.log(port,sample.checks.length,sample.errors);
  save();await p.close();
 }
 }finally{await b.close()}
})();
