import { afterEach, describe, expect, test, vi } from 'vitest';
import { snapshotGraphSvg } from '../graphImageExport';

afterEach(() => { document.body.replaceChildren(); document.head.querySelectorAll('[data-export-test]').forEach(x => x.remove()); vi.restoreAllMocks(); });
function fixture() {
  const style = document.createElement('style'); style.dataset.exportTest = 'true';
  style.textContent = '#traceDrawerV2 .g-edge { fill:none;stroke:rgb(213,207,194);stroke-width:1.6;stroke-dasharray:5 4 } #traceDrawerV2 .g-edge.runedge {stroke:rgb(255,0,0);stroke-width:8} #traceDrawerV2 .g-name {font-family:Arial;font-size:12px;font-weight:600;fill:rgb(28,61,110)} #traceDrawerV2 .legend-hide {visibility:hidden}';
  document.head.appendChild(style);
  document.body.innerHTML = '<div id="traceDrawerV2"><div><svg xmlns="http://www.w3.org/2000/svg" id="tvd-gsvg" viewBox="0 -10 300 100" style="width:180px;height:60px"><defs><marker id="arrow"><path d="M0 0L10 5L0 10z" fill="#a8a4b3"/></marker></defs><path class="g-edge runedge" data-edge="0" data-edge-state="UNKNOWN" d="M10 20L80 20L80 60L150 60" marker-end="url(#arrow)"/><g class="pulse"><text class="g-name">产品解读</text></g><g class="legend-hide"><rect width="10" height="10"/></g></svg></div></div>';
  return document.querySelector('svg');
}
describe('standalone graph image paint snapshot', () => {
  test('retains open edge paint, dashed state and text styles without external CSS', () => {
    const svg = fixture(); const clone = snapshotGraphSvg(svg); const edge = clone.querySelector('[data-edge]');
    expect(['none', 'rgba(0, 0, 0, 0)']).toContain(edge.style.fill); expect(edge.style.stroke).toBe('rgb(213, 207, 194)');
    expect(edge.style.strokeWidth).toBe('1.6'); expect(edge.style.strokeDasharray).toBe('5 4');
    expect(edge.getAttribute('d')).toBe(svg.querySelector('[data-edge]').getAttribute('d'));
    expect(edge.dataset.edgeState).toBe('UNKNOWN');
    const text = clone.querySelector('text'); expect(text.textContent).toBe('产品解读');
    expect(text.style.fontSize).toBe('12px'); expect(text.style.fontFamily).toBe('Arial');
  });
  test('removes transient replay in the clone while leaving source DOM and paint untouched', () => {
    const svg = fixture(); const before = svg.outerHTML; const clone = snapshotGraphSvg(svg);
    expect(clone.querySelector('.runedge,.pulse')).toBeNull(); expect(svg.outerHTML).toBe(before);
    expect(document.querySelectorAll('#tvd-gsvg')).toHaveLength(1);
    expect(getComputedStyle(svg.querySelector('[data-edge]')).stroke).toBe('rgb(255, 0, 0)');
    expect(clone.querySelector('.legend-hide').style.visibility).toBe('hidden');
  });
  test('uses full natural dimensions at any screen zoom and keeps the original viewBox', () => {
    const svg = fixture(); const clone = snapshotGraphSvg(svg);
    expect(clone.getAttribute('viewBox')).toBe('0 -10 300 100');
    expect(clone.getAttribute('width')).toBe('300'); expect(clone.style.width).toBe('300px');
    expect(clone.getAttribute('height')).toBe('100'); expect(clone.style.height).toBe('100px');
    expect(svg.style.width).toBe('180px'); expect(clone.style.position).toBe('');
  });
  test('localizes resolved same-SVG marker URLs for a separate blob document', () => {
    const svg = fixture(); svg.querySelector('[data-edge]').style.markerEnd = 'url("https://example.invalid/trace#arrow")';
    const clone = snapshotGraphSvg(svg);
    expect(clone.querySelector('[data-edge]').style.markerEnd).toMatch(/^url\(["']?#arrow["']?\)$/);
    expect(clone.querySelector('#arrow path').getAttribute('fill')).toBe('#a8a4b3');
  });
  test('removes the temporary clone on style failure and rejects a missing viewBox', () => {
    const svg = fixture(); const original = svg.outerHTML;
    vi.spyOn(window, 'getComputedStyle').mockImplementationOnce(() => { throw new Error('controlled failure'); });
    expect(() => snapshotGraphSvg(svg)).toThrow('controlled failure');
    expect(document.querySelectorAll('#tvd-gsvg')).toHaveLength(1); expect(svg.outerHTML).toBe(original);
    svg.removeAttribute('viewBox'); expect(() => snapshotGraphSvg(svg)).toThrow('GRAPH_EXPORT_VIEWBOX_REQUIRED');
  });
});
