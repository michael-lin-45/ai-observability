import { test } from 'node:test';
import assert from 'node:assert/strict';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';
test('H2 list mode has blank-separated records, not Record headers; JSON colon survives', () => {
  assert.deepEqual(parseH2List('event_id : first\nsafe_projection_json: {"input_summary":"hello: world"}\n\nevent_id : second\ntrace_id: null\n(2 rows, 34 ms)\n'), [
    { event_id: 'first', safe_projection_json: '{"input_summary":"hello: world"}' },
    { event_id: 'second', trace_id: 'null' },
  ]);
  assert.deepEqual(parseH2List('(0 rows, 12 ms)'), []);
});
