const {chromium}=require(process.env.PW_CORE);
const fs=require('node:fs'),path=require('node:path');
const work=process.env.CARD_WORK,base='http://127.0.0.1:29605';
const data=JSON.parse(fs.readFileSync(path.join(process.argv[2],'browser.json'),'utf8'));
const sid=data.turns[0].session;
(async()=>{
 const b=await chromium.launch({headless:true});
 const out=path.join(process.argv[2],'platform');
 fs.mkdirSync(out,{recursive:true});
 try{
 const p=await b.newPage({locale:"zh-CN",viewport:{width:1536,height:960}});
 await p.goto(base+'/login',{waitUntil:'networkidle'});
 await p.locator('#login-username').fill('cardadmin');
 await p.locator('#login-password').fill(fs.readFileSync(path.join(work,'private/admin'),'utf8').trim());
 await p.locator('#login-password').press('Enter');
 await p.waitForURL(url=>!url.pathname.endsWith('/login'));
 const system='?systemKey=credit-card-jiuwen-java';
 for(const page of ['session','logs','catalog','insight']){
  await p.goto(base+'/'+page+system+(['session','logs'].includes(page)?'&producer=card-gateway&sessionId='+sid:''),{waitUntil:'networkidle'});
  await p.waitForTimeout(1200);
  if(page==='session' && await p.getByTestId('turn-aux').count()){
   await p.getByTestId('turn-aux').first().scrollIntoViewIfNeeded();
   console.log('aux',await p.getByTestId('turn-aux').allTextContents());
  }
  console.log(page,(await p.locator('body').innerText()).slice(0,160));
  await p.screenshot({path:path.join(out,page+'.png')});
  if(page==='insight'){
   for(const label of ['Agent 性能','Token 用量','外部调用','用户满意度']){
     const tab=p.getByText(label,{exact:true}).first();
     if(!await tab.count())throw new Error('missing tab '+label);
     await tab.click();await p.waitForTimeout(1800);
     await p.screenshot({path:path.join(out,label+'.png')});
   }
  }
 }
 }finally{await b.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
