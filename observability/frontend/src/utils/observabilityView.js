import { phrase } from '../i18n/phrases';
import { systemSpanTitle } from '../i18n/spanPresentation';
const EXECUTION_STATUS = {
  OK: { label: '正常', tone: 'success', color: '#237804', background: '#f6ffed', border: '#b7eb8f' },
  COMPLETED: { label: '已完成', tone: 'success', color: '#237804', background: '#f6ffed', border: '#b7eb8f' },
  SUCCESS: { label: '执行成功', tone: 'success', color: '#237804', background: '#f6ffed', border: '#b7eb8f' },
  ACTIVE: { label: '进行中', tone: 'active', color: '#0958d9', background: '#e6f4ff', border: '#91caff' },
  RUNNING: { label: '执行中', tone: 'active', color: '#0958d9', background: '#e6f4ff', border: '#91caff' },
  WAITING_USER: { label: '等待用户补充', tone: 'waiting', color: '#ad6800', background: '#fffbe6', border: '#ffe58f' },
  INTERRUPTED: { label: '业务中断', tone: 'waiting', color: '#ad6800', background: '#fffbe6', border: '#ffe58f' },
  REROUTE: { label: '重新路由', tone: 'waiting', color: '#ad6800', background: '#fffbe6', border: '#ffe58f' },
  CANCELLED: { label: '已取消', tone: 'neutral', color: '#595959', background: '#fafafa', border: '#d9d9d9' },
  ERROR: { label: '异常', tone: 'error', color: '#cf1322', background: '#fff2f0', border: '#ffccc7' },
  ERR: { label: '异常', tone: 'error', color: '#cf1322', background: '#fff2f0', border: '#ffccc7' },
  FAILED: { label: '已失败', tone: 'error', color: '#cf1322', background: '#fff2f0', border: '#ffccc7' },
  SLOW: { label: '偏慢', tone: 'warning', color: '#ad6800', background: '#fffbe6', border: '#ffe58f' },
};

const SOURCE_STATUS = {
  FRESH: { label: '实时', tone: 'fresh', color: '#237804', background: '#f6ffed', border: '#b7eb8f', numeric: true },
  STALE: { label: '缓存数据', tone: 'stale', color: '#ad6800', background: '#fffbe6', border: '#ffe58f', numeric: true },
  WAITING_SOURCE: { label: '等待外部数据源', tone: 'waiting', color: '#0958d9', background: '#e6f4ff', border: '#91caff', numeric: false },
  WAITING_EXTERNAL: { label: '需外部系统', tone: 'waiting', color: '#ad6800', background: '#fff7e6', border: '#ffd591', numeric: false },
  WAITING_EVALUATION: { label: '待评测', tone: 'waiting', color: '#ad6800', background: '#fff7e6', border: '#ffd591', numeric: false },
  NOT_IMPLEMENTED: { label: '待实现', tone: 'pending', color: '#531dab', background: '#f9f0ff', border: '#d3adf7', numeric: false },
  DEMO_FIXTURE: { label: '演示数据', tone: 'fixture', color: '#874d00', background: '#fff7e6', border: '#ffd591', numeric: false },
  UNAVAILABLE: { label: '数据不可用', tone: 'error', color: '#cf1322', background: '#fff2f0', border: '#ffccc7', numeric: false },
  // ★「还没拿到数」≠「确实没有数」（0915）：加载中必须有自己的文案与配色。
  //   此前没有 LOADING 条目，未加载会被兜底成 UNAVAILABLE（「数据不可用」），
  //   与 NO_DATA 一起造成「系统没数据」的误判。
  LOADING: { label: '加载中', tone: 'loading', color: '#0958d9', background: '#f0f5ff', border: '#adc6ff', numeric: false },
  // 暂无数据：服务端明确没有这个指标 / 从未上报（可用性口径）
  NO_DATA: { label: '暂无数据', tone: 'empty', color: '#8c8c8c', background: '#fafafa', border: '#d9d9d9', numeric: false },
  // 区间无数据：指标本身存在、链路也通，只是所选时间窗内没有数据点（查询口径）
  EMPTY: { label: '区间无数据', tone: 'empty-window', color: '#595959', background: '#fafafa', border: '#bfbfbf', borderStyle: 'dashed', numeric: false },
};

export function normalizeStatus(status) {
  return String(status || 'UNKNOWN').trim().toUpperCase();
}

export function getExecutionStatusMeta(status) {
  const normalized = normalizeStatus(status);
  const meta = EXECUTION_STATUS[normalized] || {
    label: status || phrase('未知'),
    tone: 'neutral',
    color: '#595959',
    background: '#fafafa',
    border: '#d9d9d9',
  };
  return { status: normalized, ...meta, label: phrase(meta.label) };
}

export function getSourceStatusMeta(status) {
  const normalized = normalizeStatus(status);
  const meta = SOURCE_STATUS[normalized] || SOURCE_STATUS.UNAVAILABLE;
  return { status: normalized, ...meta, label: phrase(meta.label) };
}

export function maskSensitiveText(value) {
  if (value == null) return '';
  let text = String(value);

  text = text.replace(/\b(?:sk|ak)-[A-Za-z0-9_-]{8,}\b/gi, '[REDACTED_KEY]');
  text = text.replace(/([A-Z0-9._%+-]{1,2})[A-Z0-9._%+-]*(@[A-Z0-9.-]+\.[A-Z]{2,})/gi, '$1***$2');
  text = text.replace(/\b(1[3-9]\d)\d{4}(\d{4})\b/g, '$1****$2');
  text = text.replace(/\b(\d{6})\d{8}(\d{3}[0-9Xx])\b/g, '$1********$2');
  text = text.replace(/\b(\d{4})(\d{4,11})(\d{4})\b/g, (_, head, middle, tail) => (
    `${head}${'*'.repeat(middle.length)}${tail}`
  ));

  return text;
}

/**
 * 统一 Span 语义类型体系（v1.2 §3.1）。
 * DEMO 与前端共用同一套徽章文案/色板；与后端 normalizeSpanKind 的 11 值对齐。
 */
export const SPAN_KIND_META = {
  GRAPH_RUN: { label: 'Graph Run', color: '#1677ff', background: '#f0f7ff' },
  GRAPH_NODE: { label: '执行节点', color: '#722ed1', background: '#faf5ff' },
  AGENT: { label: 'Agent', color: '#2f54eb', background: '#f0f5ff' },
  GEN_AI: { label: 'LLM 调用', color: '#13a8a8', background: '#f0fffe' },
  EMBEDDING: { label: '向量模型', color: '#08979c', background: '#e6fffb' },
  RERANK: { label: '精排模型', color: '#531dab', background: '#f9f0ff' },
  RECOMMENDATION: { label: '推荐模型', color: '#ad6800', background: '#fffbe6' },
  TOOL: { label: '工具调用', color: '#d46b08', background: '#fff7e6' },
  RAG: { label: 'RAG 检索', color: '#c41d7f', background: '#fff0f6' },
  MCP: { label: 'MCP 工具', color: '#0e7490', background: '#ecfeff' },
  SKILL: { label: 'SKILL 执行', color: '#9254de', background: '#f9f0ff' },
  HTTP: { label: 'HTTP 调用', color: '#389e0d', background: '#f6ffed' },
  DB: { label: '数据库', color: '#595959', background: '#fafafa' },
  OTHER: { label: '类型未识别', color: '#8c8c8c', background: '#fafafa' },
};

export function getSpanKindMeta(kind) {
  const normalized = normalizeStatus(kind);
  const meta = SPAN_KIND_META[normalized] || SPAN_KIND_META.OTHER;
  return { ...meta, label: phrase(meta.label) };
}

export function getSpanPresentation(span = {}) {
  const kind = normalizeStatus(span.spanKind);
  const operation = span.operationName || span.agentName || 'unnamed span';
  const attributes = span.attributes || {};

  // 标题按类型取最有业务含义的标识
  let title = operation;
  if (kind === 'GRAPH_RUN') {
    title = span.graphId || operation.replace(/^agent\.graph\.run\s*/i, '') || operation;
  } else if (kind === 'GRAPH_NODE') {
    title = span.nodeId || operation.replace(/^agent\.graph\.node\s*/i, '') || operation;
  } else if (kind === 'GEN_AI' || kind === 'SPRING_AI_CALL') {
    title = attributes['gen_ai.request.model'] || attributes['gen_ai.response.model'] || operation;
  } else if (kind === 'EMBEDDING' || kind === 'RERANK' || kind === 'RECOMMENDATION') {
    title = attributes['ai.aux.model'] || attributes['ai.aux.operation'] || operation;
  } else if (kind === 'TOOL') {
    title = attributes['gen_ai.tool.name'] || attributes['tool.name'] || operation;
  } else if (kind === 'MCP') {
    title = attributes['mcp.tool.name'] || operation;
  } else if (kind === 'SKILL') {
    title = attributes['skill.name'] || operation;
  }

  // 兼容历史数据：spanKind 缺失时按 operationName 粗判，避免语义徽章退化为 OTHER
  let effectiveKind = kind;
  if (kind === 'UNKNOWN' || kind === 'OTHER') {
    if (/^agent\.graph\.run/i.test(operation)) effectiveKind = 'GRAPH_RUN';
    else if (/^agent\.graph\.node/i.test(operation)) effectiveKind = 'GRAPH_NODE';
    else if (/^(?:llm:|L[012][^:]*:)/.test(operation)) effectiveKind = 'GEN_AI';
    else if (/tool/i.test(operation)) effectiveKind = 'TOOL';
    else if (/^rag[:/]/i.test(operation)) effectiveKind = 'RAG';
  }
  const effectiveMeta = getSpanKindMeta(effectiveKind);
  const displayName = attributes['display.name'];
  if (typeof displayName === 'string' && displayName.trim()) {
    title = displayName.trim();
  }

  return {
    kind: effectiveKind === 'UNKNOWN' ? 'OTHER' : effectiveKind,
    label: effectiveMeta.label,
    title: systemSpanTitle(span, title),
    accent: effectiveMeta.color,
    background: effectiveMeta.background,
  };
}

const SAFE_ATTRIBUTE_KEYS = new Set([
  'gen_ai.operation.name',
  'gen_ai.provider.name',
  'gen_ai.request.model',
  'gen_ai.response.model',
  'http.request.method',
  'http.response.status_code',
  'server.address',
  'db.system',
  'rpc.service',
  'tool.name',
  'mcp.tool.name',
  'skill.name',
  'rag.doc.count',
  'graph.node.outcome',
  'ai.aux.kind',
  'ai.aux.operation',
  'ai.aux.model',
  'ai.aux.version',
  'ai.aux.outcome',
  'ai.aux.attempt_count',
  'ai.aux.item_count',
  'ai.aux.candidate_count',
  'ai.aux.result_count',
  'ai.aux.usage_state',
  'ai.aux.input_tokens',
  'ai.aux.output_tokens',
  'ai.aux.total_tokens',
  'ai.aux.unit',
  'display.name',
  'display.locale',
]);

export function safeAttributeEntries(attributes = {}) {
  return Object.entries(attributes)
    .filter(([key]) => SAFE_ATTRIBUTE_KEYS.has(key))
    .map(([key, value]) => [key, maskSensitiveText(value)]);
}
