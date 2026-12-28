const CLEARANCE = 6;
const RAIL_OFFSETS = [8, -8, 16, -16];
const RETURN_RAIL_OFFSETS = [...RAIL_OFFSETS, CLEARANCE, -CLEARANCE];
const RAIL_BOX_PADDING = 2;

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

// Treat the gaps inside a stack of model/tool calls as part of the stack.
export function terminalRail(path, node, capsule, boxes, lane) {
  const startX = node.x + node.w;
  const tip = capsule.x - 6;
  const cy = capsule.y + capsule.h / 2;
  const mid = node.y + node.h / 2;
  const between = boxes.filter(box => box.x >= startX && box.x < tip);
  if (between.some(box => box.y < mid && box.y + box.h > mid)
      || (between.some(box => box.y + box.h <= mid) && between.some(box => box.y >= mid))) {
    const x = startX + 10;
    const y = Math.max(mid, ...between.map(box => box.y + box.h)) + 14 + 6 * lane;
    const bus = tip - 12;
    const detour = [[startX, mid], [x, mid], [x, y], [bus, y], [bus, cy], [tip, cy]];
    if (bus > x && !pathHits(detour, boxes)) return svgPath(detour);
  }
  return routeAroundGraphBoxes(path, node, capsule, boxes, lane);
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

function shiftRail(points, index, axis, offset) {
  return points.map((point, i) => {
    if (i !== index && i !== index + 1) return point;
    const shifted = [...point];
    shifted[axis] += offset;
    return shifted;
  });
}

/** Move an interior rail while preserving shared portions of peer paths. */
export function separateInteriorRail(path, blockingPaths, boxes, peerPaths = []) {
  const points = graphPathPoints(path);
  const occupied = blockingPaths.flatMap((d) => segments(graphPathPoints(d)));
  const overlaps = (segment) => occupied.some((other) => sharedRailRange(segment, other));
  const route = segments(points);
  const index = route.findIndex(overlaps);
  if (index < 1 || index >= route.length - 1) return path;

  const rail = route[index];
  const peerRails = peerPaths.flatMap((d) => segments(graphPathPoints(d)));
  if (peerRails.some((other) => sharedRailRange(rail, other))) return path;
  const axis = fixedAxis(...rail);
  if (fixedAxis(...route[index - 1]) !== 1 - axis || fixedAxis(...route[index + 1]) !== 1 - axis) return path;
  // Moving a bend also changes both adjacent segments. Compare the rendered
  // route to retain every existing peer overlap without introducing new ones.
  const previousCoverage = peerRails.map((peer) => sharedRailCoverage(route, peer));
  for (const offset of RAIL_OFFSETS) {
    const candidate = simplified(shiftRail(points, index, axis, offset));
    const nextRoute = segments(candidate);
    if (pathHits(candidate, boxes) || nextRoute.some(overlaps)) continue;
    if (preservesPeerRails(nextRoute, peerRails, previousCoverage)) return svgPath(candidate);
  }
  return path;
}

function railDirection([start, finish], axis) {
  return Math.sign(finish[1 - axis] - start[1 - axis]);
}

function preservesRailOverlap(before, after, peer, peerSharesPort, portLeg) {
  const previous = sharedRailRange(before, peer);
  const next = sharedRailRange(after, peer);
  if (!next) return !previous || !peerSharesPort;
  if (!previous) return false;
  if (portLeg) return next[0] <= previous[0] && next[1] >= previous[1];
  if (peerSharesPort) return next[0] === previous[0] && next[1] === previous[1];
  return next[0] >= previous[0] && next[1] <= previous[1];
}

/** Move a return rail clear of unrelated END joins or opposing incoming rails. */
export function separateGraphReturnRails(edges, endRoutes, boxes) {
  const graphRoutes = edges.map(({ from, to, d }) => ({ from, to, route: segments(graphPathPoints(d)) }));
  const joins = endRoutes.map(({ from, d }) => ({ from, route: segments(graphPathPoints(d)) }));
  // Keep the shifted rail far enough from a box border for both strokes to remain distinct.
  const padded = boxes.map(({ x, y, w, h }) => ({
    x: x - RAIL_BOX_PADDING, y: y - RAIL_BOX_PADDING, w: w + RAIL_BOX_PADDING * 2, h: h + RAIL_BOX_PADDING * 2,
  }));

  return edges.map((edge, i) => {
    const { route } = graphRoutes[i];
    if (!edge.backedge || edge.from === edge.to || route.length < 3) return edge;
    const peers = [...graphRoutes.filter((_, j) => j !== i), ...joins]
      .filter((peer) => peer.route.length > 0)
      .map((peer) => ({
        ...peer,
        sharesDeparture: edge.from === peer.from && samePoint(route[0][0], peer.route[0][0]),
        sharesArrival: edge.to === peer.to && samePoint(route.at(-1)[1], peer.route.at(-1)[1]),
      }));
    for (let index = 1; index < route.length - 1; index += 1) {
      const rail = route[index];
      const axis = fixedAxis(...rail);
      if (axis < 0 || fixedAxis(...route[index - 1]) !== 1 - axis
        || fixedAxis(...route[index + 1]) !== 1 - axis) continue;

      const blockers = new Set(peers.flatMap((peer) => {
        const unrelatedJoin = peer.to == null && edge.from !== peer.from && edge.to !== peer.from;
        const opposingArrival = peer.to === edge.from;
        return peer.route.filter((segment) => sharedRailRange(rail, segment) && (unrelatedJoin
          || (opposingArrival && railDirection(rail, axis) !== railDirection(segment, axis))));
      }));
      if (blockers.size === 0) continue;

      const points = [route[0][0], ...route.map((segment) => segment[1])];
      for (const offset of RETURN_RAIL_OFFSETS) {
        const shifted = shiftRail(points, index, axis, offset);
        const candidate = segments(shifted);
        const nextRail = candidate[index];
        if (railDirection(candidate[index - 1], 1 - axis) !== railDirection(route[index - 1], 1 - axis)
          || railDirection(candidate[index + 1], 1 - axis) !== railDirection(route[index + 1], 1 - axis)
          || padded.some((box) => segmentHits(...nextRail, box))
          || pathHits(shifted, boxes)) continue;

        // The two adjacent legs move too. A same-port trunk may extend along its
        // port leg, but the shift must retain its existing link to that port.
        const preservesPeers = peers.every(({ route: peerRoute, sharesDeparture, sharesArrival }) => (
          peerRoute.every((segment, j) => [index - 1, index, index + 1].every((k) => {
            if (k === index && blockers.has(segment)) return !sharedRailRange(nextRail, segment);
            const portLeg = (sharesDeparture && k === 0 && j === 0)
              || (sharesArrival && k === route.length - 1 && j === peerRoute.length - 1);
            return preservesRailOverlap(route[k], candidate[k], segment, sharesDeparture || sharesArrival, portLeg);
          }))
        ));
        if (preservesPeers) {
          graphRoutes[i].route = candidate;
          return { ...edge, d: svgPath(shifted) };
        }
      }
    }
    return edge;
  });
}

/** Separate an incoming and outgoing edge that use the same physical port in reverse. */
export function separateReversedGraphPorts(edges, nodes, boxes, endRoutes = []) {
  const routes = edges.map(({ d }) => graphPathPoints(d));
  const endRails = endRoutes.flatMap(({ d }) => segments(graphPathPoints(d)));
  return edges.map((edge, index) => {
    if (!edge.backedge || edge.skip || edge.from === edge.to || routes[index].length < 3) return edge;
    const peers = edges.flatMap((peer, i) => i === index ? [] : [{ peer, rails: segments(routes[i]) }]);
    let points = routes[index];
    for (const departure of [true, false]) {
      const node = nodes[departure ? edge.from : edge.to];
      const oriented = departure ? points : [...points].reverse();
      const [port, elbow, next] = oriented;
      const leg = [port, elbow];
      const axis = fixedAxis(...leg);
      if (!node || axis < 0 || fixedAxis(elbow, next) !== 1 - axis) continue;

      const blockers = peers.flatMap(({ peer, rails }) => {
        const opposing = departure
          ? peer.to === edge.from && rails.at(-1)
          : peer.from === edge.to && rails[0];
        return opposing && sharedRailRange(leg, opposing)
          && railDirection(leg, axis) === (departure ? -1 : 1) * railDirection(opposing, axis)
          ? [opposing] : [];
      });
      if (!blockers.length) continue;
      const sharedPort = peers.some(({ peer, rails }) => {
        if (departure ? peer.from !== edge.from : peer.to !== edge.to) return false;
        return rails.some((rail) => sharedRailRange(leg, rail));
      });
      if (sharedPort) continue;

      const orthogonal = 1 - axis;
      const bounds = [node.x, node.y];
      const size = [node.w, node.h];
      const center = bounds[axis] + size[axis] / 2;
      const direction = railDirection(leg, axis);
      const slope = node.isRouter ? size[orthogonal] / size[axis] : 0;
      const face = direction < 0 ? bounds[orthogonal] : bounds[orthogonal] + size[orthogonal];
      const inset = Math.abs(port[axis] - center);
      if ((port[orthogonal] - face + direction * inset * slope) * direction < -0.001) continue;
      const preferred = Math.sign(next[axis] - elbow[axis]);
      const obstacleRails = [...peers.flatMap(({ rails }) => rails), ...endRails];
      const otherBoxes = boxes.filter((box) => box !== node);
      for (const offset of RETURN_RAIL_OFFSETS) {
        const nudge = offset * preferred;
        const movedPort = [...port];
        const movedElbow = [...elbow];
        movedElbow[axis] += nudge;
        movedPort[axis] += nudge;
        if (Math.abs(movedPort[axis] - center) >= size[axis] / 2 - CLEARANCE) continue;
        const nextInset = Math.abs(movedPort[axis] - center);
        movedPort[orthogonal] -= direction * (nextInset - inset) * slope;
        const movedLeg = [movedPort, movedElbow];
        const movedBend = [movedElbow, next];
        if (railDirection(movedLeg, axis) !== direction
          || railDirection(movedBend, orthogonal) !== railDirection([elbow, next], orthogonal)
          || pathHits(movedLeg, otherBoxes) || pathHits(movedBend, boxes)) continue;
        if (obstacleRails.some((rail) => (
          (blockers.includes(rail) && sharedRailRange(movedLeg, rail))
          || !preservesRailOverlap(leg, movedLeg, rail, false, false)
          || !preservesRailOverlap([elbow, next], movedBend, rail, false, false)
        ))) continue;

        const nextPoints = [movedPort, movedElbow, ...oriented.slice(2)];
        points = departure ? nextPoints : nextPoints.reverse();
        break;
      }
    }
    if (points === routes[index]) return edge;
    routes[index] = points;
    return { ...edge, d: svgPath(points) };
  });
}

// Routing may add detours after node layout. Fit the final geometry, leaving
// cross-cluster connectors and the external END capsule outside the frame.
export function fitGraphClusters(clusters, { obstacles, routedEdges, end }) {
  return clusters.map(box => {
    const members = new Set();
    let left = box.x, top = box.y, right = box.x + box.w, bottom = box.y + box.h;
    const include = (x, y) => {
      left = Math.min(left, x - 12);
      top = Math.min(top, y - 20);
      right = Math.max(right, x + 12);
      bottom = Math.max(bottom, y + 20);
    };
    obstacles.forEach((n, i) => {
      if (n.owner == null && n.x + n.w / 2 >= box.x && n.x + n.w / 2 <= box.x + box.w
          && n.y + n.h / 2 >= box.y && n.y + n.h / 2 <= box.y + box.h) members.add(i);
      if (!members.has(n.owner ?? i)) return;
      include(n.x, n.y);
      include(n.x + n.w, n.y + n.h);
    });
    for (const edge of routedEdges) {
      if (members.has(edge.from) && members.has(edge.to)) {
        graphPathPoints(edge.d).forEach(([x, y]) => include(x, y));
      }
    }
    for (const join of end?.joins || []) {
      if (!members.has(join.from)) continue;
      for (const [x, y] of graphPathPoints(join.d).slice(0, -1)) {
        if (x <= box.x + box.w || clusters.length === 1) include(x, y);
      }
    }
    if (end && end.x >= box.x + box.w) right = Math.min(right, end.x - 6);
    return { ...box, x: left, y: top, w: right - left, h: bottom - top };
  });
}
