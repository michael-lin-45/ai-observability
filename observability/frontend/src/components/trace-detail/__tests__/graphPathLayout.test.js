import { describe, expect, test } from 'vitest';
import { graphPathPoints, routeAroundGraphBoxes, separateEndRail } from '../graphPathLayout';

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
    expect(separateEndRail(end, [unrelated], [])).toBe(
      'M 508,204 L 525,204 L 525,176 L 1139,176 L 1139,253 L 1142,253',
    );
  });

  test('preserves the rail when it is shared by another END join', () => {
    const peer = 'M 510,190 L 517,190 L 517,176 L 1139,176 L 1139,253 L 1142,253';
    expect(separateEndRail(end, [unrelated], [], [peer])).toBe(end);
  });

  test('keeps the original path for a transverse crossing or endpoint touch', () => {
    expect(separateEndRail(end, ['M 500,190 L 521,190', 'M 517,120 L 517,176'], [])).toBe(end);
  });
});
