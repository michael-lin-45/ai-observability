import React, { useCallback, useMemo, useState } from 'react';
import Table from 'antd/es/table';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Empty from 'antd/es/empty';
import Spin from 'antd/es/spin';
import { useInsightSnapshot } from '../context/InsightSnapshotContext';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import useInsightPerformance from '../hooks/useInsightPerformance';
import InsightLatencyPanels from '../components/InsightLatencyPanels';
import InsightPerformanceTable, { InsightPerformanceSummary } from '../components/InsightPerformanceTable';
import useInsightTabSlice from '../hooks/useInsightTabSlice';
import { resolveInsightTabWindow } from '../services/insightAdapters';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
// ★ P2-3：公共件已抽到 `components/`（设计 §6「第 3 个 Tab 接入时抽公共组件」）。
//   本 Tab 的 `data-testid` 一律不变，只换实现来源 —— 抽件不得顺手改挂点。
import { InsightSliceKpiCard, InsightWaitingCard } from '../components/InsightSliceCard';
import InsightSliceReadiness from '../components/InsightSliceReadiness';
import InsightReferenceSection from '../components/InsightReferenceSection';
import InsightModelPerformance from '../components/InsightModelPerformance';
import AuxModelSummarySection from '../components/AuxModelSummarySection';
import { InsightPerformanceRanking } from '../components/InsightDataPanels';
import { sliceColumns } from '../components/InsightSliceTable';
import { Panel } from '../components/insightPresentation';
import { useI18n } from '../i18n/I18nProvider';
import { localizeColumns, phrase } from '../i18n/phrases';

/**
 * AgentPerfTab — Agent 性能 TAB（P2-2：迁移到统一受治理快照）。
 *
 * 数据来源**只有一处**：与页头摘要条同一份 v2 快照的 `perf` 切片（设计 39 §4.1 / §6 第 3 步）。
 * 旧的 `GET /api/v1/ai/agent-performance` 已停止调用 —— 它读 `metrics_agg`，而该表因
 * `obs.ingest.legacy-dual-write=false` 恒为 0 行，运行态实测 `totalCalls=0 / table 0 行 /
 * boxplot 0 行 / scatter 0 系列`，正是「TAB 空置」的来源之一。
 *
 * 四块内容与各自的诚实性纪律：
 *   ① 覆盖与可判定性：先讲清「本窗拿到了什么、有多少能形成结论」；
 *   ② KPI：按 §5.1 **逐项标注量纲**（计数 / 时延 / 并发 / 错误），绝不拼成同一分母；
 *   ③ 明细表：**只对当前确有该维度切片的指标分组**，不把总体值复制到每个 Agent/模型；
 *   ④ 分布图：点级只有 P50/P95/P99、没有 P25/P75，也没有配对原始样本 ⇒ **不画**，
 *      显式说明缺哪份合同。用点级 P95 伪造箱线图/散点图是本轮明令禁止的（§5.1 注、I-14）。
 */
const modelName = key => typeof key === 'string' ? key.slice(key.indexOf('/') + 1) : '';

const MODEL_VIEW_TABS = [
  { key: 'GENERATION', label: '正文 LLM' },
  { key: 'AUX', label: '辅助模型' },
  { key: 'EMBEDDING', label: 'Embedding' },
  { key: 'RERANK', label: 'Rerank' },
  { key: 'RECOMMENDATION', label: '推荐模型' },
  { key: 'ALL', label: '全部调用' },
];

function AgentPerfTab({ active = true, selectedDimension, selectedModelFilter, onDimensionChange, onModelChange } = {}) {
  useI18n();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const snapshot = useInsightSnapshot();
  const { pending, slice, error, windowMismatch, metrics, sliceMetrics, reload } = useInsightTabSlice('perf');
  const [localDimension, setLocalDimension] = useState('agent');
  const [localModel, setLocalModel] = useState('');
  const [modelView, setModelView] = useState('GENERATION');
  const isGenerationView = modelView === 'GENERATION';
  const dimension = selectedDimension ?? localDimension;
  const modelFilter = selectedModelFilter ?? localModel;
  const isAgent = dimension === 'agent';
  const tabWindow = resolveInsightTabWindow(slice, snapshot);
  const performanceWindow = Boolean(slice) && !error && (!tabWindow?.range || tabWindow.range === snapshot.range)
    ? tabWindow : null;
  const [refreshVersion, setRefreshVersion] = useState(0);
  const performance = useInsightPerformance(performanceWindow, dimension, [snapshot.readVersion, refreshVersion]);
  const hasPairedTiming = Array.isArray(performance.pairedTimingRows) || (
    performance.pairedTimingRows === undefined
    && performance.rows.some(row => Number.isInteger(row?.pairedSamples) && row.pairedSamples >= 0)
  );
  const showLatencyPanels = slice?.observations || (
    performanceWindow && (hasPairedTiming || performance.loading || performance.error)
  );
  const retryPerformance = useCallback(() => setRefreshVersion(version => version + 1), []);

  /**
   * ★ 必须两套一起刷（I-34）：同一个 5 分钟窗口内共享快照的 `snapshotId` 不变，
   *   只刷共享快照不会让本 Hook 重取切片 ⇒ 表格会停在旧数据上而页头已更新。
   */
  const refreshAll = useCallback(
    () => Promise.allSettled([snapshot.reload(), reload()]),
    [snapshot, reload]
  );
  useGlobalRefresh(refreshAll, { enabled: active });

  /**
   * ★ 判据必须是「有 ruleId」，不能是「有 ruleStatus」（P2-2 实测缺陷，I-39）：
   *   `SCANNED_UNDEFINED` 的语义是「目录扫过了，但没有任何规则覆盖它」—— 它本身就是**缺口**。
   *   把它计进「受治理判定指标」，会让「受治理 N 项」与「自动判定 0 项」并列出现，
   *   读者得到「都治理好了、只是没触发」的错误印象（夹具 7 行里 1 行无规则时会被多算成 7 项）。
   */
  const ruleMetrics = useMemo(() => metrics.filter((row) => !!row.ruleId), [metrics]);

  /** 已扫描但没有任何规则的指标：单列点名，不混入受治理分母。 */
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
    /** ★ 目录未定义阈值的项：必须显式声明「不产出判定」，否则会被读成「都正常」。 */
    const observationOnly = ruleMetrics.filter((row) => row.thresholdStatus === 'UNKNOWN').length;
    /** 超出新鲜度 SLA、只能作历史参考的行数。 */
    const stale = ruleMetrics.filter((row) => row.ruleStatus === 'STALE_REFERENCE_ONLY').length;
    return {
      /* ★ I-61：原有 `total`（有 `ruleId` 的行数）与 `cannotJudgeNow` 两个中间量已随内联就绪块
         一起删除 —— 前者被用作「已定义判定口径的 N 项」（把「有规则行」说成「可判定」），
         后者只用于给结论行上色。两者都不再有消费点，留着就是下一轮误用的入口。 */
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

  const detailedMetrics = useMemo(
    () => (sliceMetrics && sliceMetrics.length > 0 ? sliceMetrics : metrics),
    [sliceMetrics, metrics]
  );

  /** Agent 维度明细：只收**当前确有 `agent_id` / `agent` 切片**的指标（§5.1）。 */
  const agentRows = useMemo(
    () => detailedMetrics.filter((row) => row.scope && (row.scope.agent_id != null || row.scope.agent != null)),
    [detailedMetrics]
  );
  /** 未带 agent_id 切片的行：单独列出 ID，不在表里复制总体值。 */
  const agentUnsliced = useMemo(
    () => metrics.filter((row) => !row.scope || (row.scope.agent_id == null && row.scope.agent == null)),
    [metrics]
  );
  /** LLM 维度明细：只收**当前确有 `model` 切片**的指标。 */
  const llmRows = useMemo(
    () => detailedMetrics.filter(hasModelScope),
    [detailedMetrics]
  );
  const llmUnsliced = useMemo(
    () => metrics.filter((row) => !hasModelScope(row)),
    [metrics]
  );

  const models = useMemo(() => [...new Set([
    ...llmRows.map(row => row.scope.model),
    ...(!isAgent ? performance.rows.map(row => modelName(row.model)).filter(Boolean) : []),
  ])].sort(), [isAgent, llmRows, performance.rows]);
  const showModelFilter = !isAgent && !pending && !error && (!windowMismatch || performanceWindow != null);
  const selectedModel = showModelFilter && models.includes(modelFilter) ? modelFilter : '';
  const selectedRows = selectedModel ? llmRows.filter((row) => row.scope.model === selectedModel) : llmRows;
  const visiblePerformance = selectedModel ? {
    ...performance,
    rows: performance.rows.filter(row => modelName(row.model) === selectedModel),
  } : performance;
  const rows = isAgent ? agentRows : selectedRows;
  const unsliced = isAgent ? agentUnsliced : llmUnsliced;
  const columns = isAgent ? AGENT_COLUMNS : LLM_COLUMNS;

  const kpis = useMemo(
    () => KPI_SPECS.map((spec) => ({ ...spec, row: metricOf(metrics, spec.metricId) })),
    [metrics]
  );

  const displayedKpis = diagnostics ? kpis : kpis.filter((kpi) => kpi.row?.hasValue);

  /**
   * 判定档：`pending`（还没取到）/ `none`（当窗没有任何可形成结论的判定）/ `auto`。
   * ★ 必须有 `pending` 这一档：否则加载中 `ruleDefined=0` 会被渲染成「本窗可自动判定 0 项」，
   *   读者会把它读成结论 —— 而它只是「还没到」，与「确实没有可判定的项」不是一回事（I-16 同族）。
   */
  const verdict = pending ? 'pending' : readiness.ruleDefined > 0 ? 'auto' : 'none';

  return (
    <div
      data-testid="agent-perf-tab"
      data-loading={pending ? '1' : '0'}
      data-snapshot-id={snapshot.snapshotId || ''}
      data-metric-count={metrics.length}
      data-rule-metric-count={ruleMetrics.length}
      className="ix-stack"
    >
      {error && (
        <Alert
          data-testid="perf-error"
          type="error"
          showIcon
          message={phrase('Agent 性能未取到数据')}
          description={
            <>
              {diagnostics && <div>{error}</div>}
              {/* ★ 「没拿到数」不得被读成「确实没有数」（I-16 / I-25 同族） */}
              <div style={{ marginTop: 4 }}>
                {phrase('此为「没拿到数」，不代表「Agent 性能确实没有异常」。')}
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
          data-testid="perf-window-mismatch"
          type="warning"
          showIcon
          message={phrase(diagnostics ? '本 TAB 与页头摘要条不在同一时间窗' : '时段已更新，请刷新')}
          description={diagnostics ? phrase('刚跨过 5 分钟窗口边界。点右上角刷新可对齐；对齐前不要把两处的数字放在一起比较。') : undefined}
        />
      )}

      {/* ── ① 覆盖与可判定性（走公共件，I-61） ── */}
      {/* ★ I-61：本块原先内联了一份 `InsightSliceReadiness` 的等价实现（P2-2 早于该公共件存在）。
          迁移后措辞全站一份，并删掉「已定义判定口径的 N 项」这个把「有规则行数」说成
          「可判定」的误导性中间量（I-39/I-52）。原 `perf-readiness` 是个 `Card`，
          公共件是 `div` —— 少一层边框，层级更清。
          既有挂点 `perf-readiness` / `-verdict` / `-unruled` / `-observation-only` /
          `-envelope` 完全不变（新出现的 `perf-observation-only` 是补上的诚实性声明：
          目录未定义阈值的项必须显式说「不产出判定」）。 */}
      <InsightSliceReadiness
        testIdPrefix="perf"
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
          {/* ── ② KPI（逐项标量纲，不拼同一分母） ── */}
          {displayedKpis.length > 0 && <section aria-label={phrase('全链路运行概览')}>
            <h3 className="ix-perf-overview-title">{phrase('全链路运行概览')}</h3>
            <div data-testid="perf-kpis" className="ix-kpis ix-kpis--compact ix-kpis--3col">
            {displayedKpis.map((kpi) => (
              <InsightSliceKpiCard
                key={kpi.metricId}
                testIdPrefix="perf-kpi"
                spec={kpi}
                row={kpi.row}
                loading={pending}
              />
            ))}
            </div>
          </section>}

          <div
            data-testid="perf-model-view-bar"
            role="tablist"
            aria-label={phrase('模型类型筛选')}
            style={{ display: 'flex', flexWrap: 'wrap', gap: 6, alignItems: 'center' }}
          >
            {MODEL_VIEW_TABS.map((tab) => {
              const selected = modelView === tab.key;
              return (
                <button
                  key={tab.key}
                  type="button"
                  role="tab"
                  aria-selected={selected}
                  data-testid={`perf-model-tab-${tab.key.toLowerCase()}`}
                  data-active={selected ? '1' : '0'}
                  onClick={() => setModelView(tab.key)}
                  className={`ix-subtab${selected ? ' ix-subtab--active' : ''}`}
                  style={{ borderRadius: 6 }}
                >
                  {phrase(tab.label)}
                </button>
              );
            })}
          </div>

          {!isGenerationView ? (
            <AuxModelSummarySection
              mode="performance"
              modelView={modelView}
              windowRange={performanceWindow || tabWindow}
              enabled={active && !isGenerationView}
              refreshVersion={`${snapshot.readVersion || 0}-${refreshVersion}`}
            />
          ) : (
            <>
          <div className="ix-subtabs ix-dimension-toolbar">
            <DimensionTab testId="perf-dim-agent" active={isAgent} onClick={() => (onDimensionChange ?? setLocalDimension)('agent')} label="Agent 维度" />
            <DimensionTab testId="perf-dim-llm" active={!isAgent} onClick={() => (onDimensionChange ?? setLocalDimension)('llm')} label="LLM 维度" />
          </div>
          <Panel title="维度明细">
            {!isAgent && performance.kpis && <p className="ix-perf-overview-title">{phrase('全部模型汇总')}</p>}
            <p className="ix-chart-note" data-testid="perf-error-rate-source">
              {phrase('明细错误率按当前维度的模型调用 Span 计算，ERROR 次数除以调用次数。概览 REL-018 按模型失败和开始计数计算，两者的数据覆盖范围可能不同。')}
            </p>
            <InsightPerformanceSummary kpis={performance.kpis} />
            {showModelFilter && (
              <InsightModelPerformance
                models={models}
                selectedModel={selectedModel}
                onModelChange={onModelChange ?? setLocalModel}
                rows={selectedRows}
                snapshotWindow={slice?.window}
              />
            )}
            <InsightPerformanceRanking rows={visiblePerformance.rows} dimension={dimension} />
            {performance.error ? <Alert
              data-testid="perf-dimension-error"
              type="warning"
              showIcon
              message={phrase('维度数据加载失败')}
              action={<Button size="small" aria-label={phrase('重试加载维度数据')} onClick={retryPerformance}>
                {phrase('重试')}
              </Button>}
            /> : (!diagnostics || performance.rows.length > 0) &&
              <InsightPerformanceTable response={visiblePerformance} dimension={dimension} hideTokens={!isAgent} />}
            {diagnostics && (
            <div className="ix-stack ix-stack--tight">
              <div className="ix-note">
                {isAgent
                  ? phrase('按当前确有 agent_id 切片的指标分组；未带该切片的指标不复制总体值，单列在下方。')
                  : phrase('按当前确有 model 切片的指标分组；未带该切片的指标不复制总体值，单列在下方。')}
              </div>
              <div
                data-testid={isAgent ? 'perf-table-agent' : 'perf-table-llm'}
                data-row-count={rows.length}
                data-column={isAgent ? 'agent_id' : 'model'}
              >
                {/* ★ 对账挂点放在**外层 div**：antd Table 不保证把自定义属性透传到 DOM，
                    而单测与 E2E 都要拿行数/列名做对账，不能靠类名猜结构。 */}
                <Table
                  rowKey={(row) => `${row.metricId}-${row.scopeText}`}
                  dataSource={rows}
                  columns={localizeColumns(columns)}
                  pagination={false}
                  size="small"
                  locale={{
                    emptyText: (
                      <div data-testid={isAgent ? 'perf-table-empty-agent' : 'perf-table-empty-llm'}>
                        <Empty
                          image={Empty.PRESENTED_IMAGE_SIMPLE}
                          description={
                            isAgent
                              ? phrase('本窗没有任何指标带 agent_id 切片')
                              : phrase('本窗没有任何指标带 model 切片')
                          }
                        />
                      </div>
                    ),
                  }}
                />
              </div>
              {unsliced.length > 0 && (
                <div
                  data-testid={isAgent ? 'perf-unsliced-agent' : 'perf-unsliced-llm'}
                  data-count={unsliced.length}
                  className="ix-note"
                >
                  {isAgent
                    ? phrase('未带 agent_id 切片的受治理指标 {0} 项（总体口径，不复制到各 Agent）：', [unsliced.length])
                    : phrase('未带 model 切片的受治理指标 {0} 项（总体口径，不复制到各模型）：', [unsliced.length])}
                  {unsliced.map((row) => row.metricId).join('、')}
                </div>
              )}
            </div>)}
          </Panel>

          {showLatencyPanels ? <InsightLatencyPanels dimension={dimension}
            performance={visiblePerformance} model={selectedModel}
            range={slice?.window?.range || snapshot.range} /> : (
          /* ── ④ 分布图：数据合同不满足，显式等待态 ── */
          <div className="ix-comparison">
            <InsightWaitingCard
              testId="perf-boxplot-waiting"
              title={isAgent ? 'TTFT 延迟分布' : 'LLM TTFT 分布'}
              reason="受治理目录的时延点只提供 P50/P95/P99，没有 P25/P75，也没有可合并的原始分布样本合同。"
              guidance="补齐可合并的分布合同（或原始样本）后开启；在此之前不画点级盒子，也不把点级 P95 说成范围 P95。"
            />
            <InsightWaitingCard
              testId="perf-scatter-waiting"
              title={isAgent ? 'TTFT vs TPOT' : 'LLM TTFT vs TPOT'}
              reason="该图需要同一请求的 TTFT 与 TPOT 配对样本；当前无此合同。"
              guidance="已移除旧实现（它把「调用次数 × 平均耗时」画在 TTFT/TPOT 轴上，轴标签与数据不符）。"
            />
          </div>)}

          {/* ── 越阈但已过期的项：只作历史参考 ── */}
          <InsightReferenceSection
            testIdPrefix="perf"
            references={slice?.historicalReferences || []}
          />
            </>
          )}
        </div>
      </Spin>
    </div>
  );
}

/* ───────────────────────────── 子组件 ───────────────────────────── */

/**
 * 页内维度切换（Agent 维度 / LLM 维度）。
 *
 * ★ UI 重设计第三阶段（§10.7）：由手写内联 style 改为 `.ix-subtab`。
 *   原实现 `padding: '8px 20px'`（比 TAB 栏还宽）+ 手写 `borderBottom` 下划线，
 *   于是这一层的「切换」比它所属的卡还重。现在内距收到 `8px 14px`，
 *   与「TAB 栏管页面、subtab 管同一块数据的两种切法」的层级关系一致。
 *   `data-testid` 与 `data-active` 的语义**一个不动**（E2E 与单测都据此判定当前维度）。
 */
function DimensionTab({ testId, active, onClick, label }) {
  return (
    <button
      type="button"
      data-testid={testId}
      data-active={active ? '1' : '0'}
      aria-pressed={active}
      onClick={onClick}
      className={`ix-subtab ix-perf-dimension${active ? ' ix-subtab--active' : ''}`}
    >
      {phrase(label)}
    </button>
  );
}

/* ───────────────────────────── 表格与工具 ───────────────────────────── */

/** 全链路运行概览 KPI（2 排 × 3 列：上排流量与负载，下排耗时与稳定性）。`kindLabel` 是量纲标签，不是分类摆件。 */
const KPI_SPECS = [
  { metricId: 'REL-016', label: '服务入口请求', kindLabel: '计数', bg: '#f0f5ff' },
  { metricId: 'AGT-001', label: 'Agent 执行次数', kindLabel: '计数', bg: '#f0f5ff' },
  { metricId: 'RUN-017', label: 'Agent 运行并发峰值', kindLabel: '并发', bg: '#fff7e6' },
  { metricId: 'RUN-002', label: '单轮交互全链路平均耗时', kindLabel: '时延', bg: '#f6ffed' },
  { metricId: 'REL-005', label: '服务异常报错率', kindLabel: '错误率', bg: '#fff2f0' },
  { metricId: 'REL-018', label: '模型异常报错率', kindLabel: '错误率', bg: '#fff7e6' },
];

function metricOf(metrics, metricId) {
  return metrics.find((row) => row.metricId === metricId) || null;
}

function hasModelScope(row) {
  return typeof row.scope?.model === 'string' && row.scope.model.trim().length > 0;
}

/** Agent 维度首列（本 Tab 专属）；通用列来自公共件，避免与其它 Tab 漂移。 */
const AGENT_COLUMNS = sliceColumns({
  title: 'Agent 切片',
  key: 'agentSlice',
  render: (_, row) => (
    <span data-testid="perf-agent-slice" style={{ fontSize: 12, fontWeight: 500 }}>
      {row.scope.agent_id || row.scope.agent || row.scopeText}
      {row.scope.system_key ? ` · ${row.scope.system_key}` : ''}
      {row.scope.modality ? ` · ${row.scope.modality}` : ''}
    </span>
  ),
});

/** LLM 维度首列（本 Tab 专属）；通用列来自公共件。 */
const LLM_COLUMNS = sliceColumns({
  title: '模型切片',
  key: 'modelSlice',
  render: (_, row) => (
    <span data-testid="perf-llm-slice" style={{ fontSize: 12, fontWeight: 500, color: '#722ed1' }}>
      {row.scope.model}
      {row.scope.system_key ? ` · ${row.scope.system_key}` : ''}
      {row.scope.modality ? ` · ${row.scope.modality}` : ''}
    </span>
  ),
});

export default AgentPerfTab;
