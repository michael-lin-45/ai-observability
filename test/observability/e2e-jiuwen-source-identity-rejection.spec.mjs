import fs from 'node:fs';
import { randomUUID } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { request as playwrightRequest } from '@playwright/test';
import { test, expect } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

// Synthetic platform input guard, NOT a native business event or customer Collector acceptance.
const attr = (key, value) => ({ key, value: { stringValue: value } });
const reason = 'UNSUPPORTED_SOURCE_IDENTITY';
const name = 'gen_ai.client.token.usage';
test('R19-OTLP: mixed real HTTP batch keeps scalar fact and persists safe source-identity rejections', async ({ request }) => {
  test.setTimeout(90000);
  expect(process.env.OBS_E2E_INGEST_TOKEN, 'machine token must be runtime-only').toBeTruthy();
  expect(process.env.JIUWEN_NATIVE_H2_JAR, 'real SQL evidence required').toBeTruthy();
  expect(process.env.SPRING_DATASOURCE_URL, 'same isolated platform DB required').toBeTruthy();
  const model = `r19-source-${randomUUID()}`;
  const countRejected = async () => {
    const response = await request.get('/api/v1/admin/metric-rejections?systemKey=scope-a');
    expect(response.status()).toBe(200);
    const body = await response.json();
    expect(body.data.applied_systems).toEqual(['scope-a']);
    return body.data.rows.filter(r => r.source_metric_name === name && r.reason === reason);
  };
  const before = (await countRejected()).reduce((n, r) => n + r.count_value, 0);
  const end = String(BigInt(Date.now()) * 1000000n);
  const epoch = String(BigInt(end) - 1000000000n);
  const point = { asInt: '2', startTimeUnixNano: epoch, timeUnixNano: end,
    attributes: [attr('model', model), attr('gen_ai.token.type', 'input')] };
  const resource = (dp = point) => ({ resource: { attributes: [attr('service.name', 'b1-platform-otel-a')] },
    scopeMetrics: [{ scope: { name: 'r19-platform-fixture', version: '1' }, metrics: [{
      name, unit: '{token}', sum: { aggregationTemporality: 2, dataPoints: [dp] },
    }] }],
  });
  const resources = [resource()];
  for (const field of ['arrayValue', 'kvlistValue', 'bytesValue']) {
    const dp = structuredClone(point);
    dp.asInt = '11';
    dp.attributes.push({ key: 'private-source-identity', value: { [field]: field === 'bytesValue' ? '' : {} } });
    resources.push(resource(dp));
  }
  const scopeAttrs = resource();
  scopeAttrs.scopeMetrics[0].scope.attributes = [attr('scope.instance', 'private-source-identity')];
  resources.push(scopeAttrs);
  const resourceAttrs = resource();
  resourceAttrs.resource.attributes.push({ key: 'private-source-identity', value: { arrayValue: {} } });
  resources.push(resourceAttrs);
  const dropped = resource();
  dropped.resource.droppedAttributesCount = 1;
  resources.push(dropped);
  const duplicate = resource(structuredClone(point));
  duplicate.scopeMetrics[0].metrics[0].sum.dataPoints[0].attributes.push(attr('model', model));
  resources.push(duplicate);
  const ambiguous = resource(structuredClone(point));
  ambiguous.scopeMetrics[0].metrics[0].sum.dataPoints[0].attributes[0].value.intValue = '0';
  resources.push(ambiguous);
  const machine = await playwrightRequest.newContext({ baseURL: process.env.OBS_UI_BASE_URL,
    extraHTTPHeaders: { Authorization: `Bearer ${process.env.OBS_E2E_INGEST_TOKEN}` } });
  try {
    const response = await machine.post('/api/v1/metrics', { data: { resourceMetrics: resources } });
    expect(response.status()).toBe(200); // Transport accepted; deliberately NOT the success oracle.
    const ack = await response.json();
    expect(ack.data.parsed).toBe(9); // Compatibility field counts visited points, including rejects.
    const output = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
      '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql',
      `SELECT metric_id, metric_value, source_series_key, tags_json FROM metric_fact WHERE system_key='scope-a' AND tags_json LIKE '%${model}%'`,
      '-list'], { encoding: 'utf8' });
    const facts = parseH2List(output, { requireEventId: false });
    expect(facts, 'only the scalar sibling is a fact; bad identity cannot silently collapse').toHaveLength(1);
    expect(facts[0].metric_id).toBe('RUN-011');
    expect(Number(facts[0].metric_value)).toBe(2);
    expect(facts[0].source_series_key).toMatch(/^[a-f0-9]{64}$/);
    const rows = await countRejected();
    expect(rows.reduce((n, r) => n + r.count_value, 0) - before).toBe(8);
    expect(rows.every(r => r.detail === `reason=${reason}`)).toBe(true);
    expect(JSON.stringify(rows)).not.toContain('private-source-identity');
    const summary = { evidenceKind: 'synthetic-platform-source-identity', systemKey: 'scope-a',
      visited: 9, rejectedDelta: 8, facts, rejectionRows: rows, rawAttributeValuesRetained: false };
    const path = test.info().outputPath('source-identity-http-proof.json');
    fs.writeFileSync(path, JSON.stringify(summary, null, 2));
    await test.info().attach('source-identity-http-proof', { path, contentType: 'application/json' });
  } finally { await machine.dispose(); }
});
