import { InsightBatchEvidence } from '../components/FixedBatchPanel';
import React, { useCallback, useMemo } from 'react';
import Table from 'antd/es/table';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Empty from 'antd/es/empty';
import Spin from 'antd/es/spin';
import { useInsightSnapshot } from '../context/InsightSnapshotContext';
import useInsightPerformance from '../hooks/useInsightPerformance';
import { tokenSourceReconciliation } from './tokenSources';
import { InsightComposition, InsightTokenDistribution } from '../components/InsightEvidencePanels';
import { InsightOverviewCards, InsightIntentUsage, InsightTrend } from '../components/InsightDataPanels';
import InsightPerformanceTable from '../components/InsightPerformanceTable';
import useInsightTabSlice from '../hooks/useInsightTabSlice';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { InsightSliceKpiCard, InsightWaitingCard } from '../components/InsightSliceCard';
import InsightSliceReadiness from '../components/InsightSliceReadiness';
import InsightReferenceSection from '../components/InsightReferenceSection';
import AuxModelSummarySection from '../components/AuxModelSummarySection';
import InsightSliceTable, { sliceColumns } from '../components/InsightSliceTable';
import { Panel } from '../components/insightPresentation';
import { Mono, PointAgeCell } from '../components/insightSliceAtoms';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { useI18n } from '../i18n/I18nProvider';
import { localizeColumns, phrase } from '../i18n/phrases';
import { formatMetricValue, resolveInsightTabWindow } from '../services/insightAdapters';
import { formatBeijingTime } from '../utils/time';

/**
 * TokenCostTab — Token **用量与效率** TAB（P2-3：迁移到统一受治理快照）。
 *
 * ★ 为什么标题不是「Token 成本」（设计 §5.1）：
 *   货币成本需要**价格表版本、币种、模型版本、生效区间与账单对账**五件套合同，
 *   当前一件都没有。旧实现里的 `costEstimate` / 「成本拆解」饼图因此是无源数据，
 *   本 Tab 直接去掉，改名为「Token 用量与效率」，人民币成本单列为待接入项。
 *
 * 快照提供五分钟观测。模型明细按本页切片的窗口汇总模型调用记录。
 *   旧的 `GET /api/v1/ai/token-cost`（trend/breakdown/detail 三种 type）已停止调用 ——
 *   它读 `metrics_agg`，而该表因 `obs.ingest.legacy-dual-write=false` 恒为 0 行，
 *   运行态实测三种 type 全部返回 `{totalInput:0,totalOutput:0,totalCost:0,breakdown:[]}`：
 *   **不报错、返回 code 0、页面显示「暂无数据」** —— 静默空，正是「TAB 空置」的来源。
 *
 * 四块内容与各自的诚实性纪律：
 *   ① 覆盖与可判定性：先讲清「本窗拿到了什么、有没有能形成结论的口径」（token 的 4 条规则
 *      **全是观察项**，所以答案是「没有」——必须明说，不得让读者以为「正常」）；
 *   ② KPI：四个指标**逐项标量纲**（Token / Token/轮），绝不拼成同一分母；
 *   ③ 按模型切片：只收**当前确有 `model` 标签**的行，并点明切片值不是总量；
 *   ④ 缺合同的项（按意图拆解 / 人民币成本）显式等待态，不画替代图。
 */
function TokenCostTab({ active = true } = {}) {
  useI18n();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const snapshot = useInsightSnapshot();
  const { pending, slice, error, windowMismatch, metrics, sliceMetrics, reload } = useInsightTabSlice('token');
  const tokenWindow = resolveInsightTabWindow(slice, snapshot);
  const performance = useInsightPerformance(
    active && Boolean(slice) && !error && (!tokenWindow?.range || tokenWindow.range === snapshot.range) ? tokenWindow : null,
    'token', snapshot.readVersion,
  );
  const metricUsageByIntent = slice?.observations?.byIntent ?? [];
  const systemsWithMetrics = new Set(metricUsageByIntent.map(row => row.system));
  // Use one intent-usage source per system so a trace fallback cannot recount the same calls.
  const traceUsageByIntent = performance.usageByIntent ?? [];
  const usageByIntent = [...metricUsageByIntent, ...traceUsageByIntent.filter(row => !systemsWithMetrics.has(row.system))];
  const modelTotals = performance.kpis;
  const partialModelTotals = modelTotals?.totalTokens == null
    && (Number.isFinite(modelTotals?.inputTokens) || Number.isFinite(modelTotals?.outputTokens));
  /** ★ 同页两组 Token 数口径不同，必须点名（见 tokenSources.js）；相等或缺一侧时不渲染提示。 */
  const tokenSources = useMemo(
    () => tokenSourceReconciliation(usageByIntent, modelTotals), [usageByIntent, modelTotals]);

  // 同窗重新读取时，快照生成时间可能不变；读取序号变化后会重取模型统计。
  const refreshAll = useCallback(
    () => Promise.allSettled([snapshot.reload(), reload()]),
    [snapshot, reload]
  );
  useGlobalRefresh(refreshAll, { enabled: active });

  /** 受治理判据：**有 `ruleId`** 才算进分母（`SCANNED_UNDEFINED` 是缺口，不是已治理，I-39）。 */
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
    /**
     * ★ Token 的 4 条规则在 `InsightRuleRegistry` 里全部是 `observed(...)`（观察项）：
     *   目录没有给它们设阈值（`thresholdOperator=NONE`）⇒ 本 Tab **天然不出自动判定**。
     *   这不是「都正常」，而是「本口径不参与判定」，必须与「判定为 0 项」分开说。
     */
    const observationOnly = ruleMetrics.filter((row) => row.thresholdStatus === 'UNKNOWN').length;
    const stale = ruleMetrics.filter((row) => row.ruleStatus === 'STALE_REFERENCE_ONLY').length;
    return {
      /* ★ I-61：这里原有 `total: ruleMetrics.length`（有 `ruleId` 的行数），只被内联就绪块那句
         「其中已定义判定口径的 N 项」用到。迁移到公共件后该句删除，这个**误导性中间量**
         随之移除 —— 它的名字听起来像「可判定」，实际只是「有规则行」，与「可判定 0 项」
         并列必然被读成「都治理好了、只是没触发」（I-39/I-52）。 */
      withValue,
      waiting,
      unavailable,
      noData,
      observationOnly,
      stale,
      undefinedRule: unruledMetrics.length,
      ruleDefined: (slice?.dataReadiness?.ruleDefined ?? 0) || 0,
    };
  }, [ruleMetrics, unruledMetrics, slice]);

  const kpis = useMemo(
    () => KPI_SPECS.map((spec) => ({ ...spec, row: metricOf(metrics, spec.metricId) })),
    [metrics]
  );

  /**
   * 按模型切片矩阵（§5.1「仅在当前点具备对应标签时按模型展示切片」）。
   *
   * ★★ 只收当前**确有 `model` 标签**的 RUN-011/RUN-012 —— 这一点必须与卡片标题
   *   「仅列出当前确有 model 标签的行」逐字一致（I-63）。
   *
   *   曾经的兜底写法是把无标签行归到一个 `SLICELESS_KEY`（「（未带 model 标签）」）分组，
   *   其结果不是「更完整」，而是**三重自相矛盾**：
   *     ① 卡片标题与下方 `token-unsliced-model` 都声明这些行「不复制到各模型」，
   *        矩阵里却真给它们渲染了一行 —— 同一张卡片自己打自己；
   *     ② 「模型」列出现「（未带 model 标签）」这种**不是模型的模型**，
   *        读者会把该行的总体值读成某个模型的切片值（§5.1 禁止的正是这件事）；
   *     ③ 运行态实测 RUN-011/012 的 `scope = {}`（**六类标签一个都没有**），
   *        于是矩阵恒有一行假模型 —— 图看起来「有内容」，实际是把总量当切片摆出来。
   *   无标签行由 `modelUnsliced` 单列点名，信息不会丢，**不需要**在矩阵里留位。
   */
  const detailedMetrics = useMemo(
    () => (sliceMetrics && sliceMetrics.length > 0 ? sliceMetrics : metrics),
    [sliceMetrics, metrics]
  );

  const modelMatrix = useMemo(() => {
    const tokenRows = detailedMetrics.filter(
      (row) =>
        (row.metricId === 'RUN-011' || row.metricId === 'RUN-012') && row.scope?.model != null
    );
    const byModel = new Map();
    tokenRows.forEach((row) => {
      // Input and output are comparable only when they describe the same slice.
      const scopeEntries = Object.entries(row.scope)
        .filter(([tag]) => tag !== 'gen_ai.token.type')
        .sort(([left], [right]) => left.localeCompare(right));
      const key = JSON.stringify(scopeEntries);
      if (!byModel.has(key)) byModel.set(key, { key, scope: row.scope, input: null, output: null });
      const entry = byModel.get(key);
      if (row.metricId === 'RUN-011') entry.input = row;
      if (row.metricId === 'RUN-012') entry.output = row;
    });
    return [...byModel.values()];
  }, [detailedMetrics]);

  /** ★ 无标签的 Token 指标（用来把空态说清楚）：RUN-011/012 未带标签时也要点名，不能让读者以为「没采集」。 */
  const tokenSliceless = useMemo(
    () =>
      metrics.filter(
        (row) =>
          (row.metricId === 'RUN-011' || row.metricId === 'RUN-012') && row.scope?.model == null
      ),
    [metrics]
  );

  const modelSliced = useMemo(
    () => detailedMetrics.filter((row) => row.scope && row.scope.model != null),
    [detailedMetrics]
  );
  const modelUnsliced = useMemo(
    () => metrics.filter((row) => !row.scope || row.scope.model == null),
    [metrics]
  );

  /** 意图拆解是否真的有可用标签点 —— 由数据决定，不写死。 */
  const intentRows = useMemo(
    () => detailedMetrics.filter((row) => row.scope && row.scope.intent != null),
    [detailedMetrics]
  );

  /**
   * 判定档：`pending`（还没取到）/ `none`（当窗没有可形成结论的判定）/ `auto`。
   * ★ 必须有 `pending`：否则加载中 `ruleDefined=0` 会被渲染成「本窗可自动判定 0 项」（I-40）。
   */
  const verdict = pending ? 'pending' : readiness.ruleDefined > 0 ? 'auto' : 'none';

  /** 此状态只由受治理采样指标决定。 */
  const allStale = !pending && ruleMetrics.length > 0 && readiness.stale === ruleMetrics.length;

  return (
    <div
      data-testid="token-cost-tab"
      data-loading={pending ? '1' : '0'}
      data-snapshot-id={snapshot.snapshotId || ''}
      data-metric-count={metrics.length}
      data-rule-metric-count={ruleMetrics.length}
      data-model-slice-count={modelSliced.length}
      data-all-stale={allStale ? '1' : '0'}
      className="ix-stack"
    >
      {active && <InsightBatchEvidence version={snapshot.readVersion} />}
      {error && (
        <Alert
          data-testid="token-error"
          type="error"
          showIcon
          message={phrase('Token 用量未取到数据')}
          description={
            <>
              {diagnostics && <div>{error}</div>}
              {/* ★ 「没拿到数」不得被读成「确实没有消耗」（I-16 / I-25 同族） */}
              <div style={{ marginTop: 4 }}>
                {phrase('此为「没拿到数」，不代表「Token 用量确实为 0」。')}
              </div>
              <Button size="small" style={{ marginTop: 8 }} onClick={refreshAll}>
                {phrase('重试')}
              </Button>
            </>
          }
        />
      )}

      {windowMismatch && !error && (
        <Alert
          data-testid="token-window-mismatch"
          type="warning"
          showIcon
          message={phrase(diagnostics ? '本 TAB 与页头摘要条不在同一时间窗' : '时段已更新，请刷新')}
          description={diagnostics ? phrase('刚跨过 5 分钟窗口边界。点右上角刷新可对齐；对齐前不要把两处的数字放在一起比较。') : undefined}
        />
      )}

      {/* ── ① 覆盖与可判定性（走公共件，I-61） ── */}
      {/* ★ I-61：本块原先内联了一份 `InsightSliceReadiness` 的等价实现，与公共件**漂移出可见差异**
          （多一句「已定义判定口径的 N 项」、措辞「没有」vs「没有任何」）。
          迁移到公共件后：
            ①措辞全站一份；
            ②删掉了「已定义判定口径的 N 项」这个**误导性中间量** —— 它数的是「有 `ruleId` 的行数」，
              与同一块里的「可判定 0 项」并列出现，读者会读成「4 项都治理好了、只是没触发」，
              而 I-52 的语义是 `ruleDefined`（有版本化规则**且**本次样本达标）才叫可判定。
          `data-testid` 前缀与既有挂点（`token-readiness` / `-verdict` / `-unruled` /
          `-observation-only` / `-envelope`）完全不变。 */}
      <InsightSliceReadiness
        testIdPrefix="token"
        error={error}
        counts={{
          slice: metrics.length,
          governed: readiness.ruleDefined,
          withValue: readiness.withValue,
          waiting: readiness.waiting,
          unavailable: readiness.unavailable,
          noData: readiness.noData,
          observationOnly: readiness.observationOnly,
          stale: readiness.stale,
          undefinedRule: readiness.undefinedRule,
        }}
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
          {performance.loading && !modelTotals && <section aria-busy="true">
            <h3 className="ix-perf-overview-title">{phrase('所选时段模型用量')} <small className="ix-chart-note" role="status">{phrase('加载中…')}</small></h3>
            <InsightOverviewCards entries={['输入 Token', '输出 Token', '合计 Token'].map(label => [label, null, '#dae4ee'])} />
          </section>}
          {modelTotals && <section data-testid="insight-token-window-total">
            <h3 className="ix-perf-overview-title">{phrase('所选时段模型用量')}</h3>
            <InsightOverviewCards entries={[
              ['输入 Token', modelTotals.inputTokens, '#3975b7'],
              ['输出 Token', modelTotals.outputTokens, '#16877f'],
              [partialModelTotals && modelTotals.reportedTokens != null ? '已记录合计 Token' : '合计 Token',
                modelTotals.totalTokens ?? modelTotals.reportedTokens, '#7754bc'],
            ]} />
            {modelTotals.totalTokens === modelTotals.inputTokens + modelTotals.outputTokens && (
              <InsightComposition title="输入与输出占比" testId="insight-token-direction-mix" showCounts={false} parts={[
                { label: '输入 Token', value: modelTotals.inputTokens, color: '#3975b7' },
                { label: '输出 Token', value: modelTotals.outputTokens, color: '#16877f' },
              ]} />
            )}
            <p className="ix-chart-note">{partialModelTotals && modelTotals.reportedTokens != null
              ? phrase('已记录 {0}/{1} 次调用的完整用量，缺失调用未计入合计。', [modelTotals.reportedTokenCalls, modelTotals.totalCalls])
              : phrase(partialModelTotals
              ? '模型调用仅记录了部分用量，合计暂不可用。'
              : '按模型调用记录累计')}</p>
          </section>}
          {diagnostics && allStale && !error && <Alert
            data-testid="token-stale-banner"
            type="warning"
            showIcon
            message={phrase('Token 采样指标已过期，仅作历史参考')}
            description={phrase('下列采样数字不是当前时刻的用量。')}
          />}
          {diagnostics && <details className="ix-business-details" data-testid="token-sampling-details">
            <summary>{phrase('受治理采样明细 · 最近 5 分钟桶')}</summary>
          <div data-testid="token-kpis" className="ix-kpis ix-kpis--sampling">
            {kpis.map((kpi) => (
              <InsightSliceKpiCard
                key={kpi.metricId}
                testIdPrefix="token-kpi"
                spec={kpi}
                row={kpi.row}
                valueNote={kpi.metricId !== 'RUN-024' && kpi.row?.latestPointAt
                  ? phrase('采样于 {0}', [formatBeijingTime(kpi.row.latestPointAt)]) : null}
                loading={pending}
              />
            ))}
          </div>
          </details>}

          {/* ── ③ 按模型切片 ── */}
          {/* ★ 卡头只留名字；「仅列出当前确有 model 标签的行」是这张表的**取值域声明**，
              下沉到卡体首行（§10.7.1 #2）—— 原实现把它塞在标题括号里，与名字同处一行。 */}
          <div className="ix-report-grid ix-token-charts" aria-busy={performance.loading && !usageByIntent.length}>
            <InsightTrend title="Token 用量趋势" testId="insight-token-trend" unit=" Token" plotSinglePoint
              window={tokenWindow} observations={slice?.observations?.trend}
              labels={{ 'RUN-014': '总 Token', 'RUN-011': '输入 Token', 'RUN-012': '输出 Token' }} />
            {performance.loading && !usageByIntent.length
              ? <Panel title="已归属 Token 分布"><div className="ix-muted-empty" aria-busy="true">{phrase('加载中…')}</div></Panel>
              : <InsightTokenDistribution rows={usageByIntent} sourceNote="统计带意图归属的观测用量，覆盖范围以明细为准。" />}
          </div>
          {tokenSources && (
            <p className="ix-chart-note" data-testid="token-source-reconciliation">
              {phrase('口径提示：意图拆解合计 {0} Token，模型用量合计 {1} Token，相差 {2} Token。意图拆解另含只记录在业务调用包装上的用量，模型用量只统计模型调用记录；两者同窗但不互相校验，不要相加或互相替换。', [
                formatMetricValue(tokenSources.intentTotal),
                formatMetricValue(tokenSources.modelTotal),
                formatMetricValue(tokenSources.diff),
              ])}
            </p>
          )}
          <InsightIntentUsage rows={usageByIntent} />
          <Panel title="模型用量">
            <div className="ix-stack ix-stack--tight">

              {diagnostics && <div data-testid="token-model-matrix" data-row-count={modelMatrix.length} className="ix-note">
                {/* ★ 必须点明切片值不是总量：RUN-011/012 的 displayName 写着「周期总⋯」， */}
                {/*   但它的值取自单个 model 切片 —— 不写出来读者会把两者当成同口径。 */}
                {/* ★ 另注：JSX 文本里**不得**写 Markdown 的 `**` 或反引号 —— 它们会被原样 */}
                {/*   渲染成星号/反引号漏给用户（I-32，本轮 E2E 又一次咬到）。 */}
                {phrase('RUN-011/RUN-012 按 model 标签切片，每格是「该模型」的用量，不是全模型总量；全模型总量见 RUN-014。')}
              </div>}
              {(!diagnostics || performance.rows.some(row => row.inputTokens != null || row.outputTokens != null)) &&
                <InsightPerformanceTable response={performance} dimension="llm" tokenOnly />}
              {diagnostics && <details className="ix-business-details" data-testid="token-sampling-model">
                <summary>{phrase('受治理采样明细 · 最近 5 分钟桶 · 按模型切片')}</summary>
              {(modelMatrix.length === 0 ? (
                <Empty
                  data-testid="token-model-matrix-empty"
                  image={Empty.PRESENTED_IMAGE_SIMPLE}
                  description={
                    tokenSliceless.length > 0
                      ? phrase('本窗没有任何 Token 指标带 model 切片（{0} 只有总体口径，不是「没采集」）', [
                          tokenSliceless.map((row) => row.metricId).join('、'),
                        ])
                      : phrase('本窗没有任何 Token 指标带 model 切片')
                  }
                />
              ) : (
                <Table
                  data-testid="token-table-model"
                  data-row-count={modelMatrix.length}
                  rowKey="key"
                  pagination={false}
                  size="small"
                  dataSource={modelMatrix}
                  columns={localizeColumns(MODEL_COLUMNS)}
                />
              ))}
              </details>}
              {diagnostics && modelUnsliced.length > 0 && (
                <div
                  data-testid="token-unsliced-model"
                  data-count={modelUnsliced.length}
                  className="ix-note"
                >
                  {/* ★ 用词必须与取值域一致：`modelUnsliced` 取的是**本窗全部切片行**，
                      不是「受治理行」—— 存在 `SCANNED_UNDEFINED` 行时自称「受治理指标」就是假话（I-39 同族）。 */}
                  {phrase('本窗未带 model 切片的指标 {0} 项（总体口径，不复制到各模型）：', [modelUnsliced.length])}
                  {modelUnsliced.map((row) => row.metricId).join('、')}
                </div>
              )}
            </div>
          </Panel>

          {/* ── ④ 按意图拆解 / 缺合同的项 ── */}
          <div className="ix-comparison">
            {(diagnostics || !usageByIntent?.length) && (intentRows.length > 0 ? (
              <Panel title="按意图拆解">
                <div data-testid="token-intent-table" data-row-count={intentRows.length}>
                  <InsightSliceTable
                    rows={intentRows}
                    columns={INTENT_COLUMNS}
                  />
                </div>
              </Panel>
            ) : (
              <InsightWaitingCard
                testId="token-intent-waiting"
                title="按意图拆解"
                reason="RUN-014/RUN-024 目录允许 intent，但当前窗口内没有任何带该标签的观测点。"
                guidance="不暗中改称「模型拆解」充数；待生产者提供 intent 观测点后再开启。"
              />
            ))}
            <InsightWaitingCard
              testId="token-cost-waiting"
              title="人民币成本"
              reason="无批准价格表：缺价格表版本、币种、模型版本、生效区间与账单对账合同。"
              guidance="本 Tab 只呈现 Token 用量与效率；金额待合同接入后另立分区，不用估算值代替。"
            />
          </div>

          {/* ── ⑤ 辅助模型用量（分类型独立计量，不与正文 LLM 混算总 Token） ── */}
          <AuxModelSummarySection
            mode="tokens"
            modelView="AUX"
            windowRange={tokenWindow}
            enabled={active && !performance.loading && Boolean(slice) && !error && (!tokenWindow?.range || tokenWindow.range === snapshot.range)}
            refreshVersion={snapshot.readVersion || 0}
          />

          {/* ── 越阈但已过期的项：只作历史参考（token 全为观察项时本分区必为空） ── */}
          <InsightReferenceSection
            testIdPrefix="token"
            references={slice?.historicalReferences || []}
          />
        </div>
      </Spin>
    </div>
  );
}

/* ───────────────────────────── 表格与工具 ───────────────────────────── */

/** §5.1 指定的 Token 首期指标。`kindLabel` 是量纲标签（Token / Token/轮），不是分类摆件。 */
const KPI_SPECS = [
  { metricId: 'RUN-011', label: '最近有效 5 分钟桶输入 Token', kindLabel: 'Token', bg: '#f9f0ff' },
  { metricId: 'RUN-012', label: '最近有效 5 分钟桶输出 Token', kindLabel: 'Token', bg: '#f6ffed' },
  { metricId: 'RUN-014', label: '最近有效 5 分钟桶 Token 消耗', kindLabel: 'Token', bg: '#f0f5ff' },
  { metricId: 'RUN-024', label: '单轮交互平均 Token', kindLabel: 'Token/轮', bg: '#fff7e6' },
];

/**
 * ★ I-63：**不得**再为「无 model 标签」的行设兜底分组名。
 *   曾经这里有过 `SLICELESS_KEY = '（未带 model 标签）'`，它让矩阵在被切片指标全无标签时
 *   仍渲染出一行「假模型」，把总体值摆成了切片值。无标签行走 `modelUnsliced` 单列点名。
 */

function metricOf(metrics, metricId) {
  return metrics.find((row) => row.metricId === metricId) || null;
}

/** 模型矩阵一格：值 + 该行自己的数据点时刻（I-42）。 */
function MatrixCell({ row }) {
  if (!row) {
    return <span style={{ fontSize: 11, color: 'rgba(0,0,0,.25)' }}>{phrase('本模型无该切片')}</span>;
  }
  return (
    <span style={{ display: 'inline-flex', flexDirection: 'column', alignItems: 'flex-end', gap: 2 }}>
      <Mono style={{ color: row.hasValue ? 'inherit' : 'rgba(0,0,0,.25)' }}>{row.valueText}</Mono>
      <PointAgeCell row={row} />
    </span>
  );
}

const MODEL_COLUMNS = [
  {
    title: '模型',
    key: 'model',
    render: (_, row) => (
      <span data-testid="token-model-slice" style={{ fontSize: 12, fontWeight: 500, color: '#722ed1' }}>
        {[row.scope.model, row.scope.system_key, row.scope.modality, row.scope.agent_id, row.scope.model_version]
          .filter(Boolean).join(' · ')}
      </span>
    ),
  },
  {
    title: '输入 Token',
    key: 'input',
    align: 'right',
    render: (_, row) => <MatrixCell row={row.input} />,
  },
  {
    title: '输出 Token',
    key: 'output',
    align: 'right',
    render: (_, row) => <MatrixCell row={row.output} />,
  },
];

const INTENT_COLUMNS = sliceColumns({
  title: '意图切片',
  key: 'intentSlice',
  render: (_, row) => (
    <span data-testid="token-intent-slice" style={{ fontSize: 12, fontWeight: 500 }}>
      {row.scope?.intent || row.scopeText}
      {row.scope?.system_key ? ` · ${row.scope.system_key}` : ''}
    </span>
  ),
});

export default TokenCostTab;
