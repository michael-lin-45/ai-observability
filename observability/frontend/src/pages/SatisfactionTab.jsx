import React, { useCallback, useMemo } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Empty from 'antd/es/empty';
import Spin from 'antd/es/spin';
import Table from 'antd/es/table';
import ReactEChartsCore from '../components/charts/EChart';
import { useInsightSnapshot } from '../context/InsightSnapshotContext';
import useInsightTabSlice from '../hooks/useInsightTabSlice';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { useScopedQuery } from '../hooks/useScopedQuery';
import InsightSliceReadiness from '../components/InsightSliceReadiness';
import InsightReferenceSection from '../components/InsightReferenceSection';
import InsightSliceTable, { sliceColumns } from '../components/InsightSliceTable';
import { InsightSliceKpiCard } from '../components/InsightSliceCard';
import { Panel } from '../components/insightPresentation';
import { Mono } from '../components/insightSliceAtoms';
import { formatMetricValue } from '../services/insightAdapters';
import { observationRow } from '../services/insightObservations';
import { fetchSatisfaction } from '../api/client';
import { openSessionReplay } from '../utils/nav';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { useAuth } from '../security/AuthContext';
import { useI18n } from '../i18n/I18nProvider';
import { localizeColumns, phrase } from '../i18n/phrases';

const ratingColors = { satisfied: '#52c41a', neutral: '#faad14', unsatisfied: '#ff4d4f' };

/**
 * 2026-12-10：会话评价（①）这张卡曾按主人要求隐藏（局部版面裁剪）。
 * 2026-12-13：**主人裁决恢复显示**（AI 洞察重构清单 WP-5 满意度双轴图随本卡一并可见）。
 *
 * 只裁剪过版面，从未裁剪取数与口径：
 *   - ③「低评价会话」复用同一份 `sessionState`，**取数不能删**，否则 ③ 一起空掉；
 *   - 卡片、钩子（`satisfaction-session-*`）与既有断言仍留在 DOM 里，只是 `display:none`，
 *     所以本次改动不动设计 39 §5.1 的三区口径，也不删既有回归覆盖；
 *   - `SatisfactionTab.p2` 里依赖该卡 DOM 的用例按同一个开关 skipIf，`true` 即自动恢复运行（不是删用例）。
 */
export const SHOW_SESSION_RATING = true;

/**
 * SatisfactionTab — 用户满意度 TAB（P2-6：迁移到统一受治理快照）。
 *
 * 设计 39 §5.1 把本 Tab 拆成**三个互不相通的分区**，这是迁移的全部要点：
 *
 * ① 回答级反馈（受治理，当窗）：QLT-021 点赞 / QLT-022 点踩 / QLT-023 有评价回答覆盖率，
 *    加 BUS-001 主动转人工。全部来自 v2 快照的 `satisfaction` 切片，与页头摘要条**同窗同快照**。
 *    旧的 `fetchMetricBatch` 路径已移除 —— 它自带第二个时间窗（I-34 / I-35 同族）。
 *
 * ② 会话级评价（**另一来源**，固定近 7 天）：`GET /ai/satisfaction` 的会话评分。
 *    它**不是**回答级反馈的替代，也**不随顶栏周期**变化（后端固定 `now-7d`），
 *    因此单独成卡、单独标注窗口，绝不与 ① 的样本相加。
 *    运行态实测这份数据是**真的**（`satisfied=3 / neutral=2`、`satisfiedRate=60.0`、
 *    `trend` 8 点），所以保留为独立分区而不是删掉。
 *
 * ③ 低评价会话（脱敏 + 回放）：用户标识脱敏后展示，回放按钮接 `nav.openSessionReplay`。
 *
 * ★ 三条被设计点名、必须落在页面上的诚实性规则：
 *   - **反馈 0 与无评分分开**：QLT-021 本窗 0 条是「确实没有点赞」，`NO_DATA` 是
 *     「当窗没有观测点」，二者都必须可见且不被读成同一件事（`InsightSliceKpiCard` 的
 *     `data-has-value` 是机制，「分档说明」是给人看的解释）。
 *   - **低覆盖率不外推整体满意**：回答级覆盖率 QLT-023 没有值或不足 100% 时，
 *     页面明说「点赞/点踩只能代表已评价的那部分回答」，不得由 60% 的正反馈反推「整体满意」。
 *   - **会话级样本必须有分母**：后端 `sessionSamples`（rated / unrated / total）缺省时
 *     不当作 0 处理，而是明说「样本口径未返回」。
 */
function SatisfactionTab({ active = true } = {}) {
  useI18n();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const { hasPermission } = useAuth();
  const canReplay = hasPermission('OBS_SESSION_READ');
  const snapshot = useInsightSnapshot();
  const { pending, slice, error, windowMismatch, metrics, reload } = useInsightTabSlice('satisfaction');
  const { systemKey, ready: scopeReady, scopeGeneration, isCurrent } = useScopedQuery();

  /* ── ② 会话级评价（另一来源）：独立请求，独立失败，不影响 ① 的呈现 ── */
  const [sessionState, setSessionState] = React.useState({
    loading: true,
    data: null,
    error: null,
  });

  const loadSession = useCallback(async () => {
    if (!scopeReady) return;
    const capturedGeneration = scopeGeneration;
    setSessionState((prev) => ({ ...prev, loading: true, error: null }));
    try {
      const data = await fetchSatisfaction(systemKey ? { systemKey } : undefined);
      if (isCurrent(capturedGeneration)) {
        setSessionState({ loading: false, data: data || null, error: null });
      }
    } catch (err) {
      if (isCurrent(capturedGeneration)) {
        setSessionState({
          loading: false,
          data: null,
          error: err?.message || '会话评价值加载失败',
        });
      }
    }
  }, [scopeReady, scopeGeneration, systemKey, isCurrent]);

  React.useEffect(() => {
    setSessionState({ loading: true, data: null, error: null });
    loadSession();
  }, [loadSession, scopeGeneration]);

  /** 会话评价独立取数，回答反馈切片需要在快照 ID 不变时也显式重取。 */
  const refreshEverything = useCallback(
    () => Promise.allSettled([snapshot.reload(), reload(), loadSession()]),
    [snapshot, reload, loadSession]
  );
  useGlobalRefresh(refreshEverything, { enabled: active });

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

  const displayKpis = kpis.map((kpi) => ({
    ...kpi, row: observationRow(kpi.row, kpi.metricId, slice?.observations, snapshot.appliedSystems,
      kpi.metricId === 'QLT-023' ? '%' : undefined),
  }));
  const feedbackRows = diagnostics ? ruleMetrics : displayKpis.map(({ label, row }) => row && ({ ...row, displayName: label })).filter(Boolean);

  const verdict = pending ? 'pending' : ruleDefined > 0 ? 'auto' : 'none';
  const feedbackWithValues = displayKpis.map(({ row }) => row).filter((row) => row?.hasValue);
  const allStale = !pending && feedbackWithValues.length > 0
    && feedbackWithValues.every((row) => row.queryStatus === 'STALE');

  /** ① 的零值分档说明：把「确实 0」与「没有观测点」逐项写清（设计 §5.1 最后一句）。 */
  const zeroNotes = useMemo(
    () =>
      kpis
        .map((kpi) => ({ spec: kpi, text: zeroStateNote(kpi.row, kpi.label) }))
        .filter((item) => !!item.text),
    [kpis]
  );

  /**
   * ★ UI 重设计 2026-09-18：**按文案合并同类项**。
   *
   * 现场形态（满意度 Tab，2026-09-18 实测）：四个首期指标全部 NO_DATA，于是
   * `zeroStateNote` 对四条给出**逐字相同**的说明，页面上就出现
   *   `QLT-021：当窗无观测点：既不是 0 条，也不是有反馈。`
   *   `QLT-022：当窗无观测点：既不是 0 条，也不是有反馈。`
   *   `QLT-023：…` / `BUS-001：…`
   * —— 四行一模一样，读者被迫读第二遍才发现「是同一件事」。
   * 合并成一行「QLT-021 / QLT-022 / QLT-023 / BUS-001：当窗无观测点…」后，
   * **一条信息都没少**（四个 ID 都在、说明都在），但读者一眼就知道这是**同一类缺口**。
   *
   * `data-count` 仍报**原始条数**（4）—— 它表达的是「有几个指标处于分档说明态」，
   * 与「渲染了几行」是两件事，挂点语义不变。
   */
  const groupedZeroNotes = useMemo(() => {
    const byText = new Map();
    for (const item of zeroNotes) {
      if (!byText.has(item.text)) byText.set(item.text, { text: item.text, ids: [] });
      byText.get(item.text).ids.push(item.spec.metricId);
    }
    return [...byText.values()];
  }, [zeroNotes]);

  const coverageRow = useMemo(() => metricOf(metrics, 'QLT-023'), [metrics]);
  const coverageCaveat = coverageRowCaveat(coverageRow);

  /* ── ② 的归一层 ── */
  const samples = useMemo(() => normalizeSessionSamples(sessionState.data?.sessionSamples), [
    sessionState.data,
  ]);
  const distribution = sessionState.data?.distribution || {};
  const reasons = useMemo(
    () => normalizeReasons(sessionState.data?.unsatisfiedReasons || sessionState.data?.reasons),
    [sessionState.data]
  );
  const trend = useMemo(() => normalizeTrend(sessionState.data?.trend), [sessionState.data]);
  const hasRatingsTrend = trend?.values?.some(Number.isFinite);
  const dailyCoverage = Array.isArray(sessionState.data?.trend) ? sessionState.data.trend
    .filter(day => day?.date)
    .map(({ date, total, rated, unrated }) => {
      const valid = [total, rated, unrated].every(value => Number.isInteger(value) && value >= 0)
        && rated + unrated === total;
      return valid ? { date, total, rated, unrated } : { date, total: null, rated: null, unrated: null };
    }) : [];
  const ratingCounts = Object.keys(ratingColors).map(key => distribution[key]);
  const distributionTotal = ratingCounts.every(value => Number.isInteger(value) && value >= 0)
    ? ratingCounts.reduce((sum, value) => sum + value, 0) : null;
  const ratedTotal = samples?.rated == null || samples.rated === distributionTotal ? distributionTotal : null;
  const hasKnownRatings = ratingCounts.some(value => Number.isInteger(value) && value > 0);
  const incompleteRatings = ratedTotal == null && (hasKnownRatings || samples?.rated > 0);
  const hasRatingCoverage = samples?.total > 0 && Number.isFinite(samples.rated) && samples.rated >= 0
    && Number.isFinite(samples.unrated) && samples.unrated >= 0 && samples.rated + samples.unrated === samples.total;
  const showRatingOverview = ratedTotal > 0 || hasRatingCoverage;
  const shareOf = key => ratedTotal > 0 ? distribution[key] / ratedTotal * 100 : null;
  const showSessionContent = !sessionState.loading && !sessionState.error;

  return (
    <div
      data-testid="satisfaction-tab"
      data-loading={pending ? '1' : '0'}
      data-snapshot-id={snapshot.snapshotId || ''}
      data-metric-count={metrics.length}
      data-rule-metric-count={ruleMetrics.length}
      data-all-stale={allStale ? '1' : '0'}
      className="ix-stack"
    >
      {error && (
        <Alert
          data-testid="satisfaction-error"
          type="error"
          showIcon
          message={phrase('满意度受治理指标未取到数据')}
          description={
            <>
              {diagnostics && <div>{error}</div>}
              {/* ★「没拿到数」不得被读成「确实没有差评」 */}
              <div style={{ marginTop: 4 }}>{phrase('此为「没拿到数」，不代表「本窗没有用户反馈」。')}</div>
              <Button size="small" style={{ marginTop: 8 }} onClick={refreshEverything}>
                {phrase('重试')}
              </Button>
            </>
          }
        />
      )}

      {windowMismatch && !error && (
        <Alert
          data-testid="satisfaction-window-mismatch"
          type="warning"
          showIcon
          message={phrase(diagnostics ? '本 TAB 与页头摘要条不在同一时间窗' : '时段已更新，请刷新')}
          description={diagnostics ? phrase('刚跨过 5 分钟窗口边界。点右上角刷新可对齐；对齐前不要把两处的数字放在一起比较。') : undefined}
        />
      )}

      <InsightSliceReadiness
        testIdPrefix="satisfaction"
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
        {/* ★ UI 重设计第三阶段（§10.7）：纵向节奏由 `.ix-stack` 统一给出，
            三个分区各自的卡头由 antd Card（min-height 44px）换成 `Panel`（9px 内距）。 */}
        <div className="ix-stack">
          {/* ── ① 会话级评价（另一来源 · 固定 7 天 · 与回答级反馈使用独立分母）
                2026-12-13：主人裁决恢复显示（曾于 2026-12-10 隐藏，见 SHOW_SESSION_RATING 注释）。 ── */}
          <div
            data-testid="satisfaction-session-section"
            data-visible={SHOW_SESSION_RATING ? '1' : '0'}
            style={SHOW_SESSION_RATING ? undefined : { display: 'none' }}
          >
          <Panel title={diagnostics ? "会话级评价（会话评分 · 固定近 7 天，不随顶栏周期）" : "会话评价"}
            extra={<span className="ix-period-tag">{phrase('会话评分 · 近 7 天')}</span>}>
            <div className="ix-stack ix-stack--tight">
              {sessionState.error && (
                <Alert
                  data-testid="satisfaction-session-error"
                  type="warning"
                  showIcon
                  message={phrase('会话评价暂时无法加载')}
                  action={<Button size="small" aria-label={phrase('重试加载会话评价')} onClick={loadSession}>{phrase('重试')}</Button>}
                />
              )}

              <div
                data-testid="satisfaction-session-hooks"
                data-loading={sessionState.loading ? '1' : '0'}
                data-has-samples={samples ? '1' : '0'}
                data-rated={samples ? samples.rated : ''}
                data-unrated={samples ? samples.unrated : ''}
                data-total={samples ? samples.total : ''}
                data-trend-points={trend && Array.isArray(trend.values) ? trend.values.length : 0}
                data-reason-count={reasons.length}
                style={{ display: 'none' }}
              />

              {/* 分母先行：`.ix-note--strong` 是「要被读到的数字」，与上下方的伴生说明分档 */}
              {!sessionState.error && <div
                data-testid="satisfaction-session-samples"
                className="ix-note ix-note--strong"
              >
                {samplesText(samples, sessionState.loading, diagnostics)}
              </div>}

              {showSessionContent && <div className="ix-report-grid ix-rating-charts">
                {showRatingOverview && <div className="ix-chart-box ix-rating-overview">
                  <SessionRatingChart distribution={distribution} samples={samples} ratedTotal={ratedTotal} />
                </div>}
                {(diagnostics || hasRatingsTrend || dailyCoverage.some(day => day.total > 0)) && <div className="ix-chart-box">
                  <div className="ix-subhead">{phrase('满意率趋势与日评价覆盖（双轴 · 会话级 · 近 7 天）')}</div>
                  <SatTrendChart data={trend} coverage={dailyCoverage}
                    showDetails={hasRatingsTrend || dailyCoverage.some(day => day.total > 0)} />
                </div>}
              </div>}
              {showSessionContent && (diagnostics || hasKnownRatings) && <div className="ix-bars">
                <SatisfactionStat
                  count={distribution.satisfied ?? null}
                  share={shareOf('satisfied')}
                  label="满意"
                  color={ratingColors.satisfied}
                />
                <SatisfactionStat
                  count={distribution.neutral ?? null}
                  share={shareOf('neutral')}
                  label="一般"
                  color={ratingColors.neutral}
                />
                <SatisfactionStat
                  count={distribution.unsatisfied ?? null}
                  share={shareOf('unsatisfied')}
                  label="不满意"
                  color={ratingColors.unsatisfied}
                />
              </div>}
              {showSessionContent && incompleteRatings && (
                <p className="ix-inline-status">{phrase('评分分布数据不完整，暂不计算占比')}</p>
              )}
              {showSessionContent && !incompleteRatings && (ratedTotal === 0 || samples?.rated === 0) && (
                <p className="ix-inline-status">{phrase('暂无已评样本')}</p>
              )}

              {showSessionContent && diagnostics && <div className="ix-note">
                {phrase('会话评分的分母是「已评会话」，与上方回答级反馈的样本不是同一批：两处的比率不得互相代入。')}
              </div>}

              {showSessionContent && (diagnostics || reasons.length > 0) && <div className="ix-chart-box">
                <div className="ix-subhead">{phrase('不满意原因分布（会话级）')}</div>
                <SatReasonPieChart data={reasons} />
              </div>}
            </div>
          </Panel>
          </div>

          {/* ── ② 回答级反馈（受治理 · 当窗） ── */}
          <Panel title={diagnostics ? "回答级反馈（受治理指标 · 与页头同窗）" : "回答反馈与转人工"}
            extra={<span className="ix-period-tag">{phrase('回答反馈 · 与页头同窗')}</span>}>
            <div className="ix-stack ix-stack--tight">
              {allStale && !error && <Alert
                data-testid="satisfaction-stale-banner" type="warning" showIcon
                message={phrase('回答反馈与转人工仅有历史观测')}
                description={diagnostics ? phrase('下列数字不是当前时刻的反馈情况，不得据此判定用户满意度趋势。') : undefined}
              />}
              <div data-testid="satisfaction-kpis" className="ix-kpis">
                {displayKpis.map((kpi) => (
                  <InsightSliceKpiCard
                    key={kpi.metricId}
                    testIdPrefix="satisfaction-kpi"
                    spec={kpi}
                    row={kpi.row}
                    loading={pending}
                  />
                ))}
              </div>

              {/* ★ 反馈 0 与无评分分开：逐项写清「这个缺口是哪一种」。
                  同类说明已合并成一行（见 groupedZeroNotes），`data-count` 仍报原始条数。 */}
              {diagnostics && zeroNotes.length > 0 && (
                <div
                  data-testid="satisfaction-zero-notes"
                  data-count={zeroNotes.length}
                  className="ix-notes"
                >
                  {groupedZeroNotes.map((group) => (
                    <div className="ix-note" key={group.text}>
                      <span className="ix-note__ids">{group.ids.join(' / ')}</span>
                      {phrase('：')}{group.text}
                    </div>
                  ))}
                </div>
              )}

              {diagnostics && coverageCaveat && (
                <div data-testid="satisfaction-coverage-caveat" className="ix-banner">
                  {coverageCaveat}
                </div>
              )}

              <details className="ix-business-details" open>
                <summary>{phrase('回答反馈明细')}</summary>
                <InsightSliceTable
                  testId="satisfaction-answer-table"
                  rows={feedbackRows}
                  columns={sliceColumns(FEEDBACK_COLUMN)}
                  emptyText="本窗无回答级反馈行"
                />
              </details>
            </div>
          </Panel>

          {/* ── ③ 低评价会话（脱敏 · 可回放） ── */}
          {showSessionContent && (diagnostics || sessionState.data?.lowScoreSessions?.length > 0) && <Panel title="低评价会话（需关注）">
            <div className="ix-stack ix-stack--tight">
              <Table
                className="ix-table"
                data-testid="satisfaction-low-sessions"
                data-row-count={(sessionState.data?.lowScoreSessions || []).length}
                data-loading={sessionState.loading ? '1' : '0'}
                data-source="session-rating"
                data-window="7d-fixed"
                rowKey={row => JSON.stringify([row?.systemKey, row?.producer, row?.sessionId || row?.userId || 'unknown-session'])}
                dataSource={sessionState.data?.lowScoreSessions || []}
                columns={localizeColumns(lowSessionColumns(canReplay))}
                pagination={false}
                size="small"
                scroll={{ x: canReplay ? 590 : 500 }}
                locale={{
                  emptyText: <Empty description={phrase('暂无低评价会话')} image={Empty.PRESENTED_IMAGE_SIMPLE} />,
                }}
              />
              {diagnostics && <div className="ix-note">
                {phrase('用户标识已脱敏：只保留首尾字符用于区分，不展示完整账号；会话号是跳转回放所需的系统标识，不含个人信息。')}
              </div>}
            </div>
          </Panel>}

          <InsightReferenceSection
            testIdPrefix="satisfaction"
            references={slice?.historicalReferences || []}
          />
        </div>
      </Spin>
    </div>
  );
}

/* ─────────────────────────── 呈现映射 ─────────────────────────── */

/** §5.1 指定的满意度首期指标。`kindLabel` 是量纲标签：计数与比值不可相加。 */
const KPI_SPECS = [
  { metricId: 'QLT-021', label: '答案点赞数', kindLabel: '计数', bg: '#f6ffed' },
  { metricId: 'QLT-022', label: '答案点踩数', kindLabel: '计数', bg: '#fff2f0' },
  { metricId: 'QLT-023', label: '有评价回答覆盖率', kindLabel: '占比', bg: '#f0f5ff' },
  { metricId: 'BUS-001', label: '主动转人工次数', kindLabel: '计数', bg: '#fff7e6' },
];

const FEEDBACK_COLUMN = {
  title: '反馈口径',
  key: 'feedback',
  render: (_, row) => (
    <span style={{ fontSize: 12, fontWeight: 500 }}>{phrase(FEEDBACK_LABEL[row.metricId] || '其它')}</span>
  ),
};

const FEEDBACK_LABEL = {
  'QLT-021': '回答级 · 点赞',
  'QLT-022': '回答级 · 点踩',
  'QLT-023': '回答级 · 覆盖率',
  'BUS-001': '请求级 · 转人工',
};

function metricOf(metrics, metricId) {
  return metrics.find((row) => row.metricId === metricId) || null;
}

/**
 * 逐项写出「这个缺口属于哪一种」（设计 §5.1：反馈 0 与无评分分开）。
 *
 * ★ 只用行上已有的状态字段判断，不猜测：
 *   - 有值且为 0 → 「本窗确实是 0 条」，这是观测，不是缺数据；
 *   - `NO_DATA`  → 「当窗没有观测点」，既不是 0 也不是有反馈；
 *   - 等待态     → 「等外部源」，责任在上游而非本页；
 *   - 没拿到数   → 查询失败，必须能被看见。
 *
 * @returns {string|null} 无需说明时返回 null（如正常运行时的非零值）
 */
function zeroStateNote(row, label) {
  if (!row) return phrase('目录切片里没有这一项，无法确认它是否被纳入本窗。');
  if (row.hasValue && row.value === 0) {
    return phrase('本窗取到 0，这是「确实一条都没有」，不是「没有这项数据」（样本 {0}）。', [row.sampleSize ?? '—']);
  }
  if (row.hasValue) {
    // 有非零值：仅在观测项（无阈值）时提示「不产出判定」，避免读者当成健康结论。
    if (row.thresholdStatus === 'UNKNOWN') {
      return phrase('目录未定义阈值 ⇒ 只呈现观测值，不产出正常/异常判定。');
    }
    return null;
  }
  if (row.isWaiting) return phrase('等外部源（{0}）：既不是 0 条，也不是没有这项。', [row.queryStatus]);
  if (row.queryStatus === 'NO_DATA') return phrase('当窗无观测点：既不是 0 条，也不是有反馈。');
  if (row.queryStatus === 'UNAVAILABLE') return phrase('没拿到数：查询未成功，不得当成 0。');
  return phrase('状态 {0}：没有可呈现的取值。', [row.queryStatus || phrase('未知')]);
}

/**
 * 覆盖率不足时的反推禁令（设计 §5.1：低覆盖率时不外推整体满意）。
 *
 * @returns {string|null} 覆盖率已知且为满分时返回 null（此时无需禁令）
 */
function coverageRowCaveat(row) {
  if (!row) return null;
  if (!row.hasValue) {
    return phrase('有评价回答覆盖率本窗没有取值：无法判断这份反馈覆盖了多少回答，因此不得由点赞数反推「整体满意」。');
  }
  const rate = Number(row.value);
  if (!isFinite(rate)) return null;
  // 后端比值型指标的 `unit=1`，受治理值是分数；兼容已归一成百分数的情况。
  const percent = rate <= 1 ? rate * 100 : rate;
  if (percent >= 100) return null;
  return phrase('有评价回答覆盖率 {0}%：点赞与点踩只代表「已评价的那部分回答」，不得据此外推整体满意度。', [Number(percent.toFixed(1))]);
}

function normalizeSessionSamples(raw) {
  if (!raw || typeof raw !== 'object') return null;
  // ★ `Number(null) === 0`：缺字段必须回 null，不能静默变成「0 个未评」。
  const num = (value) => (value == null || !isFinite(Number(value)) ? null : Number(value));
  const rated = num(raw.rated);
  const unrated = num(raw.unrated);
  const total = num(raw.total);
  if (rated == null && unrated == null && total == null) return null;
  // The received percentage may already be rounded to one decimal place.
  const calculable = Number.isInteger(total) && total > 0
    && Number.isInteger(rated) && rated >= 0 && rated <= total
    && (unrated == null || unrated === total - rated);
  const ratedRate = calculable ? rated / total * 100 : null;
  return { rated, unrated, total, ratedRate };
}

function samplesText(samples, loading, diagnostics) {
  if (loading) return phrase('会话级样本加载中。');
  if (!samples) {
    return phrase(diagnostics
      ? '会话级样本口径未返回（后端未给出 rated / unrated / total），无法判断这份满意率覆盖了多少会话。'
      : '暂无会话评价样本');
  }
  const ratedText = samples.rated == null ? '—' : samples.rated;
  const unratedText = samples.unrated == null ? '—' : samples.unrated;
  const totalText = samples.total == null ? '—' : samples.total;
  const rateText = samples.ratedRate == null ? phrase('不可计算') : `${formatShareLabel(samples.ratedRate)}%`;
  return phrase('已评 {0} / 未评 {1} / 共 {2} 个会话（已评占比 {3}）。', [ratedText, unratedText, totalText, rateText]);
}

function normalizeReasons(list) {
  if (!Array.isArray(list)) return [];
  return list
    .map((item) => {
      const name = item?.name != null ? item.name : item?.reason != null ? item.reason : null;
      const rawValue = item?.value != null ? item.value : item?.count;
      const value = Number(rawValue);
      if (name == null || !isFinite(value) || value <= 0) return null;
      return { name: String(name), value };
    })
    .filter(Boolean)
    .sort((left, right) => right.value - left.value || left.name.localeCompare(right.name));
}

function normalizeTrend(trend) {
  if (Array.isArray(trend)) {
    if (trend.length === 0) return null;
    return {
      categories: trend.map((point) =>
        point?.date != null ? point.date : point?.name != null ? point.name : '—'
      ),
      values: trend.map((point) => {
        const raw = point?.satisfiedRate != null ? point.satisfiedRate : point?.value;
        if (raw == null) return null;
        const num = Number(raw);
        return isFinite(num) ? num : null;
      }),
    };
  }
  if (trend && Array.isArray(trend.values) && trend.values.length > 0) return trend;
  return null;
}

/* ─────────────────────────── 子组件 ─────────────────────────── */

/**
 * 会话级三档分布 —— UI 重设计第三阶段（§10.7）。
 *
 * ★ 改版前：「三列居中 32px 大数字 + 居中 label + 居中进度条」，三处毛病：
 *   ① 居中排列让**三个不同位数的数字小数点对不齐**，无法竖向比大小；
 *   ② 计数与占比挤在同一行的 `满意 · 占已评 60%` 里，两者都是「要对比的量」却同等字号；
 *   ③ 进度条居中且与数字分离，读者要把视线拉回去才能把「60%」对上「满意」。
 *   现在改为 `.ix-bar`：label 与计数同一行（计数右对齐等宽）→ 条在下 → 占比进脚注。
 *
 * ★ 硬约束：填充宽度**必须是内联字面量** `style={{ width: '60%' }}`。
 *   单测 `SatisfactionTab.p0.test.jsx` 用 `n.style.width` 扫百分比来判「比例条按占比绘制」，
 *   把宽度搬进 CSS 变量（`--ix-width`）会让它扫不到任何百分比，红成「期望含 60%、实际空」。
 *   设计 39 §10.7.3 已把这条写成纪律。
 */
function formatShareLabel(percent) {
  const rounded = Number(percent.toFixed(2));
  return percent > 0 && rounded === 0 ? '<0.01'
    : percent < 100 && rounded === 100 ? '>99.99' : rounded;
}

function SatisfactionStat({ count, share, label, color }) {
  const hasCount = Number.isInteger(count) && count >= 0;
  const percent = hasCount && Number.isFinite(share) ? share : null;
  return (
    <div className={hasCount ? 'ix-bar' : 'ix-bar ix-bar--muted'}>
      <div className="ix-bar__top">
        <span className="ix-bar__label">{phrase(label)}</span>
        <span className="ix-bar__count">{hasCount ? count : '—'}</span>
      </div>
      {percent != null && <>
        <div className="ix-bar__track">
          <div className="ix-bar__fill" style={{ '--ix-accent': color, width: `${percent}%` }} />
        </div>
        <div className="ix-bar__foot">{phrase('占已评 {0}%', [formatShareLabel(percent)])}</div>
      </>}
    </div>
  );
}

const shortDateLabel = date => /^\d{4}-\d{2}-\d{2}$/.test(date) ? date.slice(5) : date;
const rateText = value => Number.isFinite(value) ? `${formatShareLabel(value)}%` : '—';

/**
 * 满意率趋势 + 日评价覆盖 —— 双轴组合图。
 *
 * 旧实现是两张图上下摞（趋势折线 + 覆盖堆叠柱），页面高度多出一屏而**两张图讲的是同一批日期**：
 * 读者要在两个坐标系之间来回对日期。合并后左轴是会话数（柱，已评/未评堆叠），右轴是满意率
 * （线），同一天的「量」与「率」落在同一条竖线上 —— 覆盖率低的那天，满意率的波动也就不用猜了。
 */
function SatTrendChart({ data, coverage, showDetails }) {
  const rows = Array.isArray(coverage) ? coverage : [];
  const coverageByDate = new Map(rows.map(row => [row.date, row]));
  const dates = Array.isArray(data?.categories) && data.categories.length > 0
    ? data.categories
    : Array.isArray(data?.values) && data.values.length > 0
      ? data.values.map((_, index) => `#${index + 1}`)
      : rows.map(row => row.date);
  if (!dates.length) {
    return (
      <div className="ix-empty">
        <Empty description={phrase('暂无趋势数据')} image={Empty.PRESENTED_IMAGE_SIMPLE} />
      </div>
    );
  }
  const hasRate = Array.isArray(data?.values) && data.values.some(Number.isFinite);
  // 缺失（无该日记录 / 记录未带数）保留 null：柱状留空隙，与「实测零」在 series 数据上仍可区分。
  const rated = dates.map(date => {
    const row = coverageByDate.get(date);
    return row && row.rated != null ? row.rated : null;
  });
  const unrated = dates.map(date => {
    const row = coverageByDate.get(date);
    return row && row.unrated != null ? row.unrated : null;
  });
  const option = {
    color: [ratingColors.satisfied, '#c7d2e2', '#5470c6'],
    tooltip: { trigger: 'axis', renderMode: 'richText', formatter: points => {
      const list = Array.isArray(points) ? points : [points];
      const date = list[0]?.axisValue ?? list[0]?.axisValueLabel;
      const sample = coverageByDate.get(date);
      const lines = [date];
      if (sample && sample.rated != null) {
        lines.push(phrase('已评价 {0} / {1}', [formatMetricValue(sample.rated), formatMetricValue(sample.total)]));
      }
      const ratePoint = list.find(point => point.seriesName === phrase('满意率'));
      if (ratePoint) lines.push(phrase('满意率 {0}', [rateText(ratePoint.value)]));
      return lines.join('\n');
    } },
    legend: { top: 0, textStyle: { fontSize: 11 } },
    grid: { left: 48, right: 44, top: 34, bottom: 28 },
    xAxis: {
      type: 'category',
      data: dates,
      axisLabel: { fontSize: 10, color: 'rgba(0,0,0,.45)', hideOverlap: true,
        showMinLabel: true, showMaxLabel: true, formatter: shortDateLabel },
    },
    yAxis: [
      { type: 'value', minInterval: 1, name: phrase('会话数'), nameGap: 8, nameTextStyle: { fontSize: 10 },
        axisLabel: { fontSize: 10, color: 'rgba(0,0,0,.45)' },
        splitLine: { lineStyle: { color: '#f0f0f0' } } },
      ...(hasRate ? [{ type: 'value', min: 0, max: 100, name: '%', nameGap: 8,
        nameTextStyle: { fontSize: 10 },
        axisLabel: { fontSize: 10, color: 'rgba(0,0,0,.45)', formatter: '{value}%' },
        splitLine: { show: false } }] : []),
    ],
    series: [
      { name: phrase('已评'), type: 'bar', stack: 'sessions', barMaxWidth: 26, data: rated },
      { name: phrase('未评'), type: 'bar', stack: 'sessions', barMaxWidth: 26, data: unrated },
      ...(hasRate ? [{ name: phrase('满意率'), type: 'line', yAxisIndex: 1, symbol: 'emptyCircle',
        symbolSize: 5, lineStyle: { width: 2 }, data: data.values }] : []),
    ],
  };

  return <>
    <ReactEChartsCore option={option} style={{ height: 220 }} notMerge lazyUpdate />
    {showDetails && <DailyRatingDetails rows={dates.map((date, index) => ({
      ...coverageByDate.get(date), date, rate: hasRate ? data.values[index] : undefined,
    }))} />}
  </>;
}

function DailyRatingDetails({ rows }) {
  const detailsTitle = phrase('每日评价明细');
  const dailyRows = rows.map(({ date, rate, rated, total }, index) => ({
    index,
    date,
    rate: rateText(rate),
    counts: rated == null ? '—' : `${formatMetricValue(rated)} / ${formatMetricValue(total)}`,
  }));
  return (
    <details className="ix-business-details">
      <summary>{detailsTitle}</summary>
      <Table className="ix-table ix-rating-trend-table" aria-label={detailsTitle} dataSource={dailyRows} rowKey="index"
        size="small" tableLayout="fixed" pagination={false} columns={localizeColumns([
          { title: '日期', dataIndex: 'date', width: '36%' },
          { title: '满意率', dataIndex: 'rate', width: '26%', align: 'right' },
          { title: '已评 / 总会话', dataIndex: 'counts', width: '38%', align: 'right' },
        ])} />
    </details>
  );
}

function SessionRatingChart({ distribution, samples, ratedTotal }) {
  const knownRatings = [
    { name: phrase('满意'), value: distribution.satisfied, color: ratingColors.satisfied },
    { name: phrase('一般'), value: distribution.neutral, color: ratingColors.neutral },
    { name: phrase('不满意'), value: distribution.unsatisfied, color: ratingColors.unsatisfied },
  ];
  const hasRatings = ratedTotal > 0;
  const title = phrase(hasRatings ? '会话评分分布' : '会话评价覆盖');
  const coverageLabel = !hasRatings && phrase('已评价 {0} / {1}', [samples.rated, samples.total]);
  const items = hasRatings ? knownRatings : [
    { name: phrase('已评'), value: samples.rated, color: ratingColors.satisfied },
    { name: phrase('未评'), value: samples.unrated, color: '#c7d2e2' },
  ];
  const option = {
    animation: !globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches,
    animationDuration: 360, color: items.map(item => item.color),
    tooltip: { trigger: 'item', renderMode: 'richText' },
    series: [{ id: 'session-rating-breakdown', type: 'pie', minAngle: 0, radius: ['51%', '75%'], center: ['50%', '50%'],
      label: { show: false }, labelLine: { show: false }, itemStyle: { borderColor: '#fff', borderWidth: 2 },
      data: items.map(({ name, value }) => ({ name, value })) }],
  };
  return <figure className="ix-rating-ring" data-testid="insight-rating-distribution" aria-label={[title, coverageLabel].filter(Boolean).join(' · ')}>
    <ReactEChartsCore option={option} style={{ height: 200 }} notMerge />
    <div className="ix-rating-ring__value" aria-hidden="true">
      <strong>{hasRatings ? formatMetricValue(ratedTotal) : formatMetricValue(samples.rated / samples.total, undefined, '%')}</strong>
      <span>{hasRatings ? phrase('已评') : coverageLabel}</span>
    </div>
    <figcaption>{title}</figcaption>
  </figure>;
}

function SatReasonPieChart({ data }) {
  if (!data || data.length === 0) {
    return (
      <div className="ix-empty">
        <Empty description={phrase('暂无原因数据')} image={Empty.PRESENTED_IMAGE_SIMPLE} />
      </div>
    );
  }

  const colors = ['#ff4d4f', '#faad14', '#fa8c16', '#8c8c8c', '#722ed1'];
  const otherReasons = data.length > colors.length ? data.slice(colors.length - 1) : [];
  const showOthers = otherReasons.length > 0;
  const otherLabel = phrase('其他原因（{0} 类）', [otherReasons.length]);
  const visibleReasons = showOthers ? [
    ...data.slice(0, colors.length - 1),
    { name: otherLabel, value: otherReasons.reduce((sum, reason) => sum + reason.value, 0), grouped: true },
  ] : data;
  const total = data.reduce((sum, item) => sum + item.value, 0);
  const share = value => formatMetricValue(value / total, undefined, '%');
  const option = {
    animation: !globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches,
    color: colors,
    tooltip: { trigger: 'item', renderMode: 'richText',
      valueFormatter: value => `${formatMetricValue(value)} · ${share(value)}` },
    series: [
      {
        id: 'unsatisfied-reasons',
        type: 'pie',
        radius: ['48%', '78%'],
        data: visibleReasons.map(({ name, value }) => ({ name, value })),
        label: { show: false },
        labelLine: { show: false },
      },
    ],
  };

  const renderLegend = (rows, label, withColors = false) => (
    <ul className="ix-reason-legend" aria-label={label} tabIndex={0}>
      {rows.map(({ name, value, grouped }, index) => <li key={grouped ? `other:${name}` : `reason:${name}`}>
        <i aria-hidden="true" style={withColors ? { backgroundColor: colors[index] } : undefined} />
        <span>{name}</span>
        <strong>{formatMetricValue(value)}</strong>
        <span>{share(value)}</span>
      </li>)}
    </ul>
  );

  return <>
    <div className="ix-reason-layout">
      <div className="ix-reason-plot" aria-hidden="true">
        <ReactEChartsCore option={option} style={{ height: 148 }} notMerge lazyUpdate />
      </div>
      {renderLegend(visibleReasons, phrase('不满意原因分布（会话级）'), true)}
    </div>
    {showOthers && <details className="ix-business-details">
      <summary>{phrase('查看其他原因')}</summary>
      {renderLegend(otherReasons, otherLabel)}
    </details>}
  </>;
}

/**
 * 用户标识脱敏：只保留首 2 位与末 1 位。
 * 长度不足时不拼接，直接统一成固定长度占位，避免「短 ID 因为没被截断反而全见」。
 */
export function maskUserId(value) {
  if (value == null) return '—';
  const text = String(value);
  if (text.length <= 4) return `${text.slice(0, 1)}***`;
  return `${text.slice(0, 2)}***${text.slice(-1)}`;
}

function formatLowScoreRating(value) {
  if (value == null || value === '') return '—';
  if (typeof value === 'number' || /^\d+(\.\d+)?$/.test(String(value).trim())) {
    return `${value} ${phrase('分')}`;
  }
  const lower = String(value).trim().toLowerCase();
  if (lower === 'unsatisfied') return phrase('不满意');
  if (lower === 'neutral') return phrase('一般');
  if (lower === 'satisfied') return phrase('满意');
  return String(value);
}

function lowSessionColumns(canReplay) {
  return [
    {
      title: '会话号',
      dataIndex: 'sessionId',
      key: 'sessionId',
      render: (value) => <Mono>{value || '—'}</Mono>,
    },
    {
      title: '用户（脱敏）',
      dataIndex: 'userId',
      key: 'userId',
      render: (value) => <Mono>{maskUserId(value)}</Mono>,
    },
    { title: '域', dataIndex: 'domain', key: 'domain', render: (value) => value || '—' },
    {
      title: '评分',
      dataIndex: 'rating',
      key: 'rating',
      align: 'center',
      render: (value) => (
        <span
          style={{
            display: 'inline-flex',
            alignItems: 'center',
            whiteSpace: 'nowrap',
            padding: '1px 8px',
            borderRadius: 4,
            fontSize: 11,
            background: '#fff2f0',
            color: '#ff4d4f',
            border: '1px solid #ffccc7',
          }}
        >
          {formatLowScoreRating(value)}
        </span>
      ),
    },
    { title: '原因', dataIndex: 'reason', key: 'reason', render: (value) => value || '—' },
    {
      title: '会话时长',
      dataIndex: 'duration',
      key: 'duration',
      render: (value) => <Mono>{value || '—'}</Mono>,
    },
    ...(canReplay ? [{
      title: '回放',
      key: 'action',
      align: 'center',
      render: (_, row) => (
        <Button
          type="link"
          size="small"
          data-testid={`satisfaction-replay-${row.sessionId || 'unknown'}`}
          disabled={!row.sessionId}
          onClick={() => (row.systemKey
            ? openSessionReplay(row.sessionId, {
              systemKey: row.systemKey,
              ...(row.producer ? { producer: row.producer } : {}),
            })
            : openSessionReplay(row.sessionId))}
        >
          {phrase('查看回放')}
        </Button>
      ),
    }] : []),
  ];
}

export default SatisfactionTab;
