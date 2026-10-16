function requireRows(rows, name) {
  if (!Array.isArray(rows)) throw new TypeError(`${name} must be an array`);
  if (rows.length !== 1) throw new Error(`${name} must contain exactly one native completion event`);
  return rows[0];
}

function requireSequence(value, name) {
  const sequence = Number(value);
  if (!Number.isSafeInteger(sequence) || sequence < 1) throw new Error(`${name} has invalid sequence_no`);
  return sequence;
}

function requireIdentity(row, { producer, sessionId }, name) {
  if (row.producer !== producer || row.session_id !== sessionId) {
    throw new Error(`${name} producer/session identity mismatch`);
  }
}

export function reconcileSpringEvents({
  expectedSystemKey,
  expectedProducer,
  expectedSessionId,
  expectedTraceId,
  sourceRows,
  inboxRows,
  factRows,
}) {
  for (const [name, value] of Object.entries({
    expectedSystemKey, expectedProducer, expectedSessionId, expectedTraceId,
  })) {
    if (typeof value !== 'string' || value.length === 0) throw new TypeError(`${name} is required`);
  }

  const source = requireRows(sourceRows, 'source outbox');
  const inbox = requireRows(inboxRows, 'platform inbox');
  const fact = requireRows(factRows, 'platform fact');
  const identity = { producer: expectedProducer, sessionId: expectedSessionId };

  requireIdentity(source, identity, 'source outbox');
  requireIdentity(inbox, identity, 'platform inbox');
  requireIdentity(fact, identity, 'platform fact');

  const sequence = requireSequence(source.sequence_no, 'source outbox');
  if (requireSequence(inbox.sequence_no, 'platform inbox') !== sequence
      || requireSequence(fact.sequence_no, 'platform fact') !== sequence) {
    throw new Error('source/inbox/fact sequence_no mismatch');
  }
  if (!source.event_id || source.event_id !== inbox.event_id || source.event_id !== fact.event_id) {
    throw new Error('source/inbox/fact event_id mismatch');
  }
  if (source.status !== 'SENT') throw new Error('source outbox event is not SENT');
  if (inbox.status !== 'PROCESSED' || inbox.system_key !== expectedSystemKey) {
    throw new Error('platform inbox is not processed in the expected system');
  }
  if (source.event_type !== 'TURN_COMPLETED'
      || fact.event_type !== source.event_type
      || fact.status !== 'COMPLETED'
      || fact.system_key !== expectedSystemKey
      || fact.trace_id !== expectedTraceId) {
    throw new Error('platform fact is not the matching completed native turn');
  }

  return {
    systemKey: expectedSystemKey,
    producer: expectedProducer,
    sessionId: expectedSessionId,
    traceId: expectedTraceId,
    eventCount: 1,
    eventIds: [source.event_id],
    sequenceNumbers: [sequence],
    sourceStatus: source.status,
    inboxStatus: inbox.status,
    factStatus: fact.status,
  };
}
