import React from 'react';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { fetchGraphDefinition } from '../../../api/client';
import { normalizeTraceDetail } from '../../../api/normalizers';
import { setActiveLocale } from '../../../i18n/locale';
import TraceTable from '../../TraceTable';
import TraceDetailDrawer from '../TraceDetailDrawer';
import { computeKindHidden } from '../WaterfallView';
import { buildTvdTrace, graphDefinitionCacheKey, layoutCollectedForest } from '../tvdModel';

vi.mock('../../../api/client', () => ({
  fetchGraphDefinition: vi.fn(),
}));

afterEach(() => {
  cleanup();
  setActiveLocale('zh-CN');
  window.history.replaceState(null, '', '/');
});

const first = '1700000000001';
const second = '1700000000002';
const skipped = '1700000000003';
const hash = 'a'.repeat(64);
function node(spanId, nodeId, execution, parentSpanId = 'workflow', durationMs = 14, statusCode = 'OK') {
  return {
    spanId, parentSpanId, systemKey: 'mall', operationName: 'Dify Node HTTP Request',
    spanKind: 'GRAPH_NODE', nodeId, durationMs, statusCode,
    attributes: { 'node.id': nodeId, 'node.type': 'http-request', 'node.execution_id': execution },
  };
}

function fixture() {
  const calls = [
    node('attempt-1', first, 'execution-1', 'workflow', 14, 'ERROR'),
    node('attempt-2', first, 'execution-1', 'workflow', 22),
    node('attempt-3', second, 'execution-2', 'workflow', null, 'UNSET'),
    node('wrong-parent', first, 'execution-1', 'producer'),
    node('wrong-execution', first, 'execution-2'),
  ];
  const workflow = {
    spanId: 'workflow', parentSpanId: 'producer', operationName: 'Dify Workflow Run', systemKey: 'mall',
    spanKind: 'GRAPH_RUN', graphId: 'my-graph', graphRunId: 'run', durationMs: 125, statusCode: 'ERROR',
  };
  const producer = {
    spanId: 'producer', operationName: 'Dify Task Producer', systemKey: 'mall',
    spanKind: 'OTHER', durationMs: 130, statusCode: 'OK',
  };
  return normalizeTraceDetail({
    traceId: 'trace', systemKey: 'mall', systemKeys: ['mall'], difyWorkflow: true,
    workflowName: 'my-graph', workflowStatus: 'partial-succeeded', durationMs: 125, statusCode: 'ERROR',
    collectedSpans: [producer, workflow, ...calls],
    spanTree: [{ ...producer, children: [
      { ...workflow, children: calls.filter(call => call.parentSpanId === workflow.spanId) },
      calls.find(call => call.parentSpanId === producer.spanId),
    ] }],
    waterfallSpans: [{ spanId: 'producer', startOffsetMs: 0 },
      { spanId: 'workflow', startOffsetMs: 5 }, { spanId: 'attempt-1', startOffsetMs: 10 },
      { spanId: 'attempt-2', startOffsetMs: 24 }, { spanId: 'attempt-3', startOffsetMs: 46 }],
    graphDefinition: JSON.stringify({
      graphId: 'my-graph', nodes: [first, second, skipped].map(id => ({ id, label: id })), edges: [],
    }),
    businessRuns: [{
      systemKey: 'mall', graphId: 'my-graph', runId: 'run', definitionRef: { spanId: 'workflow', contentHash: hash },
      sourceStatus: 'partial-succeeded', totalSteps: 2, executionListComplete: true,
      nodes: [first, second].map(nodeId => ({ nodeId, state: 'OBSERVED' })),
      edges: [], executions: [{ nodeId: first, executionId: 'execution-1' }, { nodeId: second, executionId: 'execution-2' }],
    }],
  });
}

test('lists the Dify workflow, measured duration and the two independent statuses', () => {
  const trace = fixture();
  const onViewDetail = vi.fn();
  render(<TraceTable traces={[trace]} onViewDetail={onViewDetail} />);
  expect(screen.getByText('Dify 工作流')).toBeInTheDocument();
  expect(screen.getByText('my-graph')).toBeInTheDocument();
  expect(screen.getByText('125ms')).toBeInTheDocument();
  expect(screen.getByLabelText('技术状态 · 异常')).toBeInTheDocument();
  expect(screen.getByLabelText('原生运行状态 · 部分成功')).toHaveAttribute('title', 'partial-succeeded');
  expect(screen.getAllByText('未采集')).toHaveLength(2);
  fireEvent.click(screen.getByTestId('trace-open-detail'));
  expect(onViewDetail).toHaveBeenCalledWith(trace);
});

test('only a matching definition can supply labels and only exact native calls inherit them', () => {
  const trace = fixture();
  const key = graphDefinitionCacheKey('mall', 'my-graph', hash);
  const tvd = buildTvdTrace(trace, { graphDefinitions: {
    [key]: { status: 'ready', nodeLabels: { [first]: 'HTTP Request 1', [second]: 'HTTP Request 2' } },
  } });
  expect(tvd.graphDef.nodes.map(node => node.label))
    .toEqual(['HTTP 请求 · 1', 'HTTP 请求 · 2', '工作流节点']);
  expect(tvd.byId.get('attempt-2').name).toBe('HTTP 请求 · 1');
  expect(tvd.byId.get('wrong-parent').name).toBe('HTTP 请求');
  expect(tvd.byId.get('wrong-execution').name).toBe('HTTP 请求');
  expect(tvd.byId.get('attempt-3').durationMissing).toBe(true);
  expect(tvd.workflowNodeSpans.get(first).map(call => call.spanId)).toEqual(['attempt-1', 'attempt-2']);
});

test('retains technical operations and classifies them in both native span views', () => {
  const trace = fixture();
  const technical = [
    ['Dify SQL SELECT', 'db'],
    ['Dify Redis GET', 'cache'],
    ['Dify HTTP POST', 'http'],
    ['Dify task publish', 'queue'],
    ['Dify task consume', 'queue'],
    ['Dify server request', 'request'],
    ['Dify internal operation', 'internal'],
    ['arbitrary unrecognized operation', 'other'],
  ];
  for (const [index, [operationName]] of technical.entries()) {
    const span = {
      spanId: `tech-${index}`, parentSpanId: 'producer', systemKey: 'mall',
      operationName, spanKind: 'OTHER', durationMs: 2,
    };
    trace.spanTree[0].children.push(span);
    trace.collectedSpans.push(span);
  }
  const tvd = buildTvdTrace(trace);
  const collected = layoutCollectedForest(trace.collectedSpans, tvd);
  const kinds = new Set(tvd.spans.map(span => span.type));
  const hidden = computeKindHidden(tvd, kinds, true);
  expect(hidden.has('tech-1')).toBe(true);
  expect(hidden.has('tech-3')).toBe(true);
  expect(hidden.has('attempt-1')).toBe(false);
  expect(computeKindHidden(tvd, kinds, false).size).toBe(0);
  for (const [index, [operationName, type]] of technical.entries()) {
    const id = `tech-${index}`;
    expect(tvd.byId.get(id)).toMatchObject({ name: operationName, type, rawKind: 'OTHER' });
    expect(collected.nodes.find(node => node.span.id === id).span).toMatchObject({ name: operationName, type });
  }
  expect(buildTvdTrace({ ...trace, difyWorkflow: false }).byId.get('tech-0').type).toBe('other');
});

test('presents localized labels, durations and statuses, and drills into the exact attempt', async () => {
  setActiveLocale('en-US');
  const trace = fixture();
  fetchGraphDefinition.mockResolvedValue({
    systemKey: 'mall', graphId: 'my-graph', contentHash: hash,
    definitionJson: trace.graphDefinition,
    nodeLabels: { [first]: 'HTTP Request 1', [second]: 'HTTP Request 2' },
  });
  render(<TraceDetailDrawer visible trace={trace} onClose={vi.fn()} />);
  expect(screen.getByTestId('tvd-workflow-status')).toHaveTextContent('Source run status · Partial success');
  expect(screen.getByTestId('tvd-tab-mt')).toBeInTheDocument();
  expect(screen.getByTestId('tvd-technical-status')).toHaveTextContent('ERROR');
  const search = screen.getByTestId('tvd-search');
  fireEvent.change(search, { target: { value: 'attempt-3' } });
  fireEvent.keyDown(search, { key: 'Enter' });
  expect(screen.getByTestId('tvd-span-id')).toHaveTextContent('attempt-3');
  fireEvent.click(screen.getByTestId('tvd-tabgraph'));
  const firstItem = document.querySelector(`[data-nodeid="${first}"]`);
  const secondItem = document.querySelector(`[data-nodeid="${second}"]`);
  await waitFor(() => expect(firstItem).toHaveAttribute('aria-label', expect.stringContaining('HTTP request · 1')));
  expect(fetchGraphDefinition).toHaveBeenCalledWith({ systemKey: 'mall', graphId: 'my-graph', contentHash: hash });
  expect(secondItem).toHaveAttribute('aria-label', expect.stringContaining('HTTP request · 2'));
  expect(secondItem.querySelector('.g-nsub')).toHaveAttribute('title', 'Duration not provided · Not provided');
  fireEvent.click(firstItem);
  const select = screen.getByLabelText('Select a node call');
  expect(Array.from(select.options, opt => opt.value)).toEqual(['', 'attempt-1', 'attempt-2']);
  expect(select.options[1]).toHaveTextContent('14ms');
  fireEvent.change(select, { target: { value: 'attempt-1' } });
  expect(screen.getByTestId('tvd-span-id')).toHaveTextContent('attempt-1');
  expect(firstItem.querySelector('.g-nsub')).toHaveAttribute('title', '14ms · Error');
});
