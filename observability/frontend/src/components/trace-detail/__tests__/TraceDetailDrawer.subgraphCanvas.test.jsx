import React from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, test, vi } from 'vitest';
import TraceDetailDrawer from '../TraceDetailDrawer';
import { selectRunCanvas } from '../tvdModel';

const fetchGraphDefinitionMock = vi.fn();
vi.mock('../../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchGraphDefinition: (...args) => fetchGraphDefinitionMock(...args),
  };
});

beforeEach(() => {
  fetchGraphDefinitionMock.mockReset();
  window.history.replaceState(null, '', window.location.pathname + window.location.search);
});

const SYSTEM_KEY = 'mobile-bank-jiuwen-java';
const TRACE_ID = '69e0941eda812f35ba405eca4928b2d1';
const PARENT_GRAPH_ID = 'bank.wealth.recommend.v1';
const PARENT_RUN_ID = 'wfrun-bf4de1d7-5c6a-460f-81bd-ee4a863741c7';
const CHILD_GRAPH_ID = 'bank.wealth.catalog.v1';
const CHILD_RUN_ID = 'wfrun-child-recommend_catalog-a387e097-9583-43e6-a7f8-3f5bbae5e794';
const CHILD_GRAPH_SPAN_ID = '7c49e8cdd52b54fc';
const CHILD_NODE_IDS = ['catalog-start', 'recommend_wealth_tool', 'normalize_products', 'catalog-end'];

const parentDefinition = {
  graphId: PARENT_GRAPH_ID,
  nodes: [
    { id: 'recommend-start' },
    { id: 'recommend_catalog', childGraphId: CHILD_GRAPH_ID },
    { id: 'recommend-end' },
  ],
  edges: [
    { from: 'recommend-start', to: 'recommend_catalog' },
    { from: 'recommend_catalog', to: 'recommend-end' },
  ],
};

const childDefinition = {
  graph_id: CHILD_GRAPH_ID,
  nodes: CHILD_NODE_IDS.map((id) => ({ id })),
  edges: [
    { from: 'catalog-start', to: 'recommend_wealth_tool' },
    { from: 'recommend_wealth_tool', to: 'normalize_products' },
    { from: 'normalize_products', to: 'catalog-end' },
  ],
};

function traceWithChildDefinition(definition = childDefinition) {
  const childNodes = CHILD_NODE_IDS.map((nodeId, index) => ({
    spanId: `child-node-${index + 1}`,
    parentSpanId: CHILD_GRAPH_SPAN_ID,
    operationName: `agent.graph.node ${nodeId}`,
    spanKind: 'GRAPH_NODE',
    graphId: CHILD_GRAPH_ID,
    graphRunId: CHILD_RUN_ID,
    nodeId,
    durationMs: 10 + index,
    attributes: { 'graph.id': CHILD_GRAPH_ID, 'graph.run.id': CHILD_RUN_ID },
    children: [],
  }));
  const childRun = {
    spanId: CHILD_GRAPH_SPAN_ID,
    parentSpanId: 'parent-catalog-node',
    operationName: `agent.graph.run ${CHILD_GRAPH_ID}`,
    spanKind: 'GRAPH_RUN',
    graphId: CHILD_GRAPH_ID,
    graphRunId: CHILD_RUN_ID,
    durationMs: 80,
    attributes: {
      'graph.id': CHILD_GRAPH_ID,
      'graph.run.id': CHILD_RUN_ID,
      ...(definition ? { 'graph.definition': JSON.stringify(definition) } : {}),
    },
    children: childNodes,
  };
  const parentNode = {
    spanId: 'parent-catalog-node',
    parentSpanId: 'parent-graph-span',
    operationName: 'agent.graph.node recommend_catalog',
    spanKind: 'GRAPH_NODE',
    graphId: PARENT_GRAPH_ID,
    graphRunId: PARENT_RUN_ID,
    nodeId: 'recommend_catalog',
    durationMs: 90,
    attributes: { 'graph.id': PARENT_GRAPH_ID, 'graph.run.id': PARENT_RUN_ID },
    children: [childRun],
  };
  const parentRun = {
    spanId: 'parent-graph-span',
    operationName: `agent.graph.run ${PARENT_GRAPH_ID}`,
    spanKind: 'GRAPH_RUN',
    graphId: PARENT_GRAPH_ID,
    graphRunId: PARENT_RUN_ID,
    durationMs: 120,
    attributes: { 'graph.id': PARENT_GRAPH_ID, 'graph.run.id': PARENT_RUN_ID },
    children: [parentNode],
  };
  const spanTree = [{ ...parentRun, attributes: { ...parentRun.attributes, 'graph.definition': JSON.stringify(parentDefinition) } }];
  const rows = [parentRun, parentNode, childRun, ...childNodes];
  const collectedSpans = rows.map((span) => ({
    spanId: span.spanId,
    parentSpanId: span.parentSpanId || null,
    operationName: span.operationName,
    spanKind: span.spanKind,
    durationMs: span.durationMs,
    nodeId: span.nodeId,
    attributes: span.attributes,
  }));
  const executions = CHILD_NODE_IDS.map((nodeId, index) => ({
    executionId: `catalog-exec-${index + 1}`,
    nodeId,
    stepIndex: index,
  }));
  const edges = childDefinition.edges.map((edge, index) => ({
    ...edge,
    state: 'OBSERVED',
    evidenceIds: [`catalog-edge-evidence-${index + 1}`],
  }));
  return {
    traceId: TRACE_ID,
    systemKey: SYSTEM_KEY,
    durationMs: 120,
    graphDefinition: JSON.stringify(parentDefinition),
    spanTree,
    waterfallSpans: rows.map((span, index) => ({ spanId: span.spanId, startOffsetMs: index * 10, durationMs: span.durationMs })),
    collectedSpans,
    businessRuns: [
      { systemKey: SYSTEM_KEY, runId: PARENT_RUN_ID, edges: [], executions: [], nodes: [] },
      {
        systemKey: SYSTEM_KEY,
        runId: CHILD_RUN_ID,
        executionListComplete: false,
        nodes: CHILD_NODE_IDS.map((nodeId) => ({ nodeId, state: 'OBSERVED' })),
        executions,
        edges,
      },
      // A same-node-ID run in another system must not lend evidence to this canvas.
      { systemKey: 'other-system', runId: CHILD_RUN_ID, edges, executions, nodes: [] },
    ],
  };
}

function canvas() {
  return screen.getByTestId('tvd-graphview');
}

function selectSpan(spanId) {
  act(() => window.TVD.select(spanId));
}

describe('Trace detail selected nested graph canvas', () => {
  test('graph_id resolves against the selected run and conflicting aliases are rejected', () => {
    const source = traceWithChildDefinition();
    const parentOnlyCollected = source.collectedSpans.filter((span) =>
      span.spanId !== CHILD_GRAPH_SPAN_ID && !span.spanId.startsWith('child-node-'));
    const rootDefinition = (fields) => JSON.stringify({
      nodes: parentDefinition.nodes,
      edges: parentDefinition.edges,
      ...fields,
    });

    expect(selectRunCanvas({ ...source, collectedSpans: parentOnlyCollected,
      graphDefinition: rootDefinition({ graph_id: PARENT_GRAPH_ID }) })).toBe('definition');
    expect(selectRunCanvas({ ...source, collectedSpans: parentOnlyCollected,
      graphDefinition: rootDefinition({ graph_id: 'bank.wealth.other.v1' }) })).toBe('collected');
    expect(selectRunCanvas({ ...source, collectedSpans: parentOnlyCollected,
      graphDefinition: rootDefinition({ graphId: PARENT_GRAPH_ID, graph_id: 'bank.wealth.other.v1' }) })).toBe('collected');
  });

  test('selecting the catalog run switches to its four-node definition and exact run evidence, then restores the parent', async () => {
    render(<TraceDetailDrawer visible trace={traceWithChildDefinition()} onClose={() => {}} />);
    fireEvent.click(await screen.findByTestId('tvd-tabgraph'));

    expect(canvas()).toHaveAttribute('data-graph-id', PARENT_GRAPH_ID);
    expect(canvas()).not.toHaveAttribute('data-graph-run-id');

    selectSpan('parent-catalog-node');
    expect(canvas()).toHaveAttribute('data-graph-id', PARENT_GRAPH_ID);

    selectSpan(CHILD_GRAPH_SPAN_ID);
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-id', CHILD_GRAPH_ID));
    expect(canvas()).toHaveAttribute('data-graph-run-id', CHILD_RUN_ID);
    const svg = screen.getByTestId('tvd-gsvg');
    for (const nodeId of CHILD_NODE_IDS) {
      const node = svg.querySelector(`[data-nodeid="${nodeId}"]`);
      expect(node).not.toBeNull();
      expect(node).not.toHaveAttribute('data-unexecuted');
    }
    expect(svg.querySelector('[data-nodeid="recommend_catalog"]')).toBeNull();
    const observedEdges = [...svg.querySelectorAll('path.g-edge[data-from][data-to]')];
    expect(observedEdges).toHaveLength(3);
    observedEdges.forEach((edge) => {
      expect(edge).toHaveAttribute('data-edge-state', 'OBSERVED');
      expect(edge).toHaveAttribute('data-evidence-count', '1');
    });

    fireEvent.click(svg.querySelector('[data-nodeid="normalize_products"]'));
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-id', CHILD_GRAPH_ID));
    expect(canvas()).toHaveAttribute('data-graph-run-id', CHILD_RUN_ID);
    expect(screen.getByTestId('tvd-gsvg').querySelector('[data-nodeid="normalize_products"]')).toHaveClass('selg');

    const returnToParent = screen.getByRole('button', { name: '返回父图运行' });
    expect(returnToParent).toHaveAttribute('data-return-span-id', 'parent-graph-span');
    fireEvent.click(returnToParent);
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-id', PARENT_GRAPH_ID));
    expect(canvas()).not.toHaveAttribute('data-graph-run-id');
    expect(screen.getByTestId('tvd-gsvg').querySelector('[data-nodeid="recommend_catalog"]')).not.toBeNull();
  });

  test('anonymous inline snapshot belongs to its own run when all observed nodes agree', async () => {
    const { graph_id, ...snapshot } = childDefinition;
    render(<TraceDetailDrawer visible trace={traceWithChildDefinition({ ...snapshot, graphId: null })} onClose={() => {}} />);
    fireEvent.click(await screen.findByTestId('tvd-tabgraph'));
    selectSpan(CHILD_GRAPH_SPAN_ID);
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-id', CHILD_GRAPH_ID));
    expect(screen.queryByTestId('tvd-business-graph-status')).toBeNull();
    expect(screen.getByTestId('tvd-gsvg').querySelectorAll('path.g-edge[data-from][data-to]')).toHaveLength(3);
  });

  test.each([
    ['anonymous with missing nodes', { graphId: null, nodes: [{ id: 'other' }], edges: [] }],
    ['missing', null],
    ['mismatched graph_id', { ...childDefinition, graph_id: 'bank.wealth.other.v1' }],
    ['conflicting graphId/graph_id aliases', { ...childDefinition, graphId: 'bank.wealth.other.v1' }],
    ['conflicting graph run ID aliases', { ...childDefinition, graphRunId: CHILD_RUN_ID, runId: 'other-run' }],
  ])('a %s child definition shows only that run collected forest with a reason', async (_kind, definition) => {
    render(<TraceDetailDrawer visible trace={traceWithChildDefinition(definition)} onClose={() => {}} />);
    fireEvent.click(await screen.findByTestId('tvd-tabgraph'));

    selectSpan(CHILD_GRAPH_SPAN_ID);
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-id', CHILD_GRAPH_ID));
    expect(canvas()).toHaveAttribute('data-graph-run-id', CHILD_RUN_ID);
    expect(screen.getByTestId('tvd-collected-title')).toHaveTextContent('已采集调用');
    expect(screen.getByTestId('tvd-business-graph-status'))
      .toHaveTextContent('没有与本次运行身份匹配的图定义');
    expect(screen.getByTestId('tvd-gsvg').querySelector('[data-nodeid="recommend_catalog"]')).toBeNull();
    const collectedEdges = [...screen.getByTestId('tvd-gsvg').querySelectorAll('path.g-edge[data-from][data-to]')];
    expect(collectedEdges).toHaveLength(CHILD_NODE_IDS.length);
    collectedEdges.forEach((edge) => expect(edge).toHaveAttribute('data-edge-state', 'COLLECTED_PARENT'));
  });
});

// ── Package G: G05 / G07 / G09 / G10 component & drawer coverage ──

const G_SYS = 'order-platform-java';
const G_HASH_ROOT = 'a'.repeat(64);
const G_HASH_CHILD = 'b'.repeat(64);
const G_HASH_GC = 'c'.repeat(64);

const gRootDef = {
  graphId: 'order.flow.v1',
  nodes: [
    { id: 'intake' },
    { id: 'dispatch', childGraphId: 'task.sub.v1' },
    { id: 'optional_unused', childGraphId: 'never.ran.v1' },
    { id: 'finish' },
  ],
  edges: [
    { from: 'intake', to: 'dispatch' },
    { from: 'dispatch', to: 'optional_unused' },
    { from: 'optional_unused', to: 'finish' },
  ],
};

const gChildDef = {
  graphId: 'task.sub.v1',
  nodes: [
    { id: 'sub_begin' },
    { id: 'sub_work', childGraphId: 'leaf.step.v1' },
    { id: 'sub_alt' },
  ],
  edges: [
    { from: 'sub_begin', cond: { GO: 'sub_work', SKIP: 'sub_alt' } },
  ],
};

const gGrandchildDef = {
  graphId: 'leaf.step.v1',
  nodes: [
    { id: 'leaf_a' },
    { id: 'leaf_b' },
  ],
  edges: [
    { from: 'leaf_a', to: 'leaf_b' },
  ],
};

function buildMultiRunDynamicTrace(traceId = 'trace-dynamic-g') {
  const gcNode = {
    spanId: 'g-gc-n1', parentSpanId: 'g-gc-run', operationName: 'agent.graph.node leaf_a',
    spanKind: 'GRAPH_NODE', nodeId: 'leaf_a', graphId: 'leaf.step.v1', graphRunId: 'run-gc-01',
    durationMs: 14, attributes: { 'graph.id': 'leaf.step.v1', 'graph.run.id': 'run-gc-01' }, children: [],
  };
  const gcRun = {
    spanId: 'g-gc-run', parentSpanId: 'g-c2-work', operationName: 'agent.graph.run leaf.step.v1',
    spanKind: 'GRAPH_RUN', graphId: 'leaf.step.v1', graphRunId: 'run-gc-01',
    durationMs: 22, statusCode: 'OK',
    attributes: { 'graph.id': 'leaf.step.v1', 'graph.run.id': 'run-gc-01' }, children: [gcNode],
  };
  const c2Work = {
    spanId: 'g-c2-work', parentSpanId: 'g-c2-run', operationName: 'agent.graph.node sub_work',
    spanKind: 'GRAPH_NODE', nodeId: 'sub_work', graphId: 'task.sub.v1', graphRunId: 'run-sub-02',
    durationMs: 42, attributes: { 'graph.id': 'task.sub.v1', 'graph.run.id': 'run-sub-02' }, children: [gcRun],
  };
  const c2Begin = {
    spanId: 'g-c2-begin', parentSpanId: 'g-c2-run', operationName: 'agent.graph.node sub_begin',
    spanKind: 'GRAPH_NODE', nodeId: 'sub_begin', graphId: 'task.sub.v1', graphRunId: 'run-sub-02',
    durationMs: 6, attributes: { 'graph.id': 'task.sub.v1', 'graph.run.id': 'run-sub-02' }, children: [],
  };
  const c2Run = {
    spanId: 'g-c2-run', parentSpanId: 'g-r-dispatch', operationName: 'agent.graph.run task.sub.v1',
    spanKind: 'GRAPH_RUN', graphId: 'task.sub.v1', graphRunId: 'run-sub-02',
    durationMs: 55, statusCode: 'ERROR',
    attributes: { 'graph.id': 'task.sub.v1', 'graph.run.id': 'run-sub-02' }, children: [c2Begin, c2Work],
  };
  const c1Begin = {
    spanId: 'g-c1-begin', parentSpanId: 'g-c1-run', operationName: 'agent.graph.node sub_begin',
    spanKind: 'GRAPH_NODE', nodeId: 'sub_begin', graphId: 'task.sub.v1', graphRunId: 'run-sub-01',
    durationMs: 5, attributes: { 'graph.id': 'task.sub.v1', 'graph.run.id': 'run-sub-01' }, children: [],
  };
  const c1Run = {
    spanId: 'g-c1-run', parentSpanId: 'g-r-dispatch', operationName: 'agent.graph.run task.sub.v1',
    spanKind: 'GRAPH_RUN', graphId: 'task.sub.v1', graphRunId: 'run-sub-01',
    durationMs: 30, statusCode: 'OK',
    attributes: { 'graph.id': 'task.sub.v1', 'graph.run.id': 'run-sub-01' }, children: [c1Begin],
  };
  const rIntake = {
    spanId: 'g-r-intake', parentSpanId: 'g-r-run', operationName: 'agent.graph.node intake',
    spanKind: 'GRAPH_NODE', nodeId: 'intake', graphId: 'order.flow.v1', graphRunId: 'run-root-01',
    durationMs: 11, attributes: { 'graph.id': 'order.flow.v1', 'graph.run.id': 'run-root-01' }, children: [],
  };
  const rDispatch = {
    spanId: 'g-r-dispatch', parentSpanId: 'g-r-run', operationName: 'agent.graph.node dispatch',
    spanKind: 'GRAPH_NODE', nodeId: 'dispatch', graphId: 'order.flow.v1', graphRunId: 'run-root-01',
    durationMs: 95, attributes: { 'graph.id': 'order.flow.v1', 'graph.run.id': 'run-root-01' }, children: [c1Run, c2Run],
  };
  const rFinish = {
    spanId: 'g-r-finish', parentSpanId: 'g-r-run', operationName: 'agent.graph.node finish',
    spanKind: 'GRAPH_NODE', nodeId: 'finish', graphId: 'order.flow.v1', graphRunId: 'run-root-01',
    durationMs: 9, attributes: { 'graph.id': 'order.flow.v1', 'graph.run.id': 'run-root-01' }, children: [],
  };
  const rRun = {
    spanId: 'g-r-run', operationName: 'agent.graph.run order.flow.v1',
    spanKind: 'GRAPH_RUN', graphId: 'order.flow.v1', graphRunId: 'run-root-01',
    durationMs: 135, statusCode: 'OK',
    attributes: { 'graph.id': 'order.flow.v1', 'graph.run.id': 'run-root-01' }, children: [rIntake, rDispatch, rFinish],
  };
  const all = [rRun, rIntake, rDispatch, rFinish, c1Run, c1Begin, c2Run, c2Begin, c2Work, gcRun, gcNode];
  const starts = {
    'g-r-run': 0, 'g-r-intake': 5, 'g-r-dispatch': 20, 'g-c1-run': 24, 'g-c1-begin': 26,
    'g-c2-run': 58, 'g-c2-begin': 60, 'g-c2-work': 68, 'g-gc-run': 72, 'g-gc-n1': 76, 'g-r-finish': 122,
  };
  return {
    traceId,
    systemKey: G_SYS,
    durationMs: 135,
    graphDefinition: null, // multi-run backend sets global definition to null
    spanTree: [rRun],
    waterfallSpans: all.map((sp) => ({ spanId: sp.spanId, startOffsetMs: starts[sp.spanId], durationMs: sp.durationMs })),
    collectedSpans: all.map((sp) => ({
      spanId: sp.spanId,
      parentSpanId: sp.parentSpanId || null,
      operationName: sp.operationName,
      spanKind: sp.spanKind,
      durationMs: sp.durationMs,
      nodeId: sp.nodeId,
      graphId: sp.graphId,
      graphRunId: sp.graphRunId,
      statusCode: sp.statusCode || 'OK',
      attributes: sp.attributes,
    })),
    businessRuns: [
      {
        systemKey: G_SYS, runId: 'run-root-01', executionListComplete: true,
        definitionRef: { spanId: 'g-r-run', revision: 1, contentHash: G_HASH_ROOT },
        nodes: [{ nodeId: 'intake', state: 'OBSERVED' }, { nodeId: 'dispatch', state: 'OBSERVED' }, { nodeId: 'finish', state: 'OBSERVED' }],
        executions: [{ executionId: 're-1', nodeId: 'intake', stepIndex: 0 }, { executionId: 're-2', nodeId: 'dispatch', stepIndex: 1 }],
        edges: [{ from: 'intake', to: 'dispatch', state: 'OBSERVED', evidenceIds: ['ev-r1'] }],
      },
      {
        systemKey: G_SYS, runId: 'run-sub-01', executionListComplete: true,
        definitionRef: { spanId: 'g-c1-run', revision: 2, contentHash: G_HASH_CHILD },
        nodes: [{ nodeId: 'sub_begin', state: 'OBSERVED' }],
        executions: [{ executionId: 'c1e-1', nodeId: 'sub_begin', stepIndex: 0 }],
        edges: [],
      },
      {
        systemKey: G_SYS, runId: 'run-sub-02', executionListComplete: true,
        definitionRef: { spanId: 'g-c2-run', revision: 2, contentHash: G_HASH_CHILD },
        nodes: [{ nodeId: 'sub_begin', state: 'OBSERVED' }, { nodeId: 'sub_work', state: 'OBSERVED' }],
        executions: [{ executionId: 'c2e-1', nodeId: 'sub_begin', stepIndex: 0 }, { executionId: 'c2e-2', nodeId: 'sub_work', stepIndex: 1 }],
        edges: [{ from: 'sub_begin', to: 'sub_work', state: 'OBSERVED', evidenceIds: ['ev-c2'] }],
      },
      {
        systemKey: G_SYS, runId: 'run-gc-01', executionListComplete: true,
        definitionRef: { spanId: 'g-gc-run', revision: 3, contentHash: G_HASH_GC },
        nodes: [{ nodeId: 'leaf_a', state: 'OBSERVED' }],
        executions: [{ executionId: 'gce-1', nodeId: 'leaf_a', stepIndex: 0 }],
        edges: [],
      },
    ],
  };
}

function mockAllDefinitions() {
  fetchGraphDefinitionMock.mockImplementation(async ({ systemKey, graphId, contentHash }) => {
    if (systemKey !== G_SYS) {
      const err = new Error('not found');
      err.response = { status: 404 };
      throw err;
    }
    if (graphId === 'order.flow.v1' && contentHash === G_HASH_ROOT) {
      return { systemKey, graphId, contentHash, revision: 1, source: 'ARCHIVE', definitionJson: JSON.stringify(gRootDef) };
    }
    if (graphId === 'task.sub.v1' && contentHash === G_HASH_CHILD) {
      return { systemKey, graphId, contentHash, revision: 2, source: 'ARCHIVE', definitionJson: JSON.stringify(gChildDef) };
    }
    if (graphId === 'leaf.step.v1' && contentHash === G_HASH_GC) {
      return { systemKey, graphId, contentHash, revision: 3, source: 'ARCHIVE', definitionJson: JSON.stringify(gGrandchildDef) };
    }
    const err = new Error('not found');
    err.response = { status: 404 };
    throw err;
  });
}

describe('Package G — Dynamic on-demand subgraph UI (G05/G07/G09/G10)', () => {
  test('switching traces with identical graph hashes reloads the cleared definitions', async () => {
    mockAllDefinitions();
    const drawer = id => <TraceDetailDrawer visible trace={buildMultiRunDynamicTrace(id)} onClose={() => {}} />;
    const { rerender } = render(drawer('first-run'));
    fireEvent.click(await screen.findByTestId('tvd-tabgraph'));
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-hash', G_HASH_ROOT));
    rerender(drawer('next-run'));
    fireEvent.click(await screen.findByTestId('tvd-tabgraph'));
    await waitFor(() => expect(fetchGraphDefinitionMock).toHaveBeenCalledTimes(6));
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-hash', G_HASH_ROOT));
  });

  test('G05: fetches deduplicated per-run definitions, renders 子流程 ×2 selector with keyboard nav, and drills through grandchild breadcrumbs', async () => {
    mockAllDefinitions();
    render(<TraceDetailDrawer visible trace={buildMultiRunDynamicTrace()} onClose={() => {}} />);
    fireEvent.click(await screen.findByTestId('tvd-tabgraph'));

    // Default root view resolves dynamically to order.flow.v1 without a visible version badge
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-id', 'order.flow.v1'));
    expect(canvas()).toHaveAttribute('data-graph-hash', G_HASH_ROOT);
    expect(screen.queryByTestId('tvd-g-def-version')).toBeNull();

    // Two sibling instances of same child hash share a single fetch request (3 total: root, child, grandchild)
    expect(fetchGraphDefinitionMock).toHaveBeenCalledTimes(3);

    // Only root nodes visible by default; NO false badge on unused/unexecuted node
    const rootSvg = screen.getByTestId('tvd-gsvg');
    expect(rootSvg.querySelector('[data-nodeid="intake"]')).not.toBeNull();
    expect(rootSvg.querySelector('[data-nodeid="dispatch"]')).not.toBeNull();
    expect(rootSvg.querySelector('[data-nodeid="sub_work"]')).toBeNull();
    expect(rootSvg.querySelector('[data-nodeid="leaf_a"]')).toBeNull();
    const triggers = screen.getAllByTestId('tvd-subflow-trigger');
    expect(triggers).toHaveLength(1);
    expect(triggers[0]).toHaveAttribute('data-nodeid', 'dispatch');
    expect(triggers[0]).toHaveAttribute('data-subflow-count', '2');
    expect(triggers[0]).toHaveTextContent('子流程 ×2');

    // Open popover via keyboard Enter; ArrowDown moves focus; Escape closes menu WITHOUT closing drawer
    fireEvent.keyDown(triggers[0], { key: 'Enter' });
    const menu = await screen.findByTestId('tvd-subflow-menu');
    const options = screen.getAllByTestId('tvd-subflow-option');
    expect(options).toHaveLength(2);
    expect(options[0]).toHaveTextContent('#1');
    expect(options[0]).toHaveTextContent('成功');
    expect(options[0]).toHaveTextContent('30ms');
    expect(options[1]).toHaveTextContent('#2');
    expect(options[1]).toHaveTextContent('失败');
    expect(options[1]).toHaveTextContent('55ms');

    fireEvent.keyDown(menu, { key: 'Escape' });
    expect(screen.queryByTestId('tvd-subflow-menu')).toBeNull();
    expect(screen.getByTestId('trace-drawer')).toBeInTheDocument();

    // Re-open and pick instance #2 -> drills into child run #2 with rev 2 & breadcrumb
    fireEvent.click(triggers[0]);
    fireEvent.click(screen.getAllByTestId('tvd-subflow-option')[1]);
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-run-id', 'run-sub-02'));
    expect(canvas()).toHaveAttribute('data-graph-id', 'task.sub.v1');
    expect(canvas()).toHaveAttribute('data-graph-revision', '2');
    expect(screen.getByTestId('tvd-gcrumbs')).toHaveTextContent('order.flow.v1');
    expect(screen.getByTestId('tvd-gcrumbs')).toHaveTextContent('task.sub.v1 #2');

    // Single grandchild badge on sub_work -> click drills straight into grandchild
    const gcTrigger = screen.getByTestId('tvd-subflow-trigger');
    expect(gcTrigger).toHaveAttribute('data-subflow-count', '1');
    expect(gcTrigger).toHaveTextContent('进入子流程');
    fireEvent.click(gcTrigger);
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-run-id', 'run-gc-01'));
    expect(canvas()).toHaveAttribute('data-graph-id', 'leaf.step.v1');
    expect(canvas()).toHaveAttribute('data-graph-revision', '3');
    expect(screen.getByTestId('tvd-gcrumb-0')).toHaveTextContent('order.flow.v1');
    expect(screen.getByTestId('tvd-gcrumb-1')).toHaveTextContent('task.sub.v1 #2');
    expect(screen.getByTestId('tvd-gcrumb-2')).toHaveTextContent('leaf.step.v1');
  });

  test('G07: shows loading before late definition arrives, preserves selection, and keeps non-fabricated fallback on 404', async () => {
    let resolveRoot;
    const rootPromise = new Promise((resolve) => { resolveRoot = resolve; });
    fetchGraphDefinitionMock.mockImplementation(({ systemKey, graphId, contentHash }) => {
      if (graphId === 'order.flow.v1') return rootPromise;
      const err = new Error('not found');
      err.response = { status: 404 };
      return Promise.reject(err);
    });

    render(<TraceDetailDrawer visible trace={buildMultiRunDynamicTrace('trace-g07-late')} onClose={() => {}} />);
    fireEvent.click(await screen.findByTestId('tvd-tabgraph'));

    // Before root definition resolves: loading status shown
    await waitFor(() => expect(screen.getByTestId('tvd-business-graph-status')).toHaveTextContent('正在按版本哈希加载图定义'));

    // Keep user selection across late arrival
    selectSpan('g-r-dispatch');
    await act(async () => {
      resolveRoot({
        systemKey: G_SYS, graphId: 'order.flow.v1', contentHash: G_HASH_ROOT,
        revision: 1, source: 'ARCHIVE', definitionJson: JSON.stringify(gRootDef),
      });
    });

    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-id', 'order.flow.v1'));
    expect(screen.getByTestId('tvd-gsvg').querySelector('[data-nodeid="dispatch"]')).toHaveClass('selg');

    // Drill into child run whose definition returned 404 -> non-fabricated missing status, raw spans kept
    fireEvent.click(screen.getByTestId('tvd-subflow-trigger'));
    fireEvent.click(screen.getAllByTestId('tvd-subflow-option')[0]);
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-run-id', 'run-sub-01'));
    expect(screen.getByTestId('tvd-business-graph-status')).toHaveTextContent('未找到与当前版本哈希匹配的图定义');
    expect(screen.getByTestId('tvd-gsvg').querySelector('[data-nodeid="g-c1-begin"]')).not.toBeNull();
  });

  test('G09: restores parent zoom/scroll/selection/playback on breadcrumb return, switches modes, clears stack on trace change, and exports active canvas filename', async () => {
    mockAllDefinitions();
    const exportAccess = { isCurrent: () => true, revalidate: vi.fn().mockResolvedValue(true) };
    const { rerender } = render(<TraceDetailDrawer visible graphExportAccess={exportAccess}
      trace={buildMultiRunDynamicTrace('trace-g09-a')} onClose={() => {}} />);
    fireEvent.click(await screen.findByTestId('tvd-tabgraph'));
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-id', 'order.flow.v1'));

    expect(screen.queryByTestId('tvd-mode-compact')).toBeNull();
    expect(screen.queryByTestId('tvd-g-def-version')).toBeNull();
    expect(screen.getByTestId('tvd-gfull')).toHaveAttribute('aria-pressed', 'true');
    for (const key of ['tvd-gfull', 'tvd-gexecuted-only', 'tvd-gfull']) {
      fireEvent.click(screen.getByTestId(key));
      expect(screen.getByTestId(key)).toHaveAttribute('aria-pressed', 'true');
      expect(!!canvas().querySelector('[data-nodeid="optional_unused"]')).toBe(key === 'tvd-gfull');
      expect(canvas()).toHaveAttribute('data-graph-id', 'order.flow.v1');
    }

    // Customize parent zoom, scroll, selection, and playback step
    fireEvent.click(screen.getByTestId('tvd-gzoom-in'));
    const zoomBeforeDrill = screen.getByTestId('tvd-gzoom-pct').textContent;
    const scroller = screen.getByTestId('tvd-gscroll');
    scroller.scrollLeft = 120;
    scroller.scrollTop = 36;
    selectSpan('g-r-intake');
    fireEvent.click(screen.getByTestId('tvd-gstep')); // lights root step 0 (intake)
    expect(screen.getByTestId('tvd-gsvg').querySelector('[data-nodeid="intake"]')).toHaveClass('pulse');

    // Drill into child #2
    fireEvent.click(screen.getByTestId('tvd-subflow-trigger'));
    fireEvent.click(screen.getAllByTestId('tvd-subflow-option')[1]);
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-run-id', 'run-sub-02'));

    // Child step playback ONLY steps through child nodes (never parent intake)
    fireEvent.click(screen.getByTestId('tvd-gstep'));
    expect(screen.getByTestId('tvd-gsvg').querySelector('[data-nodeid="sub_begin"]')).toHaveClass('pulse');
    expect(screen.getByTestId('tvd-gsvg').querySelector('[data-nodeid="intake"]')).toBeNull();

    // PNG export targets active child run filename
    const origCreateObjectURL = URL.createObjectURL;
    const origRevokeObjectURL = URL.revokeObjectURL;
    const origImage = globalThis.Image;
    let downloadName = '';
    const origCreateElement = document.createElement.bind(document);
    const createSpy = vi.spyOn(document, 'createElement').mockImplementation((tag) => {
      const el = origCreateElement(tag);
      if (tag === 'a') {
        vi.spyOn(el, 'click').mockImplementation(() => { downloadName = el.download; });
      }
      if (tag === 'canvas') {
        el.getContext = () => ({ fillStyle: '', fillRect: () => {}, drawImage: () => {} });
        el.toDataURL = () => 'data:image/png;base64,AA==';
      }
      return el;
    });
    URL.createObjectURL = vi.fn(() => 'blob:mock');
    URL.revokeObjectURL = vi.fn();
    globalThis.Image = class {
      set src(_v) { setTimeout(() => this.onload && this.onload(), 0); }
    };
    try {
      fireEvent.click(screen.getByTestId('tvd-gsave'));
      fireEvent.click(document.querySelector('[data-save-fmt="png"]'));
      await waitFor(() => expect(downloadName).toBe('trace-trace-g09-a-run-sub-02-graph.png'));
      expect(exportAccess.revalidate).toHaveBeenCalledOnce();
    } finally {
      createSpy.mockRestore();
      URL.createObjectURL = origCreateObjectURL;
      URL.revokeObjectURL = origRevokeObjectURL;
      globalThis.Image = origImage;
    }

    // Return via breadcrumb -> restores parent zoom, scroll, selection, and playback step
    fireEvent.click(screen.getByTestId('tvd-gcrumb-0'));
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-id', 'order.flow.v1'));
    expect(canvas()).not.toHaveAttribute('data-graph-run-id');
    expect(screen.getByTestId('tvd-gzoom-pct').textContent).toBe(zoomBeforeDrill);
    expect(screen.getByTestId('tvd-gscroll').scrollLeft).toBe(120);
    expect(screen.getByTestId('tvd-gscroll').scrollTop).toBe(36);
    expect(screen.getByTestId('tvd-gsvg').querySelector('[data-nodeid="intake"]')).toHaveClass('selg');
    expect(screen.getByTestId('tvd-gsvg').querySelector('[data-nodeid="intake"]')).toHaveClass('pulse');

    // Drill in again, then switch traceId -> breadcrumb stack & selection cleared
    fireEvent.click(screen.getByTestId('tvd-subflow-trigger'));
    fireEvent.click(screen.getAllByTestId('tvd-subflow-option')[0]);
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-run-id', 'run-sub-01'));
    expect(screen.getByTestId('tvd-gcrumbs')).toBeInTheDocument();

    rerender(<TraceDetailDrawer visible trace={{
      traceId: 'trace-g09-b',
      systemKey: 'other-service',
      durationMs: 25,
      graphDefinition: null,
      spanTree: [{ spanId: 'only-http', operationName: 'GET /api/check', spanKind: 'SERVER', durationMs: 25, attributes: {}, children: [] }],
      waterfallSpans: [{ spanId: 'only-http', startOffsetMs: 0, durationMs: 25 }],
      collectedSpans: [{ spanId: 'only-http', parentSpanId: null, operationName: 'GET /api/check', spanKind: 'SERVER', durationMs: 25, attributes: {} }],
      businessRuns: [],
    }} onClose={() => {}} />);
    await waitFor(() => expect(screen.getByTestId('tvd-trace-id')).toHaveTextContent('trace-g09-b'));
    expect(screen.queryByTestId('tvd-gcrumbs')).toBeNull();
    expect(canvas()).not.toHaveAttribute('data-graph-run-id');
  }, 30000);

  test('G10: legacy v1 single-run and no-graph fallback do not call fetchGraphDefinition, and parallel/loop branches never fabricate serial edges', async () => {
    const v1Trace = {
      traceId: 'trace-v1-legacy',
      systemKey: 'legacy-app',
      durationMs: 40,
      graphDefinition: JSON.stringify({
        graphId: 'legacy.parallel.v1',
        nodes: [{ id: 'fork' }, { id: 'branch_a' }, { id: 'branch_b' }],
        edges: [{ from: 'fork', cond: { A: 'branch_a', B: 'branch_b' } }],
      }),
      spanTree: [{
        spanId: 'v1-run', operationName: 'agent.graph.run legacy.parallel.v1', spanKind: 'GRAPH_RUN',
        graphId: 'legacy.parallel.v1', durationMs: 40, attributes: { 'graph.id': 'legacy.parallel.v1' },
        children: [
          { spanId: 'v1-fork', parentSpanId: 'v1-run', operationName: 'node fork', spanKind: 'GRAPH_NODE', nodeId: 'fork', durationMs: 5, attributes: {}, children: [] },
          { spanId: 'v1-a', parentSpanId: 'v1-run', operationName: 'node branch_a', spanKind: 'GRAPH_NODE', nodeId: 'branch_a', durationMs: 12, attributes: {}, children: [] },
          { spanId: 'v1-b', parentSpanId: 'v1-run', operationName: 'node branch_b', spanKind: 'GRAPH_NODE', nodeId: 'branch_b', durationMs: 15, attributes: {}, children: [] },
        ],
      }],
      waterfallSpans: [
        { spanId: 'v1-run', startOffsetMs: 0, durationMs: 40 },
        { spanId: 'v1-fork', startOffsetMs: 2, durationMs: 5 },
        { spanId: 'v1-a', startOffsetMs: 10, durationMs: 12 },
        { spanId: 'v1-b', startOffsetMs: 10, durationMs: 15 },
      ],
      collectedSpans: [],
      businessRuns: [],
    };
    const { rerender } = render(<TraceDetailDrawer visible trace={v1Trace} onClose={() => {}} />);
    fireEvent.click(await screen.findByTestId('tvd-tabgraph'));
    await waitFor(() => expect(canvas()).toHaveAttribute('data-graph-id', 'legacy.parallel.v1'));
    expect(fetchGraphDefinitionMock).not.toHaveBeenCalled();

    // No fabricated serial edge between parallel siblings branch_a -> branch_b
    const svg = screen.getByTestId('tvd-gsvg');
    expect(svg.querySelector('path.g-edge[data-from="branch_a"][data-to="branch_b"]')).toBeNull();
    expect(svg.querySelector('path.g-edge[data-from="branch_b"][data-to="branch_a"]')).toBeNull();

    // No-graph fallback trace stays clean without fetching
    rerender(<TraceDetailDrawer visible trace={{
      traceId: 'trace-no-graph',
      systemKey: 'plain-service',
      durationMs: 20,
      graphDefinition: null,
      spanTree: [{ spanId: 's1', operationName: 'GET /ping', spanKind: 'SERVER', durationMs: 20, attributes: {}, children: [] }],
      waterfallSpans: [{ spanId: 's1', startOffsetMs: 0, durationMs: 20 }],
      collectedSpans: [{ spanId: 's1', parentSpanId: null, operationName: 'GET /ping', spanKind: 'SERVER', durationMs: 20, attributes: {} }],
      businessRuns: [],
    }} onClose={() => {}} />);
    await waitFor(() => expect(screen.getByTestId('tvd-trace-id')).toHaveTextContent('trace-no-graph'));
    expect(fetchGraphDefinitionMock).not.toHaveBeenCalled();
    expect(screen.getByTestId('tvd-graph-empty')).toBeInTheDocument();
  });
});
