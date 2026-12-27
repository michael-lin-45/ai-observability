import { expect, test } from 'vitest';
import { buildTvdTrace, childCoverage, selfDuration, isTraceOverviewSpan, ioEmptyReason } from '../tvdModel';

test('nested HTTP starts late and is not a second overview', () => {
  const trace = buildTvdTrace({ totalDurationMs: 4486, traceStartEpochMs: 10000, spanTree: [
    { spanId: 'entry', operationName: 'POST /chat', spanKind: 'HTTP', startEpochMs: 10000, durationMs: 4486,
      children: [{ spanId: 'service', operationName: 'POST /chat', spanKind: 'HTTP', durationMs: 184, startEpochMs: 14258 }] },
  ] });
  const child = trace.byId.get('service');
  expect(child.s).toBe(4258);
  expect(isTraceOverviewSpan(child, trace)).toBe(false);
  expect(ioEmptyReason(child, 'in')).toContain('HTTP');
  expect(trace.byId.get('entry').coverage).toEqual({ childCount: 1, selfMs: 4302,
    gaps: [{ start: 0, duration: 4258 }, { start: 4442, duration: 44 }] });
});

test('parallel and nested intervals are clipped and unioned, missing times cannot prove a gap', () => {
  const span = { s: 100, d: 100 };
  expect(selfDuration(span, [{ s: 90, d: 40 }, { s: 110, d: 40 }, { s: 115, d: 5 }, { s: 190, d: 30 }])).toBe(40);
  expect(childCoverage(span, [{ d: 4 }])).toBeNull();
  expect(childCoverage(span, [{ s: 120, d: -1 }])).toBeNull();
  expect(childCoverage(span, [{ s: 120, d: 3, clockSkewReason: 'skew' }])).toBeNull();
  expect(ioEmptyReason({ attributes: { 'ai.io.input.status': 'disabled' } })).toBe('采集已关闭');
});
