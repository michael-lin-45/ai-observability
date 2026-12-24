import { packCalls, CALL_WIDTH, terminalHttpIds } from '../collectedLayout';
import { layoutCollectedForest } from '../tvdModel';

function build(parents, width) {
  const spans = parents.map((parent, i) => ({
    spanId: 's' + i, parentSpanId: parent === null ? null : 's' + parent,
    spanKind: i % 2 ? 'CLIENT' : 'AGENT',
  }));
  const {nodes, edges} = layoutCollectedForest(spans);
  const ids = new Map(nodes.map(n => [n.span.id, n.idx]));
  const paths = packCalls(nodes, edges.map(e => ({from: ids.get(e.from), to: ids.get(e.to)})), width);
  return {nodes, paths};
}
test.each([350, 690, 980, 1520])('non-overlapping forest, fixed parent identity, width %i', width => {
  const parents = [null,0,1,2,3,4,5,6,6,8,5,10,5,5,5,5,5,5,5,18,18,20,5,5,5,null,25,25,404];
  const {nodes, paths} = build(parents, width);
  expect(paths).toHaveLength(parents.length - 3);
  for (const n of nodes) {
    expect(nodes.some(m => m !== n && Math.abs(m.x - n.x) < CALL_WIDTH && Math.abs(m.y - n.y) < 44)).toBe(false);
  }
  for (const e of paths) {
    expect(nodes[e.from].span.id).toEqual(nodes[e.to].span.parentId);
    const pts = e.d.slice(2).split(' L ').map(t => t.split(',').map(Number));
    for (let i = 1; i < pts.length; i++) {
      const [x,y] = pts[i], [u,v] = pts[i - 1];
      expect(x === u || y === v).toBe(true);
      expect(nodes.some(n => Math.max(x,u) > n.x && Math.min(x,u) < n.x + CALL_WIDTH
        && Math.max(y,v) > n.y && Math.min(y,v) < n.y + 44)).toBe(false);
    }
  }
});
test('long single-child chains wrap and never require recursive traversal', () => {
  const {nodes, paths} = build(Array.from({length: 12000}, (_,i) => i ? i-1 : null), 800);
  expect(paths).toHaveLength(11999);
  expect(nodes.every(n => n.x + CALL_WIDTH <= 800)).toBe(true);
});
test('terminal HTTP filtering keeps selected calls and structural parents', () => {
  const {nodes} = build([null,0,1,2,2,4], 800);
  expect([...terminalHttpIds(nodes)]).toEqual(['s5','s3']);
  expect([...terminalHttpIds(nodes,'s3')]).toEqual(['s5']);
});
