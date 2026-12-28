import { describe, expect, test } from 'vitest';
import {
  fitGraphClusters, graphPathPoints, terminalRail, routeAroundGraphBoxes, separateInteriorRail, separateGraphReturnRails, separateOpposingGraphPorts, separateReversedGraphPorts,
} from '../graphPathLayout';

const from = { x: 560, y: 292, w: 148, h: 44 };
const to = { x: 560, y: 40, w: 148, h: 44 };

function crossesBox(points, box) {
  return points.slice(1).some(([x, y], i) => {
    const [previousX, previousY] = points[i];
    return x === previousX
      ? x > box.x && x < box.x + box.w && Math.min(y, previousY) < box.y + box.h && Math.max(y, previousY) > box.y
      : y > box.y && y < box.y + box.h && Math.min(x, previousX) < box.x + box.w && Math.max(x, previousX) > box.x;
  });
}

describe('Trace graph path layout', () => {
  test('keeps an unobstructed authored path and endpoint direction', () => {
    const path = 'M 708,314 L 748,314 L 748,62 L 714,62';
    expect(routeAroundGraphBoxes(path, from, to, [from, to])).toBe(path);
  });

  test('routes a same-column return around the source and stacked nodes', () => {
    const path = 'M 634,336 L 634,368 L 634,88';
    const boxes = [
      from,
      to,
      { ...from, y: 124 },
      { ...from, y: 208 },
      { x: 575, y: 356, w: 118, h: 36 },
      { ...from, y: 408 },
    ];
    const points = graphPathPoints(routeAroundGraphBoxes(path, from, to, boxes, 2));
    expect(points[0]).toEqual([634, 336]);
    expect(points.at(-1)).toEqual([634, 88]);
    expect(points.at(-2)[0]).toBe(634);
    expect(points.at(-2)[1]).toBeGreaterThan(88);
    expect(boxes.some((box) => crossesBox(points, box))).toBe(false);
  });

  test('detours an END link without changing the shared END port', () => {
    const a = { x: 160, y: 50, w: 148, h: 44 };
    const b = { x: 700, y: 54, w: 56, h: 36 };
    const middle = { x: 360, y: 50, w: 148, h: 44 };
    const points = graphPathPoints(routeAroundGraphBoxes('M 308,72 L 694,72', a, b, [a, middle]));
    expect(points[0]).toEqual([308, 72]);
    expect(points.at(-1)).toEqual([694, 72]);
    expect(points.at(-2)[1]).toBe(72);
    expect(crossesBox(points, middle)).toBe(false);
  });
});

describe('END joins near unrelated graph routes', () => {
  const end = 'M 508,204 L 517,204 L 517,176 L 1139,176 L 1139,253 L 1142,253';
  const unrelated = 'M 834,182 L 834,115 L 517,115 L 517,257 L 434,257 L 434,262';

  test('moves the overlapping interior rail and preserves the END entrance', () => {
    expect(separateInteriorRail(end, [unrelated], [])).toBe(
      'M 508,204 L 525,204 L 525,176 L 1139,176 L 1139,253 L 1142,253',
    );
  });

  test('preserves the rail when it is shared by another END join', () => {
    const peer = 'M 510,190 L 517,190 L 517,176 L 1139,176 L 1139,253 L 1142,253';
    expect(separateInteriorRail(end, [unrelated], [], [peer])).toBe(end);
  });

  test('chooses a different shift when the new interior rail would overlap a peer END join', () => {
    const peer = 'M 525,214 L 525,187 L 1120,187 L 1120,253 L 1142,253';
    expect(separateInteriorRail(end, [unrelated], [], [peer])).toBe(
      'M 508,204 L 509,204 L 509,176 L 1139,176 L 1139,253 L 1142,253',
    );
  });

  test('does not extend the adjacent leg into newly shared peer END geometry', () => {
    const peer = 'M 519,204 L 541,204 L 541,217 L 1119,217 L 1119,253 L 1142,253';
    expect(separateInteriorRail(end, [unrelated], [], [peer])).toBe(
      'M 508,204 L 509,204 L 509,176 L 1139,176 L 1139,253 L 1142,253',
    );
  });

  test('keeps the peer overlap on a neighboring leg when the rail moves', () => {
    const peer = 'M 512,204 L 514,204 L 514,225 L 1120,225 L 1120,253 L 1142,253';
    const boxes = [{ x: 523, y: 180, w: 4, h: 10 }];
    expect(separateInteriorRail(end, [unrelated], boxes, [peer])).toBe(
      'M 508,204 L 533,204 L 533,176 L 1139,176 L 1139,253 L 1142,253',
    );
  });

  test('allows a perpendicular crossing of a peer END route and preserves its existing shared tail', () => {
    const peer = 'M 520,193 L 535,193 L 535,210 L 1121,210 L 1121,253 L 1142,253';
    expect(separateInteriorRail(end, [unrelated], [], [peer])).toBe(
      'M 508,204 L 525,204 L 525,176 L 1139,176 L 1139,253 L 1142,253',
    );
  });

  test('keeps the original path for a transverse crossing or endpoint touch', () => {
    expect(separateInteriorRail(end, ['M 500,190 L 521,190', 'M 517,120 L 517,176'], [])).toBe(end);
  });
});

describe('opposing ports on a same-column return', () => {
  const nodes = [
    { x: 760, y: 208, w: 148, h: 44 },
    { x: 760, y: 292, w: 148, h: 44 },
    { x: 560, y: 166, w: 148, h: 44 },
  ];
  const entering = { from: 2, to: 0, d: 'M 708,188 L 726,188 L 726,230 L 754,230' };
  const otherBranch = { from: 2, to: 1, d: 'M 708,188 L 726,188 L 726,314 L 754,314' };
  const returned = { from: 0, to: 1, backedge: true, d: 'M 760,230 L 724,230 L 724,314 L 760,314' };
  const fixture = [entering, otherBranch, returned];

  test('frees the opposing left port without changing branch trunks or edge metadata', () => {
    expect(separateOpposingGraphPorts(fixture, nodes, nodes)).toEqual([
      entering, otherBranch, { ...returned, d: 'M 834,252 L 834,286' },
    ]);
  });

  test('keeps an intentional shared entrance into the same destination', () => {
    const inward = { ...otherBranch, d: 'M 708,188 L 726,188 L 726,314 L 760,314' };
    const branched = [entering, inward, returned];
    expect(separateOpposingGraphPorts(branched, nodes, nodes)).toEqual(branched);
  });

  test('keeps the existing route if a node occupies the alternative port', () => {
    const obstacles = [...nodes, { x: 820, y: 262, w: 28, h: 16 }];
    expect(separateOpposingGraphPorts(fixture, nodes, obstacles)).toEqual(fixture);
  });

  test('leaves a perpendicular encounter alone when the incoming path does not share the departure', () => {
    const crossing = { ...entering, d: 'M 708,188 L 740,188 L 740,245 L 754,245' };
    const crossed = [crossing, otherBranch, returned];
    expect(separateOpposingGraphPorts(crossed, nodes, nodes)).toEqual(crossed);
  });
});

describe('return rails near END joins and opposing approaches', () => {
  const returned = {
    from: 0, to: 1, backedge: true, cond: 'confirm',
    d: 'M 834,182 L 834,176 L 514,176 L 514,257 L 434,257 L 434,262',
  };
  const sameDeparture = { from: 0, to: 2, d: 'M 834,182 L 834,-12 L 634,-12 L 634,36' };
  const sameArrival = { from: 2, to: 1, d: 'M 634,40 L 634,31 L 520,31 L 520,257 L 434,257 L 434,262' };
  const endJoins = [
    { from: 3, d: 'M 508,204 L 517,204 L 517,176 L 1139,176 L 1139,253 L 1142,253' },
    { from: 4, d: 'M 708,230 L 717,230 L 717,176 L 1139,176 L 1139,253 L 1142,253' },
  ];
  const boxes = [
    { x: 760, y: 182, w: 148, h: 44 },
    { x: 360, y: 266, w: 148, h: 44 },
    { x: 560, y: 124, w: 148, h: 44 },
  ];

  test('separates the return from the grouped END rail and retains its common ports', () => {
    const edges = [returned, sameDeparture, sameArrival];
    const result = separateGraphReturnRails(edges, endJoins, boxes);
    expect(result).toEqual([
      { ...returned, d: 'M 834,182 L 834,170 L 514,170 L 514,257 L 434,257 L 434,262' },
      sameDeparture, sameArrival,
    ]);
  });

  test('keeps the route if its only clear lane is occupied by another graph path', () => {
    const busy = { from: 5, to: 6, d: 'M 600,170 L 840,170' };
    const edges = [returned, sameDeparture, sameArrival, busy];
    expect(separateGraphReturnRails(edges, endJoins, boxes)).toEqual(edges);
  });

  test('keeps a same-port END departure and ignores perpendicular crossings', () => {
    const samePortEnd = { from: 0, d: 'M 834,182 L 834,176 L 514,176 L 514,150 L 1142,150' };
    const crossingEnd = { from: 3, d: 'M 500,190 L 540,190 L 540,165 L 1142,165' };
    const edges = [returned, sameDeparture, sameArrival];
    expect(separateGraphReturnRails(edges, [samePortEnd, crossingEnd], boxes)).toEqual(edges);
  });

  test('separates a cross-column opposing rail while keeping the target ports and other incoming lanes', () => {
    const leaving = { from: 2, to: 3, backedge: true, d: 'M 560,62 L 551,62 L 551,246 L 314,246' };
    const incoming = { from: 4, to: 2, backedge: true, d: 'M 634,252 L 634,261 L 551,261 L 551,93 L 634,93 L 634,88' };
    const incomingSide = { from: 1, to: 2, d: 'M 508,288 L 526,288 L 526,62 L 554,62' };
    const incomingTop = { from: 5, to: 2, backedge: true, d: 'M 634,168 L 634,177 L 554,177 L 554,93 L 634,93 L 634,88' };
    const edges = [incoming, incomingSide, incomingTop, leaving];
    const obstacles = [...boxes, { x: 560, y: 40, w: 148, h: 44 }];
    expect(separateGraphReturnRails(edges, [], obstacles)).toEqual([
      incoming, incomingSide, incomingTop,
      { ...leaving, d: 'M 560,62 L 557,62 L 557,246 L 314,246' },
    ]);
  });
});

test('keeps a secondary atomic shoulder distinct from an overlapping business return', () => {
  const business = 'M 634,336 L 634,345 L 548,345 L 548,93 L 634,93 L 634,88';
  const atomic = 'M 580,336 L 580,345 L 568,345 L 568,430 L 575,430';
  const boxes = [{ x: 560, y: 292, w: 148, h: 44 }, { x: 575, y: 412, w: 118, h: 36 }];
  expect(separateInteriorRail(atomic, [business], boxes)).toBe(
    'M 580,336 L 580,353 L 568,353 L 568,430 L 575,430',
  );
  expect(separateInteriorRail(atomic, [], boxes)).toBe(atomic);
});

test('separates opposing purchase return ports while retaining the common planFailureNode approach', () => {
  const nodes = [
    { x: 160, y: 252, w: 148, h: 44 },
    { x: 360, y: 210, w: 148, h: 44 },
    { x: 360, y: 294, w: 148, h: 44, isRouter: true },
    { x: 560, y: 40, w: 148, h: 44, isRouter: true },
    { x: 760, y: 210, w: 148, h: 44 },
  ];
  const edges = [
    { from: 0, to: 1, d: 'M 308,274 L 326,274 L 326,232 L 354,232' },
    { from: 0, to: 2, d: 'M 308,274 L 326,274 L 326,316 L 354,316' },
    { from: 2, to: 1, backedge: true, d: 'M 360,316 L 316,316 L 316,232 L 360,232' },
    { from: 3, to: 0, backedge: true, d: 'M 560,62 L 557,62 L 557,274 L 314,274' },
    { from: 3, to: 2, backedge: true, d: 'M 634,40 L 634,31 L 523,31 L 523,285 L 434,285 L 434,290' },
    { from: 4, to: 3, backedge: true, d: 'M 834,210 L 834,-12 L 634,-12 L 634,36' },
  ];
  const result = separateReversedGraphPorts(edges, nodes, nodes);
  expect(result.slice(0, 2)).toEqual(edges.slice(0, 2));
  expect(result[2]).toMatchObject({ from: 2, to: 1, backedge: true });
  expect(graphPathPoints(result[2].d).slice(1)).toEqual([[316, 308], [316, 232], [360, 232]]);
  expect(result[3].d).toBe('M 560,62 L 557,62 L 557,266 L 314,266');
  expect(graphPathPoints(result[4].d).slice(1)).toEqual([[626, 31], [523, 31], [523, 285], [434, 285], [434, 290]]);
  expect(result[5]).toBe(edges[5]);
});

test('routes END below stacked calls even when the original path fits between them', () => {
  const a = { x: 0, y: 100, w: 120, h: 40 };
  const stack = [60, 132].map(y => ({ x: 160, y, w: 100, h: 50 }));
  const path = terminalRail('M 120,120 L 314,120', a, { x: 320, y: 102, w: 50, h: 36 }, [a, ...stack], 0);
  expect(graphPathPoints(path).some(([, y]) => y > 182)).toBe(true);
});

test('final frame pads satellites and encloses the last return rail without covering END', () => {
  const box = { x: 100, y: 40, w: 410, h: 150 };
  const obstacles = [{ x: 120, y: 70, w: 150, h: 44 }, { x: 315, y: 70, w: 150, h: 44 },
    { owner: 1, x: 315, y: 155, w: 150, h: 44 }];
  const canvas = { obstacles, routedEdges: [], end: { x: 540, joins: [] } };
  const [padded] = fitGraphClusters([box], canvas);
  expect(padded.y + padded.h).toBeGreaterThanOrEqual(219);
  canvas.end.joins.push({ from: 0, d: 'M 270,92 L 280,92 L 280,230 L 522,230 L 522,92 L 534,92' });
  const [result] = fitGraphClusters([box], canvas);
  expect(result.y + result.h).toBeGreaterThan(230);
  expect(result.x + result.w).toBeGreaterThan(522);
  expect(result.x + result.w).toBeLessThan(540);
});
