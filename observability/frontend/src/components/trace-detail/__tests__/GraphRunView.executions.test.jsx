import React from 'react';
import { render, cleanup } from '@testing-library/react';
import { afterEach, test, expect } from 'vitest';
import GraphRunView from '../GraphRunView';
import { buildTvdTrace, buildBusinessChain } from '../tvdModel';

afterEach(cleanup);
const definition = { graphId: 'g', nodes: [{ id: 'loop' }, { id: 'b' }, { id: 'c' }],
  edges: [{ from: 'loop', to: 'b' }, { from: 'loop', to: 'c' }] };
const run = { systemKey: 'native-jiuwen', runId: 'run-a', executionListComplete: false,
  nodes: [{ nodeId: 'loop', state: 'OBSERVED' }], edges: [], executions: [
    { executionId: 'exec-1', nodeId: 'loop', predecessorNodeId: null, stepIndex: 0 },
    { executionId: 'exec-2', nodeId: 'loop', predecessorNodeId: 'loop', stepIndex: 1 },
  ] };
function fixture(runs = [run], graphDefinition = definition) {
  return buildTvdTrace({ traceId: 'execution-contract', systemKey: 'native-jiuwen', durationMs: 100,
    graphDefinition: JSON.stringify(graphDefinition), businessRuns: runs,
    spanTree: [{ spanId: 'g', spanKind: 'GRAPH_RUN', graphId: 'g', graphRunId: 'run-a',
      operationName: 'graph', durationMs: 100, attributes: { 'graph.run.id': 'run-a' }, children: [] }],
    waterfallSpans: [{ spanId: 'g', startOffsetMs: 0 }] });
}
function mount(runs) { return render(<GraphRunView tvd={fixture(runs)} onSelect={() => {}} />).container; }

test('partial business list exposes distinct observed executions but never a total loop count', () => {
  const el = mount([{ ...run, executions: [...run.executions, run.executions[1]] }]).querySelector('[data-nodeid="loop"]');
  expect(el).toHaveTextContent('已观测执行×2');
  expect(el).not.toHaveTextContent('循环×');
  expect(el.querySelector('title')).toHaveTextContent('exec-1');
  expect(el.querySelector('title')).toHaveTextContent('exec-2');
  expect(el.querySelector('title')).toHaveTextContent('完整性未知');
  expect(el).not.toHaveAttribute('role', 'button');
});
test('foreign system and run cannot lend repeated identities to the node count', () => {
  const extra = { executionId: 'foreign-exec', nodeId: 'loop', stepIndex: 2 };
  const el = mount([run, { ...run, systemKey: 'foreign', executions: [extra] },
    { ...run, runId: 'other', executions: [extra] }]).querySelector('[data-nodeid="loop"]');
  expect(el).toHaveTextContent('已观测执行×2');
  expect(el.querySelector('title')).not.toHaveTextContent('foreign-exec');
});
test('two branches with the same predecessor do not acquire an edge between siblings', () => {
  const container = mount([{ ...run, edges: [
    { from: 'loop', to: 'b', state: 'OBSERVED', evidenceIds: ['left'] },
    { from: 'loop', to: 'c', state: 'OBSERVED', evidenceIds: ['right'] },
  ] }]);
  expect(container.querySelector('[data-from="loop"][data-to="b"]')).toHaveAttribute('data-edge-state', 'OBSERVED');
  expect(container.querySelector('[data-from="loop"][data-to="c"]')).toHaveAttribute('data-edge-state', 'OBSERVED');
  expect(container.querySelector('[data-from="b"][data-to="c"]')).toBeNull();
});
test('explicit self-loop definition and execution predecessor remain visible as a proven return edge', () => {
  const tvd = fixture([{ ...run, edges: [
    { from: 'loop', to: 'loop', state: 'OBSERVED', evidenceIds: ['exec-2'] },
  ] }], { ...definition, edges: [{ from: 'loop', to: 'loop' }, ...definition.edges] });
  const container = render(<GraphRunView tvd={tvd} onSelect={() => {}} />).container;
  const edge = container.querySelector('path[data-from="loop"][data-to="loop"]');
  expect(edge).not.toBeNull();
  expect(edge).toHaveAttribute('data-edge-state', 'OBSERVED');
  expect(edge).toHaveAttribute('data-backedge', 'true');
  expect(edge.querySelector('title')).toHaveTextContent('exec-2');
});

function repeatedSpans() {
  const graphs = ['one', 'two'].map(g => ({ spanId: g, spanKind: 'GRAPH_RUN', graphId: g, graphRunId: g,
    operationName: g, durationMs: 100, children: [1, 2].map(i => ({ spanId: g + i, parentSpanId: g,
      spanKind: 'GRAPH_NODE', nodeId: 'loop', operationName: 'loop', durationMs: 10, children: [] })) }));
  return buildTvdTrace({ traceId: 'loop-parent-contract', systemKey: 'native-jiuwen', durationMs: 200,
    spanTree: graphs, waterfallSpans: [
      { spanId: 'one', startOffsetMs: 0 }, { spanId: 'one1', startOffsetMs: 10 }, { spanId: 'one2', startOffsetMs: 25 },
      { spanId: 'two', startOffsetMs: 100 }, { spanId: 'two1', startOffsetMs: 110 }, { spanId: 'two2', startOffsetMs: 125 },
    ] });
}
test('same node under different graph parents has independent group identity and preserves all spans', () => {
  const tvd = repeatedSpans();
  expect(tvd.loopGroups).toHaveLength(2);
  expect(new Set(tvd.loopGroups.map(g => g.key)).size).toBe(2);
  expect(tvd.loopGroups.map(g => g.members.map(s => s.id))).toEqual([['one1', 'one2'], ['two1', 'two2']]);
  expect(buildBusinessChain(tvd).filter(it => it.span.type === 'node').map(it => it.loopCount)).toEqual([2, 2]);
});
test('separated repetition groups under one parent cannot share a group identity', () => {
  const children = ['loop', 'loop', 'middle', 'loop', 'loop'].map((node, i) => ({
    spanId: 'n' + i, parentSpanId: 'g', spanKind: 'GRAPH_NODE', nodeId: node,
    operationName: node, durationMs: 10, children: [],
  }));
  const tvd = buildTvdTrace({ traceId: 'separate-groups', durationMs: 100,
    spanTree: [{ spanId: 'g', spanKind: 'GRAPH_RUN', operationName: 'g', durationMs: 100, children }],
    waterfallSpans: [{ spanId: 'g', startOffsetMs: 0 }, ...children.map((s, i) => ({ spanId: s.spanId, startOffsetMs: i * 15 }))] });
  expect(tvd.loopGroups).toHaveLength(2);
  expect(new Set(tvd.loopGroups.map(g => g.key)).size).toBe(2);
});
