import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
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

test('collected canvas hides internal telemetry HTTP POST leaves by default and allows toggling them back', () => {
  const collectedSpans = [
    { spanId: 'root', operationName: 'POST /api/bank/chat', spanKind: 'SERVER', durationMs: 19, attributes: {} },
    { spanId: 'l0', parentSpanId: 'root', operationName: 'L0-DomainRouter', spanKind: 'AGENT', durationMs: 15, attributes: {} },
    { spanId: 'p1', parentSpanId: 'l0', operationName: 'POST', spanKind: 'CLIENT', durationMs: 8, attributes: { 'url.full': 'http://127.0.0.1:9090/api/v1/business-events' } },
    { spanId: 'p2', parentSpanId: 'l0', operationName: 'POST', spanKind: 'CLIENT', durationMs: 4, attributes: {} },
    { spanId: 'p3', parentSpanId: 'l0', operationName: 'POST', spanKind: 'CLIENT', durationMs: 4, attributes: {} },
  ];
  const { container } = render(<GraphRunView tvd={{
    traceId: '59531af168693066bf35a2872d85a7c1',
    runCanvas: 'collected',
    collectedSpans,
    spans: [],
    roots: [],
  }} onSelect={() => {}} />);

  expect(container.querySelectorAll('g.g-node')).toHaveLength(1);
  fireEvent.click(screen.getByTestId('tvd-mode-compact'));
  expect(container.querySelectorAll('g.g-node')).toHaveLength(2);
  fireEvent.click(screen.getByTestId('tvd-mode-full'));
  expect(container.querySelectorAll('g.g-node')).toHaveLength(5);
});

test('projects HTTP chains onto their nearest visible ancestor without changing calls or claiming evidence', () => {
  const collectedSpans = [
    ['root', null, 'AGENT'], ['hop', 'root', 'CLIENT'], ['hop2','hop','HTTP'],
    ['work','hop2','GRAPH_NODE'], ['leaf','work','SERVER'], ['model','work','GEN_AI'],
    ['orphan','absent','AGENT'],
  ].map(([spanId,parentSpanId,spanKind]) => Object.freeze({spanId,parentSpanId,spanKind,operationName:spanId}));
  const {container} = render(<GraphRunView tvd={{traceId:'chain',runCanvas:'collected',collectedSpans,spans:[],roots:[]}} />);
  const paths = () => container.querySelectorAll('path.g-edge');
  expect(paths()).toHaveLength(2);
  expect(paths()[0]).toHaveAttribute('data-edge-state','COLLECTED_ANCESTOR');
  expect(paths()[0]).toHaveAttribute('data-skipped-http','2');
  expect(paths()[0]).toHaveAttribute('data-from','root');
  expect(paths()[0]).toHaveAttribute('data-to','work');
  expect(paths()[0]).toHaveAttribute('stroke-dasharray','5 4');
  expect(paths()[1]).toHaveAttribute('data-edge-state','COLLECTED_PARENT');
  fireEvent.click(screen.getByTestId('tvd-mode-compact'));
  expect(paths()).toHaveLength(4);
  fireEvent.click(screen.getByTestId('tvd-mode-full'));
  expect(paths()).toHaveLength(5);
  expect(paths()[2]).toHaveAttribute('data-from','hop2');
  expect(container.querySelector('[data-edge-state="OBSERVED"]')).toBeNull();
  expect(screen.queryByTestId('tvd-replay')).toBeNull();
});

test('HTTP-only traces keep the mode selector and have a recoverable empty business view', () => {
  const tvd={traceId:'http',runCanvas:'collected',spans:[],roots:[],
    collectedSpans:[{spanId:'r',spanKind:'HTTP',operationName:'POST'}]};
  render(<GraphRunView tvd={tvd} />);
  expect(screen.getByTestId('tvd-graph-empty')).toHaveTextContent('仅有 HTTP');
  fireEvent.click(screen.getByTestId('tvd-mode-full'));
  expect(screen.getByRole('button',{name:/POST/})).toBeInTheDocument();
});

test('the original definition, selection and replay return after inspecting raw calls', () => {
  const graph = {spanId:'graph', spanKind:'GRAPH_RUN', graphId:'g', graphRunId:'r',
    operationName:'graph', durationMs:12, attributes:{}, children:[]};
  const tvd = buildTvdTrace({traceId:'definition', systemKey:'example', durationMs:12,
    graphDefinition:JSON.stringify({graphId:'g', nodes:[{id:'a',label:'Defined stage'}],edges:[]}),
    collectedSpans:[graph,{spanId:'raw',parentSpanId:'graph',operationName:'POST /service',spanKind:'HTTP'}],
    spanTree:[graph], waterfallSpans:[{spanId:'graph',startOffsetMs:0}]});
  const {container} = render(<GraphRunView tvd={tvd} selectedId="graph" onSelect={()=>{}} />);
  const svg = () => container.querySelector('#tvd-gsvg').innerHTML;
  const original = svg();
  expect(screen.getByTestId('tvd-replay')).toBeInTheDocument();
  fireEvent.click(screen.getByTestId('tvd-mode-full'));
  expect(screen.queryByTestId('tvd-replay')).toBeNull();
  expect(screen.queryByTestId('tvd-business-graph-status')).toBeNull();
  expect(screen.getByRole('button',{name:/POST/})).toBeInTheDocument();
  fireEvent.click(screen.getByTestId('tvd-mode-business'));
  expect(svg()).toEqual(original);
});
