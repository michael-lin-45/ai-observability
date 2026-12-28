import React, { useCallback, useMemo } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Spin from 'antd/es/spin';
import { useInsightSnapshot } from '../context/InsightSnapshotContext';
import { InsightTrafficEvidence } from '../components/InsightEvidencePanels';
import { InsightDemoReceipts, InsightSessionCohort, InsightWealthPurchaseFunnel } from '../components/InsightDataPanels';
import useInsightTabSlice from '../hooks/useInsightTabSlice';
import useInsightCatalogRows from '../hooks/useInsightCatalogRows';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import InsightSliceReadiness from '../components/InsightSliceReadiness';
import InsightReferenceSection from '../components/InsightReferenceSection';
import InsightSliceTable, { SLICE_COMMON_COLUMNS, sliceColumns } from '../components/InsightSliceTable';
import { InsightSliceKpiCard, InsightWaitingCard } from '../components/InsightSliceCard';
import { Panel } from '../components/insightPresentation';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';

/**
 * FunnelTab — 业务转化漏斗 TAB（P2-5：迁移到统一受治理快照）。
 *
 * ★ 本 Tab 最重要的一个判断：**没有 cohort 合同就不画漏斗**。
 *   旧实现从 `/ai/conversion-funnel` 取一条五阶段漏斗并绘成 ECharts 图形；运行态实测该接口
 *   返回**全 0**（5 阶段 `count=0`、明细全 0、`conversionRate`/`abandonRate` 均为 `—`、
 *   `dropOffs`/`abandonPie` 空数组）—— 也就是说图形一直是空壳，而页面还给它配了彩色气泡，
 *   读者只会得出「转化率很低」的错误印象。
 *
 * ★ 更要紧的是**口径**（沿用 AIINS-P0-04 的结论并再往前一步）：
 *   设计 §5.1 明确「总进入仅取首阶段去重群体，**不加总阶段**」。而受治理目录里的
 *   BUS-007/008（提示问）、BUS-017（搜索结果卡）、BUS-009（办理启动）、BUS-012（跳转）、
 *   BUS-002/003（内部业务结果）是**各自独立口径的事件流**，并不保证是同一批人：
 *   把它们首尾相接画成一条漏斗，等于宣称一个不存在的分母。
 *   所以本 Tab 把它们作为**并列线索**逐项呈现（每项各自的状态、值、数据点时刻），
 *   只在拿到「单一 cohort 的逐阶段事件合同」时才恢复漏斗形态。
 *
 * ★ 另两条不得违反的呈现纪律：
 *   - `BUS-020`（外部真实办结）目录状态是 `WAITING_EXTERNAL` ⇒ **不得**用会话 `completed`
 *     冒充交易办结，也不得把它画进任何「转化成功」的位置；
 */
function FunnelTab({ active = true } = {}) {
  useI18n();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const snapshot = useInsightSnapshot();
  const { pending, slice, error, windowMismatch, metrics, reload } = useInsightTabSlice('funnel');

  /** ★ 两套一起刷（I-34）：同窗内只刷共享快照不会让本 Hook 重取切片。 */
  const refreshAll = useCallback(
    () => Promise.allSettled([snapshot.reload(), reload()]),
    [snapshot, reload]
  );
  useGlobalRefresh(refreshAll, { enabled: active });

  /**
   * ★ 从**目录覆盖**取本 Tab 规则未覆盖、但必须据实呈现的项：
   *   BUS-020 真实办结率（`WAITING_EXTERNAL`）—— 它没有规则，因此不在 funnel 切片里。
   */
  const { rowsById } = useInsightCatalogRows(['BUS-020']);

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

  const verdict = pending ? 'pending' : ruleDefined > 0 ? 'auto' : 'none';
  const allStale = !pending && ruleMetrics.length > 0 && readiness.stale === ruleMetrics.length;

  /** 按业务环节排序呈现，而不是按 metricId 字典序 —— 读者关心的是流程顺序。 */
  const lineage = useMemo(() => {
    const order = STAGE_ORDER.map((id) => metrics.find((row) => row.metricId === id)).filter(Boolean);
    const rest = metrics.filter((row) => !STAGE_ORDER.includes(row.metricId));
    return [...order, ...rest].filter(row => !['USG-014', 'USG-015'].includes(row.metricId));
  }, [metrics]);

  const settleRow = rowsById.get('BUS-020') || null;
  const hasSettlements = Boolean(settleRow?.hasValue);
  const activity = slice?.observations;
  /** 统计时段徽标：分步流失率右侧必须写明这是哪一段时间的口径，避免跨窗混读。 */
  const rangeLabel = typeof snapshot.range === 'string' ? snapshot.range : '';
  const periodLabel = rangeLabel ? `${phrase('所选时段内')} · ${rangeLabel}` : phrase('所选时段内');
  const cohortAvailable = Array.isArray(activity?.cohort);
  const hasCohort = cohortAvailable && activity.cohort.some(row => row.entered > 0);
  const visible = lineage.filter(row => row.hasValue);
  const groups = visible.length <= 4 ? [visible] : [
    visible.filter(row => !PAIRED_METRICS.has(row.metricId)),
    visible.filter(row => PAIRED_METRICS.has(row.metricId)),
  ].filter(group => group.length);
  const diagnosticGaps = Number(!cohortAvailable) + Number(!hasSettlements);

  return (
    <div
      data-testid="funnel-tab"
      data-loading={pending ? '1' : '0'}
      data-snapshot-id={snapshot.snapshotId || ''}
      data-metric-count={metrics.length}
      data-rule-metric-count={ruleMetrics.length}
      data-all-stale={allStale ? '1' : '0'}
      className="ix-stack"
    >
      {error && (
        <Alert
          data-testid="funnel-error"
          type="error"
          showIcon
          message={phrase('业务转化未取到数据')}
          description={
            <>
              {diagnostics && <div>{error}</div>}
              {/* ★「没拿到数」不得被读成「确实没有转化」（I-16 / I-25 同族） */}
              <div style={{ marginTop: 4 }}>{phrase('此为「没拿到数」，不代表「本窗没有转化发生」。')}</div>
              <Button size="small" style={{ marginTop: 8 }} onClick={refreshAll}>
                {phrase('重试')}
              </Button>
            </>
          }
        />
      )}

      {windowMismatch && !error && (
        <Alert
          data-testid="funnel-window-mismatch"
          type="warning"
          showIcon
          message={phrase(diagnostics ? '本 TAB 与页头摘要条不在同一时间窗' : '时段已更新，请刷新')}
          description={diagnostics ? phrase('刚跨过 5 分钟窗口边界。点右上角刷新可对齐；对齐前不要把两处的数字放在一起比较。') : undefined}
        />
      )}

      {/* ── ① 本窗口径（紧凑筹码 + 一行结论，替代原来的长段落） ── */}
      <InsightSliceReadiness
        testIdPrefix="funnel"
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
        {/* ★ UI 重设计第三阶段（§10.7）：纵向节奏由 `.ix-stack` 统一给出 */}
        <div className="ix-stack">
          {visible.length > 0 && <section data-testid="business-overview">
            <h3 className="ix-perf-overview-title">{phrase('业务环节指标')}</h3>
            {groups.map(group => (
              <div key={group[0].metricId} className="ix-kpis ix-kpis--compact ix-business-row"
                style={{ '--business-columns': Math.min(group.length, 4) }}>
                {group.map((row, index) => (
                  <InsightSliceKpiCard key={row.metricId} testIdPrefix="business-kpi" loading={pending} row={row}
                    valueNote={row.queryStatus === 'STALE' ? phrase('历史参考') : null}
                    spec={{ metricId: row.metricId, label: row.displayName, kindLabel: row.unit || '',
                      bg: ['#f0f5ff', '#f6ffed', '#fff7e6', '#f9f0ff'][index % 4] }} />
                ))}
              </div>
            ))}
          </section>}
          {/* ── ② 业务环节线索：并列呈现，不首尾相接（口径不同即不得拼漏斗） ── */}
          {/* ★ 卡头只留**名字**（「业务环节线索」）；原卡头括号里的「各环节独立口径，并列不入同一分母」
              与表格下方的禁令同属「口径规矩」，下沉到卡体内的说明行 —— 标题与限定条件不再同处一行。 */}
          {!pending && !error && <InsightWealthPurchaseFunnel counts={activity?.wealthPurchase}
            nearby={activity?.wealthPurchaseNearby} diagnostics={diagnostics} periodLabel={periodLabel} />}
          <InsightTrafficEvidence rows={activity?.traffic} />
          {hasCohort && <InsightSessionCohort diagnostics={diagnostics} cohort={activity.cohort} periodLabel={periodLabel} />}
          {!hasCohort && !pending && !error && (
            <Panel title="会话进展" dense testId="insight-session-cohort-status">
              <p className="ix-chart-note">{cohortAvailable
                ? phrase('该时段记录到 {0} 个进入会话。', [0])
                : phrase('暂未取得会话进展数据。')}</p>
            </Panel>
          )}
          <div className="ix-report-grid">
            <InsightDemoReceipts rows={activity?.demoReceipts} />
            {hasSettlements && <Panel title="外部业务办结" dense>
              <InsightSliceTable testId="funnel-external-settlements" rows={[settleRow]} columns={SLICE_COMMON_COLUMNS} />
            </Panel>}
          </div>
          {diagnostics && <Panel title="业务环节指标" dense
            extra={<span className="ix-chart-note">{phrase('默认收拢，展开查看逐环节明细')}</span>}>
            <details className="ix-business-details" open={diagnostics}>
              <summary>{phrase('展开业务环节明细表')}</summary>
            <div className="ix-stack ix-stack--tight">
              {allStale && !error && <Alert
                data-testid="funnel-stale-banner"
                type="warning"
                showIcon
                message={phrase('环节指标的历史观测仅供参考')}
              />}
              <div className="ix-note">{phrase(diagnostics ? '各环节独立口径，并列不入同一分母。' : '各环节按独立样本统计')}</div>
              {lineage.length === 0 ? (
                <div data-testid="funnel-lineage-empty" className="ix-note">
                  {phrase('本窗没有业务转化环节的受治理指标行。')}
                </div>
              ) : (
                <InsightSliceTable
                  testId="funnel-lineage-table"
                  rows={diagnostics ? lineage : lineage.filter(row => row.hasValue)}
                  columns={sliceColumns(STAGE_COLUMN)}
                  emptyText="本窗无业务转化环节行"
                />
              )}
              {diagnostics && <div className="ix-note">
                {phrase('上表各行取的是「该环节自己的事件口径」，不是同一批人逐级收敛 —— 因此不给出总转化率，也不把各行数值相加。')}
              </div>}
            </div>
            </details>
          </Panel>}

          {/* ── ③ 需要合同才能给的环节：显式等待，不画替代图 ── */}
          {diagnostics && diagnosticGaps > 0 && <div
            data-testid="funnel-contract-gaps"
            data-count={diagnosticGaps}
            className="ix-comparison"
          >
            {!cohortAvailable && <InsightWaitingCard
              testId="funnel-cohort-waiting"
              title="同 cohort 漏斗与总进入"
              reason="缺「单一 cohort 的逐阶段事件合同」：现有环节是各自独立的指标口径，不保证是同一批人。"
              guidance="设计 §5.1 要求总进入只取首阶段去重群体、且禁止逐阶段求和；合同就位前不拼漏斗。"
            />}
            {!hasSettlements && <InsightWaitingCard
              testId="funnel-settle-waiting"
              title="真实办结率（BUS-020）"
              reason={
                settleRow
                  ? phrase('目录状态 {0}：{1}', [
                      settleRow.queryStatus,
                      phrase(settleRow.reason || '等待外部系统真值（未发源查询）'),
                    ])
                  : '目录中未找到 BUS-020，无法确认其状态。'
              }
              guidance="外部真实办结以外部系统回传为准；会话 completed 不冒充交易办结。"
            />}
          </div>}

          <InsightReferenceSection
            testIdPrefix="funnel"
            references={slice?.historicalReferences || []}
          />
        </div>
      </Spin>
    </div>
  );
}

/* ─────────────────────────── 呈现映射与列 ─────────────────────────── */

/**
 * 业务环节标签。★ 只做**称呼映射**，不改变任何数值口径 ——
 * 具体取值仍由后端按各自合同给出（BUS-007/008 提示问、BUS-017 搜索结果卡、
 * BUS-009 办理启动、BUS-012 跳转、BUS-002/003 内部业务结果、USG-006/014/015 用户侧）。
 */
const STAGE_LABELS = {
  'USG-006': '用户侧 · 激活',
  'USG-014': '用户侧 · 完成',
  'USG-015': '用户侧 · 关键动作',
  'BUS-007': '业务侧 · 提示问',
  'BUS-008': '业务侧 · 提示问（备）',
  'BUS-017': '业务侧 · 搜索结果卡',
  'BUS-009': '业务侧 · 办理启动',
  'BUS-012': '业务侧 · 跳转外部',
  'BUS-018': '业务侧 · 办理次数',
  'BUS-002': '内部结果 · 兜底回答',
  'BUS-003': '内部结果 · 转兜底',
};

/** 流程顺序（读者关心的是「从进入到办结」的先后，不是 ID 字典序）。 */
const PAIRED_METRICS = new Set(['BUS-007', 'BUS-008', 'BUS-002', 'BUS-003']);
const STAGE_ORDER = [
  'USG-006',
  'USG-014',
  'USG-015',
  'BUS-007',
  'BUS-008',
  'BUS-017',
  'BUS-009',
  'BUS-012',
  'BUS-018',
  'BUS-002',
  'BUS-003',
];

const STAGE_COLUMN = {
  title: '业务环节',
  key: 'stage',
  render: (_, row) => (
    <span style={{ fontSize: 12, fontWeight: 500 }}>
      {phrase(STAGE_LABELS[row.metricId] || '其它环节')}
    </span>
  ),
};

export default FunnelTab;
