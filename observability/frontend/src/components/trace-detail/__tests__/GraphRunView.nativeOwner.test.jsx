import React from 'react';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import TraceDetailDrawer from '../TraceDetailDrawer';
import { buildTvdTrace, graphOverviewSpan, selectRunCanvas } from '../tvdModel';

afterEach(() => { cleanup(); window.history.replaceState(null, '', '/'); });

function fixture() {
  const spans = ['producer', 'consumer', 'workflow', 'node'].map((spanId, i, ids) => ({
    spanId, parentSpanId: ids[i - 1], operationName: 'native', systemKey: 'mall',
    spanKind: 'OTHER', statusCode: 'OK', durationMs: 10, attributes: {},
  }));
  const tree = spans.reduceRight((children, s) => [{ ...s, children }], []);
  return {
    traceId: 'native', systemKey: 'mall', systemKeys: ['mall'], intent: 'ORCHESTRATION',
    spanTree: tree, collectedSpans: spans, durationMs: 20,
    waterfallSpans: spans.map((s, i) => ({ spanId: s.spanId, startOffsetMs: i })),
    graphDefinition: JSON.stringify({ graphId: 'g', nodes: [{ id: 'n' }], edges: [] }),
    businessRuns: [{ systemKey: 'mall', runId: 'r', definitionRef: { spanId: 'workflow', revision: 1, contentHash: 'f'.repeat(64) },
      totalSteps: 3, sourceStatus: 'partial-succeeded', nodes: [{ nodeId: 'n', state: 'OBSERVED' }],
      edges: [], executions: [{ executionId: 'e', nodeId: 'n' }] }],
  };
}

test('the server reference locates a non-root workflow without changing its native kind or attributes', async () => {
  const trace = fixture();
  const tvd = buildTvdTrace(trace);
  expect(selectRunCanvas(trace)).toBe('definition');
  expect(graphOverviewSpan(tvd).id).toBe('workflow');
  expect(tvd.byId.get('workflow').type).not.toBe('graph');
  expect(tvd.byId.get('workflow').graphRunId).toBeNull();
  render(<TraceDetailDrawer visible trace={trace} onClose={vi.fn()} />);
  fireEvent.click(await screen.findByTestId('tvd-tabgraph'));
  expect(screen.getByLabelText('工作流运行概况')).toHaveTextContent('部分成功');
  expect(screen.getByTestId('tvd-span-id')).toHaveTextContent('workflow');
  expect(screen.getByTestId('tvd-dmeta')).toHaveTextContent('Span 状态');
  expect(document.querySelector('[data-return-span-id="workflow"]')).not.toBeNull();
  expect(document.querySelector('.g-edge.observed')).toBeNull();
});

test.each([1, 2])('drill into exact child spans with %i candidate(s), never a nearby call', async count => {
  const trace = fixture();
  const node = trace.collectedSpans[3];
  node.attributes['node.id'] = 'n';
  node.attributes['node.execution_id'] = 'e';
  trace.collectedSpans.push({ ...node, spanId: 'wrong-parent', parentSpanId: 'producer' });
  if (count === 2) trace.collectedSpans.push({ ...node, spanId: 'retry' });
  render(<TraceDetailDrawer visible trace={trace} onClose={vi.fn()} />);
  fireEvent.click(await screen.findByTestId('tvd-tabgraph'));
  fireEvent.click(document.querySelector('[data-nodeid="n"]'));
  if (count === 2) {
    expect(screen.getByTestId('tvd-span-id')).toHaveTextContent('workflow');
    const select = screen.getByLabelText('选择节点调用');
    expect(Array.from(select.options, option => option.value)).toEqual(['', 'node', 'retry']);
    fireEvent.change(select, { target: { value: 'retry' } });
  }
  expect(screen.getByTestId('tvd-span-id')).toHaveTextContent(count === 2 ? 'retry' : 'node');
});

test('a pruned waterfall still resolves the exact collected owner', () => {
  const trace = fixture();
  trace.spanTree = [{ ...trace.spanTree[0], children: [] }];
  const tvd = buildTvdTrace(trace);
  expect(tvd.byId.has('workflow')).toBe(false);
  expect(graphOverviewSpan(tvd).id).toBe('workflow');
});

test('a legacy definition without an owner keeps its canvas but cannot claim a workflow', () => {
  const trace = fixture();
  trace.intent = 'CHAT';
  trace.businessRuns[0].definitionRef.spanId = null;
  expect(selectRunCanvas(trace)).toBe('definition');
  expect(buildTvdTrace(trace).workflowOwnerId).toBeFalsy();
});

test.each([
  ['foreign run', t => { t.businessRuns[0].systemKey = 'other'; }],
  ['foreign owner', t => { t.collectedSpans[2].systemKey = 'other'; }],
  ['mixed trace', t => { t.systemKeys.push('other'); }],
  ['multiple runs', t => { t.businessRuns.push({ ...t.businessRuns[0], runId: 'another' }); }],
  ['duplicate owner', t => { t.collectedSpans.push(t.collectedSpans[2]); }],
  ['unknown owner', t => { t.businessRuns[0].definitionRef.spanId = 'missing'; }],
  ['conflicting key', t => { t.collectedSpans[2].attributes['graph.run.id'] = 'foreign'; }],
  ['unavailable', t => { t.graphDefinitionUnavailableReason = 'REDACTED'; }],
  ['no definition', t => { t.graphDefinition = null; }],
  ['invalid definition', t => { t.graphDefinition = '{}'; }],
])('%s cannot lend a workflow to the canvas', (_, change) => {
  const trace = fixture();
  change(trace);
  trace.collectedSpans[0].attributes['graph.definition'] = fixture().graphDefinition;
  const tvd = buildTvdTrace(trace);
  expect(tvd.runCanvas).toBe('collected');
  expect(tvd.graphDef).toBeNull();
  expect(tvd.workflowOwnerId).toBeFalsy();
});
