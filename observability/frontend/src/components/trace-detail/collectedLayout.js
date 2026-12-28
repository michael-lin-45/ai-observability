// Project the cycle-safe preorder forest, never the timestamp order. A projected
// ancestor is only a display link. Keep the span's original parent for inspection.
export function projectCalls(forest, mode) {
  const parent = new Map(forest.edges.map(e => [e.to, e.from]));
  const terminal = mode === 'compact' ? terminalHttpIds(forest.nodes) : null;
  const visible = [];
  const edges = [];
  const nearest = new Map();
  for (const item of forest.nodes) {
    const { id, type } = item.span;
    const direct = parent.get(id);
    const ancestor = nearest.get(direct);
    const hideGateway = mode !== 'full' && type === 'gateway' && !item.span.err;
    const upstream = ancestor && visible[ancestor.idx].span;
    const repeatedForward = ancestor?.gateways > 0 && upstream.type === 'http'
      && item.span.name && upstream.name === item.span.name;
    const hideHttp = type === 'http' && !item.span.err && (mode === 'business'
      || (mode === 'compact' && (repeatedForward || (terminal.has(id) && direct != null))));
    if (hideGateway || hideHttp) {
      if (ancestor) nearest.set(id, {
        ...ancestor, skipped: ancestor.skipped + 1,
        gateways: (ancestor.gateways || 0) + Number(hideGateway),
      });
      continue;
    }
    const idx = visible.length;
    visible.push({ ...item, idx });
    if (ancestor) edges.push({ from: ancestor.idx, to: idx, skipped: ancestor.skipped,
      ...(ancestor.gateways ? { gateways: ancestor.gateways } : {}) });
    nearest.set(id, { idx, skipped: 0 });
  }
  return { items: visible, edges };
}
export const CALL_WIDTH = 216;
const GAP = 26;
const PAD = 16;
const INDENT = 22;
const STEP = 64;
const H = 44;

// Hide entire terminal HTTP subtrees, never an ancestor of a visible or selected call.
export function terminalHttpIds(items, selectedId) {
  const keep = new Set();
  const ids = new Set();
  for (let i = items.length - 1; i >= 0; i--) {
    const s = items[i].span;
    if (s.parentId && s.type === 'http' && s.id !== selectedId && !keep.has(s.id)) ids.add(s.id);
    else if (s.parentId) keep.add(s.parentId);
  }
  return ids;
}

// Split contiguous sibling subtrees without cutting through a branch. Minimize the
// tallest column by binary search rather than assuming that all children are leaves.
function partition(branches, columns) {
  let low = 0;
  let high = 0;
  for (const b of branches) {
    low = Math.max(low, b.size);
    high += b.size;
  }
  const split = (limit) => {
    const groups = [];
    let height = 0;
    for (const branch of branches) {
      if (!height || height + branch.size > limit) {
        groups.push([]);
        height = 0;
      }
      groups[groups.length - 1].push(branch);
      height += branch.size;
    }
    return groups;
  };
  while (low < high) {
    const mid = Math.floor((low + high) / 2);
    if (split(mid).length > columns) low = mid + 1;
    else high = mid;
  }
  return split(low);
}

export function packCalls(items, edges, width) {
  const nodes = items.map(item => ({ item, children: [], size: 1, indent: 0 }));
  for (const edge of edges) {
    const parent = nodes[edge.from];
    const child = nodes[edge.to];
    parent.children.push(child);
    child.incoming = edge;
  }
  for (let i = nodes.length - 1; i >= 0; i--) {
    const n = nodes[i];
    for (const child of n.children) {
      n.size += child.size;
      n.indent = Math.max(n.indent, child.indent + (n.children.length > 1 ? INDENT : 0));
    }
  }
  const W = CALL_WIDTH;
  const capacity = Math.max(1, Math.min(6, Math.floor((width + GAP - PAD * 2) / (W + GAP))));
  let top = PAD;
  for (const root of nodes.filter(n => !n.incoming)) {
    const chain = [root];
    let fork = root;
    while (fork.children.length === 1) {
      fork = fork.children[0];
      chain.push(fork);
    }
    const cols = Math.ceil(chain.length / Math.ceil(chain.length / capacity));
    const groups = partition(fork.children, Math.max(1, Math.floor((width - PAD) / (W + GAP + fork.indent))));
    const widths = groups.map(group => W + INDENT + group.reduce((max, n) => Math.max(max, n.indent), 0));
    const fanWidth = widths.reduce((sum, x) => sum + x + 12, -12);
    const chainWidth = cols * (W + GAP) - GAP;
    const left = PAD + Math.max(0, (fanWidth - chainWidth) / 2);
    chain.forEach(({ item, incoming }, i) => {
      const row = Math.floor(i / cols);
      const back = row % 2 === 1;
      const col = back ? cols - 1 - i % cols : i % cols;
      item.x = left + col * (W + GAP);
      item.y = top + row * (H + GAP);
      if (!incoming) return;
      const prev = chain[i - 1].item;
      const cy = item.y + H / 2;
      const cx = item.x + W / 2;
      incoming.d = i % cols === 0
        ? `M ${cx},${prev.y + H} L ${cx},${item.y - 6}`
        : `M ${prev.x + (back ? 0 : W)},${cy} L ${item.x + (back ? W + 6 : -6)},${cy}`;
    });
    const origin = fork.item;
    let rail = PAD + Math.max(0, (chainWidth - fanWidth) / 2);
    const busY = origin.y + H + 17;
    let endY = busY;
    groups.forEach((group, gi) => {
      let y = busY + 16;
      const stack = group.map(n => ({ n, parent: origin, rail, busY })).reverse();
      while (stack.length) {
        const { n, parent, rail: r, busY: bus } = stack.pop();
        const node = n.item;
        node.x = r + INDENT;
        node.y = y;
        const px = parent.x + W / 2;
        const py = parent.y + H;
        const cy = y + H / 2;
        n.incoming.d = bus == null
          ? `M ${px},${py} L ${px},${y - 6}`
          : `M ${px},${py} L ${px},${bus} L ${r},${bus} L ${r},${cy} L ${node.x - 6},${cy}`;
        y += STEP;
        for (let j = n.children.length - 1; j >= 0; j--) {
          const multi = n.children.length > 1;
          stack.push({ n: n.children[j], parent: node, rail: multi ? node.x : r,
            busY: multi ? node.y + H + 10 : null });
        }
      }
      rail += widths[gi] + 12;
      endY = Math.max(endY, y);
    });
    top = endY + GAP;
  }
  return edges;
}
