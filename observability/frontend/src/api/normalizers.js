const EMPTY_ARRAY = Object.freeze([]);

function firstDefined(...values) {
  return values.find((value) => value !== undefined && value !== null);
}

function toFiniteNumber(value, fallback = 0) {
  if (value === '' || value === null || value === undefined) return fallback;
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : fallback;
}

function toUpperStatus(value, fallback = 'UNAVAILABLE') {
  if (typeof value !== 'string' || value.trim() === '') return fallback;
  return value.trim().toUpperCase();
}

function normalizeArray(value) {
  return Array.isArray(value) ? value : EMPTY_ARRAY;
}

// Explicit canonical null must not fall back to a legacy zero alias.
function firstPresent(source, keys) {
  for (const key of keys) {
    if (Object.prototype.hasOwnProperty.call(source, key) && source[key] !== undefined) return source[key];
  }
  return null;
}

function hasPresent(source, keys) {
  return keys.some((key) => Object.prototype.hasOwnProperty.call(source, key) && source[key] !== undefined);
}

/**
 * All list endpoints expose one stable, zero-based page contract to the UI.
 * It accepts Spring Page-like maps, legacy arrays, and common records/items aliases.
 */
export function normalizePageEnvelope(payload, itemNormalizer = (item) => item) {
  const source = Array.isArray(payload) ? {} : (payload || {});
  const rawContent = Array.isArray(payload)
    ? payload
    : firstDefined(source.content, source.records, source.items, source.list, EMPTY_ARRAY);
  const content = normalizeArray(rawContent).map(itemNormalizer);
  const size = Math.max(0, toFiniteNumber(firstDefined(source.size, source.pageSize, source.limit), content.length));
  const totalElements = Math.max(0, toFiniteNumber(firstDefined(source.totalElements, source.total), content.length));
  const totalPages = Math.max(
    0,
    toFiniteNumber(source.totalPages, size > 0 ? Math.ceil(totalElements / size) : 0),
  );
  const number = Math.max(0, toFiniteNumber(firstDefined(source.number, source.page, source.pageNumber), 0));

  return {
    ...source,
    content,
    totalElements,
    totalPages,
    number,
    size,
  };
}

export function normalizeSessionTurn(turn = {}, index = 0) {
  const turnNumber = Math.max(
    1,
    toFiniteNumber(firstDefined(turn.turnNumber, turn.turnIndex, turn.sequence, turn.sequenceNo), index + 1),
  );
  const durationMs = optionalMeasure(firstPresent(turn, ['durationMs', 'duration_ms', 'duration']));
  const userMessage = firstDefined(turn.userMessage, turn.userQuery, turn.query, turn.inputProjection, '');
  const aiMessage = firstDefined(turn.aiMessage, turn.aiResponse, turn.answer, turn.outputProjection, '');
  const tokens = optionalMeasure(firstPresent(turn, ['tokens', 'totalTokens', 'tokenInput']));

  return {
    ...turn,
    turnNumber,
    turnIndex: turnNumber,
    traceId: firstDefined(turn.traceId, turn.trace_id, null),
    graphRunId: firstDefined(turn.graphRunId, turn.graph_run_id, null),
    userMessage: userMessage == null ? '' : String(userMessage),
    aiMessage: aiMessage == null ? '' : String(aiMessage),
    status: toUpperStatus(firstDefined(turn.status, turn.outcome, turn.businessOutcome), 'UNKNOWN'),
    durationMs,
    duration: durationMs == null ? '缺数' : `${durationMs}ms`,
    tokens,
    payloadAvailable: turn.payloadAvailable === true,
  };
}

export function normalizeSessionDetail(payload) {
  if (!payload) return null;
  const rawTurns = Array.isArray(payload.turns) && payload.turns.length > 0
    ? payload.turns
    : normalizeArray(payload.timeline);
  const turns = rawTurns.map(normalizeSessionTurn);
  const durationKeys = ['totalDurationMs', 'durationMs', 'duration'];
  const tokenKeys = ['tokens', 'totalTokens', 'totalTokenInput'];
  const totalDurationMs = optionalMeasure(firstPresent(payload, durationKeys));
  const totalTokens = optionalMeasure(hasPresent(payload, tokenKeys)
    ? firstPresent(payload, tokenKeys) : payload.summary?.totalTokens);
  const durationText = totalDurationMs == null ? '缺数' : (payload.durationText || formatDuration(totalDurationMs));

  return {
    ...payload,
    turns,
    totalDurationMs,
    duration: totalDurationMs,
    durationText,
    tokens: totalTokens,
    summary: {
      ...(payload.summary || {}),
      intentFlow: payload.summary?.intentFlow || payload.intentFlow || payload.agentChain || '-',
      domainSwitches: toFiniteNumber(
        firstDefined(payload.summary?.domainSwitches, payload.domainSwitches),
        0,
      ),
      totalDuration: hasPresent(payload, durationKeys) ? durationText
        : (payload.summary?.totalDuration || durationText),
      totalTokens,
    },
  };
}

export function normalizeSpanNode(span = {}) {
  const attributes = span.attributes && typeof span.attributes === 'object' ? span.attributes : {};
  // Preserve the collected sample, including clock-skew negatives. Only drawing
  // geometry may clamp it; normalizing transport data must not repair evidence.
  const durationMs = toFiniteNumber(firstDefined(span.durationMs, span.duration_ms, span.duration), 0);
  const spanKind = toUpperStatus(firstDefined(
    span.spanKind,
    span.span_kind,
    attributes['obs.span.kind'],
    attributes['span.kind'],
  ), 'SPAN');

  return {
    ...span,
    operationName: firstDefined(span.operationName, span.name, 'unnamed-span'),
    spanKind,
    durationMs,
    statusCode: toUpperStatus(firstDefined(span.statusCode, span.status, span.outcome), 'UNSET'),
    graphId: firstDefined(span.graphId, span.graph_id, attributes['graph.id'], null),
    graphRunId: firstDefined(
      span.graphRunId,
      span.graph_run_id,
      attributes['graph.run.id'],
      attributes['graph_run_id'],
      null,
    ),
    nodeId: firstDefined(span.nodeId, span.node_id, attributes['graph.node.id'], null),
    outcome: toUpperStatus(firstDefined(span.outcome, attributes['graph.node.outcome'], span.statusCode), 'UNSET'),
    attributes,
    children: normalizeArray(span.children).map(normalizeSpanNode),
  };
}

export function normalizeTraceDetail(payload) {
  if (!payload) return null;
  const durationMs = payload.durationStatus === 'UNAVAILABLE' ? null
    : optionalMeasure(firstPresent(payload, ['durationMs', 'totalDurationMs', 'duration']));
  const ttftMs = Math.max(0, toFiniteNumber(firstDefined(payload.ttftMs, payload.ttft), 0));

  return {
    ...payload,
    durationMs,
    totalDurationMs: durationMs,
    ttftMs,
    ttft: ttftMs,
    statusCode: toUpperStatus(firstDefined(payload.statusCode, payload.status), 'UNSET'),
    spanTree: normalizeArray(payload.spanTree).map(normalizeSpanNode),
    waterfallSpans: normalizeArray(payload.waterfallSpans),
  };
}

export function normalizeEvidence(evidence = {}) {
  const metricIds = Array.isArray(evidence.metricIds)
    ? evidence.metricIds
    : [firstDefined(evidence.metricId, evidence.metric_id)].filter(Boolean);
  return {
    ...evidence,
    metricIds,
    metricId: firstDefined(evidence.metricId, evidence.metric_id, metricIds[0], null),
    sourceStatus: toUpperStatus(firstDefined(evidence.sourceStatus, evidence.source_status), 'UNAVAILABLE'),
    source: firstDefined(evidence.source, evidence.evidenceSource, evidence.evidence_source, 'unknown'),
    sampleSize: toFiniteNumber(firstDefined(evidence.sampleSize, evidence.sample_size), 0),
    window: {
      start: firstDefined(evidence.window?.start, evidence.windowStart, evidence.evidenceWindowStart, null),
      end: firstDefined(evidence.window?.end, evidence.windowEnd, evidence.evidenceWindowEnd, null),
    },
  };
}

/** Recursively normalizes only evidence envelopes; conclusions and values remain untouched. */
export function normalizeInsightPayload(payload) {
  if (Array.isArray(payload)) return payload.map(normalizeInsightPayload);
  if (!payload || typeof payload !== 'object') return payload;

  return Object.fromEntries(Object.entries(payload).map(([key, value]) => {
    if (key === 'evidence') return [key, normalizeEvidence(value || {})];
    return [key, normalizeInsightPayload(value)];
  }));
}

/**
 * 归一化后端 scope meta（L8 共享范围，设计 72 §N.7）。
 *
 * 两个来源都长这个形态：body.meta（includeMeta=true 拦截器保留）以及
 * ScopedReadResponse 端点内嵌在 data 里的 meta。字段名后端统一 snake_case，
 * 这里同时兼容 camelCase；畸形输入一律 fail closed（空集合/null），
 * 由调用方据此判定「响应 scope 与当前选择不符」。
 */
export function normalizeScopeMeta(source) {
  const meta = source && typeof source === 'object' ? source : {};
  const rawSystems = Array.isArray(meta.applied_systems)
    ? meta.applied_systems
    : meta.appliedSystems;
  const appliedSystems = (Array.isArray(rawSystems) ? rawSystems : [])
    .filter((key) => typeof key === 'string' && key.trim() !== '')
    .map((key) => key.trim());
  const scopeKind = firstDefined(meta.scope_kind, meta.scopeKind, null);

  return {
    appliedSystems,
    scopeKind: typeof scopeKind === 'string' && scopeKind.trim() !== ''
      ? scopeKind.trim().toUpperCase()
      : null,
    // firstDefined 会把 null 当「未定义」过滤掉，故用 ?? 兜底成显式 null
    catalogVersion: firstDefined(meta.catalog_version, meta.catalogVersion) ?? null,
    semanticMappingVersion: firstDefined(meta.semantic_mapping_version, meta.semanticMappingVersion) ?? null,
  };
}

export function normalizeAlertEvent(event = {}) {
  return {
    ...event,
    metricId: firstDefined(event.metricId, event.metric_id, null),
    sourceStatus: toUpperStatus(firstDefined(event.sourceStatus, event.source_status), 'UNAVAILABLE'),
    source: firstDefined(event.source, event.evidenceSource, event.evidence_source, 'unknown'),
    firedAt: firstDefined(event.firedAt, event.triggeredAt, event.triggered_at, null),
    evidenceWindowStart: firstDefined(event.evidenceWindowStart, event.windowStart, null),
    evidenceWindowEnd: firstDefined(event.evidenceWindowEnd, event.windowEnd, null),
  };
}

export function normalizeAlertRule(rule = {}) {
  const enabled = rule.enabled !== false;
  return {
    ...rule,
    name: firstDefined(rule.name, rule.ruleName, '未命名规则'),
    ruleName: firstDefined(rule.ruleName, rule.name, '未命名规则'),
    status: firstDefined(rule.status, enabled ? 'active' : 'disabled'),
    notify: firstDefined(rule.notify, rule.notifyChannels, '未配置'),
    threshold: firstDefined(rule.threshold, '-'),
  };
}

function optionalMeasure(value) {
  if (value == null || value === '') return null;
  const n = typeof value === 'number' ? value : Number(value);
  return Number.isFinite(n) && n >= 0 && typeof value !== 'boolean' ? n : null;
}

function formatDuration(durationMs) {
  // 20260828: 会话时长统一秒、一位小数（与 SessionTable 口径一致）
  if (durationMs == null) return '缺数';
  if (!durationMs) return '0.0s';
  return `${(durationMs / 1000).toFixed(1)}s`;
}
