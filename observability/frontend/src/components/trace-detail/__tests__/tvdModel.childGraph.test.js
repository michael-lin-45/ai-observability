import { describe, expect, it } from 'vitest';
import {
  buildTvdTrace,
  graphDefinitionCacheKey,
  graphRunBreadcrumbs,
  isNestedGraphRun,
  missingGraphDefinitionRequests,
  nestedGraphRunsOf,
  nestedGraphRunsSummary,
  parseGraphDefinition,
  resolveGraphRunAttachment,
  selectGraphRunCanvas,
  spawningGraphNode,
  topLevelGraphRuns,
} from '../tvdModel';

/**
 * WF-14 fixtures: three-level parent-graph -> node -> child-graph chains (both the
 * node-in-chain form and the kernel-inlined form), plus two independent roots that
 * must each keep their own child. No edge is ever derived from parentSpanId, sibling
 * order, timestamps or a bare childGraphId.
 */

function span(id, type, parentId, extra = {}) {
  return {
    id, type, parentId, s: 0, d: 1,
    nodeId: type === 'node' ? (extra.nodeId ?? id) : undefined,
    graphId: extra.graphId,
    attributes: extra.attributes || {},
    children: [],
  };
}

function byIdOf(spans) {
  const byId = new Map(spans.map((s) => [s.id, s]));
  // Real tvd builds link the children tree; fixtures must do the same.
  for (const s of spans) {
    if (s.parentId && byId.has(s.parentId)) byId.get(s.parentId).children.push(s);
  }
  return byId;
}

const PARENT_DEF = JSON.stringify({
  graphId: 'parent.v1', nodes: [
    { id: 'catalog', childGraphId: 'child.catalog.v1' },
  ], edges: [],
});

function threeLevelFixture(childUnderNode) {
  const spans = [
    span('root-a', 'graph', null, { graphId: 'parent.v1', attributes: { 'graph.definition': PARENT_DEF } }),
    span('node-catalog', 'node', 'root-a', { nodeId: 'catalog' }),
  ];
  if (childUnderNode) {
    spans.push(span('run-child', 'graph', 'node-catalog', { graphId: 'child.catalog.v1' }));
  } else {
    // Kernel inlines the child directly under the parent GRAPH span.
    spans.push(span('run-child', 'graph', 'root-a', { graphId: 'child.catalog.v1' }));
  }
  return { spans, byId: byIdOf(spans), occ: [], graphDef: null };
}

function twoRootsFixture() {
  const def = (graphId) => JSON.stringify({
    graphId, nodes: [{ id: 'catalog', childGraphId: 'child.catalog.v1' }], edges: [],
  });
  const spans = [
    span('root-1', 'graph', null, { graphId: 'parent.one.v1', attributes: { 'graph.definition': def('parent.one.v1') } }),
    span('node-1', 'node', 'root-1', { nodeId: 'catalog' }),
    span('child-1', 'graph', 'node-1', { graphId: 'child.catalog.v1' }),
    span('root-2', 'graph', null, { graphId: 'parent.two.v1', attributes: { 'graph.definition': def('parent.two.v1') } }),
    span('node-2', 'node', 'root-2', { nodeId: 'catalog' }),
    span('child-2', 'graph', 'node-2', { graphId: 'child.catalog.v1' }),
  ];
  return { spans, byId: byIdOf(spans), occ: [], graphDef: null };
}

describe('WF-14 graph run ancestor classification', () => {
  it('parses and preserves the optional childGraphId on definition nodes', () => {
    const def = parseGraphDefinition(PARENT_DEF);
    expect(def.nodes[0].childGraphId).toBe('child.catalog.v1');
  });

  it('keeps the node-in-chain child attached to its spawning node', () => {
    const tvd = threeLevelFixture(true);
    const resolution = resolveGraphRunAttachment(tvd);
    expect(topLevelGraphRuns(tvd).map((r) => r.id)).toEqual(['root-a']);
    expect(isNestedGraphRun(tvd.byId.get('run-child'), tvd)).toBe(true);
    expect(spawningGraphNode(tvd.byId.get('run-child'), tvd)?.id).toBe('node-catalog');
    expect(nestedGraphRunsOf(tvd.byId.get('node-catalog'), tvd).map((r) => r.id))
      .toEqual(['run-child']);
    expect(resolution.nested.map((r) => r.id)).toEqual(['run-child']);
  });

  it('resolves a kernel-inlined child through the parent definition childGraphId', () => {
    const tvd = threeLevelFixture(false);
    // RED contract: the child stays nested (never a second top-level run) AND is
    // attached to the definition node even without a node span in its chain.
    expect(topLevelGraphRuns(tvd).map((r) => r.id)).toEqual(['root-a']);
    const spawn = spawningGraphNode(tvd.byId.get('run-child'), tvd);
    expect(spawn?.nodeId).toBe('catalog');
    expect(nestedGraphRunsOf(tvd.byId.get('node-catalog'), tvd).map((r) => r.id))
      .toEqual(['run-child']);
  });

  it('keeps two independent roots separate - each child attaches only to its own node', () => {
    const tvd = twoRootsFixture();
    const resolution = resolveGraphRunAttachment(tvd);
    expect(resolution.topLevel.map((r) => r.id)).toEqual(['root-1', 'root-2']);
    expect(resolution.nested.map((r) => r.id)).toEqual(['child-1', 'child-2']);
    expect(nestedGraphRunsOf(tvd.byId.get('node-1'), tvd).map((r) => r.id)).toEqual(['child-1']);
    expect(nestedGraphRunsOf(tvd.byId.get('node-2'), tvd).map((r) => r.id)).toEqual(['child-2']);
  });

  it('never promotes a child with an unresolvable parent chain to top-level (缺父链不猜)', () => {
    const spans = [
      span('root-x', 'graph', null, { graphId: 'parent.v1', attributes: { 'graph.definition': PARENT_DEF } }),
      span('run-orphan', 'graph', 'root-x', { graphId: 'child.unknown.v1' }),
    ];
    const tvd = { spans, byId: byIdOf(spans), occ: [], graphDef: null };
    expect(topLevelGraphRuns(tvd).map((r) => r.id)).toEqual(['root-x']);
    expect(resolveGraphRunAttachment(tvd).attach.get('run-orphan')).toBeNull();
    expect(isNestedGraphRun(tvd.byId.get('run-orphan'), tvd)).toBe(true);
  });
});

// ── Package G: G05 / G07 / G10 unit coverage ──

const HASH_ROOT = '1'.repeat(64);
const HASH_CHILD_V1 = '2'.repeat(64);
const HASH_CHILD_V2 = '3'.repeat(64);
const HASH_GRANDCHILD = '4'.repeat(64);
const SYS_GENERIC = 'order-platform-java';

const GENERIC_ROOT_DEF = JSON.stringify({
  graphId: 'order.main.v1',
  nodes: [
    { id: 'intake' },
    { id: 'dispatch', childGraphId: 'payment.check.v1' },
    { id: 'unused_sub', childGraphId: 'audit.optional.v1' },
    { id: 'complete' },
  ],
  edges: [
    { from: 'intake', to: 'dispatch' },
    { from: 'dispatch', to: 'unused_sub' },
    { from: 'unused_sub', to: 'complete' },
  ],
});

const GENERIC_CHILD_DEF_V1 = JSON.stringify({
  graphId: 'payment.check.v1',
  nodes: [
    { id: 'c_start' },
    { id: 'c_eval', childGraphId: 'ledger.lookup.v1' },
    { id: 'c_done' },
  ],
  edges: [
    { from: 'c_start', to: 'c_eval' },
    { from: 'c_eval', to: 'c_done' },
  ],
});

const GENERIC_CHILD_DEF_V2 = JSON.stringify({
  graphId: 'payment.check.v1',
  nodes: [
    { id: 'c_start' },
    { id: 'c_v2_only' },
    { id: 'c_done' },
  ],
  edges: [
    { from: 'c_start', to: 'c_v2_only' },
    { from: 'c_v2_only', to: 'c_done' },
  ],
});

const GENERIC_GC_DEF = JSON.stringify({
  graphId: 'ledger.lookup.v1',
  nodes: [{ id: 'g_query' }, { id: 'g_format' }],
  edges: [{ from: 'g_query', to: 'g_format' }],
});

function multiLevelTrace({ rootHash = HASH_ROOT, childHash = HASH_CHILD_V1, gcHash = HASH_GRANDCHILD, outOfOrder = false } = {}) {
  const gcNode = {
    spanId: 'gc-n1', parentSpanId: 'gc-run', operationName: 'agent.graph.node g_query',
    spanKind: 'GRAPH_NODE', nodeId: 'g_query', graphId: 'ledger.lookup.v1', graphRunId: 'run-gc-1',
    durationMs: 12, attributes: { 'graph.id': 'ledger.lookup.v1', 'graph.run.id': 'run-gc-1' }, children: [],
  };
  const gcRun = {
    spanId: 'gc-run', parentSpanId: 'c2-eval', operationName: 'agent.graph.run ledger.lookup.v1',
    spanKind: 'GRAPH_RUN', graphId: 'ledger.lookup.v1', graphRunId: 'run-gc-1',
    durationMs: 18, attributes: { 'graph.id': 'ledger.lookup.v1', 'graph.run.id': 'run-gc-1' }, children: [gcNode],
  };
  const c2Eval = {
    spanId: 'c2-eval', parentSpanId: 'c2-run', operationName: 'agent.graph.node c_eval',
    spanKind: 'GRAPH_NODE', nodeId: 'c_eval', graphId: 'payment.check.v1', graphRunId: 'run-child-2',
    durationMs: 40, attributes: { 'graph.id': 'payment.check.v1', 'graph.run.id': 'run-child-2' }, children: [gcRun],
  };
  const c2Start = {
    spanId: 'c2-start', parentSpanId: 'c2-run', operationName: 'agent.graph.node c_start',
    spanKind: 'GRAPH_NODE', nodeId: 'c_start', graphId: 'payment.check.v1', graphRunId: 'run-child-2',
    durationMs: 5, attributes: { 'graph.id': 'payment.check.v1', 'graph.run.id': 'run-child-2' }, children: [],
  };
  const child2Run = {
    spanId: 'c2-run', parentSpanId: 'r-dispatch', operationName: 'agent.graph.run payment.check.v1',
    spanKind: 'GRAPH_RUN', graphId: 'payment.check.v1', graphRunId: 'run-child-2',
    durationMs: 55, statusCode: 'ERROR',
    attributes: { 'graph.id': 'payment.check.v1', 'graph.run.id': 'run-child-2' },
    children: [c2Start, c2Eval],
  };
  const c1Start = {
    spanId: 'c1-start', parentSpanId: 'c1-run', operationName: 'agent.graph.node c_start',
    spanKind: 'GRAPH_NODE', nodeId: 'c_start', graphId: 'payment.check.v1', graphRunId: 'run-child-1',
    durationMs: 4, attributes: { 'graph.id': 'payment.check.v1', 'graph.run.id': 'run-child-1' }, children: [],
  };
  const child1Run = {
    spanId: 'c1-run', parentSpanId: 'r-dispatch', operationName: 'agent.graph.run payment.check.v1',
    spanKind: 'GRAPH_RUN', graphId: 'payment.check.v1', graphRunId: 'run-child-1',
    durationMs: 30, statusCode: 'OK',
    attributes: { 'graph.id': 'payment.check.v1', 'graph.run.id': 'run-child-1' },
    children: [c1Start],
  };
  const rIntake = {
    spanId: 'r-intake', parentSpanId: 'r-run', operationName: 'agent.graph.node intake',
    spanKind: 'GRAPH_NODE', nodeId: 'intake', graphId: 'order.main.v1', graphRunId: 'run-root',
    durationMs: 10, attributes: { 'graph.id': 'order.main.v1', 'graph.run.id': 'run-root' }, children: [],
  };
  const rDispatch = {
    spanId: 'r-dispatch', parentSpanId: 'r-run', operationName: 'agent.graph.node dispatch',
    spanKind: 'GRAPH_NODE', nodeId: 'dispatch', graphId: 'order.main.v1', graphRunId: 'run-root',
    durationMs: 95, attributes: { 'graph.id': 'order.main.v1', 'graph.run.id': 'run-root' },
    children: outOfOrder ? [child2Run, child1Run] : [child1Run, child2Run],
  };
  const rComplete = {
    spanId: 'r-complete', parentSpanId: 'r-run', operationName: 'agent.graph.node complete',
    spanKind: 'GRAPH_NODE', nodeId: 'complete', graphId: 'order.main.v1', graphRunId: 'run-root',
    durationMs: 8, attributes: { 'graph.id': 'order.main.v1', 'graph.run.id': 'run-root' }, children: [],
  };
  const rootRun = {
    spanId: 'r-run', operationName: 'agent.graph.run order.main.v1',
    spanKind: 'GRAPH_RUN', graphId: 'order.main.v1', graphRunId: 'run-root',
    durationMs: 130, statusCode: 'OK',
    attributes: { 'graph.id': 'order.main.v1', 'graph.run.id': 'run-root' },
    children: outOfOrder ? [rComplete, rDispatch, rIntake] : [rIntake, rDispatch, rComplete],
  };
  const all = [rootRun, rIntake, rDispatch, rComplete, child1Run, c1Start, child2Run, c2Start, c2Eval, gcRun, gcNode];
  const startOffsets = {
    'r-run': 0, 'r-intake': 5, 'r-dispatch': 20, 'c1-run': 25, 'c1-start': 26,
    'c2-run': 60, 'c2-start': 62, 'c2-eval': 70, 'gc-run': 75, 'gc-n1': 78, 'r-complete': 120,
  };
  const collectedSpans = (outOfOrder ? [...all].reverse() : all).map((sp) => ({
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
  }));
  return {
    traceId: 'trace-g05-multi',
    systemKey: SYS_GENERIC,
    durationMs: 130,
    graphDefinition: null, // multi-run: backend leaves global definition null
    spanTree: outOfOrder ? [gcRun, child2Run, rootRun] : [rootRun],
    waterfallSpans: all.map((sp) => ({ spanId: sp.spanId, startOffsetMs: startOffsets[sp.spanId] ?? 0, durationMs: sp.durationMs })),
    collectedSpans,
    businessRuns: [
      { systemKey: SYS_GENERIC, runId: 'run-root', definitionRef: { spanId: 'r-run', revision: 1, contentHash: rootHash }, nodes: [], edges: [], executions: [] },
      { systemKey: SYS_GENERIC, runId: 'run-child-1', definitionRef: { spanId: 'c1-run', revision: 1, contentHash: childHash }, nodes: [], edges: [], executions: [] },
      { systemKey: SYS_GENERIC, runId: 'run-child-2', definitionRef: { spanId: 'c2-run', revision: 1, contentHash: childHash }, nodes: [], edges: [], executions: [] },
      { systemKey: SYS_GENERIC, runId: 'run-gc-1', definitionRef: { spanId: 'gc-run', revision: 3, contentHash: gcHash }, nodes: [], edges: [], executions: [] },
    ],
  };
}

function defCache({ rootHash = HASH_ROOT, childHash = HASH_CHILD_V1, gcHash = HASH_GRANDCHILD } = {}) {
  return {
    [graphDefinitionCacheKey(SYS_GENERIC, 'order.main.v1', rootHash)]: {
      systemKey: SYS_GENERIC, graphId: 'order.main.v1', contentHash: rootHash, revision: 1, source: 'ARCHIVE', definitionJson: GENERIC_ROOT_DEF,
    },
    [graphDefinitionCacheKey(SYS_GENERIC, 'payment.check.v1', childHash)]: {
      systemKey: SYS_GENERIC, graphId: 'payment.check.v1', contentHash: childHash, revision: 1, source: 'ARCHIVE', definitionJson: GENERIC_CHILD_DEF_V1,
    },
    [graphDefinitionCacheKey(SYS_GENERIC, 'ledger.lookup.v1', gcHash)]: {
      systemKey: SYS_GENERIC, graphId: 'ledger.lookup.v1', contentHash: gcHash, revision: 3, source: 'ARCHIVE', definitionJson: GENERIC_GC_DEF,
    },
  };
}

describe('Package G — G05/G07/G10 per-run definitions & multi-level hierarchy', () => {
  it('G05: resolves two sibling instances and nested grandchild even when arriving out of order with null global graphDefinition', () => {
    const trace = multiLevelTrace({ outOfOrder: true });
    const tvd = buildTvdTrace(trace, { graphDefinitions: defCache() });

    // Root resolves to definition mode even though trace.graphDefinition is null
    expect(tvd.runCanvas).toBe('definition');
    expect(tvd.graphDef.graphId).toBe('order.main.v1');
    expect(topLevelGraphRuns(tvd).map((r) => r.id)).toEqual(['r-run']);

    // Dispatch node has exactly two sibling instances; grandchild is NOT on root or dispatch
    const dispatch = tvd.byId.get('r-dispatch');
    const summary = nestedGraphRunsSummary(dispatch, tvd);
    expect(summary.map((s) => ({ runId: s.runId, idx: s.instanceIndex, count: s.instanceCount, err: s.hasError }))).toEqual([
      { runId: 'run-child-1', idx: 1, count: 2, err: false },
      { runId: 'run-child-2', idx: 2, count: 2, err: true },
    ]);

    // Grandchild attaches ONLY to c2-eval
    expect(nestedGraphRunsSummary(tvd.byId.get('c1-start'), tvd)).toEqual([]);
    expect(nestedGraphRunsSummary(tvd.byId.get('c2-eval'), tvd).map((s) => s.runId)).toEqual(['run-gc-1']);

    // Root canvas occ excludes child/grandchild nodes
    const rootCanvas = selectGraphRunCanvas(tvd, 'r-run');
    expect(rootCanvas.occ).toEqual(['intake', 'dispatch', 'complete']);
    expect(rootCanvas.canvasGraphRunId).toBeUndefined();

    // Child canvas scopes totalMs, occ, and businessRuns strictly to child-2
    const child2Canvas = selectGraphRunCanvas(tvd, 'c2-run');
    expect(child2Canvas.canvasGraphId).toBe('payment.check.v1');
    expect(child2Canvas.canvasGraphRunId).toBe('run-child-2');
    expect(child2Canvas.totalMs).toBe(55);
    expect(child2Canvas.occ).toEqual(['c_start', 'c_eval']);
    expect(child2Canvas.businessRuns.map((r) => r.runId)).toEqual(['run-child-2']);
    expect(child2Canvas.canvasDefinitionMeta).toMatchObject({ contentHash: HASH_CHILD_V1, revision: 1 });

    // Grandchild breadcrumbs reflect exact 3-level chain & sibling instance index #2
    const gcCrumbs = graphRunBreadcrumbs('gc-run', tvd);
    expect(gcCrumbs.map((c) => ({ spanId: c.spanId, label: c.label, idx: c.instanceIndex, count: c.instanceCount, current: c.isCurrent }))).toEqual([
      { spanId: 'r-run', label: 'order.main.v1', idx: 1, count: 1, current: false },
      { spanId: 'c2-run', label: 'payment.check.v1', idx: 2, count: 2, current: false },
      { spanId: 'gc-run', label: 'ledger.lookup.v1', idx: 1, count: 1, current: true },
    ]);
  });

  it('G05: static childGraphId without any real executed nested GRAPH_RUN yields empty summary', () => {
    const trace = multiLevelTrace();
    const tvd = buildTvdTrace(trace, { graphDefinitions: defCache() });
    expect(nestedGraphRunsSummary(tvd.byId.get('r-intake'), tvd)).toEqual([]);
    expect(nestedGraphRunsSummary(tvd.byId.get('r-complete'), tvd)).toEqual([]);
  });

  it('G07: deduplicates fetch requests across sibling instances and skips SENSITIVE_ID_REDACTED traces', () => {
    const trace = multiLevelTrace();
    const tvd = buildTvdTrace(trace);
    const reqs = missingGraphDefinitionRequests(tvd);
    expect(reqs.map((r) => r.key).sort()).toEqual([
      graphDefinitionCacheKey(SYS_GENERIC, 'ledger.lookup.v1', HASH_GRANDCHILD),
      graphDefinitionCacheKey(SYS_GENERIC, 'order.main.v1', HASH_ROOT),
      graphDefinitionCacheKey(SYS_GENERIC, 'payment.check.v1', HASH_CHILD_V1),
    ]);

    const redacted = buildTvdTrace({ ...trace, graphDefinitionUnavailableReason: 'SENSITIVE_ID_REDACTED' });
    expect(missingGraphDefinitionRequests(redacted)).toEqual([]);
  });

  it('G07: pins historical contentHash and rejects mismatched systemKey/graphId/contentHash/revision entries', () => {
    const trace = multiLevelTrace({ childHash: HASH_CHILD_V1 });
    const cache = {
      ...defCache({ childHash: HASH_CHILD_V1 }),
      [graphDefinitionCacheKey(SYS_GENERIC, 'payment.check.v1', HASH_CHILD_V2)]: {
        systemKey: SYS_GENERIC, graphId: 'payment.check.v1', contentHash: HASH_CHILD_V2, revision: 2, definitionJson: GENERIC_CHILD_DEF_V2,
      },
    };
    const tvd = buildTvdTrace(trace, { graphDefinitions: cache });
    const childCanvas = selectGraphRunCanvas(tvd, 'c1-run');
    expect(childCanvas.graphDef.nodes.map((n) => n.id)).toEqual(['c_start', 'c_eval', 'c_done']);
    expect(childCanvas.graphDef.nodes.map((n) => n.id)).not.toContain('c_v2_only');

    // Tampered revision must be rejected
    const badCache = {
      ...cache,
      [graphDefinitionCacheKey(SYS_GENERIC, 'payment.check.v1', HASH_CHILD_V1)]: {
        systemKey: SYS_GENERIC, graphId: 'payment.check.v1', contentHash: HASH_CHILD_V1, revision: 99, definitionJson: GENERIC_CHILD_DEF_V1,
      },
    };
    const badTvd = buildTvdTrace(trace, { graphDefinitions: badCache });
    const badChild = selectGraphRunCanvas(badTvd, 'c1-run');
    expect(badChild.graphDef).toBeNull();
    expect(badChild.canvasDefinitionStatus).toBe('invalid');
    expect(badChild.runCanvas).toBe('collected');
  });

  it('G10: kernel-inlined child attaches via fetched (non-inline) parent definition childGraphId', () => {
    const rootRun = {
      spanId: 'r-run', operationName: 'agent.graph.run order.main.v1', spanKind: 'GRAPH_RUN',
      graphId: 'order.main.v1', graphRunId: 'run-root', durationMs: 100, attributes: { 'graph.id': 'order.main.v1', 'graph.run.id': 'run-root' },
      children: [
        { spanId: 'r-dispatch', parentSpanId: 'r-run', operationName: 'agent.graph.node dispatch', spanKind: 'GRAPH_NODE', nodeId: 'dispatch', durationMs: 60, attributes: {}, children: [] },
        { spanId: 'c-inline', parentSpanId: 'r-run', operationName: 'agent.graph.run payment.check.v1', spanKind: 'GRAPH_RUN', graphId: 'payment.check.v1', graphRunId: 'run-child-1', durationMs: 50, attributes: { 'graph.id': 'payment.check.v1', 'graph.run.id': 'run-child-1' }, children: [] },
      ],
    };
    const trace = {
      traceId: 'trace-g10-inline',
      systemKey: SYS_GENERIC,
      durationMs: 100,
      graphDefinition: null,
      spanTree: [rootRun],
      waterfallSpans: [{ spanId: 'r-run', startOffsetMs: 0, durationMs: 100 }, { spanId: 'r-dispatch', startOffsetMs: 10, durationMs: 60 }, { spanId: 'c-inline', startOffsetMs: 15, durationMs: 50 }],
      collectedSpans: [],
      businessRuns: [
        { systemKey: SYS_GENERIC, runId: 'run-root', definitionRef: { spanId: 'r-run', revision: 1, contentHash: HASH_ROOT }, nodes: [], edges: [], executions: [] },
      ],
    };
    const tvd = buildTvdTrace(trace, {
      graphDefinitions: {
        [graphDefinitionCacheKey(SYS_GENERIC, 'order.main.v1', HASH_ROOT)]: {
          systemKey: SYS_GENERIC, graphId: 'order.main.v1', contentHash: HASH_ROOT, revision: 1, definitionJson: GENERIC_ROOT_DEF,
        },
      },
    });
    expect(topLevelGraphRuns(tvd).map((r) => r.id)).toEqual(['r-run']);
    expect(spawningGraphNode(tvd.byId.get('c-inline'), tvd)?.id).toBe('r-dispatch');
    expect(nestedGraphRunsSummary(tvd.byId.get('r-dispatch'), tvd).map((s) => s.spanId)).toEqual(['c-inline']);
  });
});
