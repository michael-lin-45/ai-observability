import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, test, vi } from 'vitest';

const mocks = vi.hoisted(() => ({
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
  fetchInsightsReport: vi.fn(),
  fetchInsightsActions: vi.fn(),
  refreshInsights: vi.fn(),
  fetchRootCause: vi.fn(),
  fetchSatisfaction: vi.fn(),
  openSessionReplay: vi.fn(),
  navigate: vi.fn(),
}));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchInsightSnapshot: mocks.fetchInsightSnapshot,
    refreshInsightSnapshot: mocks.refreshInsightSnapshot,
    fetchInsightTab: mocks.fetchInsightTab,
    fetchInsightsReport: mocks.fetchInsightsReport,
    fetchInsightsActions: mocks.fetchInsightsActions,
    refreshInsights: mocks.refreshInsights,
    fetchRootCause: mocks.fetchRootCause,
    fetchSatisfaction: mocks.fetchSatisfaction,
  };
});

vi.mock('../../utils/nav', async (importOriginal) => {
  const actual = await importOriginal();
  return { ...actual, openSessionReplay: mocks.openSessionReplay };
});

vi.mock('react-router-dom', async (importOriginal) => {
  const actual = await importOriginal();
  return { ...actual, useNavigate: () => mocks.navigate };
});

vi.mock('../../components/charts/EChart', () => ({
  default: () => <div data-testid="echart-stub" />,
}));

// eslint-disable-next-line import/first
import AIInsightsPage from '../AIInsightsPage';
// eslint-disable-next-line import/first
import DiagnosisUnified from '../../components/DiagnosisUnified';
// eslint-disable-next-line import/first
import AgentPerfTab from '../AgentPerfTab';
// eslint-disable-next-line import/first
import TokenCostTab from '../TokenCostTab';
// eslint-disable-next-line import/first
import SatisfactionTab from '../SatisfactionTab';
// eslint-disable-next-line import/first
import { InsightSnapshotProvider } from '../../context/InsightSnapshotContext';
// eslint-disable-next-line import/first
import { SystemScopeContext } from '../../context/SystemScopeContext';
// eslint-disable-next-line import/first
import { AuthContext } from '../../security/AuthContext';
// eslint-disable-next-line import/first
import { emit } from '../../utils/nav';

const SNAP_ID = 'snap-framework-agnostic-2026-10-03';
const ALL_SYSTEMS = ['mbank-demo', 'mobile-bank-jiuwen-java', 'langchain-assistant'];

function scopeValue(systemKey) {
  return {
    mode: systemKey ? 'single' : 'all',
    selectedSystemKey: systemKey || null,
    readableSystemKeys: ALL_SYSTEMS,
    generation: systemKey ? 2 : 1,
    isLegacy: false,
    selectSystem: () => true,
    refreshScope: async () => null,
  };
}

function authValue() {
  return {
    user: { id: 'u1', username: 'admin', permissions: ['OBS_INSIGHT_READ', 'OBS_INSIGHT_ACTION'] },
    loading: false,
    hasPermission: () => true,
    hasAnyPermission: () => true,
  };
}

function overviewPayload(appliedSystems = ['mobile-bank-jiuwen-java']) {
  return {
    snapshotId: SNAP_ID,
    window: { range: '24h', from: '2026-10-02T00:00:00Z', to: '2026-10-03T00:00:00Z' },
    catalogVersion: '2026-09-14.8',
    sourceSha256: 'sha',
    ruleVersion: 'aiins-rules-2026-09-17.2',
    generatedAt: '2026-10-03T00:00:00Z',
    appliedSystems,
    coverage: [],
    dataReadiness: { withValue: 4, ruleDefined: 2, waiting: 0 },
    topInsights: [],
    historicalReferences: [],
    dataBacklog: { total: 4, bucketed: 4, autoJudged: 2, unclassified: 0, buckets: [] },
    tabSummaries: {},
  };
}

function metricRow(overrides = {}) {
  return {
    metricId: 'RUN-001',
    displayName: '端到端响应耗时 P95',
    statistic: 'P95',
    statisticWindow: '5m',
    unit: 'ms',
    displayUnit: '毫秒',
    value: 1850,
    sampleSize: 20,
    sliceCount: 1,
    scope: {},
    source: 'prometheus',
    queryStatus: 'FRESH',
    ruleStatus: 'DEFINED',
    ruleId: 'RULE-RUN-001',
    thresholdStatus: 'NORMAL',
    latestPointAt: '2026-10-03T00:00:00Z',
    pointAgeSeconds: 15,
    ...overrides,
  };
}

beforeEach(() => {
  setObsDisplayOptions({ showInsightDiagnostics: true });
  vi.clearAllMocks();
  mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload());
  mocks.refreshInsightSnapshot.mockResolvedValue(overviewPayload());
  mocks.fetchInsightsReport.mockResolvedValue({
    slowSessions: {
      triggered: true,
      p90Seconds: 8.5,
      thresholdSeconds: 3.0,
      rows: [
        {
          sessionId: 'sess-jw-slow-1',
          systemKey: 'mobile-bank-jiuwen-java',
          durationSeconds: 9,
          turnCount: 2,
          intentFlow: '转账汇款',
          rootCauseCategory: 'LLM 调用慢',
          mainAgent: 'TransferAgent',
        },
      ],
    },
  });
  mocks.fetchInsightsActions.mockResolvedValue([]);
  mocks.fetchSatisfaction.mockResolvedValue({
    totalSessions: 10,
    satisfied: 6,
    neutral: 2,
    unsatisfied: 2,
    satisfiedRate: 60.0,
    sessionSamples: { rated: 10, unrated: 0, total: 10 },
    trend: [{ date: '2026-10-03', total: 10, satisfied: 6, satisfiedRate: 60.0 }],
    lowScoreSessions: [
      {
        sessionId: 'sess-jw-unsat-1',
        systemKey: 'mobile-bank-jiuwen-java',
        producer: 'jiuwen-prod',
        userId: 'user1234',
        domain: '信用卡分期',
        rating: 'unsatisfied',
        reason: '响应超时',
        duration: '2m 5s',
        query: '分期手续费多少',
      },
    ],
    unsatisfiedReasons: [{ reason: '响应超时', count: 2 }],
  });
});

describe('AI Insights framework-agnostic behavior', () => {
  test('AIInsightsPage maps legacy rag/agent tab deep-links without blanking', async () => {
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID,
      tabKey: 'perf',
      window: { range: '24h' },
      appliedSystems: ['mobile-bank-jiuwen-java'],
      dataReadiness: { ruleDefined: 0 },
      metrics: [],
      sliceMetrics: [],
      topInsights: [],
      historicalReferences: [],
    });

    render(
      <MemoryRouter>
        <AuthContext.Provider value={authValue()}>
          <SystemScopeContext.Provider value={scopeValue('mobile-bank-jiuwen-java')}>
            <InsightSnapshotProvider>
              <AIInsightsPage />
            </InsightSnapshotProvider>
          </SystemScopeContext.Provider>
        </AuthContext.Provider>
      </MemoryRouter>
    );

    act(() => emit('ai-insights:tab', { tabKey: 'rag' }));
    await waitFor(() => {
      expect(screen.getByRole('tab', { selected: true })).toHaveTextContent('外部调用');
    });

    act(() => emit('ai-insights:tab', { tabKey: 'agent' }));
    await waitFor(() => {
      expect(screen.getByRole('tab', { selected: true })).toHaveTextContent('Agent 性能');
    });
  });

  test('DiagnosisUnified passes selected systemKey to insights APIs and trace jump', async () => {
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID,
      tabKey: 'diagnosis',
      window: { range: '24h' },
      appliedSystems: ['mobile-bank-jiuwen-java'],
      dataReadiness: { ruleDefined: 0 },
      metrics: [],
      topInsights: [],
      historicalReferences: [],
    });

    render(
      <MemoryRouter>
        <AuthContext.Provider value={authValue()}>
          <SystemScopeContext.Provider value={scopeValue('mobile-bank-jiuwen-java')}>
            <InsightSnapshotProvider>
              <DiagnosisUnified />
            </InsightSnapshotProvider>
          </SystemScopeContext.Provider>
        </AuthContext.Provider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(mocks.fetchInsightsReport).toHaveBeenCalledWith({ systemKey: 'mobile-bank-jiuwen-java' });
      expect(mocks.fetchInsightsActions).toHaveBeenCalledWith({ systemKey: 'mobile-bank-jiuwen-java' });
    });

    await waitFor(() => {
      expect(screen.getByText('TransferAgent')).toBeInTheDocument();
    });

    fireEvent.click(document.querySelector('.ant-table-row-expand-icon'));
    await waitFor(() => {
      expect(screen.getByText('sess-jw-slow-1')).toBeInTheDocument();
    });
    fireEvent.click(screen.getByText('sess-jw-slow-1'));
    expect(mocks.navigate).toHaveBeenCalledWith('/trace?sessionId=sess-jw-slow-1&systemKey=mobile-bank-jiuwen-java');
  });

  test('SatisfactionTab scopes fetchSatisfaction, localizes string unsatisfied rating, and passes systemKey on replay', async () => {
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID,
      tabKey: 'satisfaction',
      window: { range: '24h' },
      appliedSystems: ['mobile-bank-jiuwen-java'],
      dataReadiness: { ruleDefined: 0 },
      metrics: [],
      topInsights: [],
      historicalReferences: [],
    });

    render(
      <MemoryRouter>
        <SystemScopeContext.Provider value={scopeValue('mobile-bank-jiuwen-java')}>
          <InsightSnapshotProvider>
            <SatisfactionTab />
          </InsightSnapshotProvider>
        </SystemScopeContext.Provider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(mocks.fetchSatisfaction).toHaveBeenCalledWith({ systemKey: 'mobile-bank-jiuwen-java' });
    });

    await waitFor(() => {
      const lowTable = screen.getByTestId('satisfaction-low-sessions');
      expect(within(lowTable).getByText('信用卡分期')).toBeInTheDocument();
      expect(within(lowTable).getByText('2m 5s')).toBeInTheDocument();
      expect(within(lowTable).getByText('不满意')).toBeInTheDocument();
    });
    expect(screen.queryByText(/unsatisfied 分/)).toBeNull();

    fireEvent.click(screen.getByTestId('satisfaction-replay-sess-jw-unsat-1'));
    expect(mocks.openSessionReplay).toHaveBeenCalledWith('sess-jw-unsat-1', {
      systemKey: 'mobile-bank-jiuwen-java',
      producer: 'jiuwen-prod',
    });
  });

  test('AgentPerfTab renders multi-agent and multi-model sliceMetrics without collapsing', async () => {
    mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload(ALL_SYSTEMS));
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID,
      tabKey: 'perf',
      window: { range: '24h' },
      appliedSystems: ALL_SYSTEMS,
      dataReadiness: { ruleDefined: 1 },
      metrics: [
        metricRow({
          metricId: 'RUN-001',
          value: 3200,
          sliceCount: 2,
          scope: { agent_id: 'TransferAgent', system_key: 'mobile-bank-jiuwen-java' },
        }),
      ],
      sliceMetrics: [
        metricRow({
          metricId: 'RUN-001',
          value: 1100,
          sliceCount: 2,
          scope: { agent_id: 'RouterAgent', system_key: 'mobile-bank-jiuwen-java' },
        }),
        metricRow({
          metricId: 'RUN-001',
          value: 3200,
          sliceCount: 2,
          scope: { agent_id: 'TransferAgent', system_key: 'mobile-bank-jiuwen-java' },
        }),
        metricRow({
          metricId: 'RUN-004',
          displayName: 'LLM 调用耗时 P95',
          value: 950,
          sliceCount: 2,
          scope: { model: 'qwen3-32b', system_key: 'mobile-bank-jiuwen-java' },
        }),
        metricRow({
          metricId: 'RUN-004',
          displayName: 'LLM 调用耗时 P95',
          value: 1450,
          sliceCount: 2,
          scope: { model: 'gpt-4o', system_key: 'langchain-assistant' },
        }),
      ],
      topInsights: [],
      historicalReferences: [],
    });

    render(
      <MemoryRouter>
        <SystemScopeContext.Provider value={scopeValue(null)}>
          <InsightSnapshotProvider>
            <AgentPerfTab />
          </InsightSnapshotProvider>
        </SystemScopeContext.Provider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByTestId('perf-table-agent')).toHaveAttribute('data-row-count', '2');
    });
    const agentCells = screen.getAllByTestId('perf-agent-slice').map((el) => el.textContent);
    expect(agentCells.some((t) => t.includes('RouterAgent'))).toBe(true);
    expect(agentCells.some((t) => t.includes('TransferAgent'))).toBe(true);

    fireEvent.click(screen.getByTestId('perf-dim-llm'));
    await waitFor(() => {
      expect(screen.getByTestId('perf-table-llm')).toHaveAttribute('data-row-count', '2');
    });
    const llmCells = screen.getAllByTestId('perf-llm-slice').map((el) => el.textContent);
    expect(llmCells.some((t) => t.includes('qwen3-32b'))).toBe(true);
    expect(llmCells.some((t) => t.includes('gpt-4o'))).toBe(true);
  });

  test('TokenCostTab separates same-model rows across systems and renders intent slices when present', async () => {
    mocks.fetchInsightSnapshot.mockResolvedValue(overviewPayload(ALL_SYSTEMS));
    mocks.fetchInsightTab.mockResolvedValue({
      snapshotId: SNAP_ID,
      tabKey: 'token',
      window: { range: '24h' },
      appliedSystems: ALL_SYSTEMS,
      dataReadiness: { ruleDefined: 0 },
      metrics: [
        metricRow({
          metricId: 'RUN-011',
          displayName: '周期总输入 Token',
          unit: '{token}',
          displayUnit: 'Token',
          value: 1200,
          ruleId: 'RULE-RUN-011',
          thresholdStatus: 'UNKNOWN',
          sliceCount: 2,
          scope: { model: 'qwen3-32b', system_key: 'mobile-bank-jiuwen-java' },
        }),
      ],
      sliceMetrics: [
        metricRow({
          metricId: 'RUN-011',
          displayName: '周期总输入 Token',
          unit: '{token}',
          displayUnit: 'Token',
          value: 1200,
          ruleId: 'RULE-RUN-011',
          thresholdStatus: 'UNKNOWN',
          sliceCount: 2,
          scope: { model: 'qwen3-32b', system_key: 'mobile-bank-jiuwen-java' },
        }),
        metricRow({
          metricId: 'RUN-011',
          displayName: '周期总输入 Token',
          unit: '{token}',
          displayUnit: 'Token',
          value: 800,
          ruleId: 'RULE-RUN-011',
          thresholdStatus: 'UNKNOWN',
          sliceCount: 2,
          scope: { model: 'qwen3-32b', system_key: 'langchain-assistant' },
        }),
        metricRow({
          metricId: 'RUN-014',
          displayName: '周期总 Token 消耗',
          unit: '{token}',
          displayUnit: 'Token',
          value: 2000,
          ruleId: 'RULE-RUN-014',
          thresholdStatus: 'UNKNOWN',
          sliceCount: 1,
          scope: { intent: 'transfer_limit', system_key: 'mobile-bank-jiuwen-java' },
        }),
      ],
      topInsights: [],
      historicalReferences: [],
    });

    render(
      <MemoryRouter>
        <SystemScopeContext.Provider value={scopeValue(null)}>
          <InsightSnapshotProvider>
            <TokenCostTab />
          </InsightSnapshotProvider>
        </SystemScopeContext.Provider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByTestId('token-table-model')).toHaveAttribute('data-row-count', '2');
    });
    const modelCells = screen.getAllByTestId('token-model-slice').map((el) => el.textContent);
    expect(modelCells.some((t) => t.includes('mobile-bank-jiuwen-java'))).toBe(true);
    expect(modelCells.some((t) => t.includes('langchain-assistant'))).toBe(true);
    expect(screen.getByTestId('token-intent-table')).toHaveAttribute('data-row-count', '1');
    expect(within(screen.getByTestId('token-intent-table')).getByTestId('token-intent-slice')).toHaveTextContent('transfer_limit');
  });
});
