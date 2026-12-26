import axios from 'axios';
import {
  normalizeAlertEvent,
  normalizeAlertRule,
  normalizeInsightPayload,
  normalizePageEnvelope,
  normalizeScopeMeta,
  normalizeSessionDetail,
  normalizeTraceDetail,
} from './normalizers';
import { compactQuery, resolveListPage } from '../utils/listQuery';
import { SYSTEM_SCOPE_FORBIDDEN } from '../lib/systemScopeEvents';

/**
 * Axios 实例 — 统一后端 API 调用
 *
 * baseURL: /api/v1 (Vite proxy → http://127.0.0.1:9090)
 * 自动包装 ApiResponse 格式 { code, message, data }
 */
/**
 * Serialize query params using URLSearchParams so array values like
 * `systemKeys: ['A', 'B']` serialize as repeated params `systemKeys=A&systemKeys=B`
 * (never `systemKeys[]=A` or comma-joined).
 */
export function serializeParams(params) {
  const search = new URLSearchParams();
  if (!params || typeof params !== 'object') return '';
  for (const [key, value] of Object.entries(params)) {
    if (value === undefined || value === null) continue;
    if (Array.isArray(value)) {
      for (const item of value) {
        if (item !== undefined && item !== null && String(item) !== '') {
          search.append(key, String(item));
        }
      }
    } else {
      search.append(key, String(value));
    }
  }
  return search.toString();
}

/**
 * Normalize and attach scope parameters (`systemKey` OR `systemKeys`, never both).
 * - `subset` mode (`systemKeys` non-empty array): sets sorted unique `systemKeys`, removes `systemKey`.
 * - `single` mode (`systemKey` non-empty string): sets `systemKey`, removes `systemKeys`.
 * - `all` mode (neither): omits both `systemKey` and `systemKeys`.
 */
export function appendScopeParams(target = {}, { systemKey, systemKeys } = {}) {
  const out = { ...target };
  delete out.systemKey;
  delete out.systemKeys;
  if (Array.isArray(systemKeys) && systemKeys.length > 0) {
    const sorted = [...new Set(
      systemKeys
        .filter((k) => typeof k === 'string' && k.trim() !== '')
        .map((k) => k.trim()),
    )].sort();
    if (sorted.length > 0) {
      out.systemKeys = sorted;
      return out;
    }
  }
  if (typeof systemKey === 'string' && systemKey.trim() !== '') {
    out.systemKey = systemKey.trim();
  }
  return out;
}

const client = axios.create({
  baseURL: '/api/v1',
  timeout: 30000,
  withCredentials: true,
  xsrfCookieName: 'XSRF-TOKEN',
  xsrfHeaderName: 'X-XSRF-TOKEN',
  paramsSerializer: serializeParams,
  headers: {
    'Content-Type': 'application/json',
  },
});

let csrfRequest = null;
let authSessionInvalidator = null;
let authInvalidationInFlight = false;

export function setAuthSessionInvalidator(handler) {
  authSessionInvalidator = typeof handler === 'function' ? handler : null;
  if (!authSessionInvalidator) authInvalidationInFlight = false;
}

export function resetAuthInvalidation() {
  authInvalidationInFlight = false;
}

function readCookie(name) {
  if (typeof document === 'undefined') return '';
  const prefix = `${name}=`;
  const item = document.cookie.split(';').map((value) => value.trim()).find((value) => value.startsWith(prefix));
  return item ? decodeURIComponent(item.slice(prefix.length)) : '';
}

function requestPath(config = {}) {
  const url = config.url || '';
  try {
    return new URL(url, config.baseURL || window.location.origin).pathname;
  } catch {
    return url;
  }
}

function isAuthEndpoint(config = {}) {
  const path = requestPath(config);
  return path.endsWith('/auth/csrf') || path.endsWith('/auth/login') || path.endsWith('/auth/me');
}

function isSafeMethod(method) {
  return ['get', 'head', 'options'].includes(String(method || 'get').toLowerCase());
}

function isBusinessQuery(config = {}) {
  const path = requestPath(config).replace(/^\/api\/v1/, '');
  if (isSafeMethod(config.method)) {
    return /^\/(sessions|traces|logs)(\/|$)/.test(path)
      || /^\/metrics\/(query|history|trend|clock-skew-rejections)(\/|$)/.test(path)
      || /^\/ai\//.test(path)
      || /^\/(invocations|tool-stats|conversion-funnel)(\/|$)/.test(path)
      || /^\/(alerts\/events|business-events\/count|source-capabilities(?:\/native-tool-count)?|admin\/metric-rejections)$/.test(path);
  }
  return path === '/metrics/query/batch'
    || path === '/metrics/export'
    || path === '/ai/insights/v2/refresh';
}

async function ensureCsrfCookie() {
  if (readCookie('XSRF-TOKEN')) return;
  if (!csrfRequest) {
    csrfRequest = client.get('/auth/csrf', { skipCsrf: true })
      .finally(() => { csrfRequest = null; });
  }
  await csrfRequest;
}

// The explicit interceptor covers fetch/XHR adapters and leaves Axios' native
// xsrf support enabled as a second line of defence.
client.interceptors.request.use(async (config) => {
  config.withCredentials = true;
  const skipCsrf = config.skipCsrf === true || isAuthEndpoint(config);
  if (!skipCsrf && !isSafeMethod(config.method)) await ensureCsrfCookie();
  const token = readCookie('XSRF-TOKEN');
  if (token) {
    config.headers = config.headers || {};
    const headerName = config.xsrfHeaderName || client.defaults.xsrfHeaderName;
    if (!config.headers[headerName]) config.headers[headerName] = token;
  }
  delete config.skipCsrf;
  return config;
});

// 响应拦截器：统一解包 ApiResponse
client.interceptors.response.use(
  (response) => {
    const body = response.data;
    if (body && typeof body.code === 'number') {
      if (body.code === 0) {
        // L8 共享范围（设计 72 §N.7）：includeMeta=true 时连同 body.meta 一起返回，
        // 供调用方校验 applied_systems 与当前 scope 是否一致；
        // 默认仍只解包 data，不影响既有调用方。
        if (response.config?.includeMeta === true) {
          return { data: body.data, meta: body.meta || null };
        }
        return body.data;
      }
      const envelopeError = new Error(body.message || `API error code=${body.code}`);
      envelopeError.response = { ...response, data: body };
      return Promise.reject(envelopeError);
    }
    return body;
  },
  (error) => {
    const status = error?.response?.status;
    if (status === 403 && isBusinessQuery(error.config) && typeof window !== 'undefined') {
      window.dispatchEvent(new Event(SYSTEM_SCOPE_FORBIDDEN));
    }
    if (status === 401 && !isAuthEndpoint(error.config) && authSessionInvalidator && !authInvalidationInFlight) {
      authInvalidationInFlight = true;
      // Keep the gate closed until AuthContext explicitly resets it after a
      // fresh login/logout. A fast resolver here must not let a burst of 401s
      // enqueue multiple redirects in the same session.
      Promise.resolve(authSessionInvalidator(error)).catch(() => {});
    }
    return Promise.reject(error);
  }
);

// ── Metrics API ──

/** @deprecated P3: 大屏/HealthBadge 只走 batch；保留出口避免外部脚本瞬时断裂。 */
export function fetchRealtimeMetrics() {
  return client.get('/metrics/realtime');
}

/**
 * 指标字典 — GET /metrics/catalog?includeLow=false&dimension=D1..D7
 * V10 共 96 项；默认返回 90 项 STANDARD，includeLow=true 返回含 6 项 LOW 的全量目录。
 */
export function fetchMetricCatalog({ includeLow = false, dimension, envelope = false } = {}) {
  return client.get('/metrics/catalog', { params: { includeLow, dimension, envelope } });
}

/**
 * 目录稳定 ID 批量查询 — POST /metrics/query/batch
 *
 * L8 共享范围（设计 72 §N.7）：`systemKey` 走请求体（缺省=授权全集）；
 * `includeMeta=true` 时返回 `{ data, meta }`，meta 经 normalizeScopeMeta 归一；
 * `signal` 供切范围时中止在途请求。
 */
export function fetchMetricBatch({
  metricIds, from, to, step = '5m', systemKey, systemKeys, signal, includeMeta = false, displayWindow,
} = {}) {
  const body = appendScopeParams({ metricIds, from, to, step }, { systemKey, systemKeys });
  if (displayWindow) body.displayWindow = displayWindow;
  const config = { signal };
  if (includeMeta) config.includeMeta = true;
  return client.post('/metrics/query/batch', body, config).then((payload) => {
    if (!includeMeta) return payload;
    const { data, meta } = payload || {};
    return { data, meta: normalizeScopeMeta(meta) };
  });
}

export function fetchMetricQuery({
  metricId, from, to, step, systemKey, systemKeys, signal, includeMeta = false,
} = {}) {
  return client.get('/metrics/query', {
    params: appendScopeParams(compactQuery({ metricId, from, to, step }), { systemKey, systemKeys }),
    signal,
    includeMeta,
  }).then((payload) => {
    if (!includeMeta) return payload;
    const { data, meta } = payload || {};
    return { data, meta: normalizeScopeMeta(meta) };
  });
}

export function fetchMetricHistory({
  metricId, from, to, step, systemKey, systemKeys, signal, includeMeta = false,
} = {}) {
  return client.get('/metrics/history', {
    params: appendScopeParams(compactQuery({ metricId, from, to, step }), { systemKey, systemKeys }),
    signal,
    includeMeta,
  }).then((payload) => {
    if (!includeMeta) return payload;
    const { data, meta } = payload || {};
    return { data, meta: normalizeScopeMeta(meta) };
  });
}

export function fetchMetricTrend({
  metricId, from, to, step, systemKey, systemKeys, signal, includeMeta = false,
} = {}) {
  return client.get('/metrics/trend', {
    params: appendScopeParams(compactQuery({ metricId, from, to, step }), { systemKey, systemKeys }),
    signal,
    includeMeta,
  }).then((payload) => {
    if (!includeMeta) return payload;
    const { data, meta } = payload || {};
    return { data, meta: normalizeScopeMeta(meta) };
  });
}

export function exportMetrics({
  metricIds, from, to, step = '5m', format, systemKey, systemKeys, signal,
} = {}) {
  const body = appendScopeParams(
    { metricIds, from, to, step, ...(format ? { format } : {}) },
    { systemKey, systemKeys },
  );
  return client.post('/metrics/export', body, { signal });
}

/** Read the persisted + pending clock-skew rejection count for latency-card quality badges. */
export function fetchClockSkewRejections({ systemKey, systemKeys, signal } = {}) {
  return client.get('/metrics/clock-skew-rejections', {
    params: appendScopeParams({}, { systemKey, systemKeys }),
    signal,
  });
}

// ── Trace API ──

export function fetchTraces(params = {}) {
  const {
    from, intent, limit = 500, userId, sessionId, traceId, status, agent,
    page, size = 10, systemKey, systemKeys, signal, includeMeta = false,
  } = params;
  return client.get('/traces', {
    params: appendScopeParams(compactQuery({
      from, intent, limit, userId, sessionId, traceId, statusCode: status, agent,
      page: resolveListPage(page), size,
    }), { systemKey, systemKeys }),
    signal,
    includeMeta,
  }).then((payload) => normalizeScopedPage(payload, includeMeta));
}

/** 链路存储轻量探针 — 不触发分页、计数或 Trace VO 组装。 */
export function fetchTraceHealth() {
  return client.get('/traces/health');
}

export function fetchSourceCapabilities({ systemKey, systemKeys, signal } = {}) {
  return client.get('/source-capabilities', {
    params: appendScopeParams({}, { systemKey, systemKeys }),
    signal,
  });
}

export function fetchNativeToolSource({ systemKey, systemKeys, toolName, from, to, signal }) {
  return client.get('/source-capabilities/native-tool-count', {
    params: appendScopeParams(compactQuery({ toolName, from, to }), { systemKey, systemKeys }),
    signal,
    includeMeta: true,
  });
}

export function fetchMetricRejections({ systemKey, systemKeys, signal } = {}) {
  return client.get('/admin/metric-rejections', {
    params: appendScopeParams({}, { systemKey, systemKeys }),
    signal,
  });
}

/** Admin-only unattributed aggregates: deliberately not a business scope query. */
export function fetchUnknownObservations({ signal } = {}) {
  return client.get('/admin/unknown-observations', { signal });
}

/**
 * Trace 详情。`includeProcess=true` 只在用户打开选定 Trace 的过程视图时使用；
 * 缺省 false 时后端不运行过程 Reader、响应中也没有 processEvidence。
 * RTT 用单调时钟在本地计算，供前端按 expires_at-evaluated_at-RTT 判断可用时长。
 */
export function fetchTraceDetail(traceId, { signal, includeProcess = false, systemKey } = {}) {
  const startedAt = globalThis.performance?.now();
  const startedAtWall = Date.now();
  return client.get(`/traces/${encodeURIComponent(traceId)}`, {
    params: includeProcess || systemKey ? {
      ...(includeProcess ? { includeProcess: true } : {}),
      ...(systemKey ? { systemKey } : {}),
    } : undefined,
    signal,
  }).then((payload) => {
    const detail = normalizeTraceDetail(payload);
    const evidence = detail && detail.processEvidence;
    if (evidence && typeof evidence === 'object') {
      const nowMono = globalThis.performance?.now();
      const nowWall = Date.now();
      evidence.rttMs = Math.max(nowMono - startedAt, nowWall - startedAtWall);
      evidence.receivedAtMono = nowMono;
      evidence.receivedAtWall = nowWall;
    }
    return detail;
  });
}

/**
 * 精确按 (systemKey, graphId, contentHash) 查询已归档的图定义。
 * 后端对缺失/无权限/不安全定义统一返回 404（GRAPH_DEFINITION_NOT_FOUND）。
 */
export function fetchGraphDefinition({ systemKey, graphId, contentHash, signal } = {}) {
  return client.get('/graph-definitions', {
    params: { systemKey, graphId, contentHash },
    signal,
  });
}

// ── Session API ──

export function fetchSessions(params = {}) {
  const {
    from, to, userId, sessionId, channel, intent, agent, status,
    page, size = 10, systemKey, systemKeys, signal, includeMeta = false,
  } = params;
  return client.get('/sessions', {
    params: appendScopeParams(compactQuery({
      from, to, userId, sessionId, channel, intent, agentLevel: agent, status,
      page: resolveListPage(page), size,
    }), { systemKey, systemKeys }),
    signal,
    includeMeta,
  }).then((payload) => normalizeScopedPage(payload, includeMeta));
}

/**
 * 会话详情 — GET /sessions/{sessionId}?systemKey&producer（设计 72 §N.7.1）
 *
 * L8/L9 三元组定位：`{ sessionId, systemKey, producer }`（半身份 400、同形 404、
 * 裸 id 多命中 409 由调用方处理）。兼容旧签名 `fetchSessionDetail(sessionId[, { signal }])`。
 */
export function fetchSessionDetail(sessionIdOrRef, options = {}) {
  const ref = sessionIdOrRef && typeof sessionIdOrRef === 'object'
    ? sessionIdOrRef
    : { sessionId: sessionIdOrRef, ...options };
  const { sessionId, systemKey, producer, signal, page, size } = ref;
  return client.get(`/sessions/${encodeURIComponent(sessionId)}`, {
    params: compactQuery({ systemKey, producer, page, size }),
    signal,
  }).then(normalizeSessionDetail);
}

// ── Logs API ──

export function fetchLogs({
  from, to, level, traceId, q, userId, sessionId, turnId, page, size,
  systemKey, systemKeys, signal, includeMeta = false,
} = {}) {
  return client.get('/logs', {
    params: appendScopeParams(
      { from, to, level, traceId, q, userId, sessionId, turnId, page, size },
      { systemKey, systemKeys },
    ),
    signal,
    includeMeta,
  }).then((payload) => normalizeScopedPage(payload, includeMeta));
}

function normalizeScopedPage(payload, includeMeta) {
  if (!includeMeta) return normalizePageEnvelope(payload);
  const data = normalizePageEnvelope(payload?.data);
  return { data, meta: normalizeScopeMeta(payload?.meta ?? payload?.data) };
}

// ── AI Insights API ──

/** 统一准确率分析报告 — GET /ai/accuracy-report（趋势+改写表+根因+混淆矩阵） */
export function fetchAIAccuracyReport(params = {}) {
  return client.get('/ai/accuracy-report', { params });
}

/** Agent/LLM 性能 — GET /ai/agent-performance?dimension=agent|llm */
export function fetchAgentPerformance({ includeMeta, signal, systemKey, systemKeys, ...params } = {}) {
  return client.get('/ai/agent-performance', {
    params: appendScopeParams(params, { systemKey, systemKeys }),
    includeMeta,
    signal,
  });
}

/** 辅助模型与已采集模型调用汇总 — GET /ai/model-calls/summary */
export function fetchModelCallsSummary({ from, to, systemKey, systemKeys, modelKind = 'ALL', signal, includeMeta = false } = {}) {
  return client.get('/ai/model-calls/summary', {
    params: appendScopeParams(compactQuery({ from, to, modelKind }), { systemKey, systemKeys }),
    signal,
    includeMeta,
  }).then((payload) => {
    if (!includeMeta) return payload;
    const { data, meta } = payload || {};
    return { data, meta: normalizeScopeMeta(meta) };
  });
}

/** Token 成本分析 — GET /ai/token-cost?type=trend|breakdown|detail */
export function fetchTokenCost(params = {}) {
  return client.get('/ai/token-cost', { params });
}

/** 业务转化漏斗 — GET /ai/conversion-funnel */
export function fetchConversionFunnel(params = {}) {
  return client.get('/ai/conversion-funnel', { params });
}

/** 用户满意度 — GET /ai/satisfaction */
export function fetchSatisfaction(params = {}) {
  return client.get('/ai/satisfaction', { params });
}

/** 会话级 Session Replay 评价 — 认证 Session + CSRF + OBS_SESSION_READ。 */
export function submitSatisfaction(data) {
  return client.post('/ai/satisfaction', data);
}

/** 回答级公开评价 — 严格要求 messageId，不得降级为会话级评价。 */
export function submitAnswerFeedback(data) {
  return client.post('/public/answer-feedback', data);
}

// ── Insights Engine API（诊断驾驶舱 / 智能洞察 T-H 数据源）──

/** 聚合洞察报告（带缓存）— GET /ai/insights-report */
export function fetchInsightsReport({ systemKey, systemKeys, signal } = {}) {
  return client.get('/ai/insights-report', {
    params: appendScopeParams({}, { systemKey, systemKeys }),
    signal,
  }).then(normalizeInsightPayload);
}

/** 性能 / 准确率 / 转化瓶颈（L1）— GET /ai/insights/bottlenecks */
export function fetchBottlenecks({ systemKey, systemKeys, signal } = {}) {
  return client.get('/ai/insights/bottlenecks', {
    params: appendScopeParams({}, { systemKey, systemKeys }),
    signal,
  }).then(normalizeInsightPayload);
}

/** 慢会话根因（L2）— GET /ai/insights/root-cause/{sessionId} */
export function fetchRootCause(sessionId, { systemKey, systemKeys, signal } = {}) {
  return client.get(`/ai/insights/root-cause/${encodeURIComponent(sessionId)}`, {
    params: appendScopeParams({}, { systemKey, systemKeys }),
    signal,
  }).then(normalizeInsightPayload);
}

/** 不满意会话共性聚类（L2）— GET /ai/insights/unsatisfied */
export function fetchUnsatisfied({ systemKey, systemKeys, signal } = {}) {
  return client.get('/ai/insights/unsatisfied', {
    params: appendScopeParams({}, { systemKey, systemKeys }),
    signal,
  }).then(normalizeInsightPayload);
}

/** 转化漏斗（L1）— GET /ai/insights/conversion */
export function fetchInsightsConversion({ systemKey, systemKeys, signal } = {}) {
  return client.get('/ai/insights/conversion', {
    params: appendScopeParams({}, { systemKey, systemKeys }),
    signal,
  }).then(normalizeInsightPayload);
}

/** 优化建议 Top10（L2）— GET /ai/insights/actions */
export function fetchInsightsActions({ systemKey, systemKeys, signal } = {}) {
  return client.get('/ai/insights/actions', {
    params: appendScopeParams({}, { systemKey, systemKeys }),
    signal,
  }).then(normalizeInsightPayload);
}

/** 清缓存重算 — POST /ai/insights/refresh */
export function refreshInsights({ systemKey, systemKeys, signal } = {}) {
  return client.post('/ai/insights/refresh', null, {
    params: appendScopeParams({}, { systemKey, systemKeys }),
    signal,
  });
}

// ── AI Insights v2：统一证据快照（只读，设计 39 §4.1）──
//
// v2 与 v1 并行存在：页面逐 Tab 对账完成后再停止调用 v1（设计 §4.1 明确要求）。
// 快照把「目录覆盖 / 当窗状态 / 阈值与规则门禁」放在同一信封里，
// 因此 v2 消费方不需要自己拼时间窗或自行判定新鲜度。

/**
 * 快照总览 — GET /ai/insights/v2/overview?range={30m|1h|6h|24h}
 *
 * 返回 `snapshotId/window/catalogVersion/sourceSha256/ruleVersion/coverage/dataReadiness/topInsights/tabSummaries`。
 * `coverage` 是**发布目录逐项清点**（含 WAITING_* 与无点项），不是「查询成功数」。
 */
export function fetchInsightSnapshot({ range = '24h', systemKey, systemKeys, signal } = {}) {
  return client.get('/ai/insights/v2/overview', {
    params: appendScopeParams(compactQuery({ range }), { systemKey, systemKeys }),
    signal,
  });
}

/**
 * 单 Tab 快照切片 — GET /ai/insights/v2/tabs/{tabKey}?range=...&snapshotId=...
 *
 * ★ 带上 `snapshotId` 是**一致性**要求，不是缓存优化（设计 39 §4.1）：
 *   页头摘要条与本切片是两次请求，两者之间可能跨过 5 分钟窗口边界。
 *   服务端拿到 `snapshotId` 后，若那份快照仍在缓存里就直接回它，
 *   于是这一屏「略微过时但完全自洽」；不带的话服务端只能回最新快照，
 *   就会变成「页头窗口 A、表里窗口 B」两套数同屏。
 *
 * 响应额外带 `requestedSnapshotId` / `snapshotIdMatched` / `snapshotIdNote`：
 * 调用方据此判断自己拿到的是不是想要的那一份，**不必靠猜**。
 */
export function fetchInsightTab(tabKey, { range = '24h', snapshotId = null, systemKey, systemKeys, signal } = {}) {
  const params = appendScopeParams(
    { range, ...(snapshotId ? { snapshotId } : {}) },
    { systemKey, systemKeys },
  );
  return client.get(`/ai/insights/v2/tabs/${encodeURIComponent(tabKey)}`, { params, signal });
}

/** 快照缓存诊断（只读）— GET /ai/insights/v2/cache（扫描次数/命中/合并） */
export function fetchInsightCacheStats({ systemKey, systemKeys, signal } = {}) {
  return client.get('/ai/insights/v2/cache', {
    params: appendScopeParams({}, { systemKey, systemKeys }),
    signal,
  });
}

/** 只重算只读快照 — POST /ai/insights/v2/refresh?range=...（不写任何业务数据） */
export function refreshInsightSnapshot({ range = '24h', systemKey, systemKeys, signal } = {}) {
  const params = appendScopeParams(compactQuery({ range }), { systemKey, systemKeys });
  const body = Array.isArray(systemKeys) && systemKeys.length > 0
    ? appendScopeParams({}, { systemKeys })
    : null;
  return client.post('/ai/insights/v2/refresh', body, { params, signal });
}

/** 规则表自述（规则版本 / 支持窗口 / Tab 键）— GET /ai/insights/v2/rules */
export function fetchInsightRules() {
  return client.get('/ai/insights/v2/rules');
}

/**
 * 追加一条人工处置留痕 — POST /ai/insights/v2/audit。
 *
 * ★ 这是本组接口里**唯一会落库**的一个，且只写审计表：它不执行任何动作、
 *   不改动被观测数据（设计 39 §6 第 4 步）。
 * ★ `eventId` 由调用方生成并复用 ⇒ 网络重试不会写出第二条留痕（服务端按幂等原样返回）。
 */
export function recordInsightAudit(payload) {
  return client.post('/ai/insights/v2/audit', payload);
}

/** 单条命中的留痕时间线与处理时长 — GET /ai/insights/v2/audit?findingId=... */
export function fetchInsightAudit({ findingId } = {}) {
  return client.get('/ai/insights/v2/audit', { params: { findingId } });
}

/** 最近操作留痕（运维视图）— GET /ai/insights/v2/audit/recent */
export function fetchRecentInsightAudits() {
  return client.get('/ai/insights/v2/audit/recent');
}

// ── Business Events API（V23 M1/M2 真实业务埋点）──

/** 业务埋点入库 — POST /public/business-events */
export function ingestBusinessEvent(data) {
  return client.post('/public/business-events', data);
}

/** 业务事件计数 — GET /business-events/count?event=&from=&to= */
export function fetchBusinessEventCount(event, from, to, { systemKey, systemKeys, signal } = {}) {
  return client.get('/business-events/count', {
    params: appendScopeParams(compactQuery({ event, from, to }), { systemKey, systemKeys }),
    signal,
  });
}

// ── External Invocation API（V23 M5/M10 统一外部调用台账）──

/**
 * 外部调用记录 — GET /invocations?category={all|rag|tool|skill|mcp}
 *
 * 注意：axios baseURL 已为 '/api/v1'，故此处路径 '/invocations' 解析为
 * '/api/v1/invocations'，与设计文档 §8.5 后端真实契约一致（原 '/ai/invocations'
 * 会解析为 '/api/v1/ai/invocations' 导致 404）。funnel/accuracy 的 '/ai/...'
 * 路径在 baseURL 下已等价于 '/api/v1/ai/*'，保持不变。
 * 真实 404 由各 TAB 的 mock 兜底（isEmpty → getXMock）覆盖。
 */
export function fetchInvocations(category = 'all', provider, range, { systemKey, systemKeys, signal } = {}) {
  return client.get('/invocations', {
    params: appendScopeParams(compactQuery({ category, provider, range }), { systemKey, systemKeys }),
    signal,
  });
}

// ── Health API ──

export function fetchHealth() {
  return axios.get('/health').then(r => r.data);
}

// ── Alert Rules API ──

/** 获取告警规则列表 — GET /alerts/rules */
export function fetchAlertRules({ systemKey, systemKeys } = {}) {
  const params = appendScopeParams({}, { systemKey, systemKeys });
  return client.get('/alerts/rules', { params: Object.keys(params).length ? params : undefined })
    .then((rules) => (Array.isArray(rules) ? rules.map(normalizeAlertRule) : []));
}

/** 创建告警规则 — POST /alerts/rules */
export function createAlertRule(data) {
  return client.post('/alerts/rules', toAlertRulePayload(data));
}

/** 更新告警规则 — PUT /alerts/rules/{id} */
export function updateAlertRule(id, data) {
  return client.put(`/alerts/rules/${id}`, toAlertRulePayload(data));
}

export function updateAlertRuleSyncMode(id, syncMode) {
  return client.put(`/alerts/rules/${id}/sync-mode`, { syncMode });
}

function toAlertRulePayload(data = {}) {
  const rawThreshold = data.threshold;
  let threshold = null;
  if (rawThreshold !== '' && rawThreshold !== '-' && rawThreshold != null) {
    const parsed = Number(rawThreshold);
    if (Number.isFinite(parsed)) {
      threshold = parsed;
    }
  }
  return {
    ...data,
    ruleName: data.ruleName || data.name,
    metricId: data.metricId ? String(data.metricId).trim() : null,
    operator: data.operator ? String(data.operator).trim() : null,
    threshold,
    enabled: data.enabled ?? data.status !== 'disabled',
    notifyChannels: data.notifyChannels || data.notify,
  };
}

/** 从已发布指标字典同步受管告警规则 — POST /alerts/rules/sync-from-catalog */
export function syncAlertRulesFromCatalog({ dryRun = false, previewRevision } = {}) {
  return client.post('/alerts/rules/sync-from-catalog', null, { params: { dryRun, previewRevision } });
}

/** 手动触发一次立即评估 — POST /alerts/evaluate */
export function evaluateAlertRulesNow(params = {}) {
  return client.post('/alerts/evaluate', null, { params });
}

/** 删除告警规则 — DELETE /alerts/rules/{id} */
export function deleteAlertRule(id) {
  return client.delete(`/alerts/rules/${id}`);
}

/** 获取告警事件 — GET /alerts/events */
export function fetchAlertEvents({ systemKey, systemKeys, ...params } = {}) {
  return client.get('/alerts/events', {
    params: appendScopeParams(params, { systemKey, systemKeys }),
  }).then((payload) => normalizePageEnvelope(payload, normalizeAlertEvent));
}

/** 确认告警事件 — POST /alerts/events/{id}/ack */
export function ackAlertEvent(id, params = {}, note) {
  return client.post(`/alerts/events/${id}/ack`, note == null ? null : { note }, { params })
    .then(normalizeAlertEvent);
}

/** 解决告警事件 — POST /alerts/events/{id}/resolve */
export function resolveAlertEvent(id, params = {}) {
  return client.post(`/alerts/events/${id}/resolve`, null, { params })
    .then(normalizeAlertEvent);
}

// ── Settings API ──

/** 获取系统设置 — GET /settings */
export function fetchAuthorizedSystems(signal) {
  return client.get('/settings/systems', { signal });
}

export function fetchSettings() {
  return client.get('/settings');
}

/** 更新系统设置（脱敏开关等）— PATCH /settings */
export function patchSettings(payload) {
  return client.patch('/settings', payload);
}

/** 获取存储配置（含 redisStatus，用于数据健康三态角标 T-I）— GET /settings/storage */
export function fetchStorageConfig() {
  return client.get('/settings/storage');
}

/** 指标展示配置 — GET /display-config */
export function fetchDisplayConfig() {
  return client.get('/display-config');
}

/** 保存指标展示配置 — PUT /display-config */
export async function saveDisplayConfig(payload) {
  if (payload?.schemaVersion === 2) {
    let capabilities;
    try { capabilities = await client.get('/display-config/capabilities'); } catch {
      throw new Error('Backend v2 support is unavailable. Update and restart the observability backend before saving.');
    }
    if (!capabilities?.schemaVersions?.includes(2)) {
      throw new Error('Backend v2 support is unavailable. Update and restart the observability backend before saving.');
    }
  }
  return client.put('/display-config', payload);
}

// ── Metric Dictionary Governance API ──

export function fetchMetricDictionaryVersions() {
  return client.get('/metric-dictionary/versions');
}

export function fetchMetricDictionaryEntries(params = {}) {
  return client.get('/metric-dictionary/entries', { params, paramsSerializer: { indexes: null } });
}

export function fetchMetricDictionaryFacets() {
  return client.get('/metric-dictionary/facets');
}

export function createMetricDictionaryEntry(entry, revision) {
  return client.post('/metric-dictionary/entries', { entry, revision });
}

export function updateMetricDictionaryEntry(metricId, entry, revision) {
  return client.put(`/metric-dictionary/entries/${encodeURIComponent(metricId)}`, { entry, revision });
}

export function deleteMetricDictionaryEntry(metricId, revision) {
  return client.delete(`/metric-dictionary/entries/${encodeURIComponent(metricId)}`, { params: { revision } });
}

export function validateMetricDictionaryDraft() {
  return client.post('/metric-dictionary/validate');
}

export function fetchMetricDictionaryReleaseCheck() {
  return client.get('/metric-dictionary/release-check');
}

export function resetMetricDictionaryDraft(revision) {
  return client.post('/metric-dictionary/reset', { revision });
}

export function syncMetricDictionaryBaseline(revision) {
  return client.post('/metric-dictionary/sync-baseline', { revision });
}

export function publishMetricDictionaryDraft(revision, changeSummary) {
  return client.post('/metric-dictionary/publish', { revision, changeSummary });
}

export function restoreMetricDictionaryVersion(versionId, revision) {
  return client.post('/metric-dictionary/restore', { versionId, revision });
}

export function validateMetricDictionaryImport(file, revision) {
  const form = new FormData();
  form.append('file', file);
  return client.post('/metric-dictionary/import/validate', form, {
    params: { revision },
    headers: { 'Content-Type': 'multipart/form-data' },
  });
}

export function commitMetricDictionaryImport(jobId, revision) {
  return client.post(`/metric-dictionary/import/${encodeURIComponent(jobId)}/commit`, { revision });
}

export function exportMetricDictionary(params = {}) {
  return client.get('/metric-dictionary/export.xlsx', { params, paramsSerializer: { indexes: null }, responseType: 'blob' });
}

export default client;
