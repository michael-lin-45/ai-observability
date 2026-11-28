import React from 'react';
import { render, cleanup, fireEvent, act } from '@testing-library/react';
import { afterEach, describe, test, expect, vi } from 'vitest';
import GraphRunView from '../GraphRunView';
import { buildTvdTrace } from '../tvdModel';

afterEach(() => { cleanup(); vi.useRealTimers(); });

function fixture(runId = 'run-a') {
  return buildTvdTrace({ traceId: 'trace-a', systemKey: 'native-jiuwen', durationMs: 10,
    graphDefinition: JSON.stringify({ graphId: 'graph-a', nodes: [{ id: 'a' }, { id: 'b' }], edges: [{ from: 'a', to: 'b' }] }),
    spanTree: [{ spanId: 'graph-span', spanKind: 'GRAPH_RUN', graphId: 'graph-a', graphRunId: runId,
      operationName: 'graph', durationMs: 10, attributes: runId ? { 'graph.run.id': runId } : {}, children: [] }],
    waterfallSpans: [{ spanId: 'graph-span', startOffsetMs: 0 }],
  });
}
function node(runs, runId = 'run-a') {
  const tvd = fixture(runId); tvd.businessRuns = runs;
  return render(<GraphRunView tvd={tvd} onSelect={() => {}} />).container.querySelector('[data-nodeid="b"]');
}
const evidence = (overrides = {}) => ({ runId: 'run-a', systemKey: 'native-jiuwen', executionListComplete: false,
  nodes: [{ nodeId: 'b', state: 'OBSERVED' }], ...overrides });

describe('business evidence without a call span', () => {
  test('bound OBSERVED is visible without inventing duration or clickable span metadata', () => {
    const element = node([evidence()]);
    expect(element).toHaveTextContent('已观测执行');
    expect(element).not.toHaveTextContent('0ms');
    expect(element).not.toHaveAttribute('role', 'button');
    expect(element).toHaveAttribute('data-observed');
  });
  test.each([
    evidence({ runId: 'other', executionListComplete: true, nodes: [] }),
    evidence({ systemKey: 'foreign', executionListComplete: true, nodes: [] }),
    evidence({ runId: 'other' }),
    evidence({ runId: 'other', definitionRef: { spanId: 'graph-span' }, executionListComplete: true, nodes: [] }),
  ])('another run or system cannot lend execution or completeness %#', run => {
    expect(node([run])).toHaveTextContent('未知');
  });
  test('only explicitly bound complete list can call a missing node unexecuted', () => {
    expect(node([evidence({ executionListComplete: true, nodes: [] })])).toHaveTextContent('未执行');
  });
  test('no run binding stays unknown even if the trace contains a complete list', () => {
    expect(node([evidence({ executionListComplete: true, nodes: [] })], null)).toHaveTextContent('未知');
  });
});

describe('business edge proof is separate from node observations', () => {
  const edgeProof = { from: 'a', to: 'b', state: 'OBSERVED', evidenceIds: ['exec-b'] };
  function edge(run) {
    const tvd = fixture(); tvd.businessRuns = [run];
    return render(<GraphRunView tvd={tvd} onSelect={() => {}} />).container.querySelector('path[data-from="a"][data-to="b"]');
  }
  test('bound predecessor evidence labels the edge, without needing call spans', () => {
    const element = edge(evidence({ edges: [edgeProof] }));
    expect(element).toHaveAttribute('data-edge-state', 'OBSERVED');
    expect(element).toHaveAttribute('data-evidence-count', '1');
    expect(element).not.toHaveClass('unused');
  });
  test.each([
    evidence({ nodes: [{ nodeId: 'a', state: 'OBSERVED' }, { nodeId: 'b', state: 'OBSERVED' }], edges: [] }),
    evidence({ runId: 'other', edges: [edgeProof] }),
    evidence({ systemKey: 'foreign', edges: [edgeProof] }),
    evidence({ edges: [{ ...edgeProof, evidenceIds: [] }] }),
  ])('nodes alone, foreign identity or empty evidence never prove an edge %#', run => {
    expect(edge(run)).toHaveAttribute('data-edge-state', 'UNKNOWN');
  });
});

describe('mixed-system trace resolves owning graph run by span system.key', () => {
  const productDef = {
    graph_id: 'bank.product.explain.v1',
    nodes: [
      { id: 'start' }, { id: 'extractParams' }, { id: 'paramRouter' },
      { id: 'askProductName' }, { id: 'select_product' },
      { id: 'interpret_product' }, { id: 'format_product' }, { id: 'end' },
    ],
    edges: [
      { from: 'start', to: 'extractParams' },
      { from: 'extractParams', to: 'paramRouter' },
      { from: 'paramRouter', cond: { SUPPORTED: 'select_product', ASK: 'askProductName' } },
      { from: 'select_product', to: 'interpret_product' },
      { from: 'interpret_product', to: 'format_product' },
      { from: 'format_product', to: 'end' },
      { from: 'askProductName', to: 'end' },
    ],
  };
  const executed = ['start', 'extractParams', 'paramRouter', 'select_product', 'interpret_product', 'format_product', 'end'];
  const productEdges = [
    ['start', 'extractParams'], ['extractParams', 'paramRouter'], ['paramRouter', 'select_product'],
    ['select_product', 'interpret_product'], ['interpret_product', 'format_product'], ['format_product', 'end'],
  ];

  function mixedProductTrace(runs) {
    return buildTvdTrace({
      traceId: '57582ca5e8c06ada308e3f4eb19e7c5d',
      systemKey: null,
      systemKeys: ['mbank-demo', 'mobile-bank-jiuwen-java'],
      graphDefinition: JSON.stringify(productDef),
      businessRuns: runs,
      spanTree: [{
        spanId: 'wf-root',
        operationName: 'workflow.input',
        spanKind: 'OTHER',
        durationMs: 49825,
        attributes: { 'system.key': 'mobile-bank-jiuwen-java' },
        children: [{
          spanId: 'graph-run-1',
          parentSpanId: 'wf-root',
          operationName: 'graph.run',
          spanKind: 'GRAPH_RUN',
          graphId: 'bank.product.explain.v1',
          graphRunId: 'wfrun-product-1',
          durationMs: 45935,
          attributes: {
            'system.key': 'mobile-bank-jiuwen-java',
            'graph.id': 'bank.product.explain.v1',
            'graph.run.id': 'wfrun-product-1',
          },
          children: executed.map((nodeId, idx) => ({
            spanId: `node-${idx}`,
            parentSpanId: 'graph-run-1',
            operationName: `graph.node.${nodeId}`,
            spanKind: 'GRAPH_NODE',
            graphId: 'bank.product.explain.v1',
            graphRunId: 'wfrun-product-1',
            nodeId,
            durationMs: 10,
            attributes: { 'system.key': 'mobile-bank-jiuwen-java' },
            children: [],
          })),
        }],
      }],
      waterfallSpans: [
        { spanId: 'wf-root', startOffsetMs: 0 },
        { spanId: 'graph-run-1', startOffsetMs: 100 },
        ...executed.map((_, idx) => ({ spanId: `node-${idx}`, startOffsetMs: 100 + idx * 10 })),
      ],
    });
  }

  test('renders 6 OBSERVED edges, replays all 6, and marks askProductName unexecuted when trace.systemKey is null', () => {
    vi.useFakeTimers();
    const tvd = mixedProductTrace([
      {
        runId: 'wfrun-product-1',
        systemKey: 'mobile-bank-jiuwen-java',
        executionListComplete: true,
        nodes: executed.map(nodeId => ({ nodeId, state: 'OBSERVED' })),
        edges: productEdges.map(([from, to], idx) => ({
          from, to, state: 'OBSERVED', evidenceIds: [`exec-${idx + 1}`],
        })),
        executions: executed.map((nodeId, idx) => ({
          executionId: `exec-${idx + 1}`, nodeId, stepIndex: idx,
        })),
      },
      {
        runId: 'wfrun-product-1',
        systemKey: 'mbank-demo',
        executionListComplete: false,
        nodes: [],
        edges: [{ from: 'paramRouter', to: 'askProductName', state: 'OBSERVED', evidenceIds: ['foreign'] }],
        executions: [],
      },
    ]);

    const view = render(<GraphRunView tvd={tvd} onSelect={() => {}} />);
    expect(view.container.querySelector('[data-nodeid="start"]')).toBeNull();
    expect(view.container.querySelector('[data-nodeid="end"]')).toBeNull();
    expect(view.container.querySelectorAll('path[data-edge-state="OBSERVED"]')).toHaveLength(4);
    expect(view.container.querySelector('path[data-from="paramRouter"][data-to="askProductName"]'))
      .toHaveAttribute('data-edge-state', 'UNKNOWN');
    const askNode = view.container.querySelector('[data-nodeid="askProductName"]');
    expect(askNode).toHaveTextContent('未执行');
    expect(askNode).toHaveAttribute('data-unexecuted');
    const selectNode = view.container.querySelector('[data-nodeid="select_product"]');
    expect(selectNode.querySelector('.g-nsub')).toHaveAttribute('title', expect.stringContaining('已观测执行×1'));
    expect(selectNode.querySelector('title')).toHaveTextContent('exec-4');
    expect(selectNode.querySelector('title')).toHaveTextContent('执行列表完整');

    fireEvent.click(view.getByTestId('tvd-replay'));
    const replayed = new Set();
    for (let i = 0; i < 25; i++) {
      act(() => { vi.advanceTimersByTime(700); });
      view.container.querySelectorAll('path[data-edge].runedge').forEach(edge => {
        replayed.add(`${edge.getAttribute('data-from')}->${edge.getAttribute('data-to')}`);
      });
    }
    const businessEdges = productEdges.filter(([from, to]) => from !== 'start' && to !== 'end');
    expect(replayed).toEqual(new Set(businessEdges.map(([from, to]) => `${from}->${to}`)));
  });
});
