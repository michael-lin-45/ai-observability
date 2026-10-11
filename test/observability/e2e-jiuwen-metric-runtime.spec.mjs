import fs from 'node:fs';
import { randomUUID } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { test, expect } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';
import { postMachineMetrics } from './fixtures/machine_metric_ingest.mjs';

// Synthetic, registered Demo telemetry: checks the deployed SQL adapter,
// not native business completeness, customer Collector or production metrics.
const attr = (key, value) => ({ key, value: { stringValue: value } });
const nano = (ms) => String(BigInt(ms) * 1000000n);
const systemKey = 'native-jiuwen';
function envelope(metrics) {
  return { resourceMetrics: [{ resource: { attributes: [attr('service.name', 'native-jiuwen-e2e')] },
    scopeMetrics: [{ scope: { name: 'metric-runtime-regression', version: '1' }, metrics }] }] };
}
async function ingest(metrics) {
  expect(process.env.OBS_E2E_INGEST_TOKEN, 'runtime-only machine token is required').toBeTruthy();
  await postMachineMetrics(process.env.OBS_UI_BASE_URL, process.env.OBS_E2E_INGEST_TOKEN, envelope(metrics));
}
async function query(request, metricId, model, at, scope = systemKey) {
  const response = await request.get('/api/v1/metrics/query', { params: {
    metricId, from: new Date(at).toISOString(), to: new Date(at).toISOString(),
    step: '5m', systemKey: scope, 'tag.model': model,
  } });
  expect(response.status()).toBe(200);
  const payload = await response.json();
  // Persist synthetic query diagnostics before assertions, without auth headers.
  fs.writeFileSync(test.info().outputPath(`query-${metricId}-${at}-${scope}.json`),
    JSON.stringify({ metricId, model, at, scope, payload }, null, 2));
  expect(payload.code, 'HTTP 200 must not mask a governed-query business error').toBe(0);
  expect(payload.meta.applied_systems).toEqual([scope]);
  expect(payload.data.source, 'deployed SQL regression requires the SQL profile, not hot-source fallback').toBe('sql');
  return payload.data;
}

test('R11: deployed cumulative first baseline is NO_DATA, next delta is 30, other system is empty', async ({ request }) => {
  test.setTimeout(90000);
  const model = `sparse-runtime-${randomUUID()}`;
  // Keep the whole 5m zero-delta check in the past, not future telemetry.
  const at = Math.floor(Date.now() / 1000) * 1000 - 420000;
  const counter = (time, value) => ({ name: 'gen_ai.client.token.usage', unit: '{token}',
    sum: { aggregationTemporality: 2, isMonotonic: true, dataPoints: [{
      asInt: String(value), startTimeUnixNano: nano(at - 3600000), timeUnixNano: nano(time),
      attributes: [attr('model', model), attr('gen_ai.token.type', 'input')],
    }] } });
  await ingest([counter(at, 100)]);
  const first = await query(request, 'RUN-011', model, at);
  expect(first.status).toBe('NO_DATA');
  expect(first.points).toEqual([]);
  await ingest([counter(at + 1000, 130)]);
  const next = await query(request, 'RUN-011', model, at + 1000);
  expect(next.status).toBe('FRESH');
  expect(next.points).toHaveLength(1);
  expect(next.points[0].value).toBe(30);
  expect(next.points[0].systemKey).toBe(systemKey);
  await ingest([counter(at + 2000, 130)]);
  const zero = await query(request, 'RUN-011', model, at + 2000);
  expect(zero.status).toBe('FRESH');
  expect(zero.points).toHaveLength(1);
  // Use the governed 5m window after the earlier +30 sample has left it.
  const unchangedAt = at + 302000;
  await ingest([counter(unchangedAt, 130)]);
  const unchanged = await query(request, 'RUN-011', model, unchangedAt);
  expect(unchanged.status).toBe('FRESH');
  expect(unchanged.points).toHaveLength(1);
  expect(unchanged.points[0].value).toBe(0);
  const other = await query(request, 'RUN-011', model, at + 1000, 'mbank-demo');
  expect(other.status).toBe('NO_DATA');
  expect(other.points).toEqual([]);
  fs.writeFileSync(test.info().outputPath('sparse-runtime.json'), JSON.stringify({
    model, first, next, zero, unchanged, other, synthetic: true, customerCollector: false,
  }, null, 2));
});

test('R11: 1.2 seconds becomes 1200 ms once; unmapped and infrastructure siblings are not AI facts', async ({ request }) => {
  test.setTimeout(90000);
  const model = `units-runtime-${randomUUID()}`;
  const at = Math.floor(Date.now() / 1000) * 1000 - 5000;
  const duration = (name) => ({ name, unit: 's', histogram: { aggregationTemporality: 2,
    dataPoints: [{ startTimeUnixNano: nano(at - 1000), timeUnixNano: nano(at), count: '1', sum: 1.2,
      bucketCounts: ['1'], explicitBounds: [], attributes: [attr('model', model)] }] } });
  const excludedNames = ['jiuwenclaw.request.duration', 'jvm.memory.used'];
  const readRejections = async () => {
    const response = await request.get('/api/v1/admin/metric-rejections?systemKey=native-jiuwen');
    expect(response.status()).toBe(200);
    return (await response.json()).data.rows.filter(row =>
      excludedNames.includes(row.source_metric_name) && row.reason === 'UNMAPPED');
  };
  const before = await readRejections();
  const count = (rows, name) => rows.filter(row => row.source_metric_name === name)
    .reduce((sum, row) => sum + Number(row.count_value), 0);
  await ingest([duration('gen_ai.client.operation.duration'), duration('jiuwenclaw.request.duration'),
    { name: 'jvm.memory.used', unit: 'By', gauge: { dataPoints: [{ timeUnixNano: nano(at),
      asInt: '999999', attributes: [attr('model', model)] }] } }]);
  const result = await query(request, 'RUN-005', model, at);
  expect(result.status).toBe('FRESH');
  expect(result.points).toHaveLength(1);
  expect(result.points[0].value).toBe(1200);
  expect(result.points[0].sum).toBe(1200);
  expect(result.points[0].count).toBe(1);
  expect(process.env.JIUWEN_NATIVE_H2_JAR).toBeTruthy();
  expect(process.env.SPRING_DATASOURCE_URL).toBeTruthy();
  const output = execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR, 'org.h2.tools.Shell',
    '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql',
    `SELECT metric_id, sample_count, sample_sum FROM metric_fact WHERE system_key='native-jiuwen' AND tags_json LIKE '%${model}%'`,
    '-list'], { encoding: 'utf8' });
  const facts = parseH2List(output, { requireEventId: false });
  expect(facts).toHaveLength(1);
  expect(facts[0].metric_id).toBe('RUN-005');
  expect(Number(facts[0].sample_sum)).toBe(1200);
  let after;
  await expect.poll(async () => {
    after = await readRejections();
    return excludedNames.every(name => count(after, name) > count(before, name));
  }).toBe(true);
  fs.writeFileSync(test.info().outputPath('units-runtime.json'), JSON.stringify({
    model, result, facts, excludedNames, rejections: { before, after,
      deltas: Object.fromEntries(excludedNames.map(name => [name, count(after, name) - count(before, name)])),
      attribution: 'aggregate-ledger-not-per-model; native background exports may also increment counts' },
    synthetic: true, fullNamespaceAndReadinessAcceptance: false,
  }, null, 2));
});
