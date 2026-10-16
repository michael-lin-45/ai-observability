import React from 'react';
import { render, screen } from '@testing-library/react';
import GraphRunView from '../GraphRunView';
import { buildTvdTrace } from '../tvdModel';

test.each([[100, '100ms'], [0, '0ms'], [-17, '-17ms'], [undefined, '耗时未提供']])(
  'collected canvas preserves provided duration %s and distinguishes missing', (durationMs, wanted) => {
    const { container } = render(<GraphRunView tvd={{ traceId: 'time', runCanvas: 'collected',
      collectedSpans: [{ spanId: 'one', operationName: 'duration source', spanKind: 'AGENT', durationMs }],
      spans: [], roots: [] }} onSelect={() => {}} />);
    expect(container.querySelector('g.g-node')).toHaveTextContent(wanted);
  });

test('an actual inline definition is not mislabeled as missing business graph source', () => {
  const tvd = buildTvdTrace({ traceId: 'defined', systemKey: 'native-jiuwen', durationMs: 10,
    graphDefinition: JSON.stringify({ graphId: 'g', nodes: [{ id: 'a' }], edges: [] }),
    spanTree: [{ spanId: 'g1', spanKind: 'GRAPH_RUN', graphRunId: 'run-1', graphId: 'g',
      operationName: 'graph', durationMs: 10, attributes: {}, children: [] }],
    waterfallSpans: [{ spanId: 'g1', startOffsetMs: 0 }],
  });
  render(<GraphRunView tvd={tvd} onSelect={() => {}} />);
  expect(screen.queryByTestId('tvd-business-graph-status')).not.toBeInTheDocument();
  expect(screen.getByTestId('tvd-replay')).toBeInTheDocument();
});

test('collected siblings share one parent exit instead of a separate rung per child', () => {
  const collectedSpans = [
    { spanId: 'chain', operationName: 'chain.BalanceAgent', spanKind: 'AGENT' },
    { spanId: 'llm1', parentSpanId: 'chain', operationName: 'llm.qwen3.8-27b', spanKind: 'GEN_AI' },
    { spanId: 'tool', parentSpanId: 'chain', operationName: 'tool.query_balance', spanKind: 'TOOL' },
    { spanId: 'llm2', parentSpanId: 'chain', operationName: 'llm.qwen3.8-27b', spanKind: 'GEN_AI' },
  ];
  const { container } = render(<GraphRunView tvd={{ traceId: 'fan', runCanvas: 'collected',
    collectedSpans, spans: [], roots: [] }} onSelect={() => {}} />);
  const edges = [...container.querySelectorAll('path.g-edge')];
  expect(edges).toHaveLength(3);
  const rungs = edges.map((edge) => edge.getAttribute('d').split(' L ')[1].split(',')[1]);
  expect(new Set(rungs).size).toBe(1);
});

test('collected call forest contains only raw parent edges, never invented START/END', () => {
  const collectedSpans = [
    { spanId: 'root-a', operationName: 'request A', spanKind: 'AGENT' },
    { spanId: 'child-a', parentSpanId: 'root-a', operationName: 'model A', spanKind: 'GEN_AI' },
    { spanId: 'root-b', operationName: 'request B', spanKind: 'AGENT' },
  ];
  const { container } = render(<GraphRunView tvd={{ traceId: 'native', runCanvas: 'collected',
    collectedSpans, spans: [], roots: [] }} onSelect={() => {}} />);
  expect(screen.getByTestId('tvd-collected-title')).toHaveTextContent('已采集调用');
  expect(screen.getByTestId('tvd-business-graph-status')).toHaveTextContent('WAITING_SOURCE');
  expect(screen.getByTestId('tvd-business-graph-status')).toHaveTextContent('未提供图定义');
  expect(screen.queryByTestId('tvd-g-start-arrow')).not.toBeInTheDocument();
  expect(screen.queryByTestId('tvd-g-end-arrow')).not.toBeInTheDocument();
  expect(screen.queryByTestId('tvd-g-end')).not.toBeInTheDocument();
  expect(screen.queryByText('START')).not.toBeInTheDocument();
  expect(screen.queryByTestId('tvd-replay')).not.toBeInTheDocument();
  expect(container.querySelectorAll('path.g-edge')).toHaveLength(1);
  expect(container.querySelector('path.g-edge')).toHaveAttribute('data-from', 'root-a');
  expect(container.querySelector('path.g-edge')).toHaveAttribute('data-to', 'child-a');
});

test('sensitive identifier redaction explains why graph binding is unavailable without exposing an id', () => {
  const tvd = buildTvdTrace({ traceId: 'redacted', systemKey: 'native-jiuwen', durationMs: 10,
    graphDefinitionUnavailableReason: 'SENSITIVE_ID_REDACTED',
    collectedSpans: [{ spanId: 'root', operationName: 'agent call', spanKind: 'AGENT', attributes: {} }],
    spanTree: [], waterfallSpans: [] });

  render(<GraphRunView tvd={tvd} onSelect={() => {}} />);

  expect(screen.getByTestId('tvd-business-graph-status')).toHaveTextContent(
    '图标识已按隐私规则脱敏，无法精确关联定义；当前仅展示已采集调用');
  expect(screen.getByTestId('tvd-business-graph-status')).not.toHaveTextContent('13800138000');
});
