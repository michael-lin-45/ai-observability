import React from 'react';
import { render, screen, fireEvent } from '@testing-library/react';
import { expect, test } from 'vitest';
import { buildTvdTrace, displayDuration, wallClockWindow, barGeom } from '../tvdModel';
import TraceDetailDrawer from '../TraceDetailDrawer';
import { hoverCardModel } from '../WaterfallView';
import { normalizeTraceDetail, normalizeSpanNode } from '../../../api/normalizers';

const trace = { traceId: 'negative', systemKey: 'native-jiuwen', status: 'OK', durationMs: 0,
  traceStartEpochMs: Date.parse('2026-10-11T00:00:01Z'),
  startTime: '2026-10-11T00:00:01Z',
  spanTree: [{ spanId: 'root', operationName: 'negative-root', spanKind: 'GRAPH_RUN', durationMs: -1000,
    startTime: '2026-10-11T00:00:01Z', endTime: '2026-10-11T00:00:00Z',
    clockSkewReason: 'CLOCK_SKEW_NEGATIVE_DURATION', attributes: {}, children: [] }],
  waterfallSpans: [{ spanId: 'root', startOffsetMs: 0, durationMs: -1000 }],
};
test('raw negative duration and end survive while bar geometry is nonnegative', () => {
  const tvd = buildTvdTrace(trace); const span = tvd.byId.get('root');
  expect(span.d).toBe(0);
  expect(span.rawDurationMs).toBe(-1000);
  expect(displayDuration(span, tvd)).toBe(-1000);
  expect(wallClockWindow(tvd, span)).toMatchObject({ startMs: Date.parse(trace.startTime),
    endMs: Date.parse('2026-10-11T00:00:00Z'), durationMs: -1000 });
  expect(parseFloat(barGeom(span, 1).width)).toBeGreaterThanOrEqual(0);
  expect(hoverCardModel(span, tvd).dur).toBe('-1000ms');
});
test('actual Inspector shows negative raw duration and a skew badge, not repaired 0ms', () => {
  render(<TraceDetailDrawer trace={trace} visible onClose={() => {}} />);
  expect(screen.getByTestId('tvd-clock-skew')).toHaveTextContent('时钟疑似偏移');
  expect(screen.getByTestId('tvd-dmeta')).toHaveTextContent('-1000ms');
});
test('negative raw sample cannot invent a zero self/child time decomposition', () => {
  render(<TraceDetailDrawer trace={trace} visible onClose={() => {}} />);
  fireEvent.click(screen.getByText('用量·时延'));
  expect(screen.getByTestId('tvd-tbreak-text')).toHaveTextContent('时间分解不可用');
  expect(screen.getByTestId('tvd-tbreak-text')).toHaveTextContent('-1000ms');
});
test('API normalizer to Inspector preserves the original negative sample', () => {
  const normalized = normalizeTraceDetail(trace);
  expect(normalized.spanTree[0].durationMs).toBe(-1000);
  const tvd = buildTvdTrace(normalized);
  expect(displayDuration(tvd.byId.get('root'), tvd)).toBe(-1000);
  render(<TraceDetailDrawer trace={normalized} visible onClose={() => {}} />);
  expect(screen.getByTestId('tvd-dmeta')).toHaveTextContent('-1000ms');
});
test('legacy span duration alias also preserves negative values rather than repairing them', () => {
  expect(normalizeSpanNode({ duration_ms: -25 }).durationMs).toBe(-25);
  expect(normalizeSpanNode({ duration: 'not-a-number' }).durationMs).toBe(0);
});

test('unavailable E2E remains null through normalization and both visible totals', () => {
  const normalized = normalizeTraceDetail({ ...trace, durationMs: null, totalDurationMs: null,
    durationStatus: 'UNAVAILABLE', durationReason: 'CLOCK_SKEW' });
  expect(normalized.durationMs).toBeNull();
  expect(normalized.totalDurationMs).toBeNull();
  const tvd = buildTvdTrace(normalized);
  expect(tvd.totalMs).toBe(0); // drawing only, never a measurement
  expect(tvd.totalDurationMs).toBeNull();
  render(<TraceDetailDrawer trace={normalized} visible onClose={() => {}} />);
  expect(screen.getByTestId('tvd-stat-total')).toHaveTextContent('不可用');
  expect(screen.getByTestId('tvd-stat-total')).not.toHaveTextContent('0ms');
  expect(screen.getByText('E2E 不可用')).toBeInTheDocument();
  expect(screen.getByTestId('tvd-dmeta')).toHaveTextContent('-1000ms');
});

test('valid zero total remains a measurement, unlike absent duration', () => {
  const valid = normalizeTraceDetail({ ...trace, durationMs: 0, totalDurationMs: 0,
    durationStatus: 'AVAILABLE', durationReason: 'ROOT_DURATION' });
  expect(buildTvdTrace(valid).totalDurationMs).toBe(0);
  expect(normalizeTraceDetail({ traceId: 'missing' }).totalDurationMs).toBeNull();
});
