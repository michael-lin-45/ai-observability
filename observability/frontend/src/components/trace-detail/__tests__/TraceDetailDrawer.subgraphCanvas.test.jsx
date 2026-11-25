import React from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, test } from 'vitest';
import TraceDetailDrawer from '../TraceDetailDrawer';
import { selectRunCanvas } from '../tvdModel';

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

  test.each([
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
