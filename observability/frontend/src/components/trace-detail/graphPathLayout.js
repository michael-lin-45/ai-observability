const CLEARANCE = 6;

export function graphPathPoints(d) {
  return [...d.matchAll(/(-?[\d.]+),(-?[\d.]+)/g)].map((match) => [Number(match[1]), Number(match[2])]);
}

function segmentHits([ax, ay], [bx, by], { x, y, w, h }) {
  if (ax === bx) return ax > x && ax < x + w && Math.max(ay, by) > y && Math.min(ay, by) < y + h;
  if (ay === by) return ay > y && ay < y + h && Math.max(ax, bx) > x && Math.min(ax, bx) < x + w;
  return false;
}

function pathHits(points, boxes) {
  return points.some((point, i) => i > 0 && boxes.some((box) => segmentHits(points[i - 1], point, box)));
}

function escapePort([x, y], box, distance) {
  const ports = [
    [Math.abs(x - box.x), [box.x - distance, y]],
    [Math.abs(x - box.x - box.w), [box.x + box.w + distance, y]],
    [Math.abs(y - box.y), [x, box.y - distance]],
    [Math.abs(y - box.y - box.h), [x, box.y + box.h + distance]],
  ];
  return ports.reduce((nearest, port) => port[0] < nearest[0] ? port : nearest)[1];
}

function simplified(points) {
  const compact = [];
  for (const point of points) {
    const b = compact.at(-1);
    if (b && b[0] === point[0] && b[1] === point[1]) continue;
    const a = compact.at(-2);
    if (a && ((a[0] === b[0] && b[0] === point[0]) || (a[1] === b[1] && b[1] === point[1]))) compact.pop();
    compact.push(point);
  }
  return compact;
}

function pathCost(points) {
  return points.reduce((cost, [x, y], i) => i > 0
    ? cost + Math.abs(x - points[i - 1][0]) + Math.abs(y - points[i - 1][1]) + 20
    : cost, 0);
}

function svgPath(points) {
  return points.map(([x, y], i) => (i ? 'L ' : 'M ') + x + ',' + y).join(' ');
}

/**
 * Keep authored routes that clear the canvas. Detour around occupied boxes in
 * nearby gutters while preserving the source port and the arrow direction.
 */
export function routeAroundGraphBoxes(d, from, to, boxes, lane = 0) {
  const points = graphPathPoints(d);
  if (points.length < 2 || !pathHits(points, boxes)) return d;

  const clearance = CLEARANCE + (lane % 4) * 3;
  const expanded = boxes.map(({ x, y, w, h }) => ({
    x: x - CLEARANCE, y: y - CLEARANCE, w: w + CLEARANCE * 2, h: h + CLEARANCE * 2,
  }));
  const start = points[0];
  const end = points.at(-1);
  const [ax, ay] = escapePort(start, from, CLEARANCE + 3);
  const [bx, by] = escapePort(end, to, CLEARANCE + 3);
  const a = [ax, ay];
  const b = [bx, by];
  const xs = new Set([ax, bx, ...boxes.flatMap((box) => [box.x - clearance, box.x + box.w + clearance])]);
  const ys = new Set([ay, by, ...boxes.flatMap((box) => [box.y - clearance, box.y + box.h + clearance])]);
  let best;
  let minCost = Infinity;
  function compare(bends) {
    const middle = [a, ...bends, b];
    const candidate = simplified([start, ...middle, end]);
    const cost = pathCost(candidate);
    if (cost >= minCost || pathHits(middle, expanded) || pathHits(candidate, boxes)) return;
    best = candidate;
    minCost = cost;
  }
  for (const x of xs) compare([[x, ay], [x, by]]);
  for (const y of ys) compare([[ax, y], [bx, y]]);
  if (!best) {
    for (const x of xs) {
      for (const y of ys) {
        compare([[x, ay], [x, y], [bx, y]]);
        compare([[ax, y], [x, y], [x, by]]);
      }
    }
  }
  return best ? svgPath(best) : d;
}

function segments(points) {
  return points.slice(1).map((end, i) => [points[i], end]);
}

function fixedAxis(a, b) {
  if (a[0] === b[0] && a[1] !== b[1]) return 0;
  if (a[1] === b[1] && a[0] !== b[0]) return 1;
  return -1;
}

function sharedRailRange([a, b], [c, d]) {
  const axis = fixedAxis(a, b);
  if (axis < 0 || axis !== fixedAxis(c, d) || a[axis] !== c[axis]) return null;
  const t = 1 - axis;
  const start = Math.max(Math.min(a[t], b[t]), Math.min(c[t], d[t]));
  const end = Math.min(Math.max(a[t], b[t]), Math.max(c[t], d[t]));
  return end > start ? [start, end] : null;
}

function samePoint(a, b) {
  return a[0] === b[0] && a[1] === b[1];
}

/** Give a downward same-column return its own port when it reverses over an incoming edge. */
export function separateOpposingGraphPorts(edges, nodes, boxes) {
  const routes = edges.map((edge) => segments(graphPathPoints(edge.d)));
  return edges.map((edge, i) => {
    const from = nodes[edge.from];
    const to = nodes[edge.to];
    const departure = routes[i][0];
    const arrival = routes[i].at(-1);
    if (!edge.backedge || edge.skip || from.x !== to.x || from.w !== to.w || !departure || !arrival) return edge;
    const [start, next] = departure;
    const [previous, finish] = arrival;
    if (start[0] !== from.x || next[0] >= start[0] || fixedAxis(...departure) !== 1) return edge;
    if (finish[0] > to.x || previous[0] >= finish[0] || fixedAxis(...arrival) !== 1) return edge;

    const center = from.x + from.w / 2;
    const direct = [[center, from.y + from.h], [center, to.y - CLEARANCE]];
    if (direct[1][1] - direct[0][1] < CLEARANCE * 2 || pathHits(direct, boxes)) return edge;

    let reversesIncomingPort = false;
    for (const [j, peer] of edges.entries()) {
      if (i === j || routes[j].length === 0) continue;
      const first = routes[j][0];
      const last = routes[j].at(-1);
      const sharedOut = peer.from === edge.from && samePoint(start, first[0]) && sharedRailRange(departure, first);
      const sharedIn = peer.to === edge.to && samePoint(finish, last[1]) && sharedRailRange(arrival, last);
      if (sharedOut || sharedIn || routes[j].some((segment) => sharedRailRange(direct, segment))) return edge;
      if (peer.to === edge.from && last[0][0] < last[1][0] && sharedRailRange(departure, last)) {
        reversesIncomingPort = true;
      }
    }
    if (!reversesIncomingPort) return edge;

    routes[i] = [direct];
    return { ...edge, d: svgPath(direct) };
  });
}

function sharedRailCoverage(route, peer) {
  const ranges = route.map((segment) => sharedRailRange(segment, peer)).filter(Boolean);
  ranges.sort(([a], [b]) => a - b);
  const coverage = [];
  for (const [start, end] of ranges) {
    const previous = coverage.at(-1);
    if (previous && start <= previous[1]) previous[1] = Math.max(previous[1], end);
    else coverage.push([start, end]);
  }
  return coverage;
}

function preservesPeerRails(route, peerRails, previousCoverage) {
  return peerRails.every((peer, i) => {
    const previous = previousCoverage[i];
    const next = sharedRailCoverage(route, peer);
    return next.length === previous.length
      && next.every(([start, end], j) => start === previous[j][0] && end === previous[j][1]);
  });
}

/** Shift an interior END rail when it is clear of the other END joins. */
export function separateEndRail(path, unrelatedPaths, boxes, peerEndPaths = []) {
  const points = graphPathPoints(path);
  const occupied = unrelatedPaths.flatMap((d) => segments(graphPathPoints(d)));
  const overlaps = (segment) => occupied.some((other) => sharedRailRange(segment, other));
  const route = segments(points);
  const index = route.findIndex(overlaps);
  if (index < 1 || index >= route.length - 1) return path;

  const rail = route[index];
  const peerRails = peerEndPaths.flatMap((d) => segments(graphPathPoints(d)));
  if (peerRails.some((other) => sharedRailRange(rail, other))) return path;
  const axis = fixedAxis(...rail);
  if (fixedAxis(...route[index - 1]) !== 1 - axis || fixedAxis(...route[index + 1]) !== 1 - axis) return path;
  // Moving a bend also changes both adjacent segments. Compare the rendered
  // route to retain every existing peer overlap without introducing new ones.
  const previousCoverage = peerRails.map((peer) => sharedRailCoverage(route, peer));
  for (const offset of [8, -8, 16, -16]) {
    const shiftedPoints = points.map((point, i) => {
      if (i !== index && i !== index + 1) return point;
      const shifted = [...point];
      shifted[axis] += offset;
      return shifted;
    });
    const candidate = simplified(shiftedPoints);
    const nextRoute = segments(candidate);
    if (pathHits(candidate, boxes) || nextRoute.some(overlaps)) continue;
    if (preservesPeerRails(nextRoute, peerRails, previousCoverage)) return svgPath(candidate);
  }
  return path;
}
