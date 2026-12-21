import fs from 'node:fs';
import crypto from 'node:crypto';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl, postJson } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

// Real platform HTTP/SQL/DOM contracts. Native business runs are separate evidence.
const traceOnly = 'local46-traces-only';
const attr = (key, value) => ({ key, value: { stringValue: value } });
const save = (name, data) => fs.writeFileSync(test.info().outputPath(name), JSON.stringify(data, null, 2));
const flatten = nodes => (nodes || []).flatMap(n => [n, ...flatten(n.children)]);

test('TC-UI-06 probe: unchanged fixed pre-profile dashboard inventory and actual global configuration fallback', async ({ page, request }) => {
  test.setTimeout(90000);
  const file='observability/backend/src/main/java/com/observability/display/DefaultDisplayConfigFactory.java';
  const baseline=execFileSync('git',['show','92afed9:'+file],{encoding:'utf8'});
  const current=fs.readFileSync(file,'utf8');
  assert.equal(current.replaceAll('\r\n','\n'),baseline.replaceAll('\r\n','\n'));
  const ids=[...new Set(baseline.match(/[A-Z]{3}-\d{3}/g))].sort();
  expect(ids).toHaveLength(21); // Actual pinned source; legacy prose said 19. Ruling remains explicit.
  const response=await request.get('/api/v1/display-config');expect(response.status()).toBe(200);
  const global=(await response.json()).data;
  for(const systemKey of ['native-jiuwen','java-jiuwen']){
    const scoped=await request.get('/api/v1/display-config',{params:{systemKey}});expect(scoped.status()).toBe(200);
    expect((await scoped.json()).data).toEqual(global);
  }
  await page.goto(absoluteAppUrl('/dashboard'),{waitUntil:'domcontentloaded'});
  const cardCount=global.dashboard.zones.filter(z=>!z.hidden&&z.kind!=='diagnosis').reduce((n,z)=>n+(z.cards||[]).length,0);
  expect(cardCount).toBeGreaterThan(0);
  await expect(page.locator('main [data-source-status]')).toHaveCount(cardCount,{timeout:30000});
  await expect(page.getByTestId('metric-card-skeleton')).toHaveCount(0);
  save('dashboard-global-fallback.json',{baselineCommit:'92afed9',defaultInventory:ids,actualInventoryCount:ids.length,
    legacyProseCount:19,defaultFactoryUnchanged:true,global,renderedCards:cardCount,criterionRuling:'PENDING_USER'});
  await page.screenshot({path:test.info().outputPath('dashboard-global-fallback.png'),fullPage:true});
});

test('OJ-JAVA-03: three declared wire aliases canonicalize and conflicting aliases are durably rejected', async ({ request }) => {
  test.setTimeout(90000);
  const evidence = [];
  for (const key of ['session.id','openjiuwen.session.id','conversation_id']) {
    const sid='local46-java-alias-'+crypto.randomBytes(7).toString('hex'), traceId=crypto.randomBytes(16).toString('hex');
    const end=BigInt(Date.now())*1000000n;
    const payload={resourceSpans:[{resource:{attributes:[attr('service.name','java-jiuwen-e2e'),
      attr('producer_flavor','oj-java-develop'),attr('service_language','java'),
      attr('source_schema',key==='conversation_id'?'java-http-v1':'otlp-json-v1')]},scopeSpans:[{spans:[{
      traceId,spanId:crypto.randomBytes(8).toString('hex'),name:'agent.invoke alias acceptance',kind:1,status:{code:1},
      startTimeUnixNano:String(end-10000000n),endTimeUnixNano:String(end),attributes:[attr(key,sid),attr('gen_ai.span.type','agent')]
    }]}]}]};
    const accepted=await machine('/api/v1/traces',payload);
    expect(accepted.data).toMatchObject({parsed:1,failed:0});
    const rows=sql(`SELECT system_key,attributes FROM spans WHERE trace_id='${traceId}'`);
    expect(rows).toHaveLength(1); expect(rows[0].system_key).toBe('java-jiuwen');
    expect(JSON.parse(rows[0].attributes)['session.id']).toBe(sid);
    const response=await request.get('/api/v1/traces/'+traceId);
    expect(response.status()).toBe(200);
    const detail=(await response.json()).data;
    expect(flatten(detail.spanTree)[0].attributes['session.id']).toBe(sid);
    evidence.push({key,sid,traceId,accepted,rows,detail});
    const bad=structuredClone(payload),badTrace=crypto.randomBytes(16).toString('hex');
    const span=bad.resourceSpans[0].scopeSpans[0].spans[0];span.traceId=badTrace;
    span.attributes.push(attr(key==='session.id'?'openjiuwen.session.id':'session.id','conflicting-'+sid));
    const rejected=await machine('/api/v1/traces',bad);
    expect(rejected.data.parsed).toBe(0);
    expect(sql(`SELECT COUNT(*) AS n FROM spans WHERE trace_id='${badTrace}'`)[0].n).toBe('0');
    const quarantined=sql(`SELECT reason_code FROM observation_identity_quarantine WHERE system_key='java-jiuwen' AND payload_json LIKE '%${badTrace}%'`);
    expect(quarantined).toEqual([{reason_code:'CONFLICTING_SESSION_ALIAS'}]);
    evidence.push({key,badTrace,rejected,quarantined});
  }
  save('java-three-aliases.json',{evidence,legacyUnderscoreCanonical:false,policy:'00 R-28'});
});
function sql(query) {
  const raw = execFileSync('java', ['-Dfile.encoding=UTF-8', '-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql', query, '-list'], { encoding: 'utf8' });
  expect(raw).not.toMatch(/^Error:/m);
  return parseH2List(raw, { requireEventId: false });
}
async function machine(route, body, status = 200) {
  let response;
  try {
    response = await fetch(new URL(route, process.env.OBS_UI_BASE_URL), {
      method: 'POST', headers: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}`, 'Content-Type': 'application/json' },
      body: JSON.stringify(body), signal: AbortSignal.timeout(20000),
    });
  } catch { throw new Error('LOCAL46 transport failed; credentials omitted'); }
  expect(response.status).toBe(status);
  return response.json();
}
async function choose(page, system) {
  await page.getByTestId('system-scope-selector').locator('.ant-select-selector').click();
  await page.getByRole('option', { name: system, exact: true }).click();
  await expect(page.getByTestId('system-scope-selector')).toContainText(system);
}
async function panel(page) {
  const node = page.getByTestId('source-governance-panel');
  await expect(node).toBeVisible();
  if ((await node.getAttribute('open')) === null) await node.locator('summary').click();
  await expect(node).not.toContainText('正在读取来源状态', { timeout: 30000 });
  await expect(node).not.toContainText('来源状态暂不可用');
  return node;
}

test('LOCAL46 readiness: real authorized profile exposes all 21 candidates and unresolved duration never becomes a value', async ({ page, request }) => {
  test.setTimeout(90000);
  await page.goto(absoluteAppUrl('/catalog'), { waitUntil: 'domcontentloaded' });
  await choose(page, 'native-jiuwen');
  const source = await panel(page);
  // section has an accessible label even though it is not a generic named div.
  const table = source.locator('section[aria-label="映射候选 openjiuwen-v1"]');
  await expect(table.locator('tbody tr')).toHaveCount(21);
  const duration = table.locator('tr').filter({ hasText: 'jiuwenclaw.request.duration' });
  await expect(duration).toContainText('WAITING_CATALOG_ID');
  await expect(duration).toContainText('WAITING_SOURCE');
  const response = await request.get('/api/v1/source-capabilities?systemKey=native-jiuwen');
  expect(response.status()).toBe(200);
  const data = (await response.json()).data;
  expect(data.applied_systems).toEqual(['native-jiuwen']);
  expect(data.metric_dispositions['openjiuwen-v1']).toHaveLength(21);
  save('source-dispositions.json', { data, boundary: 'approved mapping inventory, not 21 native emissions' });
  await page.screenshot({ path: test.info().outputPath('source-dispositions.png'), fullPage: true });
});

test('TC-UI-01: explicitly registered trace-only source shows waiting metrics, never fabricated zeros', async ({ page, request }) => {
  test.setTimeout(90000);
  const transport=[];
  page.on('requestfailed', query => {const u=new URL(query.url());if(u.pathname.startsWith('/api/v1/')){
    transport.push({path:u.pathname,systemKey:u.searchParams.get('systemKey'),failed:query.failure()?.errorText});save('trace-only-transport.json',transport);
  }});
  page.on('response', async response => {const u=new URL(response.url());if(u.pathname==='/api/v1/metrics/query/batch'){
    try{const body=await response.json();transport.push({path:u.pathname,status:response.status(),request:response.request().postDataJSON(),body});save('trace-only-transport.json',transport);}catch{}
  }});
  const end = BigInt(Date.now()) * 1000000n, traceId = crypto.randomBytes(16).toString('hex');
  await machine('/api/v1/traces', { resourceSpans: [{ resource: { attributes: [attr('service.name', 'local46-traces-only-agent')] },
    scopeSpans: [{ spans: [{ traceId, spanId: crypto.randomBytes(8).toString('hex'), name: 'agent.invoke trace-only',
      startTimeUnixNano: String(end - 10000000n), endTimeUnixNano: String(end), status: { code: 1 } }] }] }] });
  expect(sql("SELECT COUNT(*) AS n FROM metric_fact WHERE system_key='local46-traces-only'")[0].n).toBe('0');
  await page.goto(absoluteAppUrl('/catalog?metricId=RUN-005'), { waitUntil: 'domcontentloaded' });
  await choose(page, traceOnly);
  const source = await panel(page);
  const declaration = source.locator(`section[aria-label="来源 ${traceOnly}"]`);
  await expect(declaration).toContainText('WAITING_SOURCE');
  await expect(declaration).toContainText('UPSTREAM_SIGNAL_ABSENT');
  await expect(page.getByTestId('query-count')).toHaveText('96/96', { timeout: 30000 });
  const tile = page.getByRole('button', { name: /^查看 RUN-005 / });
  await expect(tile).toContainText('待数据源');
  await expect(tile.getByTestId('metric-value')).toHaveText(/—/);
  const to = new Date().toISOString(), from = new Date(Date.now() - 86400000).toISOString();
  const result = await postJson(request, '/api/v1/metrics/query/batch', { metricIds: ['RUN-005'], from, to, step: '5m', systemKey: traceOnly });
  expect(result.status()).toBe(200);
  const body = await result.json();
  expect(JSON.stringify(body)).toContain('WAITING_SOURCE');
  expect(sql("SELECT COUNT(*) AS n FROM metric_fact WHERE system_key='local46-traces-only'")[0].n).toBe('0');
  save('trace-only-metrics.json', { traceId, body, metricFactRows: 0, studioEvidence: false });
  await page.screenshot({ path: test.info().outputPath('trace-only-metrics.png'), fullPage: true });
});

test('TC-UI-03: actual unmapped Top-N names and counts equal the scoped SQL rejection ledger', async ({ page, request }) => {
  test.setTimeout(90000);
  const name = 'local46.unmapped.' + crypto.randomBytes(6).toString('hex');
  const at = String(BigInt(Date.now()) * 1000000n);
  for (let i = 0; i < 3; i++) await machine('/api/v1/metrics', { resourceMetrics: [{ resource: { attributes: [attr('service.name', 'local46-traces-only-agent')] },
    scopeMetrics: [{ metrics: [{ name, gauge: { dataPoints: [{ asDouble: 7, timeUnixNano: at }] } }] }] }] });
  const response = await request.get('/api/v1/admin/metric-rejections?systemKey='+traceOnly);
  expect(response.status()).toBe(200);
  const data = (await response.json()).data;
  const rows = sql("SELECT system_key,source_metric_name,reason,count_value FROM obs_metric_rejection WHERE system_key='local46-traces-only' AND reason='UNMAPPED' ORDER BY count_value DESC");
  const own = rows.find(row => row.source_metric_name === name);
  expect(Number(own?.count_value)).toBe(3);
  const expected = data.rows.filter(r => r.reason === 'UNMAPPED').sort((a,b) => Number(b.count_value) - Number(a.count_value)).slice(0,10);
  for (const row of data.rows.filter(r => r.reason === 'UNMAPPED')) {
    expect(Number(rows.find(r => r.source_metric_name === row.source_metric_name)?.count_value)).toBe(Number(row.count_value));
  }
  await page.goto(absoluteAppUrl('/dashboard'), { waitUntil: 'domcontentloaded' });
  await choose(page, traceOnly);
  const source = await panel(page), top = source.locator('section[aria-label="未映射 Top-N"]');
  await expect(top.locator('tbody tr')).toHaveCount(expected.length);
  for (let i=0;i<expected.length;i++) {
    const cells = top.locator('tbody tr').nth(i).locator('td');
    await expect(cells.nth(0)).toHaveText(traceOnly);
    await expect(cells.nth(1)).toHaveText(expected[i].source_metric_name);
    await expect(cells.nth(2)).toHaveText(String(expected[i].count_value));
  }
  save('unmapped-topn.json', { injectedName: name, rows, expected, data, actualIngestCount: 3 });
  await page.screenshot({ path: test.info().outputPath('unmapped-topn.png'), fullPage: true });
});

test('OJ-JAVA-02/05 and TC-UI-04/SEC-11: equivalent cross-language governed bodies, real replay and long-text layout', async ({ page, request }) => {
  test.setTimeout(180000);
  const pii = '手机号13800138000 身份证110101199001011234 银行卡6222021234567890 密钥sk-local46fixtureNOTREAL';
  const masked = '手机号138****8000 身份证110***********1234 银行卡6222 **** **** 7890 密钥[REDACTED_KEY]';
  const ordinary = 'LOCAL46普通正文：客户询问余额，不含隐私。';
  const long = JSON.stringify([{ role: 'user', content: ordinary + '长正文可换行内容。'.repeat(300) + pii }]);
  const equivalents = [];
  for (const language of ['python', 'java']) {
    const system = language === 'java' ? 'java-jiuwen' : 'native-jiuwen';
    const producer = language === 'java' ? 'java-jiuwen-e2e' : 'native-jiuwen-e2e';
    const sid = 'local46-body-' + crypto.randomBytes(8).toString('hex'), traceId = crypto.randomBytes(16).toString('hex');
    const spanId = crypto.randomBytes(8).toString('hex'), rootId = crypto.randomBytes(8).toString('hex'), end = BigInt(Date.now()) * 1000000n;
    const attributes = [attr('session.id', sid), attr('gen_ai.operation.name', 'chat'),
      attr('gen_ai.prompt', long), attr('gen_ai.completion', JSON.stringify([{ role:'assistant',content:ordinary + pii }]))];
    const input = { resourceSpans: [{ resource: { attributes: [attr('service.name', producer),
      attr('producer_flavor', language === 'java' ? 'oj-java-develop' : 'oj-python-highcode'), attr('service_language', language), attr('source_schema','otlp-json-v1')] },
      scopeSpans: [{ spans: [{ traceId,spanId:rootId,name:'agent.invoke local46-governed-body',kind:1,status:{code:1},
        startTimeUnixNano:String(end-200000000n),endTimeUnixNano:String(end),attributes:[attr('session.id',sid),attr('gen_ai.span.type','agent')] },
        { traceId,spanId,parentSpanId:rootId,name:'llm.call local46-governed-body',kind:3,status:{code:1},
        startTimeUnixNano:String(end-100000000n),endTimeUnixNano:String(end),attributes }] }] }] };
    const ingested = await machine('/api/v1/traces', input); expect(ingested.data).toMatchObject({ parsed:2,failed:0 });
    const rows = sql(`SELECT span_id,system_key,attributes FROM spans WHERE trace_id='${traceId}'`);
    expect(rows).toHaveLength(2); expect(rows.every(row=>row.system_key===system)).toBe(true);
    const stored = JSON.parse(rows.find(row=>row.span_id===spanId).attributes);
    // Separate normal body payload. Do not put a contradictory plain-text message
    // alias on the long JSON prompt span: standard input.messages has precedence.
    const ordinaryTrace = crypto.randomBytes(16).toString('hex');
    const normal = structuredClone(input), normalSpan = normal.resourceSpans[0].scopeSpans[0].spans[1];
    normal.resourceSpans[0].scopeSpans[0].spans=[normalSpan]; delete normalSpan.parentSpanId;
    normalSpan.traceId = ordinaryTrace; normalSpan.spanId = crypto.randomBytes(8).toString('hex');
    normalSpan.attributes = [attr('session.id', sid), ...['gen_ai.input.messages','gen_ai.output.messages','gen_ai.tool.result','gen_ai.system_instructions'].map(key => attr(key, ordinary))];
    expect((await machine('/api/v1/traces', normal)).data).toMatchObject({parsed:1,failed:0});
    const normalStored = JSON.parse(sql(`SELECT attributes FROM spans WHERE trace_id='${ordinaryTrace}'`)[0].attributes);
    for (const key of ['gen_ai.input.messages','gen_ai.output.messages','gen_ai.tool.result','gen_ai.system_instructions']) expect(normalStored[key]).toBe(ordinary);
    expect(stored['gen_ai.prompt']).toContain(masked); expect(stored['gen_ai.prompt']).not.toContain(pii);
    expect(stored['gen_ai.completion']).toContain(masked);
    const queried = await request.get('/api/v1/traces/'+traceId); expect(queried.status()).toBe(200);
    const detail = (await queried.json()).data, span = flatten(detail.spanTree).find(s => s.spanId === spanId);
    expect(span.spanKind).toBe('GEN_AI'); expect(detail.totalDurationMs).toBe(200);
    const event = { schema_version:'1.0',event_id:'local46-event-'+crypto.randomBytes(8).toString('hex'),
      event_type:'TURN_COMPLETED',occurred_at:new Date().toISOString(),producer,session_id:sid,turn_id:'turn-1',sequence:1,
      trace_id:traceId,status:'COMPLETED',safe_projection:{input_summary:ordinary,output_summary:ordinary} };
    await machine('/api/v1/sessions/events',event,202);
    await page.goto(absoluteAppUrl(`/session?sessionId=${sid}&systemKey=${system}&producer=${producer}`),{waitUntil:'domcontentloaded'});
    await expect(page.getByRole('dialog',{name:'会话回放',exact:true})).toContainText(ordinary);
    await page.screenshot({path:test.info().outputPath(language+'-replay.png'),fullPage:true});
    await page.goto(absoluteAppUrl(`/trace?traceId=${traceId}&systemKey=${system}`),{waitUntil:'domcontentloaded'});
    await expect(page.getByTestId('tvd-trace-id')).toHaveText(traceId,{timeout:30000});
    // Root inspector correctly displays business Replay input, not the physical
    // model prompt. Select the actual child LLM for the full governed message.
    await page.locator(`.tvd-row[data-id="${spanId}"] .tvd-structure-cell`).click();
    await page.getByTestId('tvd-dtab-in').click();
    await expect(page.getByTestId('tvd-io-current')).toContainText(ordinary);
    await expect(page.getByTestId('tvd-io-current')).toContainText(masked);
    for (const width of [1280,900]) {
      await page.setViewportSize({width,height:900});
      await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),{timeout:10000}).toBe(true);
      await page.screenshot({path:test.info().outputPath(language+'-body-'+width+'.png'),fullPage:true});
    }
    equivalents.push({ language,system,sid,traceId,stored,normalStored,ordinaryTrace,spanKind:span.spanKind,durationMs:detail.totalDurationMs });
  }
  for (const key of ['gen_ai.prompt','gen_ai.completion']) expect(equivalents[0].stored[key]).toBe(equivalents[1].stored[key]);
  expect(equivalents[0].normalStored['gen_ai.input.messages']).toBe(equivalents[1].normalStored['gen_ai.input.messages']);
  expect(equivalents.map(e=>e.stored['obs.identity.service_language'])).toEqual(['python','java']);
  expect(equivalents[0].stored['obs.identity.producer_flavor']).not.toBe(equivalents[1].stored['obs.identity.producer_flavor']);
  save('governed-cross-language-bodies.json',{ equivalents,syntheticContract:true,nativeRuntimeEvidence:false });
});
