import fs from 'node:fs';
import { randomBytes } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { request as playwrightRequest } from '@playwright/test';
import { test, expect } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

// Deployment contract probes, not native business tasks or customer Collector evidence.
// A normalizer bypass fails zero-normal-write checks; dropped raw evidence, leaked
// secrets, lossy aliases or duplicate quarantine writes each have independent oracles.
const attr = (key, text) => ({ key, value: { stringValue: text } });
function query(sql) {
  const output = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR,
    'org.h2.tools.Shell', '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa',
    '-sql', sql, '-list'], { encoding: 'utf8' });
  expect(output).not.toMatch(/^Error:/m);
  return parseH2List(output, { requireEventId: false });
}
function envelope(signal, marker, declarations, conflicting) {
  const traceId = randomBytes(16).toString('hex');
  const spanId = randomBytes(8).toString('hex');
  const end = BigInt(Date.now()) * 1000000n;
  const start = end - 10000000n;
  const attributes = [attr('session.id', ' ' + marker + ' '),
    attr('openjiuwen.session.id', conflicting ? marker + '-other' : marker),
    attr('gen_ai.request.model', marker), attr('gen_ai.token.type', 'input')];
  const resource = { attributes: [attr('service.name', 'java-jiuwen-e2e'),
    attr('producer', 'java-jiuwen-e2e'), ...declarations] };
  const scope = { name: 'identity-deployment-contract', version: '1' };
  let item;
  let body;
  if (signal === 'traces') {
    item = { traceId, spanId, name: 'identity-deployment-probe', kind: 1,
      startTimeUnixNano: String(start), endTimeUnixNano: String(end), status: { code: 1 }, attributes };
    body = { resourceSpans: [{ resource, scopeSpans: [{ scope, spans: [item] }] }] };
  } else if (signal === 'logs') {
    item = { traceId, spanId, severityText: 'INFO', timeUnixNano: String(end),
      body: { stringValue: 'identity deployment probe ' + marker }, attributes };
    body = { resourceLogs: [{ resource, scopeLogs: [{ scope, logRecords: [item] }] }] };
  } else {
    item = { asInt: '7', startTimeUnixNano: String(start), timeUnixNano: String(end), attributes };
    body = { resourceMetrics: [{ resource, scopeMetrics: [{ scope, metrics: [{
      name: 'gen_ai.client.token.usage', unit: '{token}', sum: {
        aggregationTemporality: 2, isMonotonic: true, dataPoints: [item],
      },
    }] }] }] };
  }
  item.futureEvidence = { revision: 'future-revision-1', nested: { preserved: true } };
  return { body, item, traceId, marker };
}
function ordinary(signal, probe) {
  if (signal === 'metrics') return query("SELECT fingerprint,source_series_key,system_key,metric_id,metric_value,tags_json FROM metric_fact WHERE system_key='java-jiuwen' AND tags_json LIKE '%" + probe.marker + "%'");
  const table = signal === 'traces' ? 'spans' : 'logs';
  return query('SELECT system_key,attributes FROM ' + table + " WHERE trace_id='" + probe.traceId + "'");
}

for (const spec of [
  { id: 'OJ-IDENT-03', reason: 'CONFLICTING_SESSION_ALIAS', conflict: true, declarations: [] },
  { id: 'OJ-IDENT-04', reason: 'UNSUPPORTED_PRODUCER_COMBINATION', conflict: false,
    declarations: [attr('producer_flavor', 'oj-java-develop'), attr('service_language', 'python'), attr('source_schema', 'otlp-json-v1')] },
]) {
  test(`${spec.id}: deployed three-signal rejection is durable/idempotent and canonical positive controls survive`, async () => {
    test.setTimeout(180000);
    expect(process.env.OBS_E2E_INGEST_TOKEN, 'runtime-only machine token').toBeTruthy();
    expect(process.env.JIUWEN_NATIVE_H2_JAR, 'real shared SQL connection').toBeTruthy();
    expect(process.env.OBS_NATIVE_PLATFORM_URL, 'backend URL; Vite proxies only /api, not /v1').toBeTruthy();
    const machine = await playwrightRequest.newContext({ baseURL: process.env.OBS_NATIVE_PLATFORM_URL,
      extraHTTPHeaders: { Authorization: 'Bearer ' + process.env.OBS_E2E_INGEST_TOKEN } });
    const evidence = [];
    try {
      for (const signal of ['traces', 'logs', 'metrics']) {
        const marker = 'identity-' + randomBytes(10).toString('hex');
        const bad = envelope(signal, marker, spec.declarations, spec.conflict);
        // Fixture secret is never saved as an input artifact or used for authentication.
        bad.item.attributes.push(attr('http.request.header.authorization', 'synthetic-private-value'));
        const responses = [];
        for (const route of ['/v1/', '/api/v1/']) {
          for (let repeat = 0; repeat < 2; repeat++) {
            const response = await machine.post(route + signal, { data: bad.body });
            expect(response.status()).toBe(200);
            const ack = await response.json();
            expect(ack.data.quarantined).toBe(1);
            expect(ack.data.parsed).toBe(signal === 'metrics' ? 1 : 0);
            responses.push({ route, repeat, status: response.status(), ack });
          }
        }
        expect(ordinary(signal, bad), 'rejected item cannot enter ordinary projection').toHaveLength(0);
        const rejected = query("SELECT identity_key,system_key,producer,signal,source_schema,producer_flavor,service_language,reason_code,payload_json FROM observation_identity_quarantine WHERE payload_json LIKE '%" + marker + "%'");
        expect(rejected, 'same raw through both HTTP routes is one durable row').toHaveLength(1);
        expect(rejected[0]).toMatchObject({ system_key: 'java-jiuwen', producer: 'java-jiuwen-e2e', signal, reason_code: spec.reason });
        const governed = JSON.parse(rejected[0].payload_json);
        expect(Object.keys(governed).sort()).toEqual(['item', 'resource', 'scope']);
        expect(governed.scope.name).toBe('identity-deployment-contract');
        const rejectedItem = signal === 'metrics' ? governed.item.sum.dataPoints[0] : governed.item;
        expect(rejectedItem.futureEvidence).toEqual({ revision: 'future-revision-1', nested: { preserved: true } });
        expect(JSON.stringify(governed)).not.toContain('synthetic-private-value');
        expect(rejectedItem.attributes.find(a => a.key === 'http.request.header.authorization').value).toBe('[REDACTED_SECRET]');
        const goodMarker = marker + '-valid';
        const good = envelope(signal, goodMarker, [attr('producer_flavor', 'oj-java-develop'),
          attr('service_language', 'java'), attr('source_schema', 'otlp-json-v1')], false);
        const response = await machine.post('/v1/' + signal, { data: good.body });
        expect(response.status()).toBe(200);
        const goodAck = await response.json();
        expect(goodAck.data.quarantined).toBe(0);
        expect(goodAck.data.parsed).toBe(1);
        const facts = ordinary(signal, good);
        expect(facts).toHaveLength(1);
        expect(facts[0].system_key).toBe('java-jiuwen');
        const attributes = JSON.parse(signal === 'metrics' ? facts[0].tags_json : facts[0].attributes);
        if (signal === 'metrics') {
          // Metric storage intentionally strips private session/provenance tags.
          expect(attributes).not.toHaveProperty('session.id');
          expect(attributes.model).toBe(goodMarker);
          expect(facts[0].metric_id).toBe('RUN-011');
          expect(Number(facts[0].metric_value)).toBe(7);
          expect(facts[0].source_series_key).toMatch(/^[a-f0-9]{64}$/);
          const retry = await machine.post('/api/v1/metrics', { data: good.body });
          expect(retry.status()).toBe(200);
          expect((await retry.json()).data.quarantined).toBe(0);
          expect(ordinary(signal, good)).toEqual(facts);
        } else {
          expect(attributes['session.id']).toBe(goodMarker);
          expect(JSON.parse(attributes['obs.identity.session_sources']).sort()).toEqual(['item:openjiuwen.session.id', 'item:session.id']);
        }
        evidence.push({ signal, responses, rejected, positive: { ack: goodAck, facts } });
      }
      fs.writeFileSync(test.info().outputPath(spec.id + '-deployed-proof.json'), JSON.stringify({
        caseId: spec.id, kind: 'synthetic-deployed-contract-not-native-business', evidence,
      }, null, 2));
    } finally { await machine.dispose(); }
  });
}
