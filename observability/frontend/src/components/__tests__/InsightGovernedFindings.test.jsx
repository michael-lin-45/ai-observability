import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import React from 'react';
import { fireEvent, render, screen, within } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';

/** 本组件的职责是「拿到快照后怎么呈现」，故直接替换消费 hook，聚焦呈现纪律 */
const hook = vi.hoisted(() => ({ value: null }));
vi.mock('../../context/InsightSnapshotContext', async (importOriginal) => {
  const actual = await importOriginal();
  return { ...actual, useInsightSnapshot: () => hook.value };
});

import InsightGovernedFindings from '../InsightGovernedFindings';
import { normalizeInsightSnapshot } from '../../services/insightAdapters';
import { AuthContext } from '../../security/AuthContext';

/** 现场形态：44 项有值、可判定 0 项、4 项越阈但已过期（RISK 全落在 STALE 上） */
const reference = (over = {}) => ({
  referenceId: 'AIINS-REF-RUN-001-P95',
  metricId: 'RUN-001',
  displayName: 'Agent 端到端时延',
  category: '性能',
  tabKey: 'diagnosis',
  referenceOnly: true,
  referenceSeverity: 'MEDIUM',
  thresholdStatus: 'RISK',
  conclusion: '【仅历史参考】RUN-001 的 P95 为 4200ms，超过目录定义的阈值。该结论基于最新点 2026-09-16T18:00:00Z，已超出新鲜度 SLA，不构成当前告警。',
  recommendedAction: '先恢复该指标的受治理产出（当前最新点距今 13.3 小时前），恢复后再据新点重新判定；在此之前请勿据本条做处置。',
  ownerDomain: 'Agent 平台',
  ageSeconds: 47_880,
  ageText: '13.3 小时前',
  evidence: { statistic: 'P95', value: 4200, unit: 'ms', displayUnit: 'ms', sampleSize: 40, statisticWindow: '5m' },
  limitations: ['最新点在新鲜度 SLA 之外（13.3 小时前），仅作历史参考；不得作为当前告警或健康结论。'],
  ...over,
});

const backlog = (over = {}) => ({
  total: 96,
  bucketed: 62,
  autoJudged: 34,
  rows: [
    {
      key: 'waiting',
      label: '目录等待态（等外部/上游合同）',
      count: 52,
      metricIds: ['QLT-025', 'BUS-020'],
      owners: [['外部评测方', 35], ['数据平台', 17]],
      ownersText: '外部评测方 35 · 数据平台 17',
      nextStep: '先改目录状态并等外部源/评测合同落地，源恢复不会自动变绿（I-24）。',
    },
    {
      key: 'stale',
      label: '最新点超出新鲜度 SLA（另见 historicalReferences）',
      count: 42,
      metricIds: ['RUN-001'],
      owners: [['可观测平台', 42]],
      ownersText: '可观测平台 42',
      nextStep: '先恢复受治理产出面（新点停写），再据新点重新判定。',
    },
    { key: 'noData', label: '当窗无观测点', count: 0, metricIds: [], owners: [], ownersText: '', nextStep: '—' },
  ],
  note: '数据待办登记的是缺口与依赖责任方，不构成业务异常…',
  ...over,
});

const governed = (over = {}) => ({
  loading: false,
  error: null,
  notices: [],
  range: '24h',
  snapshotId: 'snap-2026-09-14.8-rules-1-24h-1',
  catalogVersion: '2026-09-14.8',
  ruleVersion: 'aiins-rules-2026-09-17.2',
  window: { from: '2026-09-16T07:10:00Z', to: '2026-09-17T07:10:00Z', step: '5m' },
  dataReadiness: { withValue: 44, ruleDefined: 0, stale: 42, fresh: 2, waiting: 52 },
  topInsights: [],
  historicalReferences: [reference()],
  dataBacklog: backlog(),
  reload: () => {},
  ...over,
});

beforeEach(() => {
  setObsDisplayOptions({ showInsightDiagnostics: true });
  hook.value = governed();
});

test('低样本新鲜值作为线索，历史值和无样本不进入该区', () => {
  hook.value = governed({ coverage: [
    { metricId: 'RUN-001', displayName: '会话耗时', queryStatus: 'FRESH', ruleStatus: 'SAMPLE_BELOW_MINIMUM',
      value: 42, sampleSize: 4, displayUnit: 'ms', reason: '距规则门禁还差 16 个样本' },
    { metricId: 'RUN-003', queryStatus: 'STALE', ruleStatus: 'SAMPLE_BELOW_MINIMUM', value: 10, sampleSize: 4 },
    { metricId: 'RUN-004', queryStatus: 'FRESH', ruleStatus: 'SAMPLE_BELOW_MINIMUM', value: 10, sampleSize: 0 },
  ] });
  render(<InsightGovernedFindings />);
  const clues = screen.getByTestId('governed-low-sample');
  expect(clues).toHaveTextContent('RUN-001');
  expect(clues).toHaveTextContent('样本 4');
  expect(clues).toHaveTextContent('不是当前自动结论');
  expect(clues).toHaveTextContent('距规则门禁还差 16 个样本');
  expect(clues).not.toHaveTextContent('RUN-003');
  expect(clues).not.toHaveTextContent('RUN-004');
  const link = new URL(screen.getByRole('link', { name: '查看指标' }).getAttribute('href'), 'https://example.test');
  expect(link.pathname).toBe('/catalog');
  expect(Object.fromEntries(link.searchParams)).toEqual({
    metricId: 'RUN-001',
    evidenceFrom: '2026-09-16T07:10:00.000Z',
    evidenceTo: '2026-09-17T07:10:00.000Z',
    evidenceStep: '5m',
  });
});

test('默认保留低样本观测值，隐藏技术说明及无权使用的下钻', () => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  hook.value = governed({ coverage: [
    { metricId: 'RUN-001', displayName: '会话耗时', queryStatus: 'FRESH', ruleStatus: 'SAMPLE_BELOW_MINIMUM',
      value: 0, sampleSize: 4, displayUnit: ' ms', reason: '距规则门禁还差 16 个样本' },
  ] });
  render(<AuthContext.Provider value={{ hasPermission: code => code === 'OBS_INSIGHT_READ' }}>
    <InsightGovernedFindings />
  </AuthContext.Provider>);

  const clues = screen.getByTestId('governed-low-sample');
  expect(clues).toHaveTextContent('样本量不足，暂无法判断是否异常。');
  expect(clues).toHaveTextContent('会话耗时');
  expect(clues).toHaveTextContent('0 ms');
  expect(clues).toHaveTextContent('样本 4');
  expect(clues).not.toHaveTextContent('RUN-001');
  expect(clues).not.toHaveTextContent('距规则门禁');
  expect(within(clues).queryByRole('link', { name: '查看指标' })).not.toBeInTheDocument();
});

test('当前异常的优先行动建议排在样本不足的观测之前', () => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  hook.value = governed({
    topInsights: [{
      insightId: 'AIINS-RUN-004-P95', metricId: 'RUN-004', conclusion: '首 Token 延迟越阈', severity: 'HIGH',
    }],
    coverage: [{
      metricId: 'RUN-001', displayName: '会话耗时', queryStatus: 'FRESH', ruleStatus: 'SAMPLE_BELOW_MINIMUM',
      value: 42, sampleSize: 4, displayUnit: 'ms',
    }],
  });
  render(<InsightGovernedFindings />);

  const priority = screen.getByTestId('governed-current');
  const observations = screen.getByTestId('governed-low-sample');
  expect(priority).toHaveTextContent('首 Token 延迟越阈');
  expect(observations).toHaveTextContent('会话耗时');
  expect(priority.compareDocumentPosition(observations) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
});

test('当前异常下钻保留证据窗，历史参考入口可聚焦并沿用原指标链接', () => {
  hook.value = governed({
    topInsights: [{
      insightId: 'AIINS-RUN-004-P95', metricId: 'RUN-004', conclusion: '首 Token 延迟越阈', severity: 'HIGH',
      links: [{ kind: 'metric-catalog', label: '查看当前指标', href: '/catalog?metricId=RUN-004' }],
    }],
    historicalReferences: [reference({ links: [{ kind: 'metric-catalog', label: '查看历史指标', href: '/catalog?metricId=RUN-001' }] })],
  });
  render(<InsightGovernedFindings />);

  const current = screen.getByRole('button', { name: '查看当前指标' });
  const path = new URL(current.getAttribute('data-href'), 'https://example.test');
  expect(path.pathname).toBe('/catalog');
  expect(Object.fromEntries(path.searchParams)).toEqual({
    metricId: 'RUN-004',
    evidenceFrom: '2026-09-16T07:10:00.000Z',
    evidenceTo: '2026-09-17T07:10:00.000Z',
    evidenceStep: '5m',
  });
  const historical = screen.getByRole('button', { name: '查看历史指标' });
  expect(historical).toHaveAttribute('data-href', '/catalog?metricId=RUN-001');
  historical.focus();
  expect(historical).toHaveFocus();
});

test.each([
  [[], false, false],
  [['OBS_METRICS_READ'], true, false],
  [['OBS_SESSION_READ'], false, true],
])('诊断与事实下钻分别受目标页读取权限约束 %j', (permissions, metricAvailable, sessionAvailable) => {
  hook.value = governed({
    topInsights: [{
      insightId: 'AIINS-RUN-004-P95', metricId: 'RUN-004', conclusion: '首 Token 延迟越阈', severity: 'HIGH',
      links: [{ kind: 'metric-catalog', label: '查看当前指标', href: '/catalog?metricId=RUN-004' }],
    }],
    historicalReferences: [reference({ links: [{ kind: 'metric-catalog', label: '查看历史指标', href: '/catalog?metricId=RUN-001' }] })],
    factEvidenceStatus: 'AVAILABLE',
    factEvidenceRefs: [{
      refId: 'fact-v1:' + 'a'.repeat(64), relation: 'WINDOW_CONTEXT', eventType: 'CONTEXT_COMMITTED',
      systemKey: 'system-a', producer: 'producer-a', sessionId: 'safe-session', occurredAt: '2026-10-13T10:00:00Z',
    }],
  });
  render(<AuthContext.Provider value={{ hasPermission: code => code === 'OBS_INSIGHT_READ' || permissions.includes(code) }}>
    <InsightGovernedFindings />
  </AuthContext.Provider>);
  expect(screen.getByText('首 Token 延迟越阈')).toBeInTheDocument();
  expect(screen.getByText(/CONTEXT_COMMITTED/)).toBeInTheDocument();
  expect(Boolean(screen.queryByRole('button', { name: '查看当前指标' }))).toBe(metricAvailable);
  expect(Boolean(screen.queryByRole('button', { name: '查看历史指标' }))).toBe(metricAvailable);
  expect(Boolean(screen.queryByRole('link', { name: '查看事实会话' }))).toBe(sessionAvailable);
});

test('v2归一化保留事实引用和缺源原因，不把缺合同洗成已确认空集合', () => {
  const result = normalizeInsightSnapshot({ fact_evidence_refs: [{ refId: 'fact-v1:' + 'a'.repeat(64) }], factEvidenceStatus: 'TRUNCATED' });
  expect(result.factEvidenceRefs).toHaveLength(1);
  expect(result.factEvidenceStatus).toBe('TRUNCATED');
  expect(normalizeInsightSnapshot({}).factEvidenceStatus).toBe('NOT_CONFIGURED');
});

test('同会话不同producer的窗口上下文分别展示，并以完整身份生成只读回放深链', () => {
  hook.value = governed({ factEvidenceStatus: 'AVAILABLE', factEvidenceRefs: ['producer-a', 'producer-b'].map((producer, i) => ({
    refId: 'fact-v1:' + String(i + 1).repeat(64), relation: 'WINDOW_CONTEXT', eventType: 'CONTEXT_COMMITTED',
    occurredAt: '2026-10-13T10:00:00Z', systemKey: 'system-a', producer, sessionId: 'same-session',
  })) });
  render(<InsightGovernedFindings />);
  expect(screen.getByText(/窗口上下文，不代表指标异常的因果证据/)).toBeInTheDocument();
  const links = screen.getAllByRole('link', { name: '查看事实会话' });
  expect(links).toHaveLength(2);
  expect(links[0]).toHaveAttribute('href', '/session?sessionId=same-session&systemKey=system-a&producer=producer-a');
  expect(links[1]).toHaveAttribute('href', '/session?sessionId=same-session&systemKey=system-a&producer=producer-b');
});

test('事实链接复制或右键新标签时保留/obs部署前缀及完整身份', () => {
  vi.stubEnv('BASE_URL', '/obs/');
  try {
    hook.value = governed({ factEvidenceStatus: 'AVAILABLE', factEvidenceRefs: [{
      refId: 'fact-v1:' + 'b'.repeat(64), relation: 'WINDOW_CONTEXT', eventType: 'CONTEXT_COMMITTED',
      systemKey: 'system-a', producer: 'producer-a', sessionId: 'safe-session', occurredAt: '2026-10-13T10:00:00Z',
    }] });
    render(<InsightGovernedFindings />);
    expect(screen.getByRole('link', { name: '查看事实会话' })).toHaveAttribute('href', '/obs/session?sessionId=safe-session&systemKey=system-a&producer=producer-a');
  } finally { vi.unstubAllEnvs(); }
});

test('事实缺源展示等待而不是健康零；模型解释不覆盖规则结论', () => {
  hook.value = governed({ factEvidenceStatus: 'WAITING_SOURCE', factEvidenceRefs: [], topInsights: [{
    metricId: 'RUN-004', insightId: 'AIINS-RUN-004-P95', severity: 'HIGH', conclusion: '原始规则结论',
    fact_evidence_refs: ['fact-v1:' + '1'.repeat(64)], factEvidenceRelation: 'WINDOW_CONTEXT',
    explanation: { status: 'MODEL_SUPPLEMENT', reason: 'VALIDATED', conclusion: '受治理模型补充', impact: '模型影响', recommendedAction: '只读检查', advisoryOnly: true },
  }] });
  render(<InsightGovernedFindings />);
  expect(screen.getByText(/暂无上下文或轨迹来源/)).toBeInTheDocument();
  expect(screen.getByText('原始规则结论')).toBeInTheDocument();
  expect(screen.getByText(/受治理模型补充/)).toBeInTheDocument();
  expect(screen.getByText(/仅供复核，不自动执行/)).toBeInTheDocument();
  expect(screen.getByRole('link', { name: /关联窗口事实1条/ })).toBeInTheDocument();
});

test('LOADING 期间不显示任何「已完成」结论或计数（I-16）', () => {
  hook.value = governed({ loading: true, dataReadiness: null, topInsights: [], historicalReferences: [], dataBacklog: null });

  render(<InsightGovernedFindings />);

  expect(screen.getByTestId('governed-findings')).toHaveAttribute('data-loading', '1');
  expect(screen.getByText(/受治理判定加载中/)).toBeInTheDocument();
  // 关键负向断言：加载中不得出现「0 条异常」这类会被读成结论的内容
  expect(screen.queryByTestId('governed-current-empty')).not.toBeInTheDocument();
  expect(screen.queryByTestId('governed-references-empty')).not.toBeInTheDocument();
  expect(screen.queryByTestId('governed-backlog-table')).not.toBeInTheDocument();
});

test('★ 越阈但过期的项必须出现在「仅历史参考」，且不得给出当前 severity', () => {
  render(<InsightGovernedFindings />);

  const row = screen.getByTestId('governed-reference-RUN-001');
  // ① 显式标记 referenceOnly，供 E2E 与任何下游据此排除
  expect(row).toHaveAttribute('data-reference-only', '1');
  expect(row).toHaveAttribute('data-threshold-status', 'RISK');
  expect(row).toHaveTextContent('仅历史参考');
  // 行内文案：不构成当前告警（区块级另有「不得作为当前告警」的声明，见下一条用例）
  expect(row).toHaveTextContent('不构成当前告警');
  // ② 原始事实保留，但以「当时」措辞呈现
  expect(row).toHaveTextContent('当时 RISK');
  expect(row).toHaveTextContent('13.3 小时前');
  // ③ ★ 不得出现任何「当前严重度」措辞
  for (const verdict of ['HIGH', '当前严重度', '当前告警：']) {
    expect(row.textContent, `参考行不得出现当前告警语义：${verdict}`).not.toContain(verdict);
  }
  // ④ ★ 回归守卫：JSX 里写 Markdown 的 `**` 会原样渲染成星号（本轮真踩过）
  expect(row.textContent).not.toContain('**');
  expect(row.textContent).not.toContain('`');
});

test('★ 参考分区容器本身必须带「不得作为当前告警」的显式声明', () => {
  render(<InsightGovernedFindings />);

  const warning = screen.getByTestId('governed-reference-warning');
  expect(warning).toHaveTextContent('已超出新鲜度 SLA');
  expect(warning).toHaveTextContent('不得作为当前告警');
  expect(warning).toHaveTextContent('不得据此处置');
});

test('★ 有值但可判定 0 项时，「当前异常」空态必须说明「判不了」而不是「没问题」', () => {
  render(<InsightGovernedFindings />);

  const empty = screen.getByTestId('governed-current-empty');
  expect(empty).toHaveTextContent('当前数据不足，暂无法判定');
  // 不得把「判不了」写成「一切正常」
  expect(empty.textContent).not.toContain('正常');
  expect(empty.textContent).not.toContain('健康');
});

test('有可判定项时，「当前异常」空态改为「本窗没有越阈项」，不再说判不了', () => {
  hook.value = governed({ dataReadiness: { withValue: 44, ruleDefined: 12, stale: 0, fresh: 44, waiting: 52 } });

  render(<InsightGovernedFindings />);

  const empty = screen.getByTestId('governed-current-empty');
  expect(empty).toHaveTextContent('所选时段暂无可确认的异常');
  expect(empty.textContent).not.toContain('暂无法判定');
});

test('当前异常与仅历史参考互不混合：候选只进当前异常区', () => {
  hook.value = governed({
    topInsights: [
      {
        insightId: 'AIINS-REL-005-LAST_VALUE',
        metricId: 'REL-005',
        category: '稳定性',
        severity: 'HIGH',
        conclusion: 'REL-005 服务错误率 3.2%，超过目录阈值 2%。',
        impact: '模型调用失败会直接打断会话。',
        recommendedAction: '排查模型侧限流与超时配置。',
        ownerDomain: '模型平台',
        limitations: [],
        evidence: [{ statistic: 'LAST_VALUE', value: 0.032, unit: '1', displayUnit: '%', sampleSize: 200 }],
      },
    ],
  });

  render(<InsightGovernedFindings />);

  const current = screen.getByTestId('governed-current-REL-005');
  expect(current).toHaveAttribute('data-severity', 'HIGH');
  expect(current).toHaveTextContent('3.2%');
  expect(current).toHaveTextContent('排查模型侧限流');
  // 参考分区仍只装 REF 行
  expect(screen.getByTestId('governed-reference-RUN-001')).toBeInTheDocument();
  expect(screen.queryByTestId('governed-reference-REL-005')).not.toBeInTheDocument();
});

test('数据待办显示六桶中的非空桶，并给出责任域与下一步', () => {
  render(<InsightGovernedFindings />);

  const table = screen.getByTestId('governed-backlog-table');
  expect(table).toHaveAttribute('data-total', '96');
  expect(table).toHaveAttribute('data-bucketed', '62');
  expect(table).toHaveTextContent('目录覆盖 96 项');

  expect(screen.getByTestId('governed-backlog-waiting')).toHaveAttribute('data-count', '52');
  expect(screen.getByTestId('governed-backlog-waiting')).toHaveTextContent('外部评测方 35');
  expect(screen.getByTestId('governed-backlog-waiting')).toHaveTextContent('下一步');
  // 计数为 0 的桶不渲染（避免"六行全是 0"噪音），但契约仍保留
  expect(screen.queryByTestId('governed-backlog-noData')).not.toBeInTheDocument();
});

test('数据待办分区缺失时显式说明，不渲染成「没有缺口」', () => {
  hook.value = governed({ dataBacklog: null, notices: ['快照未返回 dataBacklog：页面无法区分「指标缺口」与「业务健康」'] });

  render(<InsightGovernedFindings />);

  expect(screen.getByTestId('governed-backlog-missing')).toHaveTextContent('未取到数据待办分区');
  expect(screen.queryByTestId('governed-backlog-table')).not.toBeInTheDocument();
  expect(screen.getByTestId('governed-notices').textContent).toContain('无法区分');
});

test('加载失败时说明「没拿到数」而非「确实没有数」（三态纪律）', () => {
  hook.value = governed({ error: '不支持的洞察时间窗：7d', dataReadiness: null, historicalReferences: [], dataBacklog: null });

  render(<InsightGovernedFindings />);

  expect(screen.getByText(/受治理判定未取到数据/)).toBeInTheDocument();
  expect(screen.getByText(/没拿到数/)).toBeInTheDocument();
  expect(screen.getByText(/不支持的洞察时间窗：7d/)).toBeInTheDocument();
  // 失败态不得出现任何「0 条」结论
  expect(screen.queryByTestId('governed-current-empty')).not.toBeInTheDocument();
});

test('默认查询失败隐藏技术详情，并提供可聚焦的重试按钮', () => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  const reload = vi.fn();
  hook.value = governed({ error: 'FIXTURE_DIAGNOSTIC', errorKind: 'query', reload });
  render(<InsightGovernedFindings />);

  const alert = screen.getByRole('alert');
  expect(alert).toHaveTextContent('暂无法加载异常诊断');
  expect(alert).not.toHaveTextContent('FIXTURE_DIAGNOSTIC');
  const retry = within(alert).getByRole('button', { name: /重\s*试/ });
  retry.focus();
  expect(retry).toHaveFocus();
  fireEvent.click(retry);
  expect(reload).toHaveBeenCalledOnce();
});

test('默认访问受限提示不指向隐藏的快照区', () => {
  setObsDisplayOptions({ showInsightDiagnostics: false });
  hook.value = governed({ error: 'Forbidden', errorKind: 'forbidden' });
  render(<InsightGovernedFindings />);

  const alert = screen.getByRole('alert');
  expect(alert).toHaveTextContent('当前账号或系统范围暂无法读取洞察判定');
  expect(alert).not.toHaveTextContent('请查看上方');
  expect(within(alert).queryByRole('button')).not.toBeInTheDocument();
});

test('落定后信封可见：快照 ID / 窗口 / 目录版本 / 规则版本齐备，便于同窗对账', () => {
  render(<InsightGovernedFindings />);

  const shell = screen.getByTestId('governed-findings');
  expect(shell).toHaveAttribute('data-loading', '0');
  expect(shell).toHaveAttribute('data-snapshot-id', 'snap-2026-09-14.8-rules-1-24h-1');
  expect(shell).toHaveAttribute('data-current-count', '0');
  expect(shell).toHaveAttribute('data-reference-count', '1');

  const envelope = screen.getByTestId('governed-envelope');
  expect(envelope).toHaveTextContent('snap-2026-09-14.8-rules-1-24h-1');
  expect(envelope).toHaveTextContent('目录 2026-09-14.8');
  expect(envelope).toHaveTextContent('规则 aiins-rules-2026-09-17.2');

  expect(screen.getByText(/同窗坐标 2026-09-16T07:10:00Z ~ 2026-09-17T07:10:00Z/)).toBeInTheDocument();
});
