import { GRAPH_NODE_W as W, GRAPH_NODE_H as H, satelliteStackH } from './tvdModel';

// Only an explicitly requested, fully linked, single-visit path can be folded into rows.
// Alternative definition branches are never displayed as transitions in this view.
export function wrapObservedPath(def, run, candidates, width, prefix = []) {
  const rows = run?.executions;
  if (!def?.wrapObserved || !run?.runId || !Array.isArray(rows) || !rows.length || rows.length !== candidates.length
      || (run.edges || []).length !== rows.length - 1) return null;
  const available = new Map(candidates.map(item => [item.defNode.id, item]));
  const links = new Map();
  for (const e of def.edges) {
    const targets = e.to ? [e.to] : Object.values(e.cond || {});
    if (!links.has(e.from)) links.set(e.from, new Set());
    for (const target of targets) links.get(e.from).add(target);
  }
  const evidence = new Map();
  for (const e of run.edges || []) {
    if (e.state === 'OBSERVED') evidence.set(e.to, e);
  }
  const items = [];
  const edges = [];
  const seen = new Set();
  for (const row of rows) {
    const { nodeId, executionId, predecessorNodeId } = row;
    const item = available.get(nodeId);
    const proof = evidence.get(nodeId);
    const previous = items.at(-1)?.defNode.id;
    if (!item?.span || typeof executionId !== 'string' || !executionId.trim() || seen.has(executionId)
        || item.span.attributes?.['graph.node.execution.id'] !== executionId
        || item.span.attributes?.['graph.run.id'] !== run.runId
        || item.llmBranches.some(s => s.type !== 'llm')) return null;
    if (previous ? predecessorNodeId !== previous || !links.get(previous)?.has(nodeId)
        || proof?.from !== previous || !proof.evidenceIds?.includes(executionId) : predecessorNodeId) return null;
    seen.add(executionId);
    available.delete(nodeId);
    items.push({ ...item, wrappedStep: items.length + 1, idx: items.length });
  }
  // Keep the verified execution list separate from the routing prefix.
  if (prefix.some(it => it.llmBranches.some(call => call.type !== 'llm'))) return null;
  items.unshift(...prefix.map(it => ({ ...it, wrappedRoute: true })));
  items.forEach((it, idx) => { it.idx = idx; });
  const gap = 54;
  const left = 122;
  const cols = Math.max(1, Math.min(6, Math.floor((width - left - 120 + gap) / (W + gap))));
  let y = 54;
  for (let start = 0; start < items.length; start += cols) {
    const row = Math.floor(start / cols);
    const group = items.slice(start, start + cols);
    const reverse = row % 2 === 1;
    for (const [offset, item] of group.entries()) {
      const col = reverse ? cols - 1 - offset : offset;
      item.row = row;
      item.x = left + col * (W + gap);
      item.y = y;
      if (!item.idx) continue;
      const a = items[item.idx - 1];
      const cy = y + H / 2;
      let d;
      if (offset) {
        d = reverse ? `M ${a.x},${cy} L ${item.x + W + 6},${cy}`
          : `M ${a.x + W},${cy} L ${item.x - 6},${cy}`;
      } else if (a.llmBranches.length) {
        const x = a.x + (reverse ? W : 0);
        const rail = x + (reverse ? 22 : -22);
        d = `M ${x},${a.y + H/2} L ${rail},${a.y + H/2} L ${rail},${cy} L ${x + (reverse ? 6 : -6)},${cy}`;
      } else {
        d = `M ${a.x + W/2},${a.y + H} L ${item.x + W/2},${y - 6}`;
      }
      edges.push({ from: item.idx - 1, to: item.idx, d, routingOrder: item.idx <= prefix.length });
    }
    y += H + 44 + Math.max(...group.map(it => satelliteStackH(it.llmBranches.length)));
  }
  const right = left + (Math.min(cols, items.length)-1) * (W + gap) + W;
  const last = items.at(-1);
  const backwards = last.row % 2 === 1;
  const endX = backwards ? 16 : right + 40;
  const cy = last.y + H/2;
  const path = backwards ? `M ${last.x},${cy} L ${endX + 62},${cy}` : `M ${last.x + W},${cy} L ${endX - 6},${cy}`;
  return { items, edges, endAnchor: { wrapped: true, x: endX, cy, paths: [path] },
    clusters: prefix.length ? [] : [{ x: left - 32, y: 14, w: right - left + 64, h: y - 38, label: def.name || def.graphId }],
    missingDefinition: false };
}
