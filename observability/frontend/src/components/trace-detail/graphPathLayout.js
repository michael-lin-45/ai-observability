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
  return best ? best.map(([x, y], i) => (i ? 'L ' : 'M ') + x + ',' + y).join(' ') : d;
}
