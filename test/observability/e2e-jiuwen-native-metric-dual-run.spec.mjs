import fs from 'node:fs';
import { execFileSync } from 'node:child_process';
import { test, expect, postJson } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

const systemKey = 'native-jiuwen';
// Independent acceptance oracle from the approved source→catalog contract, not
// the parser/profile implementation under test. Unlisted sources stay unmapped.
const mappings = {
  'jiuwenclaw.request.count': () => ['REL-016', 1],
  // Skill mappings are only candidates; the catalog currently gates them.
  'gen_ai.client.operation.duration': () => ['RUN-005', 1000],
  'gen_ai.client.token.first_token_duration': () => ['RUN-004', 1000],
  'gen_ai.client.token.usage': (tags) => [
    tags['gen_ai.token.type'] === 'input' ? 'RUN-011'
      : tags['gen_ai.token.type'] === 'output' ? 'RUN-012' : null, 1],
};
const tagsOf = (attrs = []) => Object.fromEntries(attrs.map(({ key, value }) => [key,
  value?.stringValue ?? value?.intValue ?? value?.doubleValue ?? value?.boolValue]));
const instant = (text) => Date.parse(text.replace(' ', 'T').replace(/([+-]\d{2})$/, '$1:00'));
function sqlRows(sql) {
  return parseH2List(execFileSync('java', ['-cp', process.env.JIUWEN_NATIVE_H2_JAR,
    'org.h2.tools.Shell', '-url', process.env.SPRING_DATASOURCE_URL, '-user', 'sa', '-sql', sql, '-list'],
  { encoding: 'utf8', maxBuffer: 16 * 1024 * 1024 }), { requireEventId: false });
}
function rawPoints() {
  return fs.readFileSync(process.env.JIUWEN_RAW_METRICS_PATH, 'utf8').split(/\r?\n/).filter(Boolean)
    .flatMap((line) => JSON.parse(line).resourceMetrics || []).flatMap((r) => {
      if (tagsOf(r.resource?.attributes)['service.name'] !== 'native-jiuwen-e2e') return [];
      return (r.scopeMetrics || []).flatMap((s) => (s.metrics || []).flatMap((metric) => {
        const kind = metric.histogram ? 'histogram' : metric.sum ? 'counter' : 'observable_gauge';
        const data = metric.histogram || metric.sum || metric.gauge;
        return (data?.dataPoints || []).map((point) => ({ name: metric.name, unit: metric.unit, kind,
          temporality: data.aggregationTemporality, point, tags: tagsOf(point.attributes),
          resource: tagsOf(r.resource?.attributes), scope: s.scope || {} }));
      }));
    });
}

test('R11: original native OTLP source → governed facts, units, samples, buckets and query window', async ({ request }) => {
  test.setTimeout(120000);
  await expect.poll(() => {
    try { return rawPoints().filter((r) => r.name === 'gen_ai.client.operation.duration').length; }
    catch { return 0; }
  }, { timeout: 75000 }).toBeGreaterThan(0);
  const raw = rawPoints();
  const disposition = JSON.parse(fs.readFileSync('observability/backend/src/main/resources/semantic-mapping/openjiuwen-disposition-v1.json', 'utf8'));
  const known = new Set(disposition.metrics.map((r) => r.name));
  const knownRaw = raw.filter((r) => known.has(r.name));
  const firstStart = Math.min(...knownRaw.map((a) => Number(a.point.startTimeUnixNano || a.point.timeUnixNano) / 1e6));
  const from = new Date(firstStart - 1000).toISOString();
  const to = new Date(Date.parse(from) + 300000).toISOString();
  const actual = knownRaw.filter(a => Number(a.point.timeUnixNano) / 1e6 <= Date.parse(to));
  expect(actual.length).toBeGreaterThan(0);
  expect(new Set(actual.filter(a => a.name === 'gen_ai.client.operation.duration')
    .map(a => a.point.timeUnixNano)).size, 'cumulative acceptance must cover repeated exports').toBeGreaterThanOrEqual(3);
  let facts;
  await expect.poll(() => {
    facts = sqlRows("SELECT metric_id,metric_value,sample_count,sample_sum,bucket_counts_json,explicit_bounds_json,window_start,window_end,instrument_type,temporality,tags_json FROM metric_fact WHERE system_key='native-jiuwen' AND agg_window='raw' AND source='otlp'");
    return facts.filter((r) => r.metric_id === 'RUN-005' && actual.some((a) => Math.abs(instant(r.window_end) - Number(a.point.timeUnixNano) / 1e6) <= 1)).length;
  }, { timeout: 30000 }).toBeGreaterThan(0);
  const verified = []; const failures = [];
  for (const source of actual) {
    const mapping = mappings[source.name]?.(source.tags);
    if (!mapping?.[0]) continue;
    const [metricId, scale] = mapping;
    const point = source.point;
    if (source.kind === 'histogram' && Number(point.count) === 0) continue;
    const candidates = facts.filter((r) => r.metric_id === metricId
      && Math.abs(instant(r.window_end) - Number(point.timeUnixNano) / 1e6) <= 1);
    const matches = candidates.filter((row) => {
      const tags = JSON.parse(row.tags_json);
      const model = source.tags['gen_ai.request.model'] ?? source.tags.model;
      if (model != null && tags.model !== model) return false;
      if (source.name === 'gen_ai.client.token.usage' && tags['gen_ai.token.type'] !== source.tags['gen_ai.token.type']) return false;
      const close = (a, b) => Number.isFinite(Number(a)) && Math.abs(Number(a) - b) <= Math.max(1e-6, Math.abs(b) * 1e-8);
      if (source.kind === 'histogram') return close(row.sample_count, Number(point.count))
        && close(row.sample_sum, Number(point.sum) * scale)
        && JSON.stringify(JSON.parse(row.bucket_counts_json)) === JSON.stringify(point.bucketCounts.map(Number))
        && JSON.stringify(JSON.parse(row.explicit_bounds_json)) === JSON.stringify(point.explicitBounds.map((v) => v * scale));
      return close(row.metric_value, Number(point.asDouble ?? point.asInt) * scale);
    });
    if (!matches.length) failures.push({ source, metricId, scale, candidates });
    else verified.push({ sourceName: source.name, metricId, scale, kind: source.kind, unit: source.unit,
      sourceTime: point.timeUnixNano, sourceTags: source.tags, sourceResource: source.resource,
      sourceScope: source.scope, sourcePoint: point, fact: matches[0] });
  }
  const sourceMatrix = disposition.metrics.map((row) => ({ name: row.name, disposition: row.disposition,
    samples: actual.filter((a) => a.name === row.name).length,
    verified: verified.filter((a) => a.sourceName === row.name).length,
    state: row.catalog_gate ? 'CATALOG_GATED'
      : verified.some((a) => a.sourceName === row.name) ? 'SOURCE_FACT_PASS'
      : failures.some((a) => a.source.name === row.name) ? 'SOURCE_FACT_FAIL'
      : actual.some((a) => a.name === row.name) && row.disposition !== 'MAPPED' ? 'UNMAPPED_SOURCE_OBSERVED'
        : 'WAITING_SOURCE' }));
  // Compare the first exact 5m capture window, not a five-minute query to
  // lifetime totals. Later exports are outside this immutable acceptance scope.
  const ids = [...new Set(verified.map((a) => a.metricId))];
  const response = await postJson(request, '/api/v1/metrics/query/batch', { metricIds: ids, from, to, step: '5m', systemKey });
  expect(response.status()).toBe(200);
  const query = await response.json();
  fs.writeFileSync(test.info().outputPath('native-metric-dual-run.json'), JSON.stringify({
    independentSource: process.env.JIUWEN_RAW_METRICS_PATH, from, to, sourceMatrix, verified, failures, query,
    sourcePointCount: actual.length, customerCollector: false, missingInstrumentsAreNotZero: true,
  }, null, 2));
  expect(failures, 'source and governed raw facts must reconcile').toEqual([]);
  expect(ids).toContain('REL-016'); expect(ids).toContain('RUN-005');
  expect(query.meta?.applied_systems).toEqual([systemKey]);
  for (const id of ids) {
    const result = query.data[id];
    expect(result.points.length, `window query ${id}`).toBeGreaterThan(0);
    expect(['FRESH', 'STALE']).toContain(result.status); // historical capture can age, not become NO_DATA
    for (const point of result.points) expect(point.systemKey).toBe(systemKey);
    // All captured epochs fit inside this 5m window. Cumulative exports must
    // contribute only their latest total per exact source series/epoch.
    const series = new Map();
    for (const sample of verified.filter((a) => a.metricId === id)) {
      const ordered = value => Object.fromEntries(Object.entries(value).sort(([a], [b]) => a.localeCompare(b)));
      const key = JSON.stringify([sample.sourceName, sample.unit, ordered(sample.sourceResource),
        ordered(sample.sourceScope), ordered(sample.sourceTags), sample.sourcePoint.startTimeUnixNano]);
      const previous = series.get(key);
      if (!previous || BigInt(sample.sourceTime) > BigInt(previous.sourceTime)) series.set(key, sample);
    }
    const allValues = [...series.values()];
    const finalPoints = result.points.filter(p => Date.parse(p.timestamp) === Date.parse(to));
    expect(finalPoints.length, `exact evaluation point required for ${id}`).toBeGreaterThan(0);
    for (const last of finalPoints) {
    for (const privateKey of ['channel', 'session.id', 'session_id', 'source_series_key']) {
      expect(last.tags || {}).not.toHaveProperty(privateKey);
    }
    // Distinct model/provider dimensions are distinct query series. Do not
    // compare one model's point to the total of the primary and auxiliary model.
    const values = allValues.filter(a => {
      const tags = JSON.parse(a.fact.tags_json);
      return Object.entries(last.tags || {}).every(([key, value]) => tags[key] === value)
        && Object.keys(tags).length === Object.keys(last.tags || {}).length;
    });
    expect(values.length, `source series for ${id}/${JSON.stringify(last.tags)}`).toBeGreaterThan(0);
    if (values.every((a) => a.kind === 'histogram')) {
      const count = values.reduce((n, a) => n + Number(a.sourcePoint.count), 0);
      const sum = values.reduce((n, a) => n + Number(a.sourcePoint.sum) * a.scale, 0);
      expect(last.count, `independent source sample count ${id}`).toBe(count);
      expect(last.sum, `independent source sum ${id}`).toBeCloseTo(sum, 5);
      expect(last.value, `weighted source duration ${id}`).toBeCloseTo(sum / count, 5);
    } else if (values.every((a) => a.kind === 'counter')) {
      const total = values.reduce((n, a) => n + Number(a.sourcePoint.asDouble ?? a.sourcePoint.asInt) * a.scale, 0);
      expect(last.value, `independent source counter ${id}`).toBe(total);
    }
    }
  }
});
