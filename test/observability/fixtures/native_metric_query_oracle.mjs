import assert from 'node:assert/strict';

const ordered = value => Object.fromEntries(Object.entries(value || {}).sort(([a], [b]) => a.localeCompare(b)));
const keyOf = value => JSON.stringify(ordered(value));
const close = (actual, expected, label) => assert.ok(typeof actual === 'number' && Number.isFinite(actual)
  && Math.abs(actual - expected) <= Math.max(1e-6, Math.abs(expected) * 1e-8), label);

// Independent approved public-dimension contract, not parser/catalog internals.
export function nativePublicTags(sample) {
  const source = sample.sourceTags;
  const model = source['gen_ai.request.model'] ?? source.model;
  const provider = source['gen_ai.system'] ?? source.provider;
  const tags = {};
  if (['RUN-004', 'RUN-005', 'RUN-011', 'RUN-012'].includes(sample.metricId)) {
    if (model != null) tags.model = model;
    if (['RUN-004', 'RUN-005'].includes(sample.metricId) && provider != null) tags.provider = provider;
    if (['RUN-011', 'RUN-012'].includes(sample.metricId)) tags['gen_ai.token.type'] = source['gen_ai.token.type'];
  } else assert.equal(sample.metricId, 'REL-016', 'unknown native public-dimension contract');
  return tags;
}

export function assertNativeQuery(data, verified, to, { systemKey, allowOtherModels = false } = {}) {
  const ids = [...new Set(verified.map(a => a.metricId))];
  for (const id of ids) {
    const source = verified.filter(a => a.metricId === id);
    const expected = new Map();
    const latest = new Map();
    for (const sample of source) {
      const tags = nativePublicTags(sample);
      assert.deepEqual(ordered(JSON.parse(sample.fact.tags_json)), ordered(tags), `raw→fact public dimensions ${id}`);
      expected.set(keyOf(tags), tags);
      const series = JSON.stringify([sample.sourceName, sample.unit, ordered(sample.sourceResource),
        ordered(sample.sourceScope), ordered(sample.sourceTags), sample.sourcePoint.startTimeUnixNano]);
      const previous = latest.get(series);
      if (!previous || BigInt(sample.sourceTime) > BigInt(previous.sourceTime)) latest.set(series, sample);
    }
    const result = data[id];
    assert.ok(result && ['FRESH', 'STALE'].includes(result.status), `query status ${id}`);
    const models = new Set([...expected.values()].map(tags => tags.model).filter(v => v != null));
    const selected = result.points.filter(p => !allowOtherModels || !models.size || models.has(p.tags?.model));
    for (const point of selected) {
      assert.equal(point.systemKey, systemKey, `query point system ${id}`);
      assert.ok(expected.has(keyOf(point.tags)), `native public dimensions at every query point ${id}`);
      for (const privateKey of ['channel', 'session.id', 'session_id', 'source_series_key']) {
        assert.ok(!Object.hasOwn(point.tags || {}, privateKey), `private dimension ${privateKey}`);
      }
    }
    const final = selected.filter(p => Date.parse(p.timestamp) === Date.parse(to));
    assert.equal(final.length, expected.size, `all native series exactly once at evaluation time ${id}`);
    assert.deepEqual(final.map(p => keyOf(p.tags)).sort(), [...expected.keys()].sort(), `complete native dimensions ${id}`);
    for (const point of final) {
      const values = [...latest.values()].filter(a => keyOf(nativePublicTags(a)) === keyOf(point.tags));
      assert.ok(values.length > 0, `independent source series ${id}`);
      if (values.every(a => a.kind === 'histogram')) {
        const count = values.reduce((n, a) => n + Number(a.sourcePoint.count), 0);
        const sum = values.reduce((n, a) => n + Number(a.sourcePoint.sum) * a.scale, 0);
        assert.equal(point.count, count, `source sample count ${id}`);
        close(point.sum, sum, `source sum ${id}`);
        close(point.value, sum / count, `weighted source duration ${id}`);
      } else {
        assert.ok(values.every(a => a.kind === 'counter'), `known source instrument ${id}`);
        const total = values.reduce((n, a) => n + Number(a.sourcePoint.asDouble ?? a.sourcePoint.asInt) * a.scale, 0);
        close(point.value, total, `source counter total ${id}`);
      }
    }
  }
}
