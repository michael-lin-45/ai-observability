const METRIC_ID = /^[A-Z]{2,8}-\d{3}$/;
const ALIAS = /^COCKPIT\.[A-Z][A-Z0-9_]*$/;
export const WINDOW_SECONDS = 'WINDOW_SECONDS';
export const BUSINESS_COMPLETION = 'COCKPIT.BUSINESS_COMPLETION';

export function collectMetricIds(expression) {
  return evaluate(expression, {}, 0, true).ids;
}

export function evaluateFormula(expression, samples, windowSeconds) {
  return evaluate(expression, samples || {}, windowSeconds ?? 0, false).value;
}

function evaluate(expression, samples, windowSeconds, collectOnly) {
  if (!expression || !String(expression).trim()) {
    throw new Error('empty formula');
  }
  const parser = {
    src: String(expression).trim(),
    i: 0,
    ids: [],
    samples,
    windowSeconds,
    collectOnly,
  };
  const value = parseExpression(parser);
  skipWs(parser);
  if (parser.i !== parser.src.length) {
    throw new Error('unexpected trailing input');
  }
  return { value, ids: [...new Set(parser.ids)] };
}

function parseExpression(p) {
  let left = parseTerm(p);
  while (true) {
    skipWs(p);
    if (peek(p, '+')) {
      p.i += 1;
      left += parseTerm(p);
    } else if (peek(p, '-')) {
      p.i += 1;
      left -= parseTerm(p);
    } else {
      return left;
    }
  }
}

function parseTerm(p) {
  let left = parseUnary(p);
  while (true) {
    skipWs(p);
    if (peek(p, '*')) {
      p.i += 1;
      left *= parseUnary(p);
    } else if (peek(p, '/')) {
      p.i += 1;
      const right = parseUnary(p);
      if (!p.collectOnly && right === 0) throw new Error('division by zero');
      left = p.collectOnly ? left : left / right;
    } else {
      return left;
    }
  }
}

function parseUnary(p) {
  skipWs(p);
  if (peek(p, '-')) {
    p.i += 1;
    return -parseUnary(p);
  }
  return parsePrimary(p);
}

function parsePrimary(p) {
  skipWs(p);
  if (peek(p, '(')) {
    if (!['P50', 'P95', 'P99'].includes(ident)) throw new Error(`unknown function: ${ident}`);
    p.i += 1;
    const inner = parseExpression(p);
    skipWs(p);
    if (!peek(p, ')')) throw new Error('missing )');
    p.i += 1;
    return inner;
  }
  const ch = p.src[p.i] || '';
  if (ch === '.' || (ch >= '0' && ch <= '9')) {
    return parseNumber(p);
  }
  const ident = parseIdent(p);
  skipWs(p);
  if (peek(p, '(')) {
    if (!['P50', 'P95', 'P99'].includes(ident)) throw new Error(`unknown function: ${ident}`);
    p.i += 1;
    const metricId = parseIdent(p);
    skipWs(p);
    if (!peek(p, ')')) throw new Error('missing ) after percentile');
    p.i += 1;
    requireMetric(metricId);
    p.ids.push(metricId);
    if (p.collectOnly) return 0;
    const sample = p.samples[metricId];
    const field = ident === 'P50' ? 'p50' : ident === 'P95' ? 'p95' : ident === 'P99' ? 'p99' : null;
    if (!field) throw new Error(`unknown function: ${ident}`);
    const value = sample?.[field];
    if (value == null || !Number.isFinite(Number(value))) throw new Error(`missing ${ident}`);
    return Number(value);
  }
  if (ident === WINDOW_SECONDS) {
    return p.collectOnly ? 0 : p.windowSeconds;
  }
  requireMetric(ident);
  p.ids.push(ident);
  if (p.collectOnly) return 0;
  const value = p.samples[ident]?.value;
  if (value == null || !Number.isFinite(Number(value))) throw new Error(`missing sample: ${ident}`);
  return Number(value);
}

function requireMetric(ident) {
  if (ident === WINDOW_SECONDS) return;
  if (!METRIC_ID.test(ident) && !ALIAS.test(ident)) {
    throw new Error(`unknown identifier: ${ident}`);
  }
}

function parseIdent(p) {
  skipWs(p);
  const start = p.i;
  while (p.i < p.src.length) {
    const c = p.src[p.i];
    if (/[A-Za-z0-9_.-]/.test(c)) p.i += 1;
    else break;
  }
  if (start === p.i) throw new Error('expected identifier');
  return p.src.slice(start, p.i).toUpperCase();
}

function parseNumber(p) {
  const start = p.i;
  while (p.i < p.src.length && /[0-9.]/.test(p.src[p.i])) p.i += 1;
  const n = Number(p.src.slice(start, p.i));
  if (!Number.isFinite(n)) throw new Error('bad number');
  return n;
}

function skipWs(p) {
  while (p.i < p.src.length && /\s/.test(p.src[p.i])) p.i += 1;
}

function peek(p, c) {
  return p.src[p.i] === c;
}

export function lastSample(result) {
  const points = Array.isArray(result?.points) ? result.points : [];
  for (let i = points.length - 1; i >= 0; i -= 1) {
    const point = points[i];
    const value = [point.value, point.p95, point.p50].find((v) => v != null && Number.isFinite(Number(v)));
    if (value == null && !(point.p50 || point.p95 || point.p99)) continue;
    return {
      value: value != null ? Number(value) : Number(point.p95),
      p50: point.p50 != null ? Number(point.p50) : null,
      p95: point.p95 != null ? Number(point.p95) : (value != null ? Number(value) : null),
      p99: point.p99 != null ? Number(point.p99) : null,
    };
  }
  return null;
}

export function windowSecondsForRange(rangeKey) {
  return {
    '30m': 1800,
    '1h': 3600,
    '6h': 21600,
    '12h': 43200,
    '24h': 86400,
    '7d': 604800,
    '30d': 2592000,
    '90d': 7776000,
  }[rangeKey] || 21600;
}
