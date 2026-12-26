// Real IntersectionObserver on the observe-mode Vite build, isolated from event delivery.
const {chromium}=require(process.env.PW_CORE);
const assert=require('node:assert/strict');
(async()=>{
  const browser=await chromium.launch();
  try {
    const page=await browser.newPage();
    await page.route('**/api/bank/**',route=>route.fulfill({json:{mode:'observe',capabilities:{}}}));
    await page.goto('http://127.0.0.1:29615',{waitUntil:'networkidle'});
    const result=await page.evaluate(async()=>{
      const {Card}=await import('/src/observability/Controls.tsx');
      const reactUrl=performance.getEntriesByType('resource').map(r=>r.name).find(n=>n.includes('/deps/react.js?'));
      const clientUrl=performance.getEntriesByType('resource').map(r=>r.name).find(n=>n.includes('/deps/react-dom_client.js?'));
      const {createElement:h}=await import(reactUrl).then(m=>m.default);
      const {createRoot}=await import(clientUrl).then(m=>m.default);
      const seen=[];
      const session={track:(event,item)=>seen.push([event,item.position])};
      const host=document.createElement('div');
      host.style.cssText='position:fixed;top:0;left:0;width:110px;z-index:10000;background:white';
      document.body.appendChild(host);
      const root=createRoot(host);
      root.render([49,50,100].map(n=>h('div',{key:n,style:{height:n,width:100,overflow:'hidden'}},
        h(Card,{session,item:{_tracking:{position:n,cardType:'test'}}},h('div',{style:{height:100,width:100}})))));
      await new Promise(resolve=>setTimeout(resolve,600));
      root.unmount();
      return seen.sort((a,b)=>a[1]-b[1]);
    });
    assert.deepEqual(result,[50,100].map(n=>['mbank_result_card_impression',n]));
    console.log(JSON.stringify(result));
  }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
