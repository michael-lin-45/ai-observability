import { test } from 'node:test';
import assert from 'node:assert/strict';
import { parseH2List, parseH2LogList } from './fixtures/h2_fact_reader.mjs';

test('logs without event_id retain both actual H2 list records, facts still require event_id', () => {
  const output = 'id : 504\ntrace_id : abc\nmessage : agent.execution.started\nattributes : {"turn.id":"task-A"}\n\nid : 505\ntrace_id : abc\nmessage : agent.execution.terminated\nattributes : {"turn.id":"task-A","obs.execution.outcome":"COMPLETED"}\n(2 rows, 16 ms)\n';
  assert.deepEqual(parseH2LogList(output).map((row) => row.id), ['504', '505']);
  assert.deepEqual(parseH2List(output), []);
});
test('H2 list mode has blank-separated records, not Record headers; JSON colon survives', () => {
  assert.deepEqual(parseH2List('event_id : first\nsafe_projection_json: {"input_summary":"hello: world"}\n\nevent_id : second\ntrace_id: null\n(2 rows, 34 ms)\n'), [
    { event_id: 'first', safe_projection_json: '{"input_summary":"hello: world"}' },
    { event_id: 'second', trace_id: 'null' },
  ]);
  assert.deepEqual(parseH2List('(0 rows, 12 ms)'), []);
});

test('aggregate zero is a real row, not a missing reliable event', () => {
  assert.deepEqual(parseH2List('n: 0\n(1 row, 3 ms)', { requireEventId: false }), [{ n: '0' }]);
});

test('session and turn cardinalities survive aggregate queries without event ids', () => {
  assert.deepEqual(parseH2List('sessions: 1\nturns: 1\n(1 row, 3 ms)', { requireEventId: false }),
    [{ sessions: '1', turns: '1' }]);
});
