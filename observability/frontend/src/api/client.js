import axios from 'axios';
import {
  normalizeAlertEvent,
  normalizeAlertRule,
  normalizeInsightPayload,
  normalizePageEnvelope,
  normalizeSessionDetail,
  normalizeTraceDetail,
} from './normalizers';
import { compactQuery, resolveListPage } from '../utils/listQuery';

/**
 * Axios 实例 — 统一后端 API 调用
 *
 * baseURL: /api/v1 (Vite proxy → http://127.0.0.1:9090)
 * 自动包装 ApiResponse 格式 { code, message, data }
 */
const client = axios.create({
  baseURL: '/api/v1',
  timeout: 30000,
  headers: {
    'Content-Type': 'application/json',
  },
});

// 响应拦截器：统一解包 ApiResponse
client.interceptors.response.use(
  (response) => {
    const body = response.data;
    if (body && typeof body.code === 'number') {
      if (body.code === 0) {
        return body.data;
      }
      return Promise.reject(new Error(body.message || `API error code=${body.code}`));
    }
    return body;
  },
  (error) => {
    console.error('[API] Request failed:', error.message);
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

/** 目录稳定 ID 批量查询 — POST /metrics/query/batch */
export function fetchMetricBatch({ metricIds, from, to, step = '5m' }) {
  return client.post('/metrics/query/batch', { metricIds, from, to, step });
}

// ── Trace API ──

export function fetchTraces(params = {}) {
  const { from, intent, limit = 500, userId, sessionId, traceId, status, agent, page, size = 10 } = params;
  return client.get('/traces', {
    params: compactQuery({
      from, intent, limit, userId, sessionId, traceId, statusCode: status, agent,
      page: resolveListPage(page), size,
    }),
  }).then(normalizePageEnvelope);
}

/** 链路存储轻量探针 — 不触发分页、计数或 Trace VO 组装。 */
export function fetchTraceHealth() {
  return client.get('/traces/health');
}

export function fetchTraceDetail(traceId) {
  return client.get(`/traces/${encodeURIComponent(traceId)}`).then(normalizeTraceDetail);
}

// ── Session API ──

export function fetchSessions(params = {}) {
  const { userId, sessionId, channel, intent, agent, status, page, size = 10 } = params;
  return client.get('/sessions', {
    params: compactQuery({
      userId, sessionId, channel, intent, agentLevel: agent, status,
      page: resolveListPage(page), size,
    }),
  }).then(normalizePageEnvelope);
}

export function fetchSessionDetail(sessionId) {
  return client.get(`/sessions/${encodeURIComponent(sessionId)}`).then(normalizeSessionDetail);
}

// ── Logs API ──

export function fetchLogs({ from, to, level, traceId, q, userId, sessionId, page, size } = {}) {
  return client.get('/logs', {
    params: { from, to, level, traceId, q, userId, sessionId, page, size },
  }).then(normalizePageEnvelope);
}

// ── AI Insights API ──

/** 统一准确率分析报告 — GET /ai/accuracy-report（趋势+改写表+根因+混淆矩阵） */
export function fetchAIAccuracyReport(params = {}) {
  return client.get('/ai/accuracy-report', { params });
}

/** Agent/LLM 性能 — GET /ai/agent-performance?dimension=agent|llm */
export function fetchAgentPerformance(params = {}) {
  return client.get('/ai/agent-performance', { params });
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

/** 提交满意度评价 — POST /ai/satisfaction */
export function submitSatisfaction(data) {
  return client.post('/ai/satisfaction', data);
}

// ── Insights Engine API（诊断驾驶舱 / 智能洞察 T-H 数据源）──

/** 聚合洞察报告（带缓存）— GET /ai/insights-report */
export function fetchInsightsReport() {
  return client.get('/ai/insights-report').then(normalizeInsightPayload);
}

/** 性能 / 准确率 / 转化瓶颈（L1）— GET /ai/insights/bottlenecks */
export function fetchBottlenecks() {
  return client.get('/ai/insights/bottlenecks').then(normalizeInsightPayload);
}

/** 慢会话根因（L2）— GET /ai/insights/root-cause/{sessionId} */
export function fetchRootCause(sessionId) {
  return client.get(`/ai/insights/root-cause/${encodeURIComponent(sessionId)}`).then(normalizeInsightPayload);
}

/** 不满意会话共性聚类（L2）— GET /ai/insights/unsatisfied */
export function fetchUnsatisfied() {
  return client.get('/ai/insights/unsatisfied').then(normalizeInsightPayload);
}

/** 转化漏斗（L1）— GET /ai/insights/conversion */
export function fetchInsightsConversion() {
  return client.get('/ai/insights/conversion').then(normalizeInsightPayload);
}

/** 优化建议 Top10（L2）— GET /ai/insights/actions */
export function fetchInsightsActions() {
  return client.get('/ai/insights/actions').then(normalizeInsightPayload);
}

/** 清缓存重算 — POST /ai/insights/refresh */
export function refreshInsights() {
  return client.post('/ai/insights/refresh');
}

// ── Business Events API（V23 M1/M2 真实业务埋点）──

/** 业务埋点入库 — POST /business-events */
export function ingestBusinessEvent(data) {
  return client.post('/business-events', data);
}

/** 业务事件计数 — GET /business-events/count?event=&from=&to= */
export function fetchBusinessEventCount(event, from, to) {
  return client.get('/business-events/count', {
    params: { event, from, to },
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
export function fetchInvocations(category = 'all', provider, range) {
  return client.get('/invocations', {
    params: { category, provider, range },
  });
}

// ── Health API ──

export function fetchHealth() {
  return axios.get('/health').then(r => r.data);
}

// ── Alert Rules API ──

/** 获取告警规则列表 — GET /alerts/rules */
export function fetchAlertRules() {
  return client.get('/alerts/rules').then((rules) => (Array.isArray(rules) ? rules.map(normalizeAlertRule) : []));
}

/** 创建告警规则 — POST /alerts/rules */
export function createAlertRule(data) {
  return client.post('/alerts/rules', toAlertRulePayload(data));
}

/** 更新告警规则 — PUT /alerts/rules/{id} */
export function updateAlertRule(id, data) {
  return client.put(`/alerts/rules/${id}`, toAlertRulePayload(data));
}

function toAlertRulePayload(data = {}) {
  return {
    ...data,
    ruleName: data.ruleName || data.name,
    enabled: data.enabled ?? data.status !== 'disabled',
    notifyChannels: data.notifyChannels || data.notify,
  };
}

/** 删除告警规则 — DELETE /alerts/rules/{id} */
export function deleteAlertRule(id) {
  return client.delete(`/alerts/rules/${id}`);
}

/** 获取告警事件 — GET /alerts/events */
export function fetchAlertEvents(params = {}) {
  return client.get('/alerts/events', { params })
    .then((payload) => normalizePageEnvelope(payload, normalizeAlertEvent));
}

// ── Settings API ──

/** 获取系统设置 — GET /settings */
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
export function saveDisplayConfig(payload) {
  return client.put('/display-config', payload);
}

// ── Metric Dictionary Governance API ──

export function fetchMetricDictionaryVersions() {
  return client.get('/metric-dictionary/versions');
}

export function fetchMetricDictionaryEntries(params = {}) {
  return client.get('/metric-dictionary/entries', { params });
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
  return client.get('/metric-dictionary/export.xlsx', { params, responseType: 'blob' });
}

export default client;
