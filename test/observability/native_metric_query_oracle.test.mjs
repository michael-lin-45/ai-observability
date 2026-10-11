import { test } from 'node:test';
import assert from 'node:assert/strict';
import { assertNativeQuery, nativePublicTags } from './fixtures/native_metric_query_oracle.mjs';

const to = '2026-10-10T08:00:00.000Z';
const samples = ['a', 'b'].map((model, i) => ({
  metricId: 'RUN-005', kind: 'histogram', scale: 1000,
  sourceName: 'gen_ai.client.operation.duration', sourceTime: String(i + 10),
  sourceTags: { 'gen_ai.request.model': model, 'gen_ai.system': 'openai' },
  sourceResource: {}, sourceScope: {},
  sourcePoint: { startTimeUnixNano: '1', count: '2', sum: 1 + i },
  fact: { tags_json: JSON.stringify({ model, provider: 'openai' }) },
}));
const point = (model, value, sum) => ({ timestamp: to, systemKey: 'native-jiuwen',
  tags: { model, provider: 'openai' }, count: 2, sum, value });
const data = () => ({ 'RUN-005': { status: 'FRESH', points: [point('a', 500, 1000), point('b', 1000, 2000)] } });
const check = (d, batch = true) => assertNativeQuery(d, samples, to, { systemKey: 'native-jiuwen', allowOtherModels: batch });
test('batch and GET both reconcile all native source dimensions', () => { check(data()); check(data(), false); });
test('batch may include a legitimate synthetic model without hiding native values', () => {
  const d = data(); d['RUN-005'].points.push(point('synthetic', 99, 198)); check(d);
});
test('empty batch fails even when an independent GET is correct', () => {
  check(data(), false); assert.throws(() => check({ 'RUN-005': { status: 'FRESH', points: [] } }));
});
test('wrong batch value fails even when GET is correct', () => {
  check(data(), false); const d = data(); d['RUN-005'].points[0].value = 501; assert.throws(() => check(d));
});
test('missing one native model fails even if another native model exists', () => {
  const d = data(); d['RUN-005'].points.pop(); assert.throws(() => check(d));
});
test('wrong provider cannot replace an expected native series', () => {
  const d = data(); d['RUN-005'].points[0].tags.provider = 'wrong'; assert.throws(() => check(d));
});
test('incorrect count and sum fail independently', () => {
  for (const key of ['count', 'sum']) { const d = data(); d['RUN-005'].points[0][key]++; assert.throws(() => check(d)); }
});
test('cross-system point, wrong timestamp and duplicate series fail', () => {
  const wrongSystem = data(); wrongSystem['RUN-005'].points[0].systemKey = 'other'; assert.throws(() => check(wrongSystem));
  const wrongTime = data(); wrongTime['RUN-005'].points[0].timestamp = '2026-10-10T07:59:00Z'; assert.throws(() => check(wrongTime));
  const duplicate = data(); duplicate['RUN-005'].points.push(duplicate['RUN-005'].points[0]); assert.throws(() => check(duplicate));
});
test('GET must not include synthetic model or private series keys', () => {
  const extra = data(); extra['RUN-005'].points.push(point('synthetic', 99, 198)); assert.throws(() => check(extra, false));
  const privateTag = data(); privateTag['RUN-005'].points[0].tags.channel = 'web'; assert.throws(() => check(privateTag));
});
test('token tags follow independent public contract, not all raw provider/private attributes', () => {
  assert.deepEqual(nativePublicTags({ metricId: 'RUN-011', sourceTags: {
    'gen_ai.request.model': 'a', 'gen_ai.system': 'openai', 'gen_ai.token.type': 'input', 'session.id': 'private',
  } }), { model: 'a', 'gen_ai.token.type': 'input' });
});
test('counter oracle uses latest cumulative value per epoch and accepts actual zero, not null', () => {
  const sample = (time, value, epoch = '1') => ({ metricId: 'RUN-011', kind: 'counter', scale: 1,
    sourceName: 'gen_ai.client.token.usage', sourceTime: time,
    sourceTags: { model: 'a', 'gen_ai.token.type': 'input' }, sourceResource: {}, sourceScope: {},
    sourcePoint: { startTimeUnixNano: epoch, asInt: value }, fact: { tags_json: '{"model":"a","gen_ai.token.type":"input"}' } });
  const d = { 'RUN-011': { status: 'FRESH', points: [{ timestamp: to, systemKey: 'native-jiuwen',
    tags: { model: 'a', 'gen_ai.token.type': 'input' }, value: 7 }] } };
  assertNativeQuery(d, [sample('10', '2'), sample('11', '3'), sample('12', '4', '2')], to, { systemKey: 'native-jiuwen' });
  d['RUN-011'].points[0].value = 0;
  assertNativeQuery(d, [sample('10', '0')], to, { systemKey: 'native-jiuwen' });
  d['RUN-011'].points[0].value = null;
  assert.throws(() => assertNativeQuery(d, [sample('10', '0')], to, { systemKey: 'native-jiuwen' }));
});
test('wrong raw-fact public attribution cannot become the query expectation', () => {
  const wrong = structuredClone(samples); wrong[0].fact.tags_json = '{"model":"a","provider":"wrong"}';
  assert.throws(() => assertNativeQuery(data(), wrong, to, { systemKey: 'native-jiuwen' }));
});
test('GET rejects extra public dimensions at earlier points too, not only at final evaluation', () => {
  const d = data(); d['RUN-005'].points.push({ ...point('synthetic', 99, 198), timestamp: '2026-10-10T07:59:00Z' });
  assert.throws(() => check(d, false));
});
