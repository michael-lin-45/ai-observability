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
  NOT_IMPLEMENTED: { label: '待实现', tone: 'pending', color: '#531dab', background: '#f9f0ff', border: '#d3adf7', numeric: false },
  DEMO_FIXTURE: { label: '演示数据', tone: 'fixture', color: '#874d00', background: '#fff7e6', border: '#ffd591', numeric: false },
  UNAVAILABLE: { label: '数据不可用', tone: 'error', color: '#cf1322', background: '#fff2f0', border: '#ffccc7', numeric: false },
};

export function normalizeStatus(status) {
  return String(status || 'UNKNOWN').trim().toUpperCase();
}

export function getExecutionStatusMeta(status) {
  const normalized = normalizeStatus(status);
  return {
    status: normalized,
    ...(EXECUTION_STATUS[normalized] || {
      label: status || '未知',
      tone: 'neutral',
      color: '#595959',
      background: '#fafafa',
      border: '#d9d9d9',
    }),
  };
}

export function getSourceStatusMeta(status) {
  const normalized = normalizeStatus(status);
  return {
    status: normalized,
    ...(SOURCE_STATUS[normalized] || SOURCE_STATUS.UNAVAILABLE),
  };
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

export function getSpanPresentation(span = {}) {
  const kind = normalizeStatus(span.spanKind);
  const operation = span.operationName || span.agentName || 'unnamed span';
  const attributes = span.attributes || {};

  if (kind === 'GRAPH_RUN') {
    return {
      kind,
      label: 'Graph Run',
      title: span.graphId || operation.replace(/^agent\.graph\.run\s*/i, '') || operation,
      accent: '#1677ff',
      background: '#f0f7ff',
    };
  }
  if (kind === 'GRAPH_NODE' || kind === 'BUSINESS_NODE') {
    return {
      kind: 'GRAPH_NODE',
      label: '执行节点',
      title: span.nodeId || operation.replace(/^agent\.graph\.node\s*/i, '') || operation,
      accent: '#722ed1',
      background: '#faf5ff',
    };
  }
  if (kind === 'SPRING_AI_CALL') {
    return {
      kind,
      label: 'Spring AI 原子调用',
      title: attributes['gen_ai.request.model'] || attributes['gen_ai.response.model'] || operation,
      accent: '#13a8a8',
      background: '#f0ffff',
    };
  }
  if (kind === 'GEN_AI' || /(?:chat|llm|model)/i.test(operation)) {
    return {
      kind: kind === 'UNKNOWN' ? 'GEN_AI' : kind,
      label: 'LLM 调用',
      title: attributes['gen_ai.request.model'] || attributes['gen_ai.response.model'] || operation,
      accent: '#13a8a8',
      background: '#f0ffff',
    };
  }
  if (kind === 'TOOL' || /tool/i.test(operation)) {
    return { kind: 'TOOL', label: '工具调用', title: attributes['tool.name'] || operation, accent: '#d46b08', background: '#fff7e6' };
  }
  if (kind === 'HTTP') {
    return { kind, label: 'HTTP 调用', title: operation, accent: '#389e0d', background: '#f6ffed' };
  }
  return { kind, label: '原子 Span', title: operation, accent: '#8c8c8c', background: '#fafafa' };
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
]);

export function safeAttributeEntries(attributes = {}) {
  return Object.entries(attributes)
    .filter(([key]) => SAFE_ATTRIBUTE_KEYS.has(key))
    .map(([key, value]) => [key, maskSensitiveText(value)]);
}
