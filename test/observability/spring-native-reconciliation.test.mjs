import assert from 'node:assert/strict';
import test from 'node:test';

let reconcileSpringEvents;
try {
  ({ reconcileSpringEvents } = await import('./fixtures/spring-native-reconciliation.mjs'));
} catch {
  reconcileSpringEvents = undefined;
}

const sample = () => ({
  expectedSystemKey: 'mbank-demo',
  expectedProducer: 'mobile-ai-bank-agent',
  expectedSessionId: 'session-1',
  expectedTraceId: 'trace-1',
  sourceRows: [{ event_id: 'evt-1', producer: 'mobile-ai-bank-agent', session_id: 'session-1',
    sequence_no: 1, event_type: 'TURN_COMPLETED', status: 'SENT' }],
  inboxRows: [{ event_id: 'evt-1', producer: 'mobile-ai-bank-agent', session_id: 'session-1',
    sequence_no: 1, status: 'PROCESSED', system_key: 'mbank-demo' }],
  factRows: [{ event_id: 'evt-1', producer: 'mobile-ai-bank-agent', session_id: 'session-1',
    sequence_no: 1, event_type: 'TURN_COMPLETED', status: 'COMPLETED', system_key: 'mbank-demo',
    trace_id: 'trace-1' }],
});

test('reconciles only exact source, inbox, and fact event identities', () => {
  assert.equal(typeof reconcileSpringEvents, 'function', 'Spring event reconciliation contract is implemented');
  assert.deepEqual(reconcileSpringEvents(sample()), {
    systemKey: 'mbank-demo',
    producer: 'mobile-ai-bank-agent',
    sessionId: 'session-1',
    traceId: 'trace-1',
    eventCount: 1,
    eventIds: ['evt-1'],
    sequenceNumbers: [1],
    sourceStatus: 'SENT',
    inboxStatus: 'PROCESSED',
    factStatus: 'COMPLETED',
  });
});

test('rejects a missing or extra platform event instead of accepting partial delivery', () => {
  assert.equal(typeof reconcileSpringEvents, 'function', 'Spring event reconciliation contract is implemented');
  const input = sample();
  input.factRows = [];
  assert.throws(() => reconcileSpringEvents(input));
  const extra = sample();
  extra.inboxRows.push({ ...extra.inboxRows[0], event_id: 'evt-extra', sequence_no: 2 });
  assert.throws(() => reconcileSpringEvents(extra));
});

test('rejects mismatched producer, session, system, sequence, or trace identity', () => {
  assert.equal(typeof reconcileSpringEvents, 'function', 'Spring event reconciliation contract is implemented');
  for (const [collection, field, value] of [
    ['inboxRows', 'producer', 'other-producer'],
    ['factRows', 'session_id', 'other-session'],
    ['factRows', 'system_key', 'other-system'],
    ['factRows', 'sequence_no', 2],
    ['factRows', 'trace_id', 'other-trace'],
  ]) {
    const input = sample();
    input[collection][0][field] = value;
    assert.throws(() => reconcileSpringEvents(input), `${collection}.${field} must be checked`);
  }
});

test('rejects nonterminal statuses and duplicate event identities', () => {
  assert.equal(typeof reconcileSpringEvents, 'function', 'Spring event reconciliation contract is implemented');
  const notSent = sample();
  notSent.sourceRows[0].status = 'PENDING';
  assert.throws(() => reconcileSpringEvents(notSent));
  const notProcessed = sample();
  notProcessed.inboxRows[0].status = 'RECEIVED';
  assert.throws(() => reconcileSpringEvents(notProcessed));
  const notCompleted = sample();
  notCompleted.factRows[0].status = 'FAILED';
  assert.throws(() => reconcileSpringEvents(notCompleted));
  const duplicate = sample();
  duplicate.sourceRows.push({ ...duplicate.sourceRows[0] });
  assert.throws(() => reconcileSpringEvents(duplicate));
});
