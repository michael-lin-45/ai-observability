import { beforeEach, describe, expect, test, vi } from 'vitest';
import client, {
  fetchAIAccuracyReport,
  fetchAgentPerformance,
  fetchAlertEvents,
  fetchBottlenecks,
  fetchBusinessEventCount,
  fetchClockSkewRejections,
  fetchConversionFunnel,
  fetchInsightCacheStats,
  fetchInsightSnapshot,
  fetchInsightTab,
  fetchInsightsReport,
  fetchInvocations,
  fetchLogs,
  fetchMetricBatch,
  fetchModelCallsSummary,
  fetchRootCause,
  fetchSatisfaction,
  fetchSessionDetail,
  fetchSessions,
  fetchTokenCost,
  fetchTraces,
  refreshInsightSnapshot,
} from '../client';

function envelope(data, meta) {
  return { code: 0, message: 'OK', data, ...(meta ? { meta } : {}) };
}

/**
 * L8 共享范围 — API 层契约（设计 72 §N.7/§N.10.1）：
 * 1. 响应拦截器默认只解包 body.data；includeMeta=true 时保留 { data, meta }。
 * 2. systemKey：batch 走请求体，其余走 query；缺省时不得出现空键。
 * 3. signal：切范围/卸载时中止在途请求，必须透传到 axios config。
 * 4. fetchSessionDetail 支持 { sessionId, systemKey, producer } 三元组定位（§N.7.1），
 *    并保持旧 string 签名可用。
 */
describe('scoped API surface (L8 shared system scope)', () => {
  let adapter;
  let controller;

  test('model calls use only the selected system subset', async () => {
    await fetchModelCallsSummary({ systemKeys: ['sys-b', 'sys-a', 'sys-b'], modelKind: 'RERANK' });
    expect(adapter.mock.calls[0][0].params).toEqual({ systemKeys: ['sys-a', 'sys-b'], modelKind: 'RERANK' });
  });

  beforeEach(() => {
    adapter = vi.fn();
    client.defaults.adapter = adapter;
    document.cookie = 'XSRF-TOKEN=csrf-fixture';
    controller = new AbortController();
    adapter.mockImplementation(async (config) => ({
      config,
      status: 200,
      statusText: 'OK',
      headers: {},
      data: envelope({ ok: true }),
    }));
  });

  const lastCall = () => adapter.mock.calls.at(-1)[0];

  test('response interceptor keeps unwrapping body.data by default (no meta leakage)', async () => {
    adapter.mockImplementation(async (config) => ({
      config,
      status: 200,
      statusText: 'OK',
      headers: {},
      data: envelope({ rows: [1] }, { applied_systems: ['mbank-demo'] }),
    }));

    const result = await client.get('/metrics/realtime');
    expect(result).toEqual({ rows: [1] });
  });

  test('includeMeta=true returns { data, meta } with the raw body.meta', async () => {
    adapter.mockImplementation(async (config) => ({
      config,
      status: 200,
      statusText: 'OK',
      headers: {},
      data: envelope({ rows: [1] }, { applied_systems: ['mbank-demo'], scope_kind: 'single' }),
    }));

    const result = await client.get('/metrics/realtime', { includeMeta: true });
    expect(result).toEqual({
      data: { rows: [1] },
      meta: { applied_systems: ['mbank-demo'], scope_kind: 'single' },
    });
  });

  test('fetchMetricBatch posts systemKey in the body, forwards signal, and surfaces normalized meta', async () => {
    adapter.mockImplementation(async (config) => ({
      config,
      status: 200,
      statusText: 'OK',
      headers: {},
      data: envelope({ results: [] }, { applied_systems: ['mbank-demo'], scope_kind: 'single', catalog_version: 'v9' }),
    }));

    const result = await fetchMetricBatch({
      metricIds: ['M-1'],
      from: '2026-10-03T00:00:00Z',
      to: '2026-10-04T00:00:00Z',
      systemKey: 'mbank-demo',
      signal: controller.signal,
      includeMeta: true,
    });

    const config = lastCall();
    expect(config.method).toBe('post');
    expect(config.url).toBe('/metrics/query/batch');
    expect(JSON.parse(config.data)).toEqual({
      metricIds: ['M-1'],
      from: '2026-10-03T00:00:00Z',
      to: '2026-10-04T00:00:00Z',
      step: '5m',
      systemKey: 'mbank-demo',
    });
    expect(config.signal).toBe(controller.signal);
    expect(result).toEqual({
      data: { results: [] },
      meta: {
        appliedSystems: ['mbank-demo'],
        scopeKind: 'SINGLE',
        catalogVersion: 'v9',
        semanticMappingVersion: null,
      },
    });
  });

  test('fetchMetricBatch omits systemKey when absent and keeps the legacy data-only return', async () => {
    const result = await fetchMetricBatch({ metricIds: ['M-1'], from: 'a', to: 'b' });

    const config = lastCall();
    expect(JSON.parse(config.data)).toEqual({ metricIds: ['M-1'], from: 'a', to: 'b', step: '5m' });
    expect(result).toEqual({ ok: true });
  });

  test('fetchMetricBatch forwards the DEMO window discriminator in the governed request body', async () => {
    await fetchMetricBatch({
      metricIds: ['M-1'],
      from: '2026-10-01T00:00:00Z',
      to: '2026-10-08T00:00:00Z',
      displayWindow: 'DEMO_7D',
      systemKey: 'crm',
    });

    const config = lastCall();
    expect(config.url).toBe('/metrics/query/batch');
    expect(JSON.parse(config.data)).toEqual({
      metricIds: ['M-1'],
      from: '2026-10-01T00:00:00Z',
      to: '2026-10-08T00:00:00Z',
      step: '5m',
      systemKey: 'crm',
      displayWindow: 'DEMO_7D',
    });
  });

  test('fetchSessions sends systemKey as a query param and forwards the abort signal', async () => {
    await fetchSessions({ page: 1, size: 20, systemKey: 'crm', signal: controller.signal });

    const config = lastCall();
    expect(config.url).toBe('/sessions');
    expect(config.params.systemKey).toBe('crm');
    expect(config.params.page).toBe(1);
    expect(config.signal).toBe(controller.signal);
  });

  test.each([fetchSessions, fetchTraces, fetchLogs])('列表includeMeta同时保留分页与范围（两种后端范围落点）', async (fetcher) => {
    for (const embedded of [false, true]) {
      adapter.mockImplementation(async (config) => ({ config, status: 200, statusText: 'OK', headers: {},
        data: envelope({ content: [{ systemKey: 'crm' }], totalElements: 1,
          ...(embedded ? { applied_systems: ['crm'] } : {}) }, embedded ? undefined : { applied_systems: ['crm'] }),
      }));
      const result = await fetcher({ includeMeta: true, systemKey: 'crm' });
      expect(result.data.content).toEqual([{ systemKey: 'crm' }]);
      expect(result.meta.appliedSystems).toEqual(['crm']);
    }
  });

  test('fetchSessions leaves systemKey out when omitted', async () => {
    await fetchSessions({ page: 0 });
    expect(lastCall().params.systemKey).toBeUndefined();
  });

  test('fetchTraces sends systemKey and signal', async () => {
    await fetchTraces({ status: 'ERROR', systemKey: 'crm', signal: controller.signal });

    const config = lastCall();
    expect(config.url).toBe('/traces');
    expect(config.params.systemKey).toBe('crm');
    expect(config.params.statusCode).toBe('ERROR');
    expect(config.signal).toBe(controller.signal);
  });

  test('fetchLogs sends systemKey and signal', async () => {
    await fetchLogs({ level: 'WARN', turnId: 'turn-42', systemKey: 'mbank-demo', signal: controller.signal });

    const config = lastCall();
    expect(config.url).toBe('/logs');
    expect(config.params.systemKey).toBe('mbank-demo');
    expect(config.params.level).toBe('WARN');
    expect(config.params.turnId).toBe('turn-42');
    expect(config.signal).toBe(controller.signal);
  });

  test('fetchSessionDetail resolves a session by the {sessionId, systemKey, producer} triple', async () => {
    await fetchSessionDetail({
      sessionId: 'sess-42',
      systemKey: 'mbank-demo',
      producer: 'producer-a',
      signal: controller.signal,
    });

    const config = lastCall();
    expect(config.url).toBe('/sessions/sess-42');
    expect(config.params).toEqual({ systemKey: 'mbank-demo', producer: 'producer-a' });
    expect(config.signal).toBe(controller.signal);
  });

  test('fetchSessionDetail keeps the legacy bare-string call shape', async () => {
    await fetchSessionDetail('sess-legacy');

    const config = lastCall();
    expect(config.url).toBe('/sessions/sess-legacy');
    expect(config.params).toEqual({});
    expect(config.signal).toBeUndefined();
  });

  test('fetchInvocations appends scope options after positional filters', async () => {
    await fetchInvocations('rag', 'provider-x', '24h', { systemKey: 'crm', signal: controller.signal });

    const config = lastCall();
    expect(config.url).toBe('/invocations');
    expect(config.params).toEqual({ category: 'rag', provider: 'provider-x', range: '24h', systemKey: 'crm' });
    expect(config.signal).toBe(controller.signal);
  });

  test('fetchClockSkewRejections sends systemKey and stays callable without options', async () => {
    await fetchClockSkewRejections({ systemKey: 'mbank-demo', signal: controller.signal });

    let config = lastCall();
    expect(config.url).toBe('/metrics/clock-skew-rejections');
    expect(config.params).toEqual({ systemKey: 'mbank-demo' });
    expect(config.signal).toBe(controller.signal);

    await fetchClockSkewRejections();
    config = lastCall();
    expect(config.params).toEqual({});
    expect(config.signal).toBeUndefined();
  });

  test('v1 insight engine endpoints forward systemKey and signal', async () => {
    await fetchInsightsReport({ systemKey: 'crm', signal: controller.signal });
    let config = lastCall();
    expect(config.url).toBe('/ai/insights-report');
    expect(config.params).toEqual({ systemKey: 'crm' });
    expect(config.signal).toBe(controller.signal);

    await fetchBottlenecks({ systemKey: 'crm', signal: controller.signal });
    config = lastCall();
    expect(config.url).toBe('/ai/insights/bottlenecks');
    expect(config.params).toEqual({ systemKey: 'crm' });
    expect(config.signal).toBe(controller.signal);

    await fetchRootCause('sess-9', { systemKey: 'crm', signal: controller.signal });
    config = lastCall();
    expect(config.url).toBe('/ai/insights/root-cause/sess-9');
    expect(config.params).toEqual({ systemKey: 'crm' });
    expect(config.signal).toBe(controller.signal);
  });

  test('insight snapshot v2 endpoints forward systemKey and signal', async () => {
    await fetchInsightSnapshot({ range: '6h', systemKey: 'crm', signal: controller.signal });
    let config = lastCall();
    expect(config.url).toBe('/ai/insights/v2/overview');
    expect(config.params).toEqual({ range: '6h', systemKey: 'crm' });
    expect(config.signal).toBe(controller.signal);

    await fetchInsightTab('latency', { range: '6h', snapshotId: 'snap-1', systemKey: 'crm', signal: controller.signal });
    config = lastCall();
    expect(config.url).toBe('/ai/insights/v2/tabs/latency');
    expect(config.params).toEqual({ range: '6h', snapshotId: 'snap-1', systemKey: 'crm' });
    expect(config.signal).toBe(controller.signal);

    await refreshInsightSnapshot({ range: '6h', systemKey: 'crm', signal: controller.signal });
    config = lastCall();
    expect(config.method).toBe('post');
    expect(config.url).toBe('/ai/insights/v2/refresh');
    expect(config.params).toEqual({ range: '6h', systemKey: 'crm' });
    expect(config.signal).toBe(controller.signal);

    await fetchInsightCacheStats({ systemKey: 'crm', signal: controller.signal });
    config = lastCall();
    expect(config.url).toBe('/ai/insights/v2/cache');
    expect(config.params).toEqual({ systemKey: 'crm' });
    expect(config.signal).toBe(controller.signal);
  });

  test('passthrough analytics endpoints keep forwarding systemKey inside params', async () => {
    const cases = [
      ['satisfaction', () => fetchSatisfaction({ systemKey: 'crm', window: '24h' }), '/ai/satisfaction'],
      ['accuracy-report', () => fetchAIAccuracyReport({ systemKey: 'crm' }), '/ai/accuracy-report'],
      ['agent-performance', () => fetchAgentPerformance({ systemKey: 'crm', dimension: 'agent' }), '/ai/agent-performance'],
      ['token-cost', () => fetchTokenCost({ systemKey: 'crm', type: 'trend' }), '/ai/token-cost'],
      ['conversion-funnel', () => fetchConversionFunnel({ systemKey: 'crm' }), '/ai/conversion-funnel'],
      ['alert-events', () => fetchAlertEvents({ systemKey: 'crm', page: 0, size: 10 }), '/alerts/events'],
      ['business-event-count', () => fetchBusinessEventCount('login', 'a', 'b', { systemKey: 'crm' }), '/business-events/count'],
    ];

    for (const [name, invoke, url] of cases) {
      await invoke();
      const config = lastCall();
      expect(config.url, name).toBe(url);
      expect(config.params.systemKey, name).toBe('crm');
    }
  });
});
