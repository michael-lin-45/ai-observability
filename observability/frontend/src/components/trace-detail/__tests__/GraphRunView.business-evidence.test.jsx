import React from 'react';
import { render } from '@testing-library/react';
import { describe, test, expect } from 'vitest';
import GraphRunView from '../GraphRunView';
import { buildTvdTrace } from '../tvdModel';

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
