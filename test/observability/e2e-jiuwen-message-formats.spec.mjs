import fs from 'node:fs';
import { randomBytes } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';
const attr = (key, value) => ({ key, value: { stringValue: value } });
function stored(traceId) {
  if (!/^[a-f0-9]{32}$/.test(traceId)) throw new Error('Unsafe fixture identity');
  const raw = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql',
    `SELECT span_id,system_key,attributes FROM spans WHERE trace_id='${traceId}' ORDER BY span_id`, '-list'], { encoding: 'utf8' });
  expect(raw).not.toMatch(/^Error:/m); return parseH2List(raw, { requireEventId: false });
}
const cases = [
  { name: 'historical-python-repr', flavor: 'oj-python-highcode', language: 'python', format: 'PYTHON_REPR',
    prompt: "[{'role':'system','content':'format contract rules'}, {'role':'user','content':'format balance query','optional':None}]",
    completion: "{'outputs':[{'role':'assistant','content':'format balance answer'}], 'internal':'not-a-message'}", ok: true },
  { name: 'current-python-json', flavor: 'oj-python-highcode', language: 'python', format: 'JSON',
    prompt: '[{"role":"user","content":"format balance query"}]', completion: '[{"role":"assistant","content":"format balance answer"}]', ok: true },
  { name: 'java-json', flavor: 'oj-java-develop', language: 'java', format: 'JSON',
    prompt: '[{"role":"user","content":"format balance query"}]', completion: '[{"role":"assistant","content":"format balance answer"}]', ok: true },
  { name: 'java-repr-rejected', flavor: 'oj-java-develop', language: 'java',
    prompt: "[{'role':'user','content':'format balance query'}]", completion: "[{'role':'assistant','content':'format balance answer'}]", ok: false },
];
for (const c of cases) test('OJ-TRACE-05 actual ingest/SQL/query/Inspector: ' + c.name, async ({ page, request }) => {
  test.setTimeout(90000);
  const traceId = randomBytes(16).toString('hex'), spanId = randomBytes(8).toString('hex'), end = BigInt(Date.now()) * 1000000n;
  let response;
  try { response = await fetch(new URL('/api/v1/traces', process.env.OBS_UI_BASE_URL), { method: 'POST',
    headers: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}`, 'Content-Type': 'application/json' },
    body: JSON.stringify({ resourceSpans: [{ resource: { attributes: [attr('service.name', 'native-jiuwen-e2e'),
      attr('producer_flavor', c.flavor), attr('service_language', c.language), attr('source_schema', 'otlp-json-v1')] },
      scopeSpans: [{ scope: { name: 'synthetic-message-format-contract' }, spans: [{ traceId, spanId, name: 'llm.call format-contract',
        kind: 3, status: { code: 1 }, startTimeUnixNano: String(end - 100000000n), endTimeUnixNano: String(end),
        attributes: [attr('gen_ai.operation.name', 'chat'), attr('gen_ai.prompt', c.prompt), attr('gen_ai.completion', c.completion)] }] }] }] }),
    signal: AbortSignal.timeout(20000) }); }
  catch { throw new Error('Message format contract transport failed; credentials omitted'); }
  expect(response.status).toBe(200); expect((await response.json()).data).toMatchObject({ parsed: 1, failed: 0 });
  const before = stored(traceId); expect(before).toHaveLength(1); expect(before[0].system_key).toBe('native-jiuwen');
  const sqlAttrs = JSON.parse(before[0].attributes);
  expect(sqlAttrs['gen_ai.prompt']).toBe(c.prompt); expect(sqlAttrs['gen_ai.completion']).toBe(c.completion);
  expect(sqlAttrs).toMatchObject({ 'obs.identity.mapping_profile': 'openjiuwen-v1',
    'obs.identity.producer_flavor': c.flavor, 'obs.identity.service_language': c.language });
  const queried = await request.get('/api/v1/traces/' + traceId); expect(queried.status()).toBe(200);
  const detail = (await queried.json()).data; expect(detail.spanTree[0].spanKind).toBe('GEN_AI');
  expect(detail.spanTree[0].attributes['gen_ai.prompt']).toBe(c.prompt);
  await page.goto(absoluteAppUrl('/trace?traceId=' + traceId + '&systemKey=native-jiuwen'), { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(traceId, { timeout: 30000 });
  await page.getByTestId('tvd-dtab-in').click();
  const input = page.getByTestId('tvd-io-format-in');
  await expect(input).toContainText(c.ok ? c.format : 'VALUE_FORMAT_FALLBACK');
  if (c.ok) { await expect(page.getByTestId('tvd-io-current')).toContainText('format balance query'); }
  else { await expect(input).toContainText('未解析'); await expect(page.getByTestId('tvd-io-current')).toHaveCount(0); }
  await page.screenshot({ path: test.info().outputPath('input.png'), fullPage: true });
  await page.getByTestId('tvd-dtab-out').click();
  await expect(page.getByTestId('tvd-io-format-out')).toContainText(c.ok ? c.format : 'VALUE_FORMAT_FALLBACK');
  await expect(page.getByTestId('tvd-io-out')).toContainText('format balance answer');
  await expect(page.getByTestId('tvd-io-out')).not.toContainText('not-a-message');
  expect(stored(traceId)).toEqual(before);
  fs.writeFileSync(test.info().outputPath('format-contract.json'), JSON.stringify({
    evidenceKind: 'synthetic literal format contract; not a native business run', name: c.name, traceId, spanId,
    profile: sqlAttrs['obs.identity.mapping_profile'], flavor: c.flavor, language: c.language,
    expectedFormat: c.format || null, expectedParsed: c.ok, sourceSql: before, detail, readUnchanged: true,
  }, null, 2));
  await page.screenshot({ path: test.info().outputPath('output.png'), fullPage: true });
});
