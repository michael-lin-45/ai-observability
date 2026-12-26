import React, { useEffect, useMemo, useRef, useState } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Empty from 'antd/es/empty';
import Spin from 'antd/es/spin';
import { fetchModelCallsSummary } from '../api/client';
import { fetchWithScopeValidation, useScopedQuery } from '../hooks/useScopedQuery';
import { Panel } from './insightPresentation';
import { phrase } from '../i18n/phrases';

const AUX_KINDS = ['EMBEDDING', 'RERANK', 'RECOMMENDATION'];
const ALL_KINDS = ['GENERATION', 'EMBEDDING', 'RERANK', 'RECOMMENDATION'];

export const MODEL_KIND_META = {
  GENERATION: { label: '正文 LLM', color: '#0f766e', background: '#f0fdfa', border: '#99f6e4' },
  EMBEDDING: { label: '向量模型', color: '#08979c', background: '#e6fffb', border: '#87e8de' },
  RERANK: { label: '精排模型', color: '#531dab', background: '#f9f0ff', border: '#d3adf7' },
  RECOMMENDATION: { label: '推荐模型', color: '#ad6800', background: '#fffbe6', border: '#ffe58f' },
};

const GAP_LABELS = {
  UNREPORTED_USAGE: '存在未上报用量',
  INVALID_USAGE: '存在无效用量',
  TOKEN_TOTAL_INCOMPLETE: '合计 Token 不完整',
  QUALITY_LABELS_MISSING: '缺少质量标注',
};

const USAGE_STATE_LABELS = {
  MEASURED: '实测',
  REPORTED: '已上报',
  PARTIAL: '部分上报',
  UNREPORTED: '未上报',
  INVALID: '无效',
};

function isFiniteNonNegative(value) {
  return value != null && value !== '' && typeof value !== 'boolean' && Number.isFinite(Number(value)) && Number(value) >= 0;
}

export function formatUsageCount(value, usageState) {
  const state = String(usageState || '').toUpperCase();
  if (state === 'INVALID') return phrase('无效');
  if (state === 'UNREPORTED') return phrase('未上报');
  if (!isFiniteNonNegative(value)) return '—';
  return Number(value).toLocaleString('en-US');
}

export function formatDurationMs(value) {
  if (!isFiniteNonNegative(value)) return '—';
  const n = Number(value);
  return n >= 1000 ? `${(n / 1000).toFixed(2)}s` : `${Math.round(n)}ms`;
}

export function formatFailureRate(rate, comparable = true) {
  if (!comparable) return phrase('不可混算');
  if (rate == null || rate === '' || !Number.isFinite(Number(rate))) return '—';
  return `${(Number(rate) * 100).toFixed(1)}%`;
}

export function formatCoverage(coverage) {
  if (!coverage || typeof coverage !== 'object') return '—';
  if (typeof coverage.label === 'string' && coverage.label.trim()) return coverage.label;
  if (Number.isFinite(coverage.reportedCount) && Number.isFinite(coverage.totalCalls)) {
    return `${coverage.reportedCount}/${coverage.totalCalls}`;
  }
  return '—';
}

export function formatModelScale(call) {
  if (!call) return '—';
  const parts = [];
  if (Number.isFinite(call.itemCount)) parts.push(phrase('项 {0}', [call.itemCount]));
  if (Number.isFinite(call.candidateCount) && Number.isFinite(call.resultCount)) {
    parts.push(phrase('候选 {0}→{1}', [call.candidateCount, call.resultCount]));
  } else if (Number.isFinite(call.candidateCount)) {
    parts.push(phrase('候选 {0}', [call.candidateCount]));
  } else if (Number.isFinite(call.resultCount)) {
    parts.push(phrase('结果 {0}', [call.resultCount]));
  }
  return parts.length > 0 ? parts.join(' · ') : '—';
}

function getKindMeta(kind) {
  const key = String(kind || '').toUpperCase();
  return MODEL_KIND_META[key] || { label: key || 'UNKNOWN', color: '#595959', background: '#fafafa', border: '#d9d9d9' };
}

function getUsageStateLabel(state) {
  const key = String(state || '').toUpperCase();
  return phrase(USAGE_STATE_LABELS[key] || (key || '未知'));
}

function KindBadge({ kind }) {
  const meta = getKindMeta(kind);
  return (
    <span
      data-testid={`aux-kind-badge-${String(kind || '').toLowerCase()}`}
      style={{
        display: 'inline-flex',
        alignItems: 'center',
        padding: '1px 7px',
        borderRadius: 4,
        fontSize: 11,
        fontWeight: 600,
        color: meta.color,
        background: meta.background,
        border: `1px solid ${meta.border}`,
        whiteSpace: 'nowrap',
      }}
    >
      {phrase(meta.label)}
    </span>
  );
}

function DataScopeBadge({ dataScope }) {
  const collected = !dataScope || dataScope === 'COLLECTED_CALLS';
  return (
    <span
      data-testid="aux-data-scope-badge"
      style={{
        display: 'inline-flex',
        alignItems: 'center',
        padding: '1px 8px',
        borderRadius: 10,
        fontSize: 11,
        fontWeight: 600,
        color: '#0958d9',
        background: '#e6f4ff',
        border: '1px solid #91caff',
        whiteSpace: 'nowrap',
      }}
    >
      {collected ? phrase('已采集调用') : String(dataScope)}
    </span>
  );
}

function GapBadges({ gaps }) {
  const list = Array.isArray(gaps) ? gaps : [];
  if (list.length === 0) return null;
  return (
    <div
      data-testid="aux-gap-badges"
      style={{ display: 'flex', flexWrap: 'wrap', gap: 6, marginTop: 8 }}
    >
      {list.map((gap, index) => {
        const code = String(gap?.code || 'GAP');
        const label = phrase(GAP_LABELS[code] || code);
        const kindLabel = gap?.kind ? phrase(getKindMeta(gap.kind).label) : null;
        const countText = Number.isFinite(gap?.count) ? ` (${gap.count})` : '';
        const isQuality = code === 'QUALITY_LABELS_MISSING';
        return (
          <span
            key={`${code}-${gap?.kind || 'all'}-${index}`}
            data-testid={`aux-gap-${code.toLowerCase()}`}
            title={gap?.message || undefined}
            style={{
              display: 'inline-flex',
              alignItems: 'center',
              gap: 4,
              padding: '2px 8px',
              borderRadius: 4,
              fontSize: 11,
              color: isQuality ? '#595959' : '#ad6800',
              background: isQuality ? '#fafafa' : '#fffbe6',
              border: `1px solid ${isQuality ? '#d9d9d9' : '#ffe58f'}`,
              lineHeight: 1.4,
            }}
          >
            <strong>{kindLabel ? `${kindLabel} · ` : ''}{label}{countText}</strong>
            {gap?.message ? <span style={{ opacity: 0.85 }}>· {gap.message}</span> : null}
          </span>
        );
      })}
    </div>
  );
}

function useModelCallsSummary({ windowRange, requestKind, enabled, refreshVersion }) {
  const { ready, systemKey, systemKeys, scopeGeneration, expectedSystems, validateScope, isCurrent, scope } = useScopedQuery();
  const refreshScope = scope?.refreshScope;
  const from = windowRange?.from || null;
  const to = windowRange?.to || null;
  const queryKey = JSON.stringify([scopeGeneration, systemKey || '', systemKeys, from || '', to || '', requestKind, refreshVersion || 0]);
  const [state, setState] = useState({ key: null, data: null, loading: false, error: null });
  const seqRef = useRef(0);

  useEffect(() => {
    if (!enabled || !ready || !from || !to) {
      setState({ key: null, data: null, loading: false, error: null });
      return undefined;
    }
    const mine = ++seqRef.current;
    const controller = new AbortController();
    setState({ key: queryKey, data: null, loading: true, error: null });

    const current = () => mine === seqRef.current && !controller.signal.aborted && isCurrent(scopeGeneration);

    fetchWithScopeValidation(
      () => fetchModelCallsSummary({
        from,
        to,
        systemKey,
        systemKeys,
        modelKind: requestKind,
        signal: controller.signal,
        includeMeta: true,
      }),
      {
        expectedSystems,
        refreshScope,
        validate: validateScope,
        metaOf: (payload) => (payload && typeof payload === 'object' ? payload.meta ?? null : null),
        isCurrent: current,
      },
    )
      .then((payload) => {
        if (!current()) return;
        const summary = payload && typeof payload === 'object' && 'data' in payload && payload.data && typeof payload.data === 'object'
          ? payload.data
          : payload;
        setState({ key: queryKey, data: summary || null, loading: false, error: null });
      })
      .catch((err) => {
        if (!current()) return;
        if (err?.name === 'AbortError' || err?.name === 'CanceledError') return;
        setState({
          key: queryKey,
          data: null,
          loading: false,
          error: err?.message || phrase('已采集模型调用加载失败'),
        });
      });

    return () => {
      controller.abort();
    };
  }, [enabled, ready, from, to, systemKey, systemKeys, requestKind, queryKey, scopeGeneration, expectedSystems, validateScope, isCurrent, refreshScope]);

  if (!enabled || !ready || !from || !to) {
    return { data: null, loading: false, error: null };
  }
  if (state.key !== queryKey) {
    return { data: null, loading: true, error: null };
  }
  return { data: state.data, loading: state.loading, error: state.error };
}

function visibleKindsForView(modelView) {
  if (modelView === 'AUX') return AUX_KINDS;
  if (modelView === 'ALL') return ALL_KINDS;
  return [modelView];
}

function formatGroupTokenDisplay(group, field) {
  if (!group) return '—';
  const status = String(group.totalTokensStatus || '').toUpperCase();
  if (field === 'totalTokens') {
    if (status === 'INVALID' || (group.usageCoverage?.invalidCount > 0 && group.totalTokens == null && group.partialReportedTotalTokens == null)) {
      return phrase('无效');
    }
    if (isFiniteNonNegative(group.totalTokens)) {
      return Number(group.totalTokens).toLocaleString('en-US');
    }
    if (isFiniteNonNegative(group.partialReportedTotalTokens)) {
      return `${Number(group.partialReportedTotalTokens).toLocaleString('en-US')}（${phrase('仅已上报部分')}）`;
    }
    if (group.logicalCalls > 0 && group.usageCoverage?.reportedCount === 0) {
      return group.usageCoverage?.invalidCount > 0 ? phrase('无效') : phrase('未上报');
    }
    return '—';
  }
  const value = group[field];
  if (isFiniteNonNegative(value)) return Number(value).toLocaleString('en-US');
  if (group.logicalCalls > 0 && group.usageCoverage?.reportedCount === 0) {
    return group.usageCoverage?.invalidCount > 0 ? phrase('无效') : phrase('未上报');
  }
  return '—';
}

function SummaryStatCard({ label, value, sub, testId }) {
  return (
    <div
      data-testid={testId}
      style={{
        padding: '10px 12px',
        borderRadius: 6,
        border: '1px solid #f0f0f0',
        background: '#fafafa',
        minWidth: 0,
      }}
    >
      <div style={{ fontSize: 11, color: 'rgba(0,0,0,.55)', marginBottom: 4 }}>{phrase(label)}</div>
      <div style={{ fontSize: 18, fontWeight: 600, fontFamily: 'monospace', color: 'rgba(0,0,0,.88)', overflowWrap: 'anywhere' }}>
        {value}
      </div>
      {sub ? <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', marginTop: 2 }}>{sub}</div> : null}
    </div>
  );
}

/**
 * Shared UI component displaying collected model calls from GET /api/v1/ai/model-calls/summary.
 * Supports:
 * - mode="performance" (AgentPerfTab auxiliary / all model view)
 * - mode="tokens" (TokenCostTab separated auxiliary token usage panel)
 */
export default function AuxModelSummarySection({
  mode = 'performance',
  modelView = 'ALL',
  windowRange,
  enabled = true,
  refreshVersion = 0,
}) {
  const [retryCount, setRetryCount] = useState(0);
  const requestKind = mode === 'tokens' || modelView === 'AUX' ? 'ALL' : modelView;
  const { data, loading, error } = useModelCallsSummary({
    windowRange,
    requestKind,
    enabled,
    refreshVersion: `${refreshVersion}-${retryCount}`,
  });

  const groups = data?.groups || {};
  const all = data?.all || null;
  const viewKinds = useMemo(() => (
    mode === 'tokens' ? AUX_KINDS : visibleKindsForView(modelView)
  ), [mode, modelView]);

  const filteredGaps = useMemo(() => {
    const raw = Array.isArray(data?.gaps) ? data.gaps : [];
    if (mode === 'tokens') {
      return raw.filter((gap) => !gap?.kind || AUX_KINDS.includes(String(gap.kind).toUpperCase()));
    }
    if (modelView === 'AUX') {
      return raw.filter((gap) => !gap?.kind || AUX_KINDS.includes(String(gap.kind).toUpperCase()));
    }
    if (modelView !== 'ALL') {
      return raw.filter((gap) => !gap?.kind || String(gap.kind).toUpperCase() === modelView);
    }
    return raw;
  }, [data, mode, modelView]);

  const filteredCalls = useMemo(() => {
    const raw = Array.isArray(data?.calls) ? data.calls : [];
    if (modelView === 'AUX' || mode === 'tokens') {
      return raw.filter((c) => AUX_KINDS.includes(String(c?.kind || '').toUpperCase()));
    }
    if (modelView !== 'ALL') {
      return raw.filter((c) => String(c?.kind || '').toUpperCase() === modelView);
    }
    return raw;
  }, [data, mode, modelView]);

  const activeGroupRows = useMemo(() => (
    viewKinds.map((kind) => ({
      kind,
      group: groups[kind] || null,
    }))
  ), [viewKinds, groups]);

  const totalLogicalCalls = useMemo(() => {
    if (modelView === 'ALL' && all && Number.isFinite(all.logicalCalls)) return all.logicalCalls;
    return activeGroupRows.reduce((sum, item) => sum + (item.group?.logicalCalls || 0), 0);
  }, [modelView, all, activeGroupRows]);

  if (mode === 'tokens') {
    const hasAnyAuxCalls = activeGroupRows.some((item) => (item.group?.logicalCalls || 0) > 0);
    return (
      <Panel
        title="辅助模型用量（分类型独立计量）"
        testId="aux-token-panel"
        extra={<DataScopeBadge dataScope={data?.dataScope} />}
      >
        <p className="ix-chart-note" data-testid="aux-token-separation-note" style={{ marginBottom: 8 }}>
          {phrase('以下为已采集调用的辅助模型独立计量，不与正文 LLM 混算总 Token。暂无批准价格表，不展示费用金额。')}
          {data?.all?.tokenAggregationNote ? ` ${data.all.tokenAggregationNote}` : ''}
        </p>

        <Spin spinning={loading}>
          {error ? (
            <Alert
              data-testid="aux-token-error"
              type="warning"
              showIcon
              message={phrase('辅助模型用量未取到数据')}
              description={phrase('此为请求未成功，不代表辅助模型用量为 0。')}
              action={<Button size="small" onClick={() => setRetryCount((v) => v + 1)}>{phrase('重试')}</Button>}
            />
          ) : !data && !loading ? (
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={phrase('暂无可查询时间窗')} />
          ) : !loading && !hasAnyAuxCalls ? (
            <div data-testid="aux-token-empty">
              <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={phrase('所选时间窗内暂无辅助模型已采集调用')} />
            </div>
          ) : (
            <div style={{ overflowX: 'auto' }}>
              <table
                data-testid="aux-token-table"
                style={{ width: '100%', borderCollapse: 'collapse', fontSize: 12 }}
              >
                <thead>
                  <tr style={{ background: '#fafafa', borderBottom: '1px solid #f0f0f0', textAlign: 'left' }}>
                    <th style={{ padding: '7px 10px' }}>{phrase('模型类型')}</th>
                    <th style={{ padding: '7px 10px', textAlign: 'right' }}>{phrase('逻辑调用')}</th>
                    <th style={{ padding: '7px 10px', textAlign: 'right' }}>{phrase('用量覆盖')}</th>
                    <th style={{ padding: '7px 10px', textAlign: 'right' }}>{phrase('输入 Token')}</th>
                    <th style={{ padding: '7px 10px', textAlign: 'right' }}>{phrase('输出 Token')}</th>
                    <th style={{ padding: '7px 10px', textAlign: 'right' }}>{phrase('合计 Token')}</th>
                    <th style={{ padding: '7px 10px' }}>{phrase('单位')}</th>
                  </tr>
                </thead>
                <tbody>
                  {activeGroupRows.map(({ kind, group }) => {
                    const cov = group?.usageCoverage;
                    return (
                      <tr
                        key={kind}
                        data-testid={`aux-token-row-${kind.toLowerCase()}`}
                        style={{ borderBottom: '1px solid #f5f5f5' }}
                      >
                        <td style={{ padding: '7px 10px' }}><KindBadge kind={kind} /></td>
                        <td style={{ padding: '7px 10px', textAlign: 'right', fontFamily: 'monospace' }}>
                          {group ? group.logicalCalls : '—'}
                        </td>
                        <td style={{ padding: '7px 10px', textAlign: 'right', fontFamily: 'monospace' }}>
                          {formatCoverage(cov)}
                          {cov && (cov.unreportedCount > 0 || cov.invalidCount > 0) ? (
                            <span style={{ display: 'block', fontSize: 10.5, color: '#ad6800' }}>
                              {cov.unreportedCount > 0 ? phrase('未上报 {0}', [cov.unreportedCount]) : ''}
                              {cov.unreportedCount > 0 && cov.invalidCount > 0 ? ' · ' : ''}
                              {cov.invalidCount > 0 ? phrase('无效 {0}', [cov.invalidCount]) : ''}
                            </span>
                          ) : null}
                        </td>
                        <td style={{ padding: '7px 10px', textAlign: 'right', fontFamily: 'monospace' }}>
                          {formatGroupTokenDisplay(group, 'inputTokens')}
                        </td>
                        <td style={{ padding: '7px 10px', textAlign: 'right', fontFamily: 'monospace' }}>
                          {formatGroupTokenDisplay(group, 'outputTokens')}
                        </td>
                        <td style={{ padding: '7px 10px', textAlign: 'right', fontFamily: 'monospace' }}>
                          {formatGroupTokenDisplay(group, 'totalTokens')}
                        </td>
                        <td style={{ padding: '7px 10px', color: 'rgba(0,0,0,.55)' }}>
                          {group?.unit || '—'}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
              {data?.all && data.all.hybridTokenTotal === null && (
                <div
                  data-testid="aux-hybrid-null-note"
                  style={{ marginTop: 8, fontSize: 11.5, color: 'rgba(0,0,0,.55)' }}
                >
                  {phrase('跨类型混合总 Token：未合并（不与正文 LLM 混算总 Token）')}
                </div>
              )}
              <GapBadges gaps={filteredGaps} />
            </div>
          )}
        </Spin>
      </Panel>
    );
  }

  // performance mode
  const titleMap = {
    ALL: '全部已采集模型调用',
    AUX: '辅助模型调用汇总',
    EMBEDDING: 'Embedding 向量模型调用',
    RERANK: 'Rerank 精排模型调用',
    RECOMMENDATION: '推荐模型调用',
  };
  const showOverallCard = modelView === 'ALL' && all && totalLogicalCalls > 0;

  return (
    <Panel
      title={titleMap[modelView] || '已采集模型调用'}
      testId="aux-perf-panel"
      extra={<DataScopeBadge dataScope={data?.dataScope} />}
    >
      <p className="ix-chart-note" style={{ marginBottom: 10 }}>
        {phrase('数据口径：已采集调用，非受治理目录指标。P50/P95 由原始调用样本计算，不对分组均值二次平均；缺少或无效用量不会补 0。')}
      </p>

      <Spin spinning={loading}>
        {error ? (
          <Alert
            data-testid="aux-perf-error"
            type="warning"
            showIcon
            message={phrase('已采集模型调用未取到数据')}
            description={phrase('此为请求未成功，不代表调用次数或失败率为 0。')}
            action={<Button size="small" onClick={() => setRetryCount((v) => v + 1)}>{phrase('重试')}</Button>}
          />
        ) : !loading && totalLogicalCalls === 0 ? (
          <div data-testid="aux-perf-empty">
            <Empty
              image={Empty.PRESENTED_IMAGE_SIMPLE}
              description={phrase('所选时间窗内暂无已采集调用记录')}
            />
            <GapBadges gaps={filteredGaps} />
          </div>
        ) : (
          <div className="ix-stack ix-stack--tight">
            {showOverallCard && (
              <div
                data-testid="aux-perf-overall"
                style={{
                  display: 'grid',
                  gridTemplateColumns: 'repeat(auto-fit, minmax(145px, 1fr))',
                  gap: 8,
                }}
              >
                <SummaryStatCard
                  testId="aux-overall-calls"
                  label="逻辑调用 / 物理尝试"
                  value={`${all.logicalCalls} / ${all.physicalAttempts}`}
                  sub={phrase('重试 {0} 次', [all.retryCount || 0])}
                />
                <SummaryStatCard
                  testId="aux-overall-failures"
                  label="失败调用 / 降级空"
                  value={`${all.failedCalls} / ${all.degradedEmptyCount}`}
                  sub={all.failureRateComparable ? phrase('终止口径一致') : phrase('终止口径不同，不可混算失败率')}
                />
                <SummaryStatCard
                  testId="aux-overall-failure-rate"
                  label="汇总失败率"
                  value={formatFailureRate(all.failureRate, all.failureRateComparable)}
                  sub={all.failureRateComparable ? phrase('按合计失败/合计调用') : phrase('请查看下方分类型失败率')}
                />
                <SummaryStatCard
                  testId="aux-overall-latency"
                  label="耗时 P50 / P95"
                  value={`${formatDurationMs(all.latencyP50Ms)} / ${formatDurationMs(all.latencyP95Ms)}`}
                  sub={phrase('样本 {0}', [all.latencySamples || 0])}
                />
                <SummaryStatCard
                  testId="aux-overall-coverage"
                  label="用量覆盖率"
                  value={formatCoverage(all.usageCoverage)}
                  sub={phrase('不混算混合总 Token')}
                />
              </div>
            )}

            <div style={{ overflowX: 'auto' }}>
              <table
                data-testid="aux-perf-groups-table"
                style={{ width: '100%', borderCollapse: 'collapse', fontSize: 12 }}
              >
                <thead>
                  <tr style={{ background: '#fafafa', borderBottom: '1px solid #f0f0f0', textAlign: 'left' }}>
                    <th style={{ padding: '7px 10px' }}>{phrase('模型类型')}</th>
                    <th style={{ padding: '7px 10px', textAlign: 'right' }}>{phrase('逻辑调用')}</th>
                    <th style={{ padding: '7px 10px', textAlign: 'right' }}>{phrase('物理尝试 / 重试')}</th>
                    <th style={{ padding: '7px 10px', textAlign: 'right' }}>{phrase('失败 / 降级空')}</th>
                    <th style={{ padding: '7px 10px', textAlign: 'right' }}>{phrase('失败率')}</th>
                    <th style={{ padding: '7px 10px', textAlign: 'right' }}>{phrase('P50 / P95（样本）')}</th>
                    <th style={{ padding: '7px 10px', textAlign: 'right' }}>{phrase('用量覆盖')}</th>
                  </tr>
                </thead>
                <tbody>
                  {activeGroupRows.map(({ kind, group }) => (
                    <tr
                      key={kind}
                      data-testid={`aux-perf-row-${kind.toLowerCase()}`}
                      style={{ borderBottom: '1px solid #f5f5f5' }}
                    >
                      <td style={{ padding: '7px 10px' }}><KindBadge kind={kind} /></td>
                      <td style={{ padding: '7px 10px', textAlign: 'right', fontFamily: 'monospace' }}>
                        {group ? group.logicalCalls : '—'}
                      </td>
                      <td style={{ padding: '7px 10px', textAlign: 'right', fontFamily: 'monospace' }}>
                        {group ? `${group.physicalAttempts} / ${group.retryCount}` : '—'}
                      </td>
                      <td style={{ padding: '7px 10px', textAlign: 'right', fontFamily: 'monospace' }}>
                        {group ? `${group.failedCalls} / ${group.degradedEmptyCount}` : '—'}
                      </td>
                      <td style={{ padding: '7px 10px', textAlign: 'right', fontFamily: 'monospace' }}>
                        {group ? formatFailureRate(group.failureRate, true) : '—'}
                      </td>
                      <td style={{ padding: '7px 10px', textAlign: 'right', fontFamily: 'monospace', whiteSpace: 'nowrap' }}>
                        {group && group.latencySamples > 0
                          ? `${formatDurationMs(group.latencyP50Ms)} / ${formatDurationMs(group.latencyP95Ms)} (${group.latencySamples})`
                          : '—'}
                      </td>
                      <td style={{ padding: '7px 10px', textAlign: 'right', fontFamily: 'monospace' }}>
                        {group ? formatCoverage(group.usageCoverage) : '—'}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>

            <GapBadges gaps={filteredGaps} />

            {data?.truncated && (
              <div style={{ fontSize: 11, color: '#ad6800' }}>
                {phrase('调用列表已达到返回上限，当前明细仅展示部分样本。')}
              </div>
            )}

            {filteredCalls.length > 0 && (
              <details className="ix-business-details" data-testid="aux-perf-calls-details">
                <summary>{phrase('已采集逻辑调用明细（{0} 条）', [filteredCalls.length])}</summary>
                <div style={{ overflowX: 'auto', marginTop: 6 }}>
                  <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: 11.5 }}>
                    <thead>
                      <tr style={{ background: '#fafafa', borderBottom: '1px solid #f0f0f0', textAlign: 'left' }}>
                        <th style={{ padding: '6px 8px' }}>{phrase('类型')}</th>
                        <th style={{ padding: '6px 8px' }}>{phrase('模型 / 版本')}</th>
                        <th style={{ padding: '6px 8px' }}>{phrase('规模')}</th>
                        <th style={{ padding: '6px 8px', textAlign: 'right' }}>{phrase('耗时')}</th>
                        <th style={{ padding: '6px 8px', textAlign: 'right' }}>{phrase('尝试 / 重试')}</th>
                        <th style={{ padding: '6px 8px' }}>{phrase('结果')}</th>
                        <th style={{ padding: '6px 8px' }}>{phrase('用量状态')}</th>
                        <th style={{ padding: '6px 8px', textAlign: 'right' }}>{phrase('输入 / 输出 / 合计')}</th>
                      </tr>
                    </thead>
                    <tbody>
                      {filteredCalls.map((call, idx) => (
                        <tr
                          key={`${call.traceId || 't'}-${call.spanId || idx}`}
                          style={{ borderBottom: '1px solid #f5f5f5' }}
                        >
                          <td style={{ padding: '6px 8px' }}><KindBadge kind={call.kind} /></td>
                          <td style={{ padding: '6px 8px', fontFamily: 'monospace', maxWidth: 220, overflowWrap: 'anywhere' }}>
                            {call.model || call.operation || '—'}
                            {call.version ? <span style={{ color: 'rgba(0,0,0,.45)' }}> ({call.version})</span> : null}
                          </td>
                          <td style={{ padding: '6px 8px', whiteSpace: 'nowrap' }}>{formatModelScale(call)}</td>
                          <td style={{ padding: '6px 8px', textAlign: 'right', fontFamily: 'monospace' }}>
                            {formatDurationMs(call.durationMs)}
                          </td>
                          <td style={{ padding: '6px 8px', textAlign: 'right', fontFamily: 'monospace' }}>
                            {call.attemptCount ?? 1} / {call.retryCount ?? 0}
                          </td>
                          <td style={{ padding: '6px 8px', whiteSpace: 'nowrap' }}>
                            <span style={{ color: call.failed ? '#cf1322' : call.degradedEmpty ? '#ad6800' : '#237804' }}>
                              {call.outcome || call.statusCode || '—'}
                            </span>
                            {call.degradedEmpty ? <span style={{ marginLeft: 4, color: '#ad6800' }}>{phrase('降级空')}</span> : null}
                            {call.errorCode ? <span style={{ marginLeft: 4, color: '#cf1322' }}>{call.errorCode}</span> : null}
                          </td>
                          <td style={{ padding: '6px 8px', whiteSpace: 'nowrap' }}>
                            {getUsageStateLabel(call.usageState)}
                          </td>
                          <td style={{ padding: '6px 8px', textAlign: 'right', fontFamily: 'monospace', whiteSpace: 'nowrap' }}>
                            {formatUsageCount(call.inputTokens, call.usageState)}
                            {' / '}
                            {formatUsageCount(call.outputTokens, call.usageState)}
                            {' / '}
                            {formatUsageCount(call.totalTokens, call.usageState)}
                            {call.unit ? ` ${call.unit}` : ''}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </details>
            )}
          </div>
        )}
      </Spin>
    </Panel>
  );
}
