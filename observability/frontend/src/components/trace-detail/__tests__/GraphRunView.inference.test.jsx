import React from 'react';
import { render, fireEvent, cleanup } from '@testing-library/react';
import { afterEach, describe, test, expect, vi } from 'vitest';
import GraphRunView from '../GraphRunView';
import { buildTvdTrace } from '../tvdModel';

afterEach(() => { cleanup(); vi.useRealTimers(); });
function fixture(composite = false) {
  const runs = composite ? ['one', 'two'] : ['one'];
  const spanTree = runs.map((run, i) => ({ spanId: 'g-' + run, spanKind: 'GRAPH_RUN',
    graphId: 'graph-' + run, graphRunId: run, systemKey: 'native-jiuwen', operationName: 'graph-' + run,
    durationMs: 100, attributes: { 'graph.run.id': run, 'graph.id': 'graph-' + run },
    children: ['a', 'b'].map((node, j) => ({ spanId: run + '-' + node, parentSpanId: 'g-' + run,
      spanKind: 'GRAPH_NODE', nodeId: node, operationName: node, durationMs: 20,
      attributes: { 'graph.run.id': run, 'graph.node.id': node }, children: [] })) }));
  return buildTvdTrace({ traceId: 'inference-contract', systemKey: 'native-jiuwen', durationMs: 300,
    graphDefinition: composite ? null : JSON.stringify({ graphId: 'graph-one', nodes: [{ id: 'a' }, { id: 'b' }], edges: [{ from: 'a', to: 'b' }] }),
    spanTree, waterfallSpans: runs.flatMap((run, i) => [
      { spanId: 'g-' + run, startOffsetMs: i * 100 },
      { spanId: run + '-a', startOffsetMs: i * 100 + 10 },
      { spanId: run + '-b', startOffsetMs: i * 100 + 40 },
    ]) });
}
function mount(tvd) { return render(<GraphRunView tvd={tvd} onSelect={() => {}} />); }
function play(view) {
  fireEvent.click(view.getByTestId('tvd-replay'));
  const highlighted = new Set();
  for (let i = 0; i < 100; i += 1) {
    vi.advanceTimersByTime(100);
    view.container.querySelectorAll('path[data-edge].runedge').forEach(el => highlighted.add(el));
  }
  return [...highlighted];
}
const proof = { runId: 'one', systemKey: 'native-jiuwen', edges: [{ from: 'a', to: 'b', state: 'OBSERVED', evidenceIds: ['exec-b'] }] };

describe('inferred topology is not an execution path', () => {
  test('composite display-order joins explicitly remain inferred and dashed', () => {
    const view = mount(fixture(true));
    const edges = [...view.container.querySelectorAll('path[data-edge]')];
    expect(edges.length).toBeGreaterThan(0);
    for (const edge of edges) {
      expect(edge).toHaveAttribute('data-edge-state', 'INFERRED');
      expect(edge).toHaveAttribute('stroke-dasharray', '5 4');
      expect(edge.querySelector('title')).toHaveTextContent('推断');
      expect(edge).not.toHaveAttribute('data-evidence-count');
    }
  });
  test('composite inferred joins never acquire execution replay highlighting', () => {
    vi.useFakeTimers(); const view = mount(fixture(true));
    expect(play(view)).toHaveLength(0);
  });
  test('static UNKNOWN relation is not replayed just because both nodes were called', () => {
    vi.useFakeTimers(); const view = mount(fixture());
    expect(play(view)).toHaveLength(0);
  });
  test('explicit same-run execution proof remains replayable', () => {
    vi.useFakeTimers(); const tvd = fixture(); tvd.businessRuns = [proof];
    const view = mount(tvd);
    const edge = view.container.querySelector('path[data-from="a"][data-to="b"]');
    expect(play(view).some(element => element === edge)).toBe(true);
  });
  test('foreign run cannot lend edge proof to replay', () => {
    vi.useFakeTimers(); const tvd = fixture(); tvd.businessRuns = [{ ...proof, runId: 'two' }];
    const view = mount(tvd);
    expect(play(view)).toHaveLength(0);
  });
});
