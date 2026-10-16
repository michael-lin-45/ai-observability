import { test, expect } from './legacy.auth.setup.mjs';

test('Trace list does not load three-view detail modules until an actual drawer is opened',async ({page},testInfo)=>{
  test.setTimeout(60000);
  const heavy=[];
  page.on('request',request=>{
    const pathname=new URL(request.url()).pathname;
    if(/\/(GraphRunView|WaterfallView|InspectorPanel)\.jsx$/.test(pathname))heavy.push(pathname);
  });
  await page.goto('/trace',{waitUntil:'domcontentloaded'});
  await expect(page.getByTestId('trace-open-detail').first()).toBeVisible({timeout:30000});
  expect(heavy,'a closed drawer must not hold list-module evaluation/query dispatch behind three-view loading').toEqual([]);
  const opener=page.getByTestId('trace-open-detail').first();
  await opener.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByTestId('trace-drawer')).toBeVisible({timeout:30000});
  await expect.poll(()=>heavy.length).toBe(3);
  await page.keyboard.press('Escape');
  await expect(page.getByTestId('trace-drawer')).toHaveCount(0);
  await expect(opener).toBeFocused();
  await testInfo.attach('lazy-three-view-modules',{body:JSON.stringify({modulesAfterOpen:heavy}),contentType:'application/json'});
});

test('failed detail-module download keeps Trace list, exposes honest reload and Close restores opener',async ({page})=>{
  test.setTimeout(60000);
  await page.route('**/TraceDetailDrawer.jsx*',route=>route.abort('failed'));
  await page.goto('/trace',{waitUntil:'domcontentloaded'});
  const opener=page.getByTestId('trace-open-detail').first();await expect(opener).toBeVisible({timeout:30000});
  await opener.click();
  const failure=page.getByRole('dialog',{name:'链路详情加载失败'});
  await expect(failure).toBeVisible();
  await expect(opener).toBeVisible();
  await expect(failure.getByRole('button',{name:'重新加载页面'})).toBeVisible();
  await failure.getByRole('button',{name:'关闭',exact:true}).click();
  await expect(failure).toHaveCount(0);await expect(opener).toBeFocused();
});

test('failed deep-link module keeps canonical Session Replay return identity',async ({page,request})=>{
  test.setTimeout(60000);
  const traces=(await (await request.get('/api/v1/traces?systemKey=native-jiuwen')).json()).data.content;
  const sessions=(await (await request.get('/api/v1/sessions?systemKey=native-jiuwen')).json()).data.content;
  expect(traces.length).toBeGreaterThan(0);
  const owner=sessions.find(row=>row.sessionId&&row.producer&&row.systemKey==='native-jiuwen');
  expect(owner).toBeTruthy();
  const query=new URLSearchParams({traceId:traces[0].traceId,systemKey:'native-jiuwen',returnTo:'session',
    returnSessionId:owner.sessionId,returnSystemKey:owner.systemKey,returnProducer:owner.producer});
  await page.route('**/TraceDetailDrawer.jsx*',route=>route.abort('failed'));
  await page.goto('/trace?'+query,{waitUntil:'domcontentloaded'});
  const failure=page.getByRole('dialog',{name:'链路详情加载失败'});
  await expect(failure).toBeVisible({timeout:30000});
  await failure.getByRole('button',{name:'关闭',exact:true}).click();
  await expect(page).toHaveURL(/\/session\?restoreSessionId=/);
  const restored=new URL(page.url()).searchParams;
  expect(restored.get('restoreSessionId')).toBe(owner.sessionId);
  expect(restored.get('systemKey')).toBe(owner.systemKey);
  expect(restored.get('producer')).toBe(owner.producer);
});

test('pending detail download supports Escape and ignores the later rejected chunk after Close',async ({page})=>{
  test.setTimeout(60000);
  let release;
  await page.route('**/TraceDetailDrawer.jsx*',route=>new Promise(resolve=>{
    release=async()=>{await route.abort('failed');resolve();};
  }));
  try {
    await page.goto('/trace',{waitUntil:'domcontentloaded'});
    const opener=page.getByTestId('trace-open-detail').first();await expect(opener).toBeVisible({timeout:30000});
    await opener.click();
    const pending=page.getByRole('dialog',{name:'链路详情加载中'});
    await expect(pending).toBeVisible();await expect(pending.getByRole('button',{name:'关闭'})).toBeFocused();
    await page.keyboard.press('Escape');
    await expect(pending).toHaveCount(0);await expect(opener).toBeFocused();
    await release();release=null;
    await expect(page.getByRole('dialog',{name:'链路详情加载失败'})).toHaveCount(0);
    await expect(opener).toBeVisible();
  }finally{if(release)await release();}
});
