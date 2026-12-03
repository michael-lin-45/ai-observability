import React, { useCallback, useMemo } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Spin from 'antd/es/spin';
import { useInsightSnapshot } from '../context/InsightSnapshotContext';
import { InsightIntentEvidence } from '../components/InsightEvidencePanels';
import { InsightTrend } from '../components/InsightDataPanels';
import { observationRow } from '../services/insightObservations';
import useInsightTabSlice from '../hooks/useInsightTabSlice';
import { resolveInsightTabWindow } from '../services/insightAdapters';
import useInsightCatalogRows from '../hooks/useInsightCatalogRows';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import InsightSliceReadiness from '../components/InsightSliceReadiness';
import InsightReferenceSection from '../components/InsightReferenceSection';
import InsightSliceTable, { SLICE_COMMON_COLUMNS, sliceColumns } from '../components/InsightSliceTable';
import { InsightSliceKpiCard, InsightWaitingCard } from '../components/InsightSliceCard';
import { Panel, Records } from '../components/insightPresentation';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';

/**
 * AccuracyTab — 准确率分析 TAB（P2-8：迁移到统一受治理快照）。
 *
 * ★ 本 Tab 迁移时做了一件**减法**，这是它最重要的一处改动：把「准确率」这个名字从
 *   没有准确率数据的地方收回来。
 *
 *   旧实现从 `GET /ai/accuracy-report` 取一份报告并画出：准确率趋势折线、改写准确率表、
 *   改写失败根因 TOP3、意图混淆矩阵。运行态实测该接口是**空壳** ——
 *   `trend.series[0].data = []`、`rewrite = []`、`confusion = {labels:[], matrix:[], totalSamples:0}`、
 *   `overallStats = "暂无准确率样本"`。也就是说四块图一直画的是「没有数据」，
 *   而它们的**标题仍然叫「准确率」**，读者会把空白读成「准确率低」或「没采集」。
 *
 *   设计 §5.1 的裁决更彻底：目录里 QLT-003 / QLT-025 / QLT-026 **本身就是 `WAITING_EXTERNAL`**
 *   （真实评测准确率要等外部评测源），而 QLT-011 / QLT-021 / QLT-022 / QLT-023 是
 *   **代理信号**、明确「不是准确率」。混淆矩阵 / Cramér's V / 改写准确率**没有受治理源**
 *   ⇒ 只能显示等待态，**禁止用 DEFAULT_MATRIX 之类的默认矩阵填充**（I-03 已是 P0 止血项，
 *   本轮把最后一条通往它的渲染路径也从本页移除）。
 *
 * ★ 三个分区互斥且不得互相代入：
 *   ① 真实评测准确率：等外部评测源（QLT-003/025/026），**显示等待态**，由目录真实状态驱动；
 *   ② 代理信号（检索命中与用户反馈）：QLT-011 / QLT-021 / QLT-022 / QLT-023，
 *      标题上就写清「不是准确率」；
 *   ③ 已移除的分析块：说明它们为什么不在页面上，以及缺的是哪种合同。
 *
 * ★ QLT-027（拒答率）与 BUS-003（转兜底率）**刻意不进本页**：设计 §5.1 把它们划归
 *   诊断 / 业务质量线索。把它们摆进准确率页会让读者以为「拒答率低 = 答得准」。
 */
function AccuracyTab({ routeAgent, onRouteAgentChange } = {}) {
  useI18n();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const snapshot = useInsightSnapshot();
  const { pending, slice, error, windowMismatch, metrics, reload } = useInsightTabSlice('accuracy');
  const trendWindow = resolveInsightTabWindow(slice, snapshot);

  /** ★ 两套一起刷（I-34）：同窗内只刷共享快照不会让本 Hook 重取切片。 */
  const refreshAll = useCallback(
    () => Promise.allSettled([snapshot.reload(), reload()]),
    [snapshot, reload]
  );
  useGlobalRefresh(refreshAll);

  /**
   * ★ 真实评测准确率的三个指标 **没有判定规则**，因此不在 accuracy 切片里 ——
   *   它们只能从目录覆盖取。若为此单独发一次请求就会引入第二个时间窗（I-34 同族）。
   */
  const { rowsById, rows: evalRows, missing } = useInsightCatalogRows(['QLT-003', 'QLT-025', 'QLT-026']);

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
    () => PROXY_SPECS.map((spec) => ({ ...spec, row: metricOf(metrics, spec.metricId) })),
    [metrics]
  );

  const displayKpis = kpis.map((kpi) => ({
    ...kpi, row: kpi.metricId.startsWith('QLT-02')
      ? observationRow(kpi.row, kpi.metricId, slice?.observations, snapshot.appliedSystems, kpi.metricId === 'QLT-023' ? '%' : undefined)
      : kpi.row,
  }));
  const feedbackRows = diagnostics ? ruleMetrics : displayKpis.map(({label, row}) => row && ({ ...row, displayName: label })).filter(Boolean);
  const visibleFeedbackRows = diagnostics ? feedbackRows : feedbackRows.filter(row => row.hasValue);
  const visibleKpis = diagnostics ? displayKpis : displayKpis.filter(kpi => kpi.row?.hasValue);

  const verdict = pending ? 'pending' : ruleDefined > 0 ? 'auto' : 'none';
  const proxyWithValues = visibleKpis.map(({ row }) => row).filter(row => row?.hasValue);
  const allStale = !pending && proxyWithValues.length > 0
    && proxyWithValues.every(row => row.queryStatus === 'STALE');

  /** ① 的等待原因一律取目录真实状态，不写死文案（写死会在上游状态变化后变成过期声明）。 */
  const evalGaps = useMemo(
    () =>
      ['QLT-003', 'QLT-025', 'QLT-026'].map((metricId) => {
        const row = rowsById.get(metricId) || null;
        return { metricId, row, reason: evalGapReason(metricId, row) };
      }),
    [rowsById]
  );

  /**
   * ★ 本页当前有没有「真实评测源」——**由目录行的取值现算，不写死 '0'**。
   *   写死的标记会在评测源落地后继续宣称「没有源」，把新到的数据挡在页面之外，
   *   而它恰恰是下游与 E2E 用来判断本页状态的那一位。
   */
  const measuredEvaluations = evalRows.filter(row => row.hasValue);
  const hasRealEvalSource = measuredEvaluations.length > 0;

  return (
    <div
      data-testid="accuracy-tab"
      data-loading={pending ? '1' : '0'}
      data-snapshot-id={snapshot.snapshotId || ''}
      data-metric-count={metrics.length}
      data-rule-metric-count={ruleMetrics.length}
      data-all-stale={allStale ? '1' : '0'}
      data-has-real-eval-source={hasRealEvalSource ? '1' : '0'}
      className="ix-stack"
    >
      {error && (
        <Alert
          data-testid="accuracy-error"
          type="error"
          showIcon
          message={phrase('准确率相关指标未取到数据')}
          description={
            <>
              {diagnostics && <div>{error}</div>}
              {/* ★「没拿到数」不得被读成「准确率低」 */}
              <div style={{ marginTop: 4 }}>{phrase('此为「没拿到数」，不代表「模型答得不准」。')}</div>
              <Button size="small" style={{ marginTop: 8 }} onClick={refreshAll}>
                {phrase('重试')}
              </Button>
            </>
          }
        />
      )}

      {windowMismatch && !error && (
        <Alert
          data-testid="accuracy-window-mismatch"
          type="warning"
          showIcon
          message={phrase(diagnostics ? '本 TAB 与页头摘要条不在同一时间窗' : '时段已更新，请刷新')}
          description={diagnostics ? phrase('刚跨过 5 分钟窗口边界。点右上角刷新可对齐；对齐前不要把两处的数字放在一起比较。') : undefined}
        />
      )}

      {/* ── ① 真实评测准确率：等待外部评测源 ── */}
      {diagnostics && measuredEvaluations.length < evalGaps.length && <div
        data-testid="accuracy-real-eval-gaps"
        data-count={evalGaps.length - measuredEvaluations.length}
        className="ix-comparison"
      >
        {!rowsById.get('QLT-003')?.hasValue && <InsightWaitingCard
          testId="accuracy-eval-accuracy-waiting"
          title={REAL_EVAL_TITLE['QLT-003']}
          reason={gapOf(evalGaps, 'QLT-003')}
          guidance="由带标注样本的评测批次给出，按批次的样本量、模型版本与标注口径成组呈现；页面不自算。"
        />}
        {!rowsById.get('QLT-025')?.hasValue && <InsightWaitingCard
          testId="accuracy-eval-rewrite-waiting"
          title={REAL_EVAL_TITLE['QLT-025']}
          reason={gapOf(evalGaps, 'QLT-025')}
          guidance="改写是否正确需要标注真值；没有标注合同前，旧实现的「改写准确率分析表」已从本页移除。"
        />}
        {!rowsById.get('QLT-026')?.hasValue && <InsightWaitingCard
          testId="accuracy-eval-confusion-waiting"
          title={REAL_EVAL_TITLE['QLT-026']}
          reason={gapOf(evalGaps, 'QLT-026')}
          guidance="矩阵需要「实际意图 × 预测意图」的配对标注样本；无样本时不渲染矩阵，也不使用任何默认矩阵填充。"
        />}
      </div>}

      {diagnostics && missing.length > 0 && (
        <div data-testid="accuracy-eval-missing" className="ix-note ix-note--warn">
          {phrase('目录中未找到：{0}（这是「目录没有这一项」，不是「这一项没数据」）。', [missing.join('、')])}
        </div>
      )}

      <InsightSliceReadiness
        testIdPrefix="accuracy"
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
          {/* ── ② 代理信号：标题上就写清「不是准确率」 ── */}
          {hasRealEvalSource && <Panel title="标注评测" dense>
            <InsightSliceTable testId="accuracy-measured-evaluations" rows={measuredEvaluations} columns={SLICE_COMMON_COLUMNS} />
          </Panel>}
          {!diagnostics && !pending && !error && !hasRealEvalSource &&
            <p className="ix-inline-status">{phrase('所选时段暂无已标注的准确率样本')}</p>}
          {!pending && !error && !windowMismatch && slice?.snapshotId === snapshot.snapshotId && (
            <InsightIntentEvidence rows={slice.observations?.routes} agentRows={slice.observations?.agentRoutes}
              routeAgent={routeAgent} onRouteAgentChange={onRouteAgentChange} />
          )}
          <div className="ix-report-grid">
            <InsightTrend title="检索空结果占比" testId="insight-quality-trend"
              window={trendWindow} observations={slice?.observations?.trend} unit="%" labels={{ 'QLT-011': '检索空结果占比' }} />
            <InsightTrend title="回答评价覆盖率" testId="insight-feedback-trend"
              window={trendWindow} observations={slice?.observations?.trend} unit="%" labels={{ 'QLT-023': '回答评价覆盖率' }} />
          </div>
          {(diagnostics || visibleKpis.length > 0 || visibleFeedbackRows.length > 0) &&
            <Panel title={diagnostics ? "代理信号（检索命中与用户反馈 · 不是准确率）" : "检索与反馈"}>
            <div className="ix-stack ix-stack--tight">
              {allStale && !error && <Alert
                data-testid="accuracy-stale-banner"
                type="warning"
                showIcon
                message={phrase('检索与反馈指标仅有历史观测')}
              />}
              {/* 合规声明由「11px 小字 + 浅黄底整块」改为 `.ix-banner`：同一套警示样式，
                  与其它区块的浅黄声明不再各写各的底色/边框/圆角。 */}
              {diagnostics && <p data-testid="accuracy-proxy-caveat" className="ix-chart-note">
                {phrase('下列指标是质量的侧面证据，不是准确率。覆盖率不足时不能反推整体满意度或正确率。拒答率与转兜底率归入诊断与业务质量线索。')}
              </p>}
              {visibleKpis.length > 0 && <div data-testid="accuracy-proxy-kpis" className="ix-kpis">
                {visibleKpis.map((kpi) => (
                  <InsightSliceKpiCard
                    key={kpi.metricId}
                    testIdPrefix="accuracy-kpi"
                    spec={kpi}
                    row={kpi.row}
                    loading={pending}
                  />
                ))}
              </div>}

              {(diagnostics || visibleFeedbackRows.length > 0) && <InsightSliceTable
                testId="accuracy-proxy-table"
                rows={visibleFeedbackRows}
                columns={sliceColumns(PROXY_COLUMN)}
                emptyText="本窗无代理信号行"
              />}
            </div>
          </Panel>}

          {/* ── ③ 已移除的分析块：说明为什么不在页面上 ──
              ★ UI 重设计第三阶段：原为**三段以 `·` 开头的段落**堆在一个格子里 ——
                读第三段时已经忘了第一段说的是哪一块，且「哪几块能恢复」完全扫不出来。
                改用 `.ix-records` 三栏固定列宽（分析块 / 为什么不呈现 / 恢复条件），
                让三行**竖向可比**。`data-count` 仍报 3（语义不变）。 */}
          {diagnostics && <Panel title="本页已移除的分析块">
            <div className="ix-stack ix-stack--tight">
              <div className="ix-note">{phrase('无受治理源：下列三块在旧实现里都有图或表，这里说明它们为什么不在页面上。')}</div>
              <Records
                testId="accuracy-removed-blocks"
                countAttr={3}
                headers={['分析块', '为什么不呈现', '恢复条件']}
                items={REMOVED_BLOCKS}
              />
            </div>
          </Panel>}

          <InsightReferenceSection
            testIdPrefix="accuracy"
            references={slice?.historicalReferences || []}
          />
        </div>
      </Spin>
    </div>
  );
}

/* ─────────────────────────── 呈现映射 ─────────────────────────── */

/** §5.1 划给本页的代理信号指标。`kindLabel` 是量纲标签：占比与计数不可相加。 */
const PROXY_SPECS = [
  { metricId: 'QLT-011', label: '检索空结果占比', kindLabel: '占比', bg: '#f9f0ff' },
  { metricId: 'QLT-021', label: '答案点赞数', kindLabel: '计数', bg: '#f6ffed' },
  { metricId: 'QLT-022', label: '答案点踩数', kindLabel: '计数', bg: '#fff2f0' },
  { metricId: 'QLT-023', label: '有评价回答覆盖率', kindLabel: '占比', bg: '#f0f5ff' },
];

const PROXY_COLUMN = {
  title: '信号',
  key: 'proxy',
  render: (_, row) => (
    <span style={{ fontSize: 12, fontWeight: 500 }}>{phrase(PROXY_LABEL[row.metricId] || '其它')}</span>
  ),
};

const PROXY_LABEL = {
  'QLT-011': '检索 · 无结果占比',
  'QLT-021': '反馈 · 点赞',
  'QLT-022': '反馈 · 点踩',
  'QLT-023': '反馈 · 覆盖率',
};

/**
 * 「本页已移除的分析块」的三行内容（UI 重设计第三阶段，`Records` 的输入）。
 *
 * ★ 三栏是固定语义：**分析块 / 为什么不呈现 / 恢复条件**。
 *   重设计前这三块是一条条 `·` 开头的段落，里面「为什么」与「怎么办」揉在同一句，
 *   读者扫不出「哪几块能恢复、各自等什么」—— 这正是换三栏结构的唯一理由。
 *
 * ★ 文案与旧 HTML 段落**逐字等价**（`不渲染矩阵` / `默认矩阵兜底` 两条被单测与 E2E 点名，
 *   一个字都不能少）；这里只做「分栏」，不做改写。
 */
const REMOVED_BLOCKS = [
  {
    index: '01',
    name: '准确率趋势折线',
    reason: '旧接口 trend.series[].data 恒为空数组 ⇒ 图上只有坐标轴，读者会误读成「准确率跌到 0」。',
    recovery: '评测源接入后按批次重建。',
  },
  {
    index: '02',
    name: '改写准确率分析表与改写失败根因 TOP3',
    reason:
      '需要标注真值才能算对错；目录当前无对应受治理指标（顶层摘要 overallStats 只有一句「暂无准确率样本」）。',
    recovery: '取得标注真值合同后重建；在此之前不画替代表。',
  },
  {
    index: '03',
    name: "意图混淆矩阵与 Cramér's V",
    reason: 'confusion.totalSamples = 0 —— 没有「实际意图 × 预测意图」的配对标注样本。',
    recovery: '空样本时不渲染矩阵，也不采用任何默认矩阵兜底（P0 AIINS-P0-01 的结论继续生效）。',
  },
];

/*
 * ★ I-63：这里原有 `REAL_EVAL_LABEL = { QLT-003:'评测准确率', QLT-025:'改写准确率',
 *   QLT-026:'意图混淆矩阵' }`，只被 `evalGapReason` 用作名字前缀。它已删除，原因有二：
 *   ① 它与三张等待卡的**标题**（'真实评测准确率' / '改写准确率' / "混淆矩阵与 Cramér's V"）
 *      是两套并不一致的命名 —— 同一项指标在页面上有两个名字，改一处必忘另一处；
 *   ② 前缀写在「缺什么」里是重复劳动：标题就在同一张卡片的上方。
 *   现在人类可读名只有一个来源：等待卡的 `title`。
 */

/** 真实评测指标的等待卡标题：**命名唯一来源**（`evalGapReason` 不再另起名字）。 */
const REAL_EVAL_TITLE = {
  'QLT-003': '真实评测准确率（QLT-003）',
  'QLT-025': '改写准确率（QLT-025）',
  'QLT-026': "混淆矩阵与 Cramér's V（QLT-026）",
};

function metricOf(metrics, metricId) {
  return metrics.find((row) => row.metricId === metricId) || null;
}

function gapOf(gaps, metricId) {
  const hit = gaps.find((item) => item.metricId === metricId);
  return hit ? hit.reason : `目录中未找到 ${metricId}，无法确认其状态。`;
}

/**
 * 真实评测指标的等待原因：**取目录真实状态**，不写死「待接入」。
 *
 * ★ 写死文案的风险是它会过期：上游把 QLT-025 发源之后，页面还会说「等待接入」，
 *   与指标字典显示的状态自相矛盾（本仓已在多处踩过「写死的状态说明」这个坑）。
 *
 * ★ 返回**分段数组**而非一句话（I-63）：现场把三段拼成一句后长这样（120+ 字、无换行）——
 *   「意图混淆矩阵 WAITING_EXTERNAL（缺合同：外部测评系统未接入：缺少多模态意图标注集及
 *     QLT-003/004 证据）：目录等待态 WAITING_EXTERNAL：未发源查询，须先补齐数据源/实现合同…」
 *   两个毛病：① 目录 `reason` 自带「目录等待态 WAITING_EXTERNAL：」前缀，与结构化状态位
 *   拼在一起**同一状态说了两遍**；② 嵌套冒号把「缺哪份合同」埋进长句里。
 *   分段后由 `ReasonLines` 逐行呈现，每段只讲一件事。
 *
 * ★ 不再拼 `REAL_EVAL_LABEL` 的名字前缀：卡片标题已经写了人类可读名（且与这里的旧名并不一致），
 *   两套命名并存必然「改一处忘一处」，索性只保留标题那套。
 */
function evalGapReason(metricId, row) {
  if (!row) return [phrase('目录中未找到 {0}', [metricId]), phrase('无法确认其状态。')];
  const status = row.queryStatus || phrase('未知状态');
  const segments = [status];
  if (row.missingContract) segments.push(`${phrase('缺合同：')}${row.missingContract}`);
  const detail = dropStatusEcho(row.reason, status);
  if (detail) segments.push(detail);
  return segments;
}

/**
 * 去掉目录 `reason` 开头的**状态回声**（I-63）。
 *
 * 现场形态：「目录等待态 WAITING_EXTERNAL：未发源查询，须先补齐数据源/实现合同，不会因源恢复自动变绿」。
 * 状态已经作为独立一段呈现，这里只保留它**后半句的后果说明**。
 * 不做这步就会得到「WAITING_EXTERNAL … 目录等待态 WAITING_EXTERNAL：…」这种让读者
 * 怀疑「是不是两个不同的状态」的句子。
 */
function dropStatusEcho(reason, status) {
  if (!reason) return '';
  const text = String(reason).trim();
  const withStatus = new RegExp(`^(目录等待态\\s*)?${status}\\s*[：:]\\s*`);
  if (withStatus.test(text)) return text.replace(withStatus, '').trim();
  return text.replace(/^目录等待态\s*[：:]\s*/, '').trim();
}

export default AccuracyTab;
