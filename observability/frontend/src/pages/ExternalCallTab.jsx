import React, { useCallback, useMemo } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Spin from 'antd/es/spin';
import { useInsightSnapshot } from '../context/InsightSnapshotContext';
import { useAuth } from '../security/AuthContext';
import { InsightOverviewCards, InsightCallLedger, InsightTrend } from '../components/InsightDataPanels';
import InsightRagPanel, { ragScopeLabel } from '../components/InsightRagPanel';
import { Panel } from '../components/insightPresentation';
import useInsightTabSlice from '../hooks/useInsightTabSlice';
import { resolveInsightTabWindow } from '../services/insightAdapters';
import useInsightCatalogRows from '../hooks/useInsightCatalogRows';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import InsightSliceReadiness from '../components/InsightSliceReadiness';
import InsightReferenceSection from '../components/InsightReferenceSection';
import InsightSliceTable, { sliceColumns } from '../components/InsightSliceTable';
import { InsightSliceKpiCard, InsightWaitingCard } from '../components/InsightSliceCard';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';

/**
 * ExternalCallTab — 外部调用 TAB（P2-7：迁移到统一受治理快照）。
 *
 * ★ 本 Tab 迁移时**删掉了一条假数据路径**，这是它最重要的一处改动：
 *   旧实现调用 `GET /api/v1/invocations?category=all|mcp`，运行态实测返回 **10 行
 *   `provenance: "seed"`** 的固定台账（`crm.getCustomer` 1820 次、`risk.evaluate` 940 次…），
 *   即 `InvocationRecordService.seed()` 的演示数据 —— 与真实运行无关。
 *   P0 阶段只做到「seed 不计入汇总 + 默认折叠」，但**折叠区仍在页面内、且 Tab 里带着
 *   Skill/MCP 排名形态的表格**，读者很容易把它当成「调用级真实台账」。设计 §5.1 的裁决是
 *   「固定 seed **只进独立 DEMO 模式**；缺调用级源时不显示工具 / MCP / SKILL 真实排行榜」，
 *   因此本 Tab 现在**根本不调用** `/invocations`，排名位置改为显式等待态并点名缺源责任方。
 *
 * ★ 数据来源：与页头摘要条同一份 v2 快照的 `external` 切片（7 项）。
 *   旧的 `/ai/external-calls` 端点并不存在（实测 404），旧 `/invocations` 即上述 seed 台账。
 *
 * ★ 分来源呈现（设计 §5.1）：外部服务（REL-016/005/018）、RAG 链路（RUN-006/007/008）、
 *   检索质量（QLT-011）三组**各自成组**，不把「请求数」与「耗时」拼进同一分母。
 */
function ExternalCallTab({ active = true, callType, onCallTypeChange, callPage, onCallPageChange, onOpenFailure, onCallsReady } = {}) {
  useI18n();
  const { hasPermission } = useAuth();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const snapshot = useInsightSnapshot();
  const { pending, slice, error, windowMismatch, metrics, reload } = useInsightTabSlice('external');
  const trendWindow = resolveInsightTabWindow(slice, snapshot);

  /** ★ 两套一起刷（I-34）：同窗内只刷共享快照不会让本 Hook 重取切片。 */
  const refreshAll = useCallback(
    () => Promise.allSettled([snapshot.reload(), reload()]),
    [snapshot, reload]
  );
  useGlobalRefresh(refreshAll, { enabled: active });

  /**
   * ★ 目录覆盖里取本 Tab 规则**未覆盖**的调用级排名指标：
   *   AGT-016/017/018 目录状态为 `WAITING_SOURCE` ⇒ 用它们的真实状态说明「为什么没有排名」，
   *   而不是写死一句「待接入」（写死会在上游状态变化后变成过期声明）。
   */
  const { rowsById, missing } = useInsightCatalogRows(['AGT-016', 'AGT-017', 'AGT-018']);

  /**
   * ★ 「可自动判定」只能取**后端**返回的 dataReadiness.ruleDefined，不能前端自己数「有 ruleId 的行数」。
   *   枚举语义（InsightRuleStatus）：DEFINED = 有版本化规则**且本次样本达标**，才可产出当前结论；
   *   而 STALE_REFERENCE_ONLY（越阈但过期）与 SAMPLE_BELOW_MINIMUM（样本不足）同样带 ruleId，
   *   却**明确不许产出当前结论**。前端自己数会把它们算成「可判定」，等于把过期点升格为当前故障。
   */
  const ruleDefined = slice?.dataReadiness?.ruleDefined ?? 0;

  const ruleMetrics = useMemo(() => metrics.filter((row) => !!row.ruleId), [metrics]);
  const unruledMetrics = useMemo(
    () => metrics.filter((row) => !row.ruleId && row.ruleStatus === 'SCANNED_UNDEFINED'),
    [metrics]
  );

  const readiness = useMemo(() => {
    const withValue = ruleMetrics.filter((row) => row.hasValue).length;
    const waiting = ruleMetrics.filter((row) => row.isWaiting).length;
    const unavailable = ruleMetrics.filter(
      (row) => !row.isWaiting && row.queryStatus === 'UNAVAILABLE'
    ).length;
    const noData = ruleMetrics.filter((row) => row.queryStatus === 'NO_DATA').length;
    const observationOnly = ruleMetrics.filter((row) => row.thresholdStatus === 'UNKNOWN').length;
    const stale = ruleMetrics.filter((row) => row.ruleStatus === 'STALE_REFERENCE_ONLY').length;
    return {
      slice: metrics.length,
      governed: ruleDefined,
      withValue,
      waiting,
      unavailable,
      noData,
      observationOnly,
      stale,
      undefinedRule: unruledMetrics.length,
    };
  }, [metrics, ruleMetrics, unruledMetrics, ruleDefined]);

  const kpis = useMemo(
    () => KPI_SPECS.map((spec) => ({ ...spec, row: metricOf(metrics, spec.metricId) })),
    [metrics]
  );

  /** 分来源分组：顺序即读者关心的顺序（总量 → 错误 → 链路耗时 → 检索质量）。 */
  const groups = useMemo(
    () =>
      SOURCE_GROUPS.map((group) => ({
        ...group,
        rows: group.metricIds
          .map((id) => metrics.find((row) => row.metricId === id))
          .filter(Boolean),
      })).filter((group) => group.rows.length > 0),
    [metrics]
  );

  // 服务指标与逐次调用统计分行展示，避免混用分母。
  const displayedKpis = diagnostics ? kpis : kpis.slice(0, 3);
  const calls = slice?.observations?.calls;
  const records = Array.isArray(calls) ? calls : [];
  const recorded = records.filter(row => row.outcomes > 0);
  const sum = (rows, key) => rows.length && rows.every(row => Number.isFinite(row[key]))
    ? rows.reduce((total, row) => total + row[key], 0) : null;
  const verdict = pending ? 'pending' : ruleDefined > 0 ? 'auto' : 'none';
  const kpisWithValues = displayedKpis.map(({ row }) => row).filter(row => row?.hasValue);
  const allStale = !pending && kpisWithValues.length > 0
    && kpisWithValues.every(row => row.queryStatus === 'STALE');

  /** 缺源责任方来自目录真实状态，不写死。 */
  const rankingGap = useMemo(() => {
    const rows = ['AGT-016', 'AGT-017', 'AGT-018']
      .map((id) => rowsById.get(id))
      .filter(Boolean);
    if (rows.length === 0) {
      return phrase('目录中未找到 AGT-016 / AGT-017 / AGT-018，无法确认其状态。');
    }
    const states = rows.map((row) => `${row.metricId} ${row.queryStatus}`).join('、');
    const reason = rows.find((row) => row.reason)?.reason;
    return reason ? `${states}：${reason}` : states;
  }, [rowsById]);

  return (
    <div
      data-testid="external-tab"
      data-loading={pending ? '1' : '0'}
      data-snapshot-id={snapshot.snapshotId || ''}
      data-metric-count={metrics.length}
      data-rule-metric-count={ruleMetrics.length}
      data-all-stale={allStale ? '1' : '0'}
      className="ix-stack"
    >
      {error && (
        <Alert
          data-testid="external-error"
          type="error"
          showIcon
          message={phrase('外部调用未取到数据')}
          description={
            <>
              {diagnostics && <div>{error}</div>}
              {/* ★「没拿到数」不得被读成「确实没有外部调用」 */}
              <div style={{ marginTop: 4 }}>{phrase('此为「没拿到数」，不代表「本窗没有外部调用」。')}</div>
              <Button size="small" style={{ marginTop: 8 }} onClick={refreshAll}>
                {phrase('重试')}
              </Button>
            </>
          }
        />
      )}

      {windowMismatch && !error && (
        <Alert
          data-testid="external-window-mismatch"
          type="warning"
          showIcon
          message={phrase(diagnostics ? '本 TAB 与页头摘要条不在同一时间窗' : '时段已更新，请刷新')}
          description={diagnostics ? phrase('刚跨过 5 分钟窗口边界。点右上角刷新可对齐；对齐前不要把两处的数字放在一起比较。') : undefined}
        />
      )}

      {/* ── ① 本窗口径 ── */}
      <InsightSliceReadiness
        testIdPrefix="external"
        error={error}
        counts={readiness}
        unruledIds={unruledMetrics.map((row) => row.metricId)}
        verdict={verdict}
        pending={pending}
        snapshot={{
          snapshotId: snapshot.snapshotId,
          range: snapshot.range,
          catalogVersion: snapshot.catalogVersion,
          ruleVersion: snapshot.ruleVersion,
        }}
      />

      <Spin spinning={pending}>
        {/* ★ UI 重设计第三阶段（§10.7）：纵向节奏改由 `.ix-stack` 统一给出，
            不再逐块手写 `marginBottom: 16` —— 漏一处就会出现「有的挤、有的空」。 */}
        <div className="ix-stack">
          {/* ── ② 关键量：逐项标量纲，不拼同一分母 ── */}
          {!diagnostics && (records.length > 0 || displayedKpis.length > 0) && <section data-testid="external-call-overview">
            <h3 className="ix-perf-overview-title">{phrase('外部调用概览')}</h3>
            {records.length > 0 && <InsightOverviewCards entries={[
              ['累计调用次数', sum(records, 'calls'), '#3975b7'],
              ['已记录成功次数', sum(recorded, 'succeeded'), '#16877f'],
              ['已记录失败次数', sum(recorded, 'failed'), '#d97706'],
            ]} />}
          </section>}
          {displayedKpis.length > 0 && <div data-testid="external-kpis" className="ix-kpis ix-kpis--compact ix-kpis--3col">
            {displayedKpis.map((kpi) => (
              <InsightSliceKpiCard
                key={kpi.metricId}
                testIdPrefix="external-kpi"
                spec={kpi}
                row={kpi.row}
                valueNote={kpi.row?.queryStatus === 'STALE' ? phrase('历史参考') : null}
                loading={pending}
              />
            ))}
          </div>}

          <InsightCallLedger rows={calls} callType={callType} onCallTypeChange={onCallTypeChange}
            callPage={callPage} onCallPageChange={onCallPageChange}
            onOpenFailure={onOpenFailure} onCallsReady={onCallsReady}
            failureTraces={hasPermission('OBS_TRACE_READ') ? slice?.observations?.failureTraces : undefined} />
          {!pending && !error && !windowMismatch && !Array.isArray(calls) &&
            <Panel title="调用明细">
              <p className="ix-chart-note">{phrase('暂未取得调用明细。')}</p>
            </Panel>}
          {/* ── ③ 分来源明细：外部服务 / RAG 链路 / 检索质量各自成组 ── */}
          {groups.filter(() => diagnostics).map((group) => (
            <details key={group.key} className="ix-card ix-detail-disclosure" open={diagnostics || undefined}>
              <summary>{phrase(group.title)}{!diagnostics && ` · ${phrase('指标明细')}`}</summary>
              <div className="ix-stack ix-stack--tight">
                {diagnostics && <div className="ix-note">{phrase(group.note)}</div>}
                <InsightSliceTable
                  testId={`external-group-${group.key}`}
                  rows={diagnostics ? group.rows : group.rows.filter(row => row.hasValue)}
                  columns={sliceColumns(METRIC_COLUMN)}
                  emptyText="本窗无该来源的可显示行"
                />
              </div>
            </details>
          ))}

          <InsightRagPanel observations={slice?.observations?.rag} calls={calls} />
          <div className="ix-report-grid">
            <InsightTrend title="RAG 时延趋势" window={trendWindow} observations={slice?.observations?.trend} unit=" ms" scopeLabel={ragScopeLabel}
              labels={{ 'RUN-006': '向量检索 P95', 'RUN-007': '结果重排 P95', 'RUN-008': '检索链路 P95' }} />
            <InsightTrend title="检索空结果趋势" window={trendWindow} observations={slice?.observations?.trend} unit="%"
              labels={{ 'QLT-011': '检索空结果占比' }} />
          </div>
          {/* ── ④ 调用级排名：缺受治理源 ⇒ 显式等待，且**不再**用 seed 台账充数 ── */}
          <div className="ix-stack ix-stack--tight">
            <InsightWaitingCard
              testId="external-ranking-waiting"
              title="工具函数 / SKILL / MCP 调用级排名"
              reason={rankingGap}
              guidance="调用级真实埋点接入前不显示排名。已移除旧的固定 DEMO 台账视图（provenance=seed 的 10 行与真实运行无关，只允许出现在独立 DEMO 模式）；seed 数字不得作为当前调用出现。"
            />
            {diagnostics && missing.length > 0 && (
              <div data-testid="external-ranking-missing" className="ix-note ix-note--warn">
                {phrase('目录中未找到：{0}（这是「目录没有这一项」，不是「这一项没数据」）。', [missing.join('、')])}
              </div>
            )}
          </div>

          <InsightReferenceSection
            testIdPrefix="external"
            references={slice?.historicalReferences || []}
          />
        </div>
      </Spin>
    </div>
  );
}

/* ─────────────────────────── 呈现映射与列 ─────────────────────────── */

/**
 * §5.1 指定的外部调用首期指标。`kindLabel` 是**量纲标签**：
 * 「总请求」是计数，「错误率 / 无结果占比」是比值，二者不可相加。
 */
const KPI_SPECS = [
  { metricId: 'REL-016', label: '服务入口请求', kindLabel: '计数', bg: '#f0f5ff' },
  { metricId: 'REL-005', label: '服务异常报错率', kindLabel: '错误率', bg: '#fff2f0' },
  { metricId: 'AGT-019', label: 'Skill 加载/解析失败率', kindLabel: '错误率', bg: '#fff7e6' },
  { metricId: 'QLT-011', label: '检索空结果占比', kindLabel: '占比', bg: '#f9f0ff' },
];

/** 来源分组（设计 §5.1「分来源展示」）：组内才是同口径，跨组不合并。 */
const SOURCE_GROUPS = [
  {
    key: 'service',
    title: '外部服务',
    metricIds: ['REL-016', 'REL-005', 'AGT-019'],
    note: '服务与模型的请求量与错误率分别来自各自合同；错误率是比值，不与请求量相加。',
  },
  {
    key: 'rag',
    title: 'RAG 链路耗时',
    metricIds: ['RUN-006', 'RUN-007', 'RUN-008'],
    note: '分阶段展示检索、重排及 RAG 检索链路总耗时。' ,
  },
  {
    key: 'retrieval',
    title: '检索质量',
    metricIds: ['QLT-011'],
    note: '检索无结果占比属质量代理信号，不代表答案正确性。',
  },
];

const METRIC_COLUMN = {
  title: '来源',
  key: 'source',
  render: (_, row) => (
    <span style={{ fontSize: 12, fontWeight: 500 }}>{phrase(SOURCE_LABEL[row.metricId] || '其它')}</span>
  ),
};

const SOURCE_LABEL = {
  'REL-016': '外部服务 · 请求量',
  'REL-005': '外部服务 · 错误率',
  'AGT-019': 'Skill 加载/解析失败率',
  'RUN-006': 'RAG · 检索',
  'RUN-007': 'RAG · 重排',
  'RUN-008': 'RAG · 检索总耗时',
  'QLT-011': '检索 · 无结果占比',
};

function metricOf(metrics, metricId) {
  return metrics.find((row) => row.metricId === metricId) || null;
}

export default ExternalCallTab;
