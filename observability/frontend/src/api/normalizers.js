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
    ...normalizeBusinessResult(turn),
  };
}

/** Explicit fact fields only. Runtime status and answer text are never business evidence. */
export function normalizeBusinessResult(turn = {}) {
  const rawState = firstDefined(turn.businessResultState, turn.business_result_state);
  const rawReason = firstDefined(turn.businessResultReason, turn.business_result_reason, null);
  const state = ['AVAILABLE', 'WAITING_SOURCE', 'NOT_RECEIVED', 'NOT_IMPLEMENTED'].includes(rawState)
    ? rawState : 'NOT_RECEIVED';
  const empty = { businessResult: null, businessResultState: state,
    businessResultReason: rawReason || (state === 'NOT_RECEIVED' ? 'SAMPLE_NOT_RECEIVED' : null) };
  const invalid = () => ({ ...empty, businessResultState: 'WAITING_SOURCE', businessResultReason: 'INVALID_EXTENSION' });
  if (state === 'WAITING_SOURCE' && !['NO_EXTENSION', 'SIGNATURE_INVALID', 'BINDING_INVALID',
    'UNSUPPORTED_VERSION', 'INVALID_EXTENSION', 'UPSTREAM_SIGNAL_ABSENT', 'CHANNEL_NOT_BUILT',
    'QUERY_NOT_CONNECTED', 'DEFINITION_NOT_PUBLISHED', 'NOT_ENABLED', 'UNSUPPORTED_RECEIPT_KIND'].includes(rawReason)) return invalid();
  const raw = firstDefined(turn.businessResult, turn.business_result);
  if (state === 'NOT_RECEIVED' || state === 'NOT_IMPLEMENTED') return empty;
  if (!raw) return state === 'AVAILABLE'
    ? { ...empty, businessResultState: 'WAITING_SOURCE', businessResultReason: 'INVALID_EXTENSION' } : empty;
  const version = firstDefined(raw.schemaVersion, raw.schema_version);
  if (version !== '1') return { ...empty, businessResultState: 'WAITING_SOURCE', businessResultReason: 'UNSUPPORTED_VERSION' };
  if (!['DEMO', 'LIVE'].includes(raw.scope) || !['COMPLETED', 'FAILED', 'CANCELLED', 'MIXED'].includes(raw.summary)
      || !Array.isArray(raw.operations) || raw.operations.length < 1 || raw.operations.length > 16) return invalid();
  const operations = [];
  const attempts = new Set();
  const typedReceiptOperationFields = new Set([
    'operationId', 'operation_id', 'toolCallId', 'tool_call_id', 'attempt', 'toolName', 'tool_name',
    'outcome', 'resultCode', 'result_code', 'codeSource', 'code_source', 'confirmationDecision', 'confirmation_decision',
    'confirmationWaitMs', 'confirmation_wait_ms', 'receiptKind', 'receipt_kind', 'receipt',
    'resultReturnedAtUtc', 'result_returned_at_utc',
  ]);
  const validExplanationText = value => typeof value === 'string' && value.trim().length > 0
    && value.length <= 128 && !/[\u0000-\u001f\u007f-\u009f]/u.test(value);
  for (const row of raw.operations) {
    if (!row || typeof row !== 'object') return invalid();
    const operation = {
      operationId: firstDefined(row.operationId, row.operation_id),
      toolCallId: firstDefined(row.toolCallId, row.tool_call_id),
      attempt: row.attempt, toolName: firstDefined(row.toolName, row.tool_name), outcome: row.outcome,
      resultCode: firstDefined(row.resultCode, row.result_code), codeSource: firstDefined(row.codeSource, row.code_source),
      confirmationDecision: firstDefined(row.confirmationDecision, row.confirmation_decision, null),
      confirmationWaitMs: firstDefined(row.confirmationWaitMs, row.confirmation_wait_ms, null),
      receiptKind: firstDefined(row.receiptKind, row.receipt_kind, null), receipt: {},
    };
    if (![operation.operationId, operation.toolCallId, operation.toolName, operation.resultCode].every(value => typeof value === 'string' && value.length > 0)
        || !Number.isInteger(operation.attempt) || operation.attempt < 1
        || !['COMPLETED', 'FAILED', 'CANCELLED'].includes(operation.outcome)
        || !['TOOL_STATUS', 'TOOL_CODE', 'REMOTE_ERROR_CODE', 'CONFIRMATION_STATUS'].includes(operation.codeSource)) return invalid();
    const identity = JSON.stringify([operation.operationId, operation.attempt]);
    if (attempts.has(identity)) return invalid();
    attempts.add(identity);
    if (operation.codeSource === 'TOOL_STATUS' && (operation.outcome !== 'COMPLETED' || operation.resultCode !== 'COMPLETED')) return invalid();
    if (['TOOL_CODE', 'REMOTE_ERROR_CODE'].includes(operation.codeSource)
      && (operation.outcome !== 'FAILED' || operation.resultCode === '0')) return invalid();
    if (operation.codeSource === 'CONFIRMATION_STATUS'
      && (operation.outcome !== 'CANCELLED' || operation.resultCode !== 'CANCELLED')) return invalid();
    if (operation.confirmationDecision != null && !['CONFIRMED', 'CANCELLED'].includes(operation.confirmationDecision)) return invalid();
    if (operation.confirmationWaitMs != null && (!Number.isFinite(operation.confirmationWaitMs) || operation.confirmationWaitMs < 0)) return invalid();
    if (operation.toolName === 'recommend_wealth' && operation.codeSource === 'TOOL_STATUS'
        && (operation.receiptKind == null || ['DEMO_QUERY_RESULT', 'DEMO_SIMULATION_RESULT'].includes(operation.receiptKind))) return invalid();
    if (operation.toolName === 'shared_product_knowledge' && operation.codeSource === 'TOOL_STATUS'
        && operation.receiptKind !== 'DEMO_PRODUCT_EXPLANATION_RESULT_V1') return invalid();
    if (operation.receiptKind != null) {
      if (!['DEMO_QUERY_RESULT', 'DEMO_SIMULATION_RESULT', 'DEMO_RECOMMENDATION_RESULT_V1',
        'DEMO_PRODUCT_EXPLANATION_RESULT_V1'].includes(operation.receiptKind)) {
        return { ...empty, businessResultState: 'WAITING_SOURCE', businessResultReason: 'UNSUPPORTED_RECEIPT_KIND' };
      }
      if (operation.outcome !== 'COMPLETED'
          || !row.receipt || typeof row.receipt !== 'object' || Array.isArray(row.receipt)) return invalid();
      if (['DEMO_PRODUCT_EXPLANATION_RESULT_V1', 'DEMO_RECOMMENDATION_RESULT_V1'].includes(operation.receiptKind)) {
        if (Object.keys(row).some(key => !typedReceiptOperationFields.has(key))) return invalid();
        // Existing typed API/SDK metadata is outside the three governed receipt fields.
        for (const key of ['resultReturnedAtUtc', 'result_returned_at_utc']) {
          const value = row[key];
          if (value != null && (typeof value !== 'string'
              || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z$/.test(value)
              || !Number.isFinite(Date.parse(value)))) return invalid();
        }
      }
      if (operation.receiptKind === 'DEMO_PRODUCT_EXPLANATION_RESULT_V1') {
        const fields = ['product_code', 'document_id', 'source_version'];
        if (raw.scope !== 'DEMO' || operation.toolName !== 'shared_product_knowledge' || operation.codeSource !== 'TOOL_STATUS'
            || Object.keys(row.receipt).length !== fields.length || fields.some(key => !Object.hasOwn(row.receipt, key))
            || fields.some(key => !validExplanationText(row.receipt[key]))) return invalid();
        operation.receipt = Object.fromEntries(fields.map(key => [key, row.receipt[key]]));
      } else if (operation.receiptKind === 'DEMO_RECOMMENDATION_RESULT_V1') {
        if (raw.scope !== 'DEMO' || operation.toolName !== 'recommend_wealth' || operation.codeSource !== 'TOOL_STATUS'
            || Object.keys(row.receipt).length !== 1 || !Object.hasOwn(row.receipt, 'recommendation_count')
            || !Number.isInteger(row.receipt.recommendation_count)
            || row.receipt.recommendation_count < 0 || row.receipt.recommendation_count > 32) return invalid();
        operation.receipt = { recommendation_count: row.receipt.recommendation_count };
      } else {
        const query = operation.receiptKind === 'DEMO_QUERY_RESULT';
        const keys = query ? ['balance', 'currency'] : ['amount', 'currency', 'transferId', 'purchaseId'];
        // Mirror the ingest validator: closed key set, CNY currency, required numeric value.
        if (Object.keys(row.receipt).some((key) => !keys.includes(key))) return invalid();
        if (row.receipt.currency !== 'CNY') return invalid();
        if (query && !(typeof row.receipt.balance === 'number' && Number.isFinite(row.receipt.balance))) return invalid();
        if (!query && (!(typeof row.receipt.amount === 'number' && Number.isFinite(row.receipt.amount))
            || !(typeof row.receipt.transferId === 'string' || typeof row.receipt.purchaseId === 'string'))) return invalid();
        for (const key of keys) {
          const value = row.receipt[key];
          if (value === undefined || value === null) continue;
          if ((key === 'balance' || key === 'amount') && (typeof value !== 'number' || !Number.isFinite(value))) return invalid();
          if (!['balance', 'amount'].includes(key) && typeof value !== 'string') return invalid();
          operation.receipt[key] = value;
        }
      }
    }
    operations.push(operation);
  }
  return { ...empty, businessResult: { schemaVersion: '1', scope: raw.scope, summary: raw.summary, operations } };
}

/** Governed presentation projection; anything off-contract degrades to null, never THINK-from-body. */
export function normalizePresentation(turn = {}) {
  const raw = turn?.presentation;
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  if (raw.schema_version !== '1' || raw.capture_state !== 'CAPTURED') return null;
  if (!Array.isArray(raw.segments) || raw.segments.length < 1 || raw.segments.length > 32) return null;
  if (typeof raw.truncated !== 'boolean') return null;
  const segments = [];
  for (const row of raw.segments) {
    if (!row || typeof row !== 'object') return null;
    if (!['THINK', 'BODY'].includes(row.kind)) return null;
    if (!Number.isInteger(row.offset_ms) || row.offset_ms < 0) return null;
    const segment = { kind: row.kind, offsetMs: row.offset_ms };
    if (row.summary != null) {
      if (row.kind !== 'THINK' || row.summary !== '已收到独立思考事件') return null;
      segment.summary = row.summary;
    }
    segments.push(segment);
  }
  const value = { captureState: 'CAPTURED', segments, truncated: raw.truncated };
  if (raw.first_body_ms != null) {
    if (!Number.isInteger(raw.first_body_ms) || raw.first_body_ms < 0) return null;
    value.firstBodyMs = raw.first_body_ms;
  }
  if (raw.think_events != null) {
    if (!raw.truncated || !Number.isInteger(raw.think_events) || raw.think_events < 0) return null;
    value.thinkEvents = raw.think_events;
  }
  return value;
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
  return normalizeSpan(span, false);
}

function normalizeSpan(span, difyWorkflow) {
  const attributes = span.attributes && typeof span.attributes === 'object' ? span.attributes : {};
  // Preserve the collected sample, including clock-skew negatives. Only drawing
  // geometry may clamp it; normalizing transport data must not repair evidence.
  const rawDuration = firstDefined(span.durationMs, span.duration_ms, span.duration);
  const durationMs = toFiniteNumber(rawDuration, difyWorkflow ? null : 0);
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
    nodeId: firstDefined(span.nodeId, span.node_id, attributes['graph.node.id'],
      difyWorkflow ? attributes['node.id'] : null, null),
    outcome: toUpperStatus(firstDefined(span.outcome, attributes['graph.node.outcome'], span.statusCode), 'UNSET'),
    attributes,
    children: normalizeArray(span.children).map(child => normalizeSpan(child, difyWorkflow)),
  };
}

const PROCESS_RECORD_KEYS = [
  'recordId', 'spanId', 'sourceChannel', 'sourceKind', 'recordKind', 'invocationId',
  'sourceSequence', 'summaryCode', 'summary', 'subjectLabel', 'ruleId', 'operator',
  'result', 'actual', 'expected', 'data', 'causeRecordId', 'evidenceRefs',
  'implementationRef', 'occurredAt',
];

function normalizeEvidenceRefs(refs) {
  return normalizeArray(refs).map((ref) => ({
    kind: ref?.kind ?? null,
    ref: typeof ref?.ref === 'string' ? ref.ref : null,
    available: ref?.available === true,
  }));
}

function normalizeFragmentEvidence(record) {
  const value = record?.fragmentEvidence;
  if (record?.recordKind !== 'REASONING_OBSERVED' || value?.algorithm !== 'HMAC-SHA-256'
      || value.recordId !== record.recordId || value.spanId !== record.spanId
      || value.invocationId !== record.invocationId || value.traceId + value.spanId !== record.invocationId
      || !['choices[0].delta.reasoning', 'choices[0].message.reasoning'].includes(value.sourcePath)
      || typeof value.providerCallId !== 'string'
      || !Array.isArray(value.fragments) || value.fragments.length < 1 || value.fragments.length > 128) return null;
  const fragments = [];
  for (const fragment of value.fragments) {
    if (!Number.isInteger(fragment?.utf8Bytes) || fragment.utf8Bytes < 1 || fragment.utf8Bytes > 65536
        || typeof fragment.hmacSha256 !== 'string' || !/^[a-f0-9]{64}$/.test(fragment.hmacSha256)) return null;
    fragments.push({ utf8Bytes: fragment.utf8Bytes, hmacSha256: fragment.hmacSha256 });
  }
  const { algorithm, traceId, spanId, invocationId, recordId, providerCallId, sourcePath } = value;
  return { algorithm, traceId, spanId, invocationId, recordId, providerCallId, sourcePath, fragments };
}

/**
 * 过程 DTO 只接受固定顶层键，未知字段一律丢弃，避免未来后端扩字段被前端无声透传。
 * 原生 reasoning 恒为 NOT_PROVEN / WAITING_SOURCE——页面不得据此推断“模型正在思考”。
 */
export function normalizeProcessEvidence(raw) {
  if (!raw || typeof raw !== 'object') return null;
  const capabilities = raw.capabilities && typeof raw.capabilities === 'object' ? raw.capabilities : {};
  return {
    schemaVersion: raw.schemaVersion ?? null,
    capabilities: {
      enabled: capabilities.enabled === true,
      systems: normalizeArray(capabilities.systems).map((item) => ({
        systemKey: item?.systemKey ?? null,
        status: toUpperStatus(item?.status, 'UNAVAILABLE'),
      })),
      channels: normalizeArray(capabilities.channels).map((item) => ({
        channel: item?.channel ?? null,
        status: toUpperStatus(item?.status, 'UNAVAILABLE'),
      })),
      nativeReasoning: toUpperStatus(capabilities.nativeReasoning, 'NOT_PROVEN') === 'WAITING_SOURCE'
        ? 'WAITING_SOURCE'
        : 'NOT_PROVEN',
      ...(typeof capabilities.reasoningCaptureEnabled === 'boolean'
        ? { reasoningCaptureEnabled: capabilities.reasoningCaptureEnabled }
        : {}),
    },
    records: normalizeArray(raw.records).map((record) => {
      const out = {};
      for (const key of PROCESS_RECORD_KEYS) out[key] = record?.[key] ?? null;
      out.evidenceRefs = normalizeEvidenceRefs(record?.evidenceRefs);
      const fragmentEvidence = normalizeFragmentEvidence(record);
      if (fragmentEvidence) out.fragmentEvidence = fragmentEvidence;
      return out;
    }),
    captureState: toUpperStatus(raw.captureState, 'UNAVAILABLE'),
    reasonCodes: normalizeArray(raw.reasonCodes).filter((code) => typeof code === 'string'),
    limits: raw.limits && typeof raw.limits === 'object' ? {
      maxRecordsPerTrace: toFiniteNumber(raw.limits.maxRecordsPerTrace),
      maxBytesPerTrace: toFiniteNumber(raw.limits.maxBytesPerTrace),
      maxScanSpans: toFiniteNumber(raw.limits.maxScanSpans),
      maxScanBytes: toFiniteNumber(raw.limits.maxScanBytes),
      maxRecordsPerSpan: toFiniteNumber(raw.limits.maxRecordsPerSpan),
      maxBytesPerSpan: toFiniteNumber(raw.limits.maxBytesPerSpan),
    } : null,
    retention: raw.retention && typeof raw.retention === 'object' ? {
      evaluatedAt: raw.retention.evaluatedAt ?? null,
      expiresAt: raw.retention.expiresAt ?? null,
      templateVersion: raw.retention.templateVersion ?? null,
    } : null,
  };
}

export function normalizeTraceDetail(payload) {
  if (!payload) return null;
  const durationMs = payload.durationStatus === 'UNAVAILABLE' ? null
    : optionalMeasure(firstPresent(payload, ['durationMs', 'totalDurationMs', 'duration']));
  const ttftMs = payload.difyWorkflow === true
    ? optionalMeasure(firstPresent(payload, ['ttftMs', 'ttft']))
    : Math.max(0, toFiniteNumber(firstDefined(payload.ttftMs, payload.ttft), 0));

  return {
    ...payload,
    durationMs,
    totalDurationMs: durationMs,
    ttftMs,
    ttft: ttftMs,
    statusCode: toUpperStatus(firstDefined(payload.statusCode, payload.status), 'UNSET'),
    spanTree: normalizeArray(payload.spanTree).map(span => normalizeSpan(span, payload.difyWorkflow === true)),
    waterfallSpans: normalizeArray(payload.waterfallSpans),
    processEvidence: normalizeProcessEvidence(payload.processEvidence),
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

  const normalized = {
    appliedSystems,
    scopeKind: typeof scopeKind === 'string' && scopeKind.trim() !== ''
      ? scopeKind.trim().toUpperCase()
      : null,
    // firstDefined 会把 null 当「未定义」过滤掉，故用 ?? 兜底成显式 null
    catalogVersion: firstDefined(meta.catalog_version, meta.catalogVersion) ?? null,
    semanticMappingVersion: firstDefined(meta.semantic_mapping_version, meta.semanticMappingVersion) ?? null,
  };

  const scopeRevision = firstDefined(meta.scope_revision, meta.scopeRevision);
  if (typeof scopeRevision === 'string' && scopeRevision.trim() !== '') {
    normalized.scopeRevision = scopeRevision.trim();
  }
  const rawAccessRevision = firstDefined(meta.access_revision, meta.accessRevision);
  if (rawAccessRevision !== undefined && rawAccessRevision !== null && Number.isFinite(Number(rawAccessRevision))) {
    normalized.accessRevision = Number(rawAccessRevision);
  }
  const rawRollupRevision = firstDefined(meta.rollup_revision, meta.rollupRevision);
  if (rawRollupRevision !== undefined && rawRollupRevision !== null && Number.isFinite(Number(rawRollupRevision))) {
    normalized.rollupRevision = Number(rawRollupRevision);
  }
  const queryRevision = firstDefined(meta.query_revision, meta.queryRevision);
  if (typeof queryRevision === 'string' && queryRevision.trim() !== '') {
    normalized.queryRevision = queryRevision.trim();
  }

  return normalized;
}

export function normalizeAlertEvent(event = {}) {
  const ackField = (...keys) => {
    const key = keys.find((name) => Object.hasOwn(event, name));
    return key === undefined ? null : (event[key] ?? null);
  };
  return {
    ...event,
    systemKey: firstDefined(event.systemKey, event.system_key, null),
    metricId: firstDefined(event.metricId, event.metric_id, null),
    severity: toUpperStatus(firstDefined(event.severity), null),
    status: toUpperStatus(firstDefined(event.status), 'UNKNOWN'),
    observedValue: firstDefined(event.observedValue, event.observed_value, null),
    threshold: firstDefined(event.threshold, null),
    sourceStatus: toUpperStatus(firstDefined(event.sourceStatus, event.source_status), 'UNAVAILABLE'),
    source: firstDefined(event.source, event.evidenceSource, event.evidence_source, 'unknown'),
    firedAt: firstDefined(event.firedAt, event.triggeredAt, event.triggered_at, null),
    acknowledgedBy: ackField('ackBy', 'ack_by', 'acknowledgedBy', 'acknowledged_by'),
    acknowledgedAt: ackField('ackAt', 'ack_at', 'acknowledgedAt', 'acknowledged_at'),
    acknowledgmentNote: ackField('ackNote', 'ack_note', 'acknowledgmentNote', 'acknowledgment_note'),
    resolvedAt: firstDefined(event.resolvedAt, event.resolved_at, null),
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
    metricId: firstDefined(rule.metricId, rule.metric_id, null),
    catalogMetricId: firstDefined(rule.catalogMetricId, rule.catalog_metric_id, null),
    source: toUpperStatus(firstDefined(rule.source), 'CUSTOM'),
    operator: firstDefined(rule.operator, null),
    severity: toUpperStatus(firstDefined(rule.severity), 'WARNING'),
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
