import { describe, expect, it } from 'vitest';
import {
  isNestedGraphRun,
  nestedGraphRunsOf,
  parseGraphDefinition,
  resolveGraphRunAttachment,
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
