// Read-only compatibility projection. Never evaluate source text or mutate attributes.
const MAX_CHARS = 32768;
const MAX_DEPTH = 24;
const MAX_NODES = 4096;
const UNSAFE_KEYS = new Set(['__proto__', 'constructor', 'prototype']);

// Match the ingest PII boundary, after decoding literal escapes, regardless of Demo display mode.
function maskDecoded(value) {
  return value.replace(/(?<![A-Za-z0-9_])(?:sk|ak)-[A-Za-z0-9_-]{8,}/gi, '[REDACTED_KEY]')
    .replace(/(?<![0-9Xx])(\d{3})\d{11}(\d{3}[\dXx])(?![0-9Xx])/g, '$1***********$2')
    .replace(/(?<!\d)(1[3-9]\d)\d{4}(\d{4})(?!\d)/g, '$1****$2')
    .replace(/(?<!\d)([3-6]\d{3})\d{7,10}(\d{4})(?!\d)/g, '$1 **** **** $2');
}

/** Small literal grammar, not an interpreter. JSON mode also rejects duplicate keys. */
class LiteralReader {
  constructor(text, python) { this.text = text; this.python = python; this.pos = 0; this.nodes = 0; }
  fail() { throw new Error('UNSUPPORTED_MESSAGE_LITERAL'); }
  space() { while (/[ \t\r\n]/.test(this.text[this.pos] || '\0')) this.pos += 1; }
  read() {
    const value = this.value(0);
    this.space();
    if (this.pos !== this.text.length || !value || typeof value !== 'object') this.fail();
    return value;
  }
  value(depth) {
    if (depth > MAX_DEPTH || ++this.nodes > MAX_NODES) this.fail();
    this.space();
    const ch = this.text[this.pos];
    if (ch === '"' || (this.python && ch === "'")) return this.string();
    if (ch === '[' || ch === '{' || (this.python && ch === '(')) return this.container(depth, ch);
    const start = this.pos;
    while (this.pos < this.text.length && !/[ \t\r\n,\]}):]/.test(this.text[this.pos])) this.pos += 1;
    const token = this.text.slice(start, this.pos);
    const literals = this.python ? { True: true, False: false, None: null } : { true: true, false: false, null: null };
    if (Object.hasOwn(literals, token)) return literals[token];
    if (!/^-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?$/.test(token)) this.fail();
    const number = Number(token);
    if (!Number.isFinite(number) || (Number.isInteger(number) && !Number.isSafeInteger(number))) this.fail();
    return number;
  }
  container(depth, open) {
    const object = open === '{';
    const close = object ? '}' : open === '(' ? ')' : ']';
    const result = object ? Object.create(null) : [];
    const keys = new Set();
    this.pos += 1; this.space();
    if (this.text[this.pos] === close) { this.pos += 1; return result; }
    while (this.pos < this.text.length) {
      if (object) {
        this.space();
        if (this.text[this.pos] !== '"' && !(this.python && this.text[this.pos] === "'")) this.fail();
        const key = this.string();
        if (keys.has(key) || UNSAFE_KEYS.has(key)) this.fail();
        keys.add(key); this.space();
        if (this.text[this.pos++] !== ':') this.fail();
        result[key] = this.value(depth + 1);
      } else result.push(this.value(depth + 1));
      this.space();
      if (this.text[this.pos] === close) { this.pos += 1; return result; }
      if (this.text[this.pos++] !== ',') this.fail();
      this.space();
      if (this.text[this.pos] === close) {
        if (!this.python) this.fail();
        this.pos += 1; return result;
      }
    }
    return this.fail();
  }
  string() {
    const quote = this.text[this.pos++];
    let out = '';
    while (this.pos < this.text.length) {
      const ch = this.text[this.pos++];
      if (ch === quote) return maskDecoded(out);
      if (ch.charCodeAt(0) < 32) this.fail();
      if (ch !== '\\') { out += ch; continue; }
      const escaped = this.text[this.pos++];
      const escapes = { '"': '"', '\\': '\\', '/': '/', b: '\b', f: '\f', n: '\n', r: '\r', t: '\t' };
      if (this.python) Object.assign(escapes, { "'": "'", a: '\x07', v: '\v' });
      if (Object.hasOwn(escapes, escaped)) { out += escapes[escaped]; continue; }
      const size = escaped === 'u' ? 4 : this.python && escaped === 'U' ? 8 : this.python && escaped === 'x' ? 2 : 0;
      if (!size) this.fail();
      const hex = this.text.slice(this.pos, this.pos + size);
      if (hex.length !== size || !/^[0-9a-f]+$/i.test(hex)) this.fail();
      const code = parseInt(hex, 16);
      if (code > 0x10ffff) this.fail();
      out += String.fromCodePoint(code); this.pos += size;
    }
    return this.fail();
  }
}

export function projectJiuwenMessage(raw, attributes, output = false) {
  const python = attributes['obs.identity.mapping_profile'] === 'openjiuwen-v1'
    && attributes['obs.identity.producer_flavor'] === 'oj-python-highcode'
    && attributes['obs.identity.service_language'] === 'python';
  const java = attributes['obs.identity.mapping_profile'] === 'openjiuwen-v1'
    && attributes['obs.identity.producer_flavor'] === 'oj-java-develop'
    && attributes['obs.identity.service_language'] === 'java';
  if (!python && !java) return { text: raw, valueStatus: 'UNDECLARED', valueFormat: null };
  if (raw.length <= MAX_CHARS) {
    for (const repr of python ? [false, true] : [false]) {
      try {
        let value = new LiteralReader(raw, repr).read();
        if (python && output && !Array.isArray(value) && Object.hasOwn(value, 'outputs')) {
          value = value.outputs;
          if (!value || typeof value !== 'object') continue;
        }
        return { text: JSON.stringify(value), valueStatus: 'PARSED', valueFormat: repr ? 'PYTHON_REPR' : 'JSON' };
      } catch { /* Explicit fallback below. Never include source text in errors. */ }
    }
  }
  return { text: raw, valueStatus: 'VALUE_FORMAT_FALLBACK', valueFormat: null };
}
