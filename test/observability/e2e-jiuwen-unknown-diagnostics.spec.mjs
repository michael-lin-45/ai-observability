import fs from 'node:fs';
import { execFileSync } from 'node:child_process';
import { test, expect } from './legacy.auth.setup.mjs';
import { createE2EUser, grantSystemScope, loginAs } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

const save=(name,value)=>fs.writeFileSync(test.info().outputPath(name),JSON.stringify(value,null,2));
function sqlSummary() {
  const query="SELECT (SELECT COUNT(*) FROM spans WHERE system_key='UNKNOWN') AS span_count,"
    +"(SELECT COUNT(*) FROM logs WHERE system_key='UNKNOWN') AS log_count,"
    +"(SELECT COUNT(*) FROM obs_metric_rejection WHERE system_key='UNKNOWN') AS rejection_rows,"
    +"(SELECT COALESCE(SUM(count_value),0) FROM obs_metric_rejection WHERE system_key='UNKNOWN') AS rejection_attempts";
  const raw=execFileSync('java',['-Dfile.encoding=UTF-8','-Dh2.bindAddress=127.0.0.1','-cp',process.env.JIUWEN_NATIVE_H2_JAR,
    'org.h2.tools.Shell','-url',process.env.SPRING_DATASOURCE_URL,'-user','sa','-sql',query,'-list'],{encoding:'utf8'});
  expect(raw).not.toMatch(/^Error:/m);
  return Object.fromEntries(Object.entries(parseH2List(raw,{requireEventId:false})[0]).map(([key,value])=>[key,Number(value)]));
}
test('TC-UI-02 admin independent region is lazy and matches persisted UNKNOWN SQL, not a business grant', async ({page,request})=>{
  test.setTimeout(90000);
  let unknownRequests=0;
  page.on('request',request=>{if(new URL(request.url()).pathname.endsWith('/admin/unknown-observations')) unknownRequests++;});
  await page.goto('/catalog',{waitUntil:'domcontentloaded'});
  const region=page.getByTestId('unknown-diagnostics');await expect(region).toBeVisible();
  expect(unknownRequests).toBe(0);
  const response=page.waitForResponse(r=>new URL(r.url()).pathname.endsWith('/admin/unknown-observations'));
  await region.locator('summary').click();
  expect((await response).status()).toBe(200);
  await expect(region).not.toContainText('正在读取诊断',{timeout:15000});
  await expect(region).not.toContainText('诊断暂不可用');
  const snapshot=(await (await request.get('/api/v1/admin/unknown-observations')).json()).data;
  expect(snapshot.summary).toEqual(sqlSummary());expect(snapshot.summary.span_count).toBeGreaterThan(0);
  expect(snapshot.snapshot).toBe('PERSISTED_ONLY');expect(snapshot.top.length).toBeGreaterThan(0);
  for(const row of snapshot.top) await expect(region).toContainText(row.source_name);
  const me=(await (await request.get('/api/v1/auth/me')).json()).data;
  expect(me.readableSystemKeys).not.toContain('UNKNOWN');
  const rejections=(await (await request.get('/api/v1/admin/metric-rejections')).json()).data;
  expect(rejections.rows.some(row=>row.system_key==='UNKNOWN')).toBe(false);
  await page.getByTestId('system-scope-selector').locator('.ant-select-selector').click();
  await expect(page.getByRole('option',{name:'UNKNOWN',exact:true})).toHaveCount(0);
  await page.keyboard.press('Escape');
  await page.screenshot({path:test.info().outputPath('unknown-admin.png'),fullPage:true});
  save('unknown-admin.json',{snapshot,registeredBusinessScopeExcludesUnknown:true,lazyUnknownRequests:unknownRequests});
});
test('TC-UI-02 viewer original page has no UNKNOWN region/request and API stays 403',async ({browser,request})=>{
  test.setTimeout(90000);
  const created=await createE2EUser(request,{prefix:'unknown-copy-viewer'});
  expect(created.response.status()).toBe(200);
  const user=(await created.response.json()).data;
  expect((await grantSystemScope(request,user.id,'mbank-demo')).status()).toBe(200);
  // legacy worker supplies admin storageState as a default; this negative leg must start anonymous.
  const context=await browser.newContext({baseURL:process.env.OBS_UI_BASE_URL,storageState:{cookies:[],origins:[]}});
  try {
    const page=await context.newPage();let requests=0;
    page.on('request',r=>{if(new URL(r.url()).pathname.endsWith('/admin/unknown-observations'))requests++;});
    await loginAs(page,created.username,created.password);
    await page.goto('/trace',{waitUntil:'domcontentloaded'});
    await expect(page.getByTestId('source-governance-panel')).toBeVisible();
    await expect(page.getByTestId('unknown-diagnostics')).toHaveCount(0);
    expect(requests).toBe(0);
    expect((await context.request.get('/api/v1/admin/unknown-observations')).status()).toBe(403);
    expect((await context.request.get('/api/v1/traces?systemKey=UNKNOWN')).status()).toBe(403);
    const rows=(await (await context.request.get('/api/v1/traces')).json()).data;
    expect(rows.content.every(row=>row.system_key!=='UNKNOWN')).toBe(true);
    save('unknown-viewer.json',{noDiagnosticDom:true,unknownRequests:requests,diagnosticHttp:403,businessUnknownHttp:403});
    await page.screenshot({path:test.info().outputPath('unknown-viewer.png'),fullPage:true});
  }finally{await context.close();}
});
