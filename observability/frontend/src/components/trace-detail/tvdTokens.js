/**
 * tvdTokens.js — TVD（TraceDetailV4）设计令牌单一来源
 *
 * KIND 13 类字典与 SVG 图标集逐键照抄 DEMO 方案B（可观测DEMO-v25.9-WorkBuddy-0829-方案B金融风.html
 * L2124-2175），徽章文案全站单一来源（规格 §2.4 / §9.2），禁止第二套译名。
 * 色彩/圆角/阴影 token 见 drawer.css `--tvd-*` 段（与 DEMO :root 同步）。
 */

/* ── KIND 字典：label 中文徽章 / en 英文短名 / c 主色 / rgb 浅底 / bar 时间条色 / ink 文字色 ── */
export const TVD_KIND = {
  graph: { label: '图运行', en: 'GRAPH_RUN', c: '#1c3d6e', rgb: '28,61,110', bar: '#4a6f9e', ink: '#16305a' },
  node: { label: '图节点', en: 'NODE', c: '#722ed1', rgb: '114,46,209', bar: '#8672b5', ink: '#5b25a7' },
  llm: { label: 'LLM 调用', en: 'GEN_AI', c: '#13a8a8', rgb: '19,168,168', bar: '#4d9d9b', ink: '#0f8686' },
  embedding: { label: '向量化', en: 'GEN_AI·EMBED', c: '#13a8a8', rgb: '19,168,168', bar: '#4d9d9b', ink: '#0f8686' },
  rerank: { label: '精排模型', en: 'RERANK', c: '#531dab', rgb: '83,29,171', bar: '#8d74c2', ink: '#391085' },
  recommendation: { label: '推荐模型', en: 'RECOMMENDATION', c: '#ad6800', rgb: '173,104,0', bar: '#c19a45', ink: '#874d00' },
  knowledge: { label: '知识检索流程', en: 'Knowledge workflow', c: '#93336b', rgb: '147,51,107', bar: '#a55986', ink: '#81245c' },
  retrieval: { label: 'RAG 检索', en: 'RAG', c: '#c41d7f', rgb: '196,29,127', bar: '#b56e92', ink: '#9d1766' },
  mcp: { label: 'MCP 工具', en: 'MCP', c: '#0e7490', rgb: '14,116,144', bar: '#47808f', ink: '#0b5d73' },
  tool: { label: '工具调用', en: 'TOOL', c: '#d46b08', rgb: '212,107,8', bar: '#c08548', ink: '#aa5606' },
  skill: { label: 'SKILL 执行', en: 'SKILL', c: '#9254de', rgb: '146,84,222', bar: '#8d74c2', ink: '#7543b2' },
  guardrail: { label: '安全校验', en: 'GUARDRAIL', c: '#d46b08', rgb: '212,107,8', bar: '#c19a45', ink: '#aa5606' },
  agent: { label: 'Agent', en: 'AGENT', c: '#2f54eb', rgb: '47,84,235', bar: '#5f7bb5', ink: '#2643bc' },
  http: { label: 'HTTP', en: 'HTTP', c: '#389e0d', rgb: '56,158,13', bar: '#729c50', ink: '#2d7e0a' },
  db: { label: 'DB', en: 'DB', c: '#595959', rgb: '89,89,89', bar: '#75808c', ink: '#474747' },
  gateway: { label: '网关', en: 'GATEWAY', c: '#64748b', rgb: '100,116,139', bar: '#8494aa', ink: '#475569' },
  other: { label: '类型未识别', en: 'OTHER', c: '#8c8c8c', rgb: '140,140,140', bar: '#9a9fab', ink: '#707070' },
};

const DIFY_TECHNICAL_KINDS = {
  cache: { ...TVD_KIND.db, label: '缓存', en: 'CACHE' },
  queue: { ...TVD_KIND.agent, label: '消息队列', en: 'MESSAGE_QUEUE' },
  request: { ...TVD_KIND.http, label: '服务请求', en: 'SERVICE_REQUEST' },
  internal: { ...TVD_KIND.other, label: '内部调用', en: 'INTERNAL' },
};

export function tvdKindMeta(type) {
  return TVD_KIND[type] || DIFY_TECHNICAL_KINDS[type] || TVD_KIND.other;
}

export function tvdKindKeys(difyWorkflow) {
  const base = Object.keys(TVD_KIND);
  return difyWorkflow ? [...base, ...Object.keys(DIFY_TECHNICAL_KINDS)] : base;
}

/* 对象筛选菜单分组（demo renderObjectMenu 分组标题同源） */
export const TVD_KIND_GROUPS = [
  { title: '编排', kinds: ['graph', 'node', 'knowledge'] },
  { title: 'AI 调用', kinds: ['llm', 'embedding', 'rerank', 'recommendation', 'retrieval', 'skill'] },
  { title: '外部与系统', kinds: ['mcp', 'tool', 'guardrail', 'agent', 'http', 'db', 'gateway', ...Object.keys(DIFY_TECHNICAL_KINDS), 'other'] },
];

/* ── V25.9 SVG 图标集：16 viewBox · currentColor 描边（规格 §2.3 十枚） ── */
export function ic(name) {
  const paths = {
    chevron: '<path d="M6 3.5 10.5 8 6 12.5"/>',
    check: '<path d="M3 8.5l3.2 3.2L13 5"/>',
    x: '<path d="M4 4l8 8M12 4l-8 8"/>',
    clock: '<circle cx="8" cy="8" r="5.6"/><path d="M8 5v3.2l2.2 1.4"/>',
    zap: '<path d="M8.8 1.8 3.6 9h3.4l-.8 5.2L11.4 7H8z"/>',
    db: '<ellipse cx="8" cy="4" rx="5.2" ry="2.2"/><path d="M2.8 4v8c0 1.2 2.3 2.2 5.2 2.2s5.2-1 5.2-2.2V4"/><path d="M2.8 8c0 1.2 2.3 2.2 5.2 2.2s5.2-1 5.2-2.2"/>',
    alert: '<path d="M8 2.2 14.6 13.8H1.4z"/><path d="M8 6.4v3"/><path d="M8 11.5v.01"/>',
    eye: '<path d="M1.6 8s2.4-4.4 6.4-4.4S14.4 8 14.4 8 12 12.4 8 12.4 1.6 8 1.6 8z"/><circle cx="8" cy="8" r="2"/>',
    arrowUR: '<path d="M4.5 11.5 11.5 4.5"/><path d="M6 4.5h5.5V10"/>',
    arrowR: '<path d="M2.5 8h11"/><path d="M9.5 4 13.5 8l-4 4"/>',
    plus: '<path d="M8 3.2v9.6M3.2 8h9.6"/>',
    minus: '<path d="M3.2 8h9.6"/>',
  };
  return {
    __html: `<svg class="tvd-ic" viewBox="0 0 16 16" aria-hidden="true">${paths[name] || ''}</svg>`,
  };
}

/* ── 格式化（规格 §9.3：金额 4 位小数、tokens 千分位、时长 s/ms） ── */
export function fmtD(v) {
  const n = Number(v);
  if (!Number.isFinite(n)) return '—';
  return n >= 1000 ? `${(n / 1000).toFixed(2)}s` : `${Math.round(n)}ms`;
}

/** 节点执行耗时：在非零 Trace 中，真实执行但毫秒取整为 0 的亚毫秒节点显示 `< 1ms`。 */
export function fmtSpanDuration(v, { subMs = false } = {}) {
  const n = Number(v);
  if (!Number.isFinite(n)) return '—';
  if (subMs && n === 0) return '< 1ms';
  return fmtD(n);
}

export function fmtTok(n) {
  const v = Number(n);
  if (!Number.isFinite(v) || v <= 0) return '';
  return v >= 1000 ? `${(v / 1000).toFixed(1)}k` : `${v}`;
}

export function fmtInt(n) {
  const v = Number(n);
  if (!Number.isFinite(v)) return '—';
  return v.toLocaleString('en-US');
}

export function money(v) {
  const n = Number(v);
  if (!Number.isFinite(n)) return '—';
  return `$${n.toFixed(4)}`;
}

export function pct(part, total) {
  const t = Number(total);
  if (!t || !Number.isFinite(t)) return '0%';
  return `${((Number(part) / t) * 100).toFixed(0)}%`;
}
