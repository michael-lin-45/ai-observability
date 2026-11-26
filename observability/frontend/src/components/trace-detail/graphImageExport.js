// The downloaded SVG is a new image document, without the drawer's stylesheets.
// Freeze only its paint/typography properties; preserve geometry and evidence data.
const PAINT_PROPERTIES = [
  'fill', 'fill-opacity', 'fill-rule', 'stroke', 'stroke-width', 'stroke-opacity',
  'stroke-dasharray', 'stroke-dashoffset', 'stroke-linecap', 'stroke-linejoin',
  'stroke-miterlimit', 'marker-start', 'marker-mid', 'marker-end', 'paint-order',
  'opacity', 'visibility', 'display', 'font-family', 'font-size', 'font-weight',
  'font-style', 'font-variant', 'letter-spacing', 'word-spacing', 'text-anchor',
  'dominant-baseline', 'alignment-baseline', 'text-decoration', 'vector-effect',
];

function localPaintReference(value, ids) {
  return value.replace(/url\((['"]?)(.*?)\1\)/g, (original, quote, target) => {
    const hash = target.lastIndexOf('#');
    if (hash < 0) return original;
    const id = target.slice(hash + 1);
    return ids.has(id) ? `url(#${id})` : original;
  });
}

export function snapshotGraphSvg(svg) {
  const document = svg?.ownerDocument;
  const view = document?.defaultView;
  if (!svg?.parentNode || !view) throw new Error('GRAPH_EXPORT_SOURCE_REQUIRED');
  const box = (svg.getAttribute('viewBox') || '').trim().split(/[\s,]+/).map(Number);
  if (box.length !== 4 || box.some(x => !Number.isFinite(x)) || box[2] <= 0 || box[3] <= 0) {
    throw new Error('GRAPH_EXPORT_VIEWBOX_REQUIRED');
  }
  const clone = svg.cloneNode(true);
  clone.querySelectorAll('.runedge,.pulse').forEach(node => node.classList.remove('runedge', 'pulse'));
  // Keep the same ancestor CSS variables/selectors while resolving the base state.
  // Rendering offscreen avoids mutating the live graph or exporting replay flashes.
  clone.style.position = 'fixed';
  clone.style.left = '-100000px';
  clone.style.top = '0';
  clone.style.pointerEvents = 'none';
  svg.parentNode.appendChild(clone);
  try {
    const ids = new Set([...clone.querySelectorAll('[id]')].map(node => node.id));
    for (const node of [clone, ...clone.querySelectorAll('*')]) {
      const style = view.getComputedStyle(node);
      for (const property of PAINT_PROPERTIES) {
        const value = style.getPropertyValue(property);
        if (value) node.style.setProperty(property, localPaintReference(value, ids));
      }
    }
  } finally {
    clone.remove();
  }
  for (const property of ['position', 'left', 'top', 'pointer-events']) clone.style.removeProperty(property);
  clone.setAttribute('xmlns', 'http://www.w3.org/2000/svg');
  // The on-screen SVG uses zoomed CSS pixels. Rasterize the full natural viewBox.
  clone.setAttribute('width', String(box[2]));
  clone.setAttribute('height', String(box[3]));
  clone.style.width = `${box[2]}px`;
  clone.style.height = `${box[3]}px`;
  return clone;
}
