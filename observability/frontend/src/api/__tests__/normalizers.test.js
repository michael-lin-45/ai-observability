import { describe, expect, test } from 'vitest';
import {
  normalizeAlertEvent,
  normalizeInsightPayload,
  normalizePageEnvelope,
  normalizeProcessEvidence,
  normalizeScopeMeta,
  normalizeSessionDetail,
  normalizeTraceDetail,
} from '../normalizers';

describe('observability API normalizers', () => {
  test('keeps only the typed fragment proof associated with the reasoning record', () => {
    const traceId = '1'.repeat(32);
    const spanId = '2'.repeat(16);
    const invocationId = traceId + spanId;
    const recordId = '3'.repeat(64);
    const record = { recordKind: 'REASONING_OBSERVED', spanId, recordId, invocationId };
    const proof = {
      algorithm: 'HMAC-SHA-256', traceId, spanId, invocationId, recordId,
      providerCallId: '4'.repeat(32), sourcePath: 'choices[0].delta.reasoning',
      fragments: [{ utf8Bytes: 3, hmacSha256: '5'.repeat(64) }],
    };
    const { records } = normalizeProcessEvidence({ records: [
      { ...record, fragmentEvidence: { ...proof, secret: 'fixture-extra' } },
      { ...record, fragmentEvidence: { ...proof, recordId: '6'.repeat(64) } },
    ] });
    expect(records[0].fragmentEvidence).toEqual(proof);
    expect(records[1]).not.toHaveProperty('fragmentEvidence');
  });

  test('preserves the optional reasoning registration flag without inventing a value', () => {
    for (const value of [false, true]) {
      expect(normalizeProcessEvidence({ capabilities: { reasoningCaptureEnabled: value } }).capabilities)
        .toHaveProperty('reasoningCaptureEnabled', value);
    }
    expect(normalizeProcessEvidence({ capabilities: {} }).capabilities).not.toHaveProperty('reasoningCaptureEnabled');
    expect(normalizeProcessEvidence({ capabilities: { reasoningCaptureEnabled: 'false' } }).capabilities)
      .not.toHaveProperty('reasoningCaptureEnabled');
  });

  test('normalizes array and paged responses into one page envelope', () => {
    expect(normalizePageEnvelope([{ id: 1 }])).toMatchObject({
      content: [{ id: 1 }],
      totalElements: 1,
      totalPages: 1,
      number: 0,
      size: 1,
    });

    expect(normalizePageEnvelope({ records: [{ id: 2 }], total: '21', page: 2, pageSize: 10 }))
      .toMatchObject({ content: [{ id: 2 }], totalElements: 21, totalPages: 3, number: 2, size: 10 });
  });

  test('normalizes session timeline into trace-linked graph turns without inventing payload', () => {
    const result = normalizeSessionDetail({
      sessionId: 'session-1',
      totalDurationMs: 1200,
      timeline: [{
        sequence: 7,
        graph_run_id: 'graph-run-7',
        trace_id: 'trace-7',
        query: '查询余额',
        answer: null,
        businessOutcome: 'WAITING_USER',
        duration_ms: 320,
      }],
    });

    expect(result.turns[0]).toMatchObject({
      turnNumber: 7,
      turnIndex: 7,
      graphRunId: 'graph-run-7',
      traceId: 'trace-7',
      userMessage: '查询余额',
      aiMessage: '',
      status: 'WAITING_USER',
      durationMs: 320,
    });
    expect(result.turns[0].payloadAvailable).toBe(false);
  });

  test('keeps missing session tokens and duration as missing instead of zero', () => {
    const result = normalizeSessionDetail({
      sessionId: 'session-gap',
      turns: [{ turnNumber: 1, userMessage: '查询', aiMessage: '好的', status: 'COMPLETED' }],
    });

    expect(result.tokens).toBeNull();
    expect(result.totalDurationMs).toBeNull();
    expect(result.durationText).toBe('缺数');
    expect(result.summary.totalTokens).toBeNull();
    expect(result.turns[0].tokens).toBeNull();
    expect(result.turns[0].durationMs).toBeNull();
  });

  test('normalizes a recursive Graph Run to node to atomic span tree', () => {
    const result = normalizeTraceDetail({
      traceId: 'trace-1',
      totalDurationMs: '960',
      ttft: '220',
      spanTree: [{
        name: 'bank.transfer',
        span_kind: 'GRAPH_RUN',
        attributes: { 'graph.run.id': 'run-1' },
        children: [{
          operationName: 'extractParams',
          spanKind: 'GRAPH_NODE',
          node_id: 'extractParams',
          outcome: 'COMPLETED',
          children: [{
            operationName: 'qwen-plus',
            spanKind: 'GEN_AI',
            statusCode: 'OK',
          }],
        }],
      }],
    });

    expect(result).toMatchObject({ durationMs: 960, ttftMs: 220 });
    expect(result.spanTree[0]).toMatchObject({
      operationName: 'bank.transfer',
      spanKind: 'GRAPH_RUN',
      graphRunId: 'run-1',
    });
    expect(result.spanTree[0].children[0]).toMatchObject({
      spanKind: 'GRAPH_NODE',
      nodeId: 'extractParams',
      outcome: 'COMPLETED',
    });
    expect(result.spanTree[0].children[0].children[0].spanKind).toBe('GEN_AI');
  });

  test('normalizes insight evidence and preserves non-numeric source states', () => {
    const result = normalizeInsightPayload({
      cards: [{
        insightId: 'ins-1',
        value: null,
        evidence: {
          metricId: 'QLT-021',
          source_status: 'waiting_source',
          evidenceSource: 'evaluation-system',
          windowStart: '2026-08-25T00:00:00Z',
          windowEnd: '2026-08-25T01:00:00Z',
        },
      }],
    });

    expect(result.cards[0].evidence).toMatchObject({
      metricId: 'QLT-021',
      sourceStatus: 'WAITING_SOURCE',
      source: 'evaluation-system',
      window: {
        start: '2026-08-25T00:00:00Z',
        end: '2026-08-25T01:00:00Z',
      },
    });
    expect(result.cards[0].value).toBeNull();
  });

  test('normalizes snake_case scope meta into a camelCase projection', () => {
    expect(normalizeScopeMeta({
      applied_systems: ['mbank-demo', ' crm ', '', 42, null],
      scope_kind: 'single',
      catalog_version: 'v9',
      semantic_mapping_version: 'v3',
    })).toEqual({
      appliedSystems: ['mbank-demo', 'crm'],
      scopeKind: 'SINGLE',
      catalogVersion: 'v9',
      semanticMappingVersion: 'v3',
    });
  });

  test('accepts camelCase aliases and tolerates missing fields', () => {
    expect(normalizeScopeMeta({ appliedSystems: ['crm'], scopeKind: 'all' })).toEqual({
      appliedSystems: ['crm'],
      scopeKind: 'ALL',
      catalogVersion: null,
      semanticMappingVersion: null,
    });
    expect(normalizeScopeMeta({})).toEqual({
      appliedSystems: [],
      scopeKind: null,
      catalogVersion: null,
      semanticMappingVersion: null,
    });
  });

  test('fails closed on malformed scope meta', () => {
    const empty = {
      appliedSystems: [],
      scopeKind: null,
      catalogVersion: null,
      semanticMappingVersion: null,
    };
    expect(normalizeScopeMeta(null)).toEqual(empty);
    expect(normalizeScopeMeta('mbank-demo')).toEqual(empty);
    expect(normalizeScopeMeta({ applied_systems: 'mbank-demo', appliedSystems: 42, scope_kind: 7 })).toEqual(empty);
  });

  test('normalizes alert evidence provenance', () => {
    expect(normalizeAlertEvent({
      id: 9,
      metric_id: 'PERF-001',
      sourceStatus: 'fresh',
      evidenceSource: 'prometheus',
      triggeredAt: '2026-08-25T01:02:03Z',
    })).toMatchObject({
      id: 9,
      metricId: 'PERF-001',
      sourceStatus: 'FRESH',
      source: 'prometheus',
      firedAt: '2026-08-25T01:02:03Z',
    });
  });
});
