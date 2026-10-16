import test from 'node:test';
import assert from 'node:assert/strict';
import {
  hasCompleteNativeRagMetricEvidence,
  hasFreshNativeMetricObservation,
  traceBelongsToNativeSession,
} from './fixtures/spring-native-evidence.mjs';

test('rejects a recent RAG trace belonging to another session', () => {
  const native = { systemKey: 'mbank-demo', sessionId: 'native-session-1' };
  const unrelated = {
    systemKey: 'mbank-demo',
    sessionId: 'older-session-2',
    intent: 'WEALTH_INTERPRET',
  };

  assert.equal(traceBelongsToNativeSession(unrelated, native), false);
});

test('accepts only the trace with the exact native session and system identity', () => {
  const native = { systemKey: 'mbank-demo', sessionId: 'native-session-1' };
  assert.equal(traceBelongsToNativeSession({ ...native, intent: 'WEALTH_INTERPRET' }, native), true);
  assert.equal(traceBelongsToNativeSession({ ...native, systemKey: 'other-system' }, native), false);
});

test('rejects old persisted metric facts even when a query returns a recent point', () => {
  const metric = {
    source: 'sql',
    sourceUpdatedAt: '2026-10-14T12:00:00Z',
    points: [{ timestamp: '2026-10-15T12:05:00Z', value: 35, count: 2 }],
  };
  assert.equal(hasFreshNativeMetricObservation(metric, '2026-10-15T12:00:00Z'), false);
});

test('requires fresh database-backed observations for all three governed RAG metrics', () => {
  const startedAt = '2026-10-15T12:00:00Z';
  const fresh = (value) => ({
    source: 'sql',
    sourceUpdatedAt: '2026-10-15T12:00:08Z',
    points: [{ timestamp: '2026-10-15T12:05:00Z', value, count: 1 }],
  });
  const evidence = {
    'RUN-006': fresh(14.2),
    'RUN-007': fresh(7.1),
    'QLT-011': fresh(0),
  };

  assert.equal(hasCompleteNativeRagMetricEvidence(evidence, startedAt), true);
  assert.equal(hasCompleteNativeRagMetricEvidence({ ...evidence, 'RUN-007': null }, startedAt), false);
});
