import { wrapObservedPath } from '../observedLayout';
import { parseGraphDefinition, pickSatelliteAttach } from '../tvdModel';

function fixture() {
  const ids = Array.from({length: 15}, (_, i) => 'node' + i);
  const rows = ids.map((nodeId, i) => ({
    nodeId, executionId: 'x' + i, predecessorNodeId: ids[i-1], stepIndex: i,
  }));
  const edges = rows.slice(1).map(row => ({
    from: row.predecessorNodeId, to: row.nodeId, state: 'OBSERVED', evidenceIds: [row.executionId],
  }));
  const def = parseGraphDefinition(JSON.stringify({
    graphId: 'sample', layoutHint: 'wrap-observed', nodes: ids.map(id => ({ id })),
    edges: edges.map(({from, to}, i) => i % 2 ? { from, to } : { from, cond: { yes: to } }),
  }));
  const candidates = rows.map((row, idx) => ({
    defNode: { id: row.nodeId }, llmBranches: idx === 8 ? [{type:'llm'}] : [],
    span: { attributes: {'graph.run.id':'run', 'graph.node.execution.id': row.executionId} },
  })).reverse();
  return { def, run: {runId:'run', executions:rows, edges}, candidates };
}

test.each([450, 646, 878, 1200])('wraps at %i with no timestamp ordering, overlaps or inferred edges', width => {
  const {def,run,candidates} = fixture();
  const {items,edges} = wrapObservedPath(def,run,candidates,width);
  expect(items.map(it=>it.defNode.id)).toEqual(run.executions.map(e=>e.nodeId));
  expect(edges).toHaveLength(14);
  for (const a of items) {
    expect(a.x + 148).toBeLessThan(width);
    expect(items.some(b=> a!==b && Math.abs(a.x-b.x)<148 && Math.abs(a.y-b.y)<44)).toBe(false);
  }
  for (const [i,edge] of edges.entries()) {
    expect([edge.from,edge.to]).toEqual([i,i+1]);
    const points=edge.d.slice(2).split(' L ').map(s=>s.split(',').map(Number));
    for(let j=1;j<points.length;j++){
      const [[x,y],[u,v]]=points.slice(j-1,j+1);
      expect(x===u || y===v).toBe(true);
      expect(items.some(n=>Math.max(x,u)>n.x && Math.min(x,u)<n.x+148
        && Math.max(y,v)>n.y && Math.min(y,v)<n.y+44)).toBe(false);
    }
  }
});

test('requires explicit opt-in, matching run, every execution and every transition', () => {
  for (const change of [
    ({def}) => delete def.wrapObserved,
    ({run}) => { run.runId='other'; },
    ({run}) => { run.edges[1].evidenceIds=[]; },
    ({run}) => { run.edges[2].state='UNKNOWN'; },
    ({def}) => { def.edges.pop(); },
    ({run}) => { run.executions[3].predecessorNodeId=null; },
    ({run}) => { run.executions[4]=run.executions[3]; },
    ({candidates}) => { candidates.pop(); },
    ({candidates}) => { candidates[0].llmBranches=[{type:'retrieval'}]; },
  ]) {
    const data=fixture();
    change(data);
    expect(wrapObservedPath(data.def,data.run,data.candidates,878)).toBeNull();
  }
});

test('routing steps keep their own edge category and leave workflow execution numbering intact', () => {
  const {def,run,candidates} = fixture();
  const prefix = ['decision','dispatch'].map(id => ({defNode:{id}, llmBranches:[]}));
  const {items,edges} = wrapObservedPath(def,run,candidates,640,prefix);
  expect(pickSatelliteAttach(items[0]).mode).toBe('below');
  expect(items[2].wrappedStep).toBe(1);
  expect(edges.filter(e=>e.routingOrder)).toHaveLength(2);
  expect(edges.filter(e=>!e.routingOrder)).toHaveLength(14);
});
