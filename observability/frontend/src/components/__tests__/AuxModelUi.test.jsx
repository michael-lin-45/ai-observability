import React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const mocks = vi.hoisted(() => ({
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
  fetchModelCallsSummary: vi.fn(),
  fetchGraphDefinition: vi.fn(),
  performance: vi.fn(),
}));

vi.mock('../../hooks/useInsightPerformance', () => ({ default: (...args) => mocks.performance(...args) }));
vi.mock('../charts/EChart', () => ({ default: () => <div data-testid="echart-stub" /> }));
vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchInsightSnapshot: mocks.fetchInsightSnapshot,
    refreshInsightSnapshot: mocks.refreshInsightSnapshot,
    fetchInsightTab: mocks.fetchInsightTab,
    fetchModelCallsSummary: mocks.fetchModelCallsSummary,
    fetchGraphDefinition: mocks.fetchGraphDefinition,
  };
});

import {
  SPAN_KIND_META,
  getSpanPresentation,
  safeAttributeEntries,
} from '../../utils/observabilityView';
import { toTvdType, collectedSpanRecord } from '../trace-detail/tvdModel';
import { TVD_KIND, TVD_KIND_GROUPS } from '../trace-detail/tvdTokens';
import TraceDetailDrawer from '../trace-detail/TraceDetailDrawer';
import AuxModelSummarySection from '../AuxModelSummarySection';
import AgentPerfTab from '../../pages/AgentPerfTab';
import TokenCostTab from '../../pages/TokenCostTab';
import { InsightSnapshotProvider } from '../../context/InsightSnapshotContext';

const SNAP_ID = 'snap-aux-test-24h-1700000000';
const SNAP_WINDOW = { range: '24h', from: '2026-12-24T00:00:00Z', to: '2026-12-25T00:00:00Z', step: '5m' };

function makeOverview() {
  return {
    snapshotId: SNAP_ID,
    window: SNAP_WINDOW,
    catalogVersion: 'cat-v1',
    sourceSha256: 'sha-test',
    ruleVersion: 'rule-v1',
    generatedAt: '2026-12-25T00:00:00Z',
    coverage: [],
    dataReadiness: { withValue: 1, ruleDefined: 0, waiting: 0 },
    topInsights: [],
    historicalReferences: [],
    dataBacklog: { total: 1, bucketed: 1, autoJudged: 0, unclassified: 0, buckets: [] },
  };
}

function makeSlice(tabKey) {
  return {
    snapshotId: SNAP_ID,
    tabKey,
    window: SNAP_WINDOW,
    dataReadiness: { ruleDefined: 0 },
    metrics: [],
    sliceMetrics: [],
    historicalReferences: [],
  };
}

function makeSummary(overrides = {}) {
  return {
    dataScope: 'COLLECTED_CALLS',
    modelKind: 'ALL',
    appliedSystems: ['demo-sys'],
    from: SNAP_WINDOW.from,
    to: SNAP_WINDOW.to,
    groups: {
      GENERATION: {
        kind: 'GENERATION',
        logicalCalls: 4,
        physicalAttempts: 4,
        retryCount: 0,
        failedCalls: 0,
        degradedEmptyCount: 0,
        terminalDefinition: 'GEN_STATUS',
        failureRate: 0,
        latencySamples: 4,
        latencyP50Ms: 420,
        latencyP95Ms: 880,
        usageCoverage: { reportedCount: 4, totalCalls: 4, ratio: 1, label: '4/4', measuredCount: 4, partialCount: 0, unreportedCount: 0, invalidCount: 0 },
        inputTokens: 1200,
        outputTokens: 300,
        totalTokens: 1500,
        partialReportedTotalTokens: null,
        totalTokensStatus: 'COMPLETE',
        unit: 'tokens',
      },
      EMBEDDING: {
        kind: 'EMBEDDING',
        logicalCalls: 3,
        physicalAttempts: 4,
        retryCount: 1,
        failedCalls: 1,
        degradedEmptyCount: 0,
        terminalDefinition: 'HTTP_FINAL',
        failureRate: 1 / 3,
        latencySamples: 3,
        latencyP50Ms: 45,
        latencyP95Ms: 120,
        usageCoverage: { reportedCount: 2, totalCalls: 3, ratio: 2 / 3, label: '2/3', measuredCount: 2, partialCount: 0, unreportedCount: 1, invalidCount: 0 },
        inputTokens: 320,
        outputTokens: null,
        totalTokens: null,
        partialReportedTotalTokens: 320,
        totalTokensStatus: 'PARTIAL',
        unit: 'tokens',
      },
      RERANK: {
        kind: 'RERANK',
        logicalCalls: 2,
        physicalAttempts: 2,
        retryCount: 0,
        failedCalls: 0,
        degradedEmptyCount: 1,
        terminalDefinition: 'SCORE_OR_EMPTY',
        failureRate: 0,
        latencySamples: 2,
        latencyP50Ms: 30,
        latencyP95Ms: 55,
        usageCoverage: { reportedCount: 0, totalCalls: 2, ratio: 0, label: '0/2', measuredCount: 0, partialCount: 0, unreportedCount: 1, invalidCount: 1 },
        inputTokens: null,
        outputTokens: null,
        totalTokens: null,
        partialReportedTotalTokens: null,
        totalTokensStatus: 'INVALID',
        unit: null,
      },
      RECOMMENDATION: {
        kind: 'RECOMMENDATION',
        logicalCalls: 1,
        physicalAttempts: 1,
        retryCount: 0,
        failedCalls: 0,
        degradedEmptyCount: 0,
        terminalDefinition: 'RANKED_OR_EMPTY',
        failureRate: 0,
        latencySamples: 1,
        latencyP50Ms: 80,
        latencyP95Ms: 80,
        usageCoverage: { reportedCount: 0, totalCalls: 1, ratio: 0, label: '0/1', measuredCount: 0, partialCount: 0, unreportedCount: 1, invalidCount: 0 },
        inputTokens: null,
        outputTokens: null,
        totalTokens: null,
        partialReportedTotalTokens: null,
        totalTokensStatus: 'UNREPORTED',
        unit: null,
      },
    },
    all: {
      logicalCalls: 10,
      physicalAttempts: 11,
      retryCount: 1,
      failedCalls: 1,
      degradedEmptyCount: 1,
      terminalDefinition: 'MIXED',
      failureRateComparable: false,
      failureRate: null,
      latencySamples: 10,
      latencyP50Ms: 80,
      latencyP95Ms: 880,
      usageCoverage: { reportedCount: 6, totalCalls: 10, ratio: 0.6, label: '6/10', measuredCount: 6, partialCount: 0, unreportedCount: 3, invalidCount: 1 },
      hybridTokenTotal: null,
      tokenAggregationNote: 'Different model kinds are reported separately.',
    },
    gaps: [
      { code: 'UNREPORTED_USAGE', kind: 'EMBEDDING', count: 1, message: '1 call missing usage' },
      { code: 'INVALID_USAGE', kind: 'RERANK', count: 1, message: '1 call reported invalid usage' },
      { code: 'TOKEN_TOTAL_INCOMPLETE', kind: 'EMBEDDING', count: 1, message: 'Partial total only' },
      { code: 'QUALITY_LABELS_MISSING', kind: 'RECOMMENDATION', count: 1, message: 'No ground truth labels' },
    ],
    calls: [
      {
        traceId: 'trace-aux-1',
        spanId: 'span-emb-1',
        parentSpanId: 'node-ret-1',
        nodeSpanId: 'node-ret-1',
        systemKey: 'demo-sys',
        kind: 'EMBEDDING',
        operation: 'embed_batch',
        model: 'embed-model-v1',
        version: 'v1.2',
        startTime: '2026-12-24T12:00:00Z',
        durationMs: 45,
        outcome: 'OK',
        statusCode: 'OK',
        failed: false,
        degradedEmpty: false,
        attemptCount: 2,
        retryCount: 1,
        childHttpAttemptCount: 2,
        failedHttpAttemptCount: 1,
        itemCount: 8,
        candidateCount: null,
        resultCount: null,
        usageState: 'MEASURED',
        inputTokens: 160,
        outputTokens: null,
        totalTokens: 160,
        unit: 'tokens',
        usageReason: null,
        errorCode: null,
      },
      {
        traceId: 'trace-aux-1',
        spanId: 'span-rr-1',
        parentSpanId: 'node-ret-1',
        nodeSpanId: 'node-ret-1',
        systemKey: 'demo-sys',
        kind: 'RERANK',
        operation: 'rerank_docs',
        model: 'rerank-model-v2',
        version: 'v2.0',
        startTime: '2026-12-24T12:00:01Z',
        durationMs: 30,
        outcome: 'OK',
        statusCode: 'OK',
        failed: false,
        degradedEmpty: true,
        attemptCount: 1,
        retryCount: 0,
        childHttpAttemptCount: 0,
        failedHttpAttemptCount: 0,
        itemCount: null,
        candidateCount: 20,
        resultCount: 0,
        usageState: 'INVALID',
        inputTokens: null,
        outputTokens: null,
        totalTokens: null,
        unit: null,
        usageReason: 'NEGATIVE_VALUE',
        errorCode: null,
      },
      {
        traceId: 'trace-aux-1',
        spanId: 'span-rec-1',
        parentSpanId: 'node-rec-1',
        nodeSpanId: 'node-rec-1',
        systemKey: 'demo-sys',
        kind: 'RECOMMENDATION',
        operation: 'rank_items',
        model: 'ranker-v1',
        version: '2026-12',
        startTime: '2026-12-24T12:00:02Z',
        durationMs: 80,
        outcome: 'OK',
        statusCode: 'OK',
        failed: false,
        degradedEmpty: false,
        attemptCount: 1,
        retryCount: 0,
        childHttpAttemptCount: 0,
        failedHttpAttemptCount: 0,
        itemCount: null,
        candidateCount: 12,
        resultCount: 3,
        usageState: 'UNREPORTED',
        inputTokens: null,
        outputTokens: null,
        totalTokens: null,
        unit: null,
        usageReason: 'PROVIDER_OMITTED',
        errorCode: null,
      },
    ],
    ...overrides,
  };
}

function makeTrace(withAux = true) {
  return {
    traceId: 'trace-aux-1',
    systemKey: 'demo-sys',
    statusCode: 'OK',
    durationMs: 500,
    totalDurationMs: 500,
    e2eFirstMs: 250,
    spanTree: [
      {
        spanId: 'root-1',
        parentSpanId: null,
        spanKind: 'GRAPH_RUN',
        operationName: 'agent.graph.run demo',
        durationMs: 500,
        statusCode: 'OK',
        attributes: {},
        children: [
          {
            spanId: 'node-ret-1',
            parentSpanId: 'root-1',
            spanKind: 'GRAPH_NODE',
            nodeId: 'retrieve_step',
            operationName: 'agent.graph.node retrieve_step',
            durationMs: 200,
            statusCode: 'OK',
            attributes: {},
            children: [
              {
                spanId: 'span-emb-1',
                parentSpanId: 'node-ret-1',
                spanKind: 'EMBEDDING',
                operationName: 'embed_batch',
                durationMs: 45,
                statusCode: 'OK',
                attributes: { 'ai.aux.model': 'embed-model-v1', 'ai.aux.operation': 'embed_batch', 'ai.aux.item_count': 8 },
                children: [],
              },
              {
                spanId: 'span-rr-1',
                parentSpanId: 'node-ret-1',
                spanKind: 'RERANK',
                operationName: 'rerank_docs',
                durationMs: 30,
                statusCode: 'OK',
                attributes: { 'ai.aux.model': 'rerank-model-v2', 'ai.aux.candidate_count': 20, 'ai.aux.result_count': 0 },
                children: [],
              },
            ],
          },
          {
            spanId: 'node-rec-1',
            parentSpanId: 'root-1',
            spanKind: 'GRAPH_NODE',
            nodeId: 'recommend_step',
            operationName: 'agent.graph.node recommend_step',
            durationMs: 120,
            statusCode: 'OK',
            attributes: {},
            children: [
              {
                spanId: 'span-rec-1',
                parentSpanId: 'node-rec-1',
                spanKind: 'RECOMMENDATION',
                operationName: 'rank_items',
                durationMs: 80,
                statusCode: 'OK',
                attributes: { 'ai.aux.model': 'ranker-v1', 'ai.aux.candidate_count': 12, 'ai.aux.result_count': 3 },
                children: [],
              },
            ],
          },
        ],
      },
    ],
    waterfallSpans: [
      { spanId: 'root-1', startOffsetMs: 0, durationMs: 500 },
      { spanId: 'node-ret-1', startOffsetMs: 10, durationMs: 200 },
      { spanId: 'span-emb-1', startOffsetMs: 20, durationMs: 45 },
      { spanId: 'span-rr-1', startOffsetMs: 80, durationMs: 30 },
      { spanId: 'node-rec-1', startOffsetMs: 220, durationMs: 120 },
      { spanId: 'span-rec-1', startOffsetMs: 230, durationMs: 80 },
    ],
    auxModelCalls: withAux ? makeSummary().calls : [],
    auxModelSummary: withAux ? makeSummary({
      all: { ...makeSummary().all, usageCoverage: { reportedCount: 1, totalCalls: 3, ratio: 1 / 3, label: '1/3' } },
    }) : null,
  };
}

describe('Auxiliary Model Observability — Utils & TVD Mapping (A01/A06)', () => {
  it('SPAN_KIND_META and getSpanPresentation support EMBEDDING, RERANK, RECOMMENDATION', () => {
    expect(SPAN_KIND_META.EMBEDDING.label).toBe('向量模型');
    expect(SPAN_KIND_META.RERANK.label).toBe('精排模型');
    expect(SPAN_KIND_META.RECOMMENDATION.label).toBe('推荐模型');

    expect(getSpanPresentation({
      spanKind: 'EMBEDDING',
      operationName: 'op-fallback',
      attributes: { 'ai.aux.model': 'embed-v1' },
    }).title).toBe('embed-v1');

    expect(getSpanPresentation({
      spanKind: 'RERANK',
      operationName: 'op-fallback',
      attributes: { 'ai.aux.operation': 'rerank-op' },
    }).title).toBe('rerank-op');

    expect(getSpanPresentation({
      spanKind: 'RECOMMENDATION',
      operationName: 'rank-default',
      attributes: {},
    }).title).toBe('rank-default');
  });

  it('safeAttributeEntries allows only safe ai.aux.* keys and strips sensitive payloads', () => {
    const entries = Object.fromEntries(safeAttributeEntries({
      'ai.aux.kind': 'RERANK',
      'ai.aux.operation': 'rerank_docs',
      'ai.aux.model': 'rerank-v2',
      'ai.aux.version': '2.0',
      'ai.aux.outcome': 'OK',
      'ai.aux.attempt_count': '1',
      'ai.aux.item_count': '4',
      'ai.aux.candidate_count': '20',
      'ai.aux.result_count': '5',
      'ai.aux.usage_state': 'UNREPORTED',
      'ai.aux.input_tokens': '100',
      'ai.aux.output_tokens': '0',
      'ai.aux.total_tokens': '100',
      'ai.aux.unit': 'tokens',
      // Must be stripped:
      'ai.aux.prompt': 'secret user query',
      'ai.aux.vector': '[0.1, 0.2]',
      'ai.aux.candidate_ids': '["id1","id2"]',
      'http.request.header.authorization': 'Bearer sk-1234567890',
    }));

    expect(entries['ai.aux.kind']).toBe('RERANK');
    expect(entries['ai.aux.model']).toBe('rerank-v2');
    expect(entries['ai.aux.unit']).toBe('tokens');
    expect(entries['ai.aux.prompt']).toBeUndefined();
    expect(entries['ai.aux.vector']).toBeUndefined();
    expect(entries['ai.aux.candidate_ids']).toBeUndefined();
    expect(entries['http.request.header.authorization']).toBeUndefined();
  });

  it('toTvdType, collectedSpanRecord, and TVD_KIND distinguish auxiliary model types', () => {
    expect(toTvdType('EMBEDDING')).toBe('embedding');
    expect(toTvdType('RERANK')).toBe('rerank');
    expect(toTvdType('RECOMMENDATION')).toBe('recommendation');
    expect(collectedSpanRecord({ spanId: 'e1', spanKind: 'EMBEDDING' }).type).toBe('embedding');
    expect(collectedSpanRecord({ spanId: 'r1', spanKind: 'RERANK' }).type).toBe('rerank');
    expect(collectedSpanRecord({ spanId: 'c1', spanKind: 'RECOMMENDATION' }).type).toBe('recommendation');
    expect(TVD_KIND.rerank).toBeTruthy();
    expect(TVD_KIND.recommendation).toBeTruthy();
    const aiGroup = TVD_KIND_GROUPS.find((g) => g.title === 'AI 调用');
    expect(aiGroup.kinds).toContain('embedding');
    expect(aiGroup.kinds).toContain('rerank');
    expect(aiGroup.kinds).toContain('recommendation');
  });
});

describe('Auxiliary Model Observability — TraceDetailDrawer (A06)', () => {
  beforeEach(() => {
    window.location.hash = '';
    setObsDisplayOptions({ showDiagnostics: true });
  });
  afterEach(() => setObsDisplayOptions({}));
  it('hides the auxiliary strip outside diagnostics', () => {
    setObsDisplayOptions({});
    render(<TraceDetailDrawer trace={makeTrace(true)} visible onClose={() => {}} />);
    expect(screen.queryByTestId('tvd-aux-section')).not.toBeInTheDocument();
  });

  it.each([['MEASURED',1],['UNREPORTED',0]])('keeps generation, auxiliary and combined denominators separate (%s)', (state,n) => {
    const trace = makeTrace(true);
    const call = {...trace.auxModelCalls[0],usageState:state};
    trace.auxModelCalls=[call,{...call}];
    trace.auxModelSummary={
      groups:{GENERATION:{usageCoverage:{reportedCount:3,totalCalls:3}}},
      all:{usageCoverage:{reportedCount:3+n,totalCalls:4}},
    };
    render(<TraceDetailDrawer trace={trace} visible onClose={()=>{}} />);
    expect(screen.getByTestId('tvd-aux-coverage')).toHaveTextContent(n+'/1');
    const header=screen.getByTestId('tvd-aux-toggle');
    expect(header).toHaveTextContent('3/3');
    expect(header).toHaveTextContent((3+n)+'/4');
  });

  it('shows control and business tokens independently of auxiliary calls', () => {
    const trace = {...makeTrace(false), modelTokenSplit:{control:2424, business:638, total:3062}};
    render(<TraceDetailDrawer trace={trace} visible onClose={() => {}} />);
    const label = screen.getByTestId('trace-token-split');
    expect(label).toHaveTextContent('3,062');
    expect(label).toHaveTextContent('2,424');
    expect(label).toHaveTextContent('638');
  });

  it('hides aux section when trace has no auxModelCalls', () => {
    render(<TraceDetailDrawer trace={makeTrace(false)} visible onClose={() => {}} />);
    expect(screen.queryByTestId('tvd-aux-section')).not.toBeInTheDocument();
  });

  it('renders collapsible aux section with honest usage states and working jump buttons', () => {
    render(<TraceDetailDrawer trace={makeTrace(true)} visible onClose={() => {}} />);
    const toggle = screen.getByTestId('tvd-aux-toggle');
    expect(screen.getByTestId('tvd-aux-scope')).toHaveTextContent('已采集调用');
    expect(screen.getByTestId('tvd-aux-coverage')).toHaveTextContent('1/3');
    expect(screen.queryByTestId('tvd-aux-body')).not.toBeInTheDocument();

    fireEvent.click(toggle);
    expect(screen.getByTestId('tvd-aux-body')).toBeInTheDocument();

    // MEASURED call
    expect(screen.getByTestId('tvd-aux-row-0')).toHaveTextContent('向量模型');
    expect(screen.getByTestId('tvd-aux-row-0')).toHaveTextContent('embed-model-v1');
    expect(screen.getByTestId('tvd-aux-usage-0')).toHaveTextContent('160 / — / 160 tokens');
    expect(screen.getByTestId('tvd-aux-row-0')).toHaveTextContent('HTTP 2');

    // INVALID call — NEVER displays 0!
    expect(screen.getByTestId('tvd-aux-usage-1')).toHaveTextContent('无效');
    expect(screen.getByTestId('tvd-aux-row-1')).toHaveTextContent('降级空');

    // UNREPORTED call — NEVER displays 0!
    expect(screen.getByTestId('tvd-aux-usage-2')).toHaveTextContent('未上报');

    // Jump to span updates selected inspector span id
    fireEvent.click(screen.getByTestId('tvd-aux-jump-span-1'));
    expect(screen.getByTestId('tvd-span-id')).toHaveTextContent('span-rr-1');

    // Jump to parent node updates selected inspector span id
    fireEvent.click(screen.getByTestId('tvd-aux-jump-node-2'));
    expect(screen.getByTestId('tvd-span-id')).toHaveTextContent('node-rec-1');
  });
});

describe('Auxiliary Model Observability — AgentPerfTab & TokenCostTab (A05/A08/X05)', () => {
  beforeEach(() => {
    mocks.fetchInsightSnapshot.mockReset();
    mocks.refreshInsightSnapshot.mockReset();
    mocks.fetchInsightTab.mockReset();
    mocks.fetchModelCallsSummary.mockReset();
    mocks.performance.mockReset();

    mocks.fetchInsightSnapshot.mockResolvedValue(makeOverview());
    mocks.fetchInsightTab.mockImplementation((tabKey) => Promise.resolve(makeSlice(tabKey)));
    mocks.performance.mockReturnValue({ rows: [], loading: false, error: false, usageByIntent: [], kpis: null });
    mocks.fetchModelCallsSummary.mockResolvedValue({ data: makeSummary(), meta: { applied_systems: ['demo-sys'], scope_kind: 'SINGLE' } });
  });

  it('AgentPerfTab uses one dimension row and loads auxiliary calls on demand', async () => {
    render(
      <InsightSnapshotProvider range="24h">
        <AgentPerfTab />
      </InsightSnapshotProvider>,
    );

    await waitFor(() => {
      expect(screen.getByTestId('perf-dim-agent').getAttribute('data-active')).toBe('1');
    });
    expect(mocks.fetchModelCallsSummary).not.toHaveBeenCalled();

    for (const key of ['generation', 'embedding', 'rerank', 'recommendation']) {
      expect(screen.queryByTestId('perf-model-tab-' + key)).toBeNull();
    }
    fireEvent.click(screen.getByTestId('perf-model-tab-aux'));
    await screen.findByTestId('aux-perf-groups-table');
    expect(screen.queryByTestId('aux-perf-row-generation')).toBeNull();
    // Switch to ALL calls
    fireEvent.click(screen.getByTestId('perf-model-tab-all'));
    await waitFor(() => {
      expect(screen.getByTestId('aux-perf-panel')).toBeInTheDocument();
      expect(screen.getByTestId('aux-data-scope-badge')).toHaveTextContent('已采集调用');
    });
    expect(screen.getByTestId('aux-overall-failure-rate')).toHaveTextContent('不可混算');
    expect(screen.getByTestId('aux-overall-latency')).toHaveTextContent('80ms / 880ms');
    expect(screen.getByTestId('aux-overall-coverage')).toHaveTextContent('6/10');
    expect(screen.getByTestId('aux-gap-quality_labels_missing')).toBeInTheDocument();
    expect(screen.getByTestId('aux-gap-unreported_usage')).toBeInTheDocument();
    expect(screen.getByTestId('aux-gap-invalid_usage')).toBeInTheDocument();
    expect(screen.getByTestId('aux-gap-token_total_incomplete')).toBeInTheDocument();
  });

  it('AgentPerfTab shows comparable summed failure rate when failureRateComparable is true and clean empty state when 0 calls', async () => {
    mocks.fetchModelCallsSummary.mockResolvedValueOnce({
      data: makeSummary({
        all: {
          ...makeSummary().all,
          failureRateComparable: true,
          failureRate: 0.25,
        },
      }),
    });

    const { rerender } = render(
      <AuxModelSummarySection mode="performance" modelView="ALL" windowRange={SNAP_WINDOW} enabled />,
    );
    await waitFor(() => {
      expect(screen.getByTestId('aux-overall-failure-rate')).toHaveTextContent('25.0%');
    });

    mocks.fetchModelCallsSummary.mockResolvedValueOnce({
      data: {
        dataScope: 'COLLECTED_CALLS',
        modelKind: 'RERANK',
        groups: {},
        all: {
          logicalCalls: 0,
          physicalAttempts: 0,
          retryCount: 0,
          failedCalls: 0,
          degradedEmptyCount: 0,
          failureRateComparable: true,
          failureRate: null,
          latencySamples: 0,
          latencyP50Ms: null,
          latencyP95Ms: null,
          usageCoverage: { reportedCount: 0, totalCalls: 0, ratio: null, label: '0/0' },
          hybridTokenTotal: null,
        },
        gaps: [],
        calls: [],
      },
    });
    rerender(<AuxModelSummarySection mode="performance" modelView="RERANK" windowRange={SNAP_WINDOW} enabled />);
    await waitFor(() => {
      expect(screen.getByTestId('aux-perf-empty')).toBeInTheDocument();
    });
    expect(screen.getByTestId('aux-perf-empty').textContent).not.toContain('0ms');
    expect(screen.getByTestId('aux-perf-empty').textContent).not.toContain('0.0%');
  });

  it('X05: aborts stale request and prevents late response from leaking across tab switches', async () => {
    let resolveFirst;
    let firstSignal;
    mocks.fetchModelCallsSummary.mockImplementation(({ modelKind, signal }) => {
      if (modelKind === 'EMBEDDING') {
        firstSignal = signal;
        return new Promise((resolve) => { resolveFirst = resolve; });
      }
      return Promise.resolve({
        data: makeSummary({
          modelKind: 'RERANK',
          groups: { RERANK: makeSummary().groups.RERANK },
          calls: [makeSummary().calls[1]],
        }),
      });
    });

    const { rerender } = render(
      <AuxModelSummarySection mode="performance" modelView="EMBEDDING" windowRange={SNAP_WINDOW} enabled />,
    );
    expect(mocks.fetchModelCallsSummary).toHaveBeenCalledTimes(1);

    rerender(<AuxModelSummarySection mode="performance" modelView="RERANK" windowRange={SNAP_WINDOW} enabled />);
    expect(firstSignal.aborted).toBe(true);

    await waitFor(() => {
      expect(screen.getByTestId('aux-perf-row-rerank')).toBeInTheDocument();
    });

    // Late resolve from stale EMBEDDING request must NOT leak onto RERANK view
    resolveFirst({ data: makeSummary({ modelKind: 'EMBEDDING' }) });
    await Promise.resolve();
    expect(screen.queryByTestId('aux-perf-row-embedding')).not.toBeInTheDocument();
    expect(screen.getByTestId('aux-perf-row-rerank')).toBeInTheDocument();
  });

  it('TokenCostTab keeps auxiliary tokens separated, never mixes hybrid totals, never shows cost, and never fakes 0', async () => {
    render(
      <InsightSnapshotProvider range="24h">
        <TokenCostTab />
      </InsightSnapshotProvider>,
    );

    await waitFor(() => {
      expect(screen.getByTestId('aux-token-table')).toBeInTheDocument();
    });
    const panel = screen.getByTestId('aux-token-panel');
    expect(within(panel).getByTestId('aux-data-scope-badge')).toHaveTextContent('已采集调用');
    expect(within(panel).getByTestId('aux-token-separation-note')).toHaveTextContent('不与正文 LLM 混算总 Token');
    expect(within(panel).getByTestId('aux-hybrid-null-note')).toHaveTextContent('未合并');

    // EMBEDDING partial total clearly labeled
    expect(within(panel).getByTestId('aux-token-row-embedding')).toHaveTextContent('2/3');
    expect(within(panel).getByTestId('aux-token-row-embedding')).toHaveTextContent('320（仅已上报部分）');

    // RERANK invalid -> 无效, never 0
    expect(within(panel).getByTestId('aux-token-row-rerank')).toHaveTextContent('无效');
    expect(within(panel).getByTestId('aux-token-row-rerank')).toHaveTextContent('0/2');

    // RECOMMENDATION unreported -> 未上报, never 0
    expect(within(panel).getByTestId('aux-token-row-recommendation')).toHaveTextContent('未上报');
    expect(within(panel).getByTestId('aux-token-row-recommendation')).toHaveTextContent('0/1');

    // Never show currency/cost amounts
    expect(panel.textContent).not.toContain('¥');
    expect(panel.textContent).not.toContain('$');
    expect(panel.textContent).not.toContain('成本拆解');
  });
});
