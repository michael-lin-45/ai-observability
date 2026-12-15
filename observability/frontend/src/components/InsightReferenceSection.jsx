import useObsDisplayOption from '../hooks/useObsDisplayOption';
import { formatMetricValue } from '../services/insightAdapters';
import { formatBeijingTime } from '../utils/time';
import React from 'react';
import Card from 'antd/es/card';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';
import { metricDisplayName } from '../i18n/metricPresentation';

/**
 * InsightReferenceSection — 「仅历史参考」分区（P2-3 从 `AgentPerfTab.ReferenceSection` 抽出）。
 *
 * ★ 承载的是**越阈但已过新鲜度 SLA** 的项。三条不可省的呈现纪律（来自 I-29/I-31 的实测教训）：
 *   1. 本分区**不是当前告警**：整块给一句显式警示，行内不出现任何「当前严重度」措辞；
 *   2. 每行必须带 `data-reference-only="1"` —— 断言与下游过滤都靠它，
 *      否则「参考行」会被算进「当前异常数」（P2-2 实测跨 Tab 命中 7 = 诊断 5 + 本 Tab 2）；
 *   3. 空窗必须**明说没有**，而不是不渲染 —— 「没有越阈参考项」与「这一块没实现」不是一回事。
 *
 * ★ 时间用 `ageText`（后端按**逐行最新点**算，I-42）；行内不再自行推算，
 *   否则前后端会各算一份并必然漂移。
 *
 * ── UI 重设计 2026-09-18 ────────────────────────────────────────────────────
 * 重设计前每行是**三段 12px 白文**垂直堆叠：
 *     `{名称}（{ID}）{ageText} · 当时 {status} · 参考档 {sev}`
 *     `{结论}`
 *     `责任域 {domain}`
 * 三段的字号与颜色几乎相同 ⇒ 读第 5 行时已经忘了第 1 行讲的是哪一项，而「哪一项」恰恰是
 * 参考分区唯一的检索维度。（同 `Records` 的设计理由：**竖向可比**。）
 * 现在改为行式结构：身份行（名称 + 等宽 ID + 时间/档位徽标）→ 结论行 → 责任域脚注，
 * 三档字号递减，多行之间**名称列与结论列各自对齐**。
 *
 * ★ 外壳**必须保留 antd `<Card>`**：`data-testid` / `data-count` 挂在 Card 根节点上，
 *   E2E 用 `getByTestId('perf-references')` + `data-count` 做空态/非空态分流，行为不能变。
 *
 * @param {object}   props
 * @param {string}   props.testIdPrefix 测试挂点前缀（如 `perf` / `token`）
 * @param {Array}    props.references   `normalizeHistoricalReferences()` 的产出
 * @param {string}   [props.title]      卡片标题
 */
export default function InsightReferenceSection({
  testIdPrefix,
  references,
  title = '仅历史参考（越阈但已过新鲜度 SLA）',
}) {
  useI18n();
  const diagnostics = useObsDisplayOption('showInsightDiagnostics');
  const rows = Array.isArray(references) ? references : [];
  if (!diagnostics && rows.length === 0) return null;
  return (
    <Card
      data-testid={`${testIdPrefix}-references`}
      data-count={rows.length}
      title={<span className="ix-card__title">{phrase(diagnostics ? title : '历史异常')}</span>}
      styles={{ body: { padding: 14 } }}
    >
      {rows.length === 0 ? (
        <div className="ix-note" data-testid={`${testIdPrefix}-references-empty`}>
          {phrase('本窗没有越阈的历史参考项。')}
        </div>
      ) : (
        <>
          {!diagnostics && <p className="ix-note" data-testid={`${testIdPrefix}-reference-compact`}>
            {phrase('历史参考 {0} 项：越阈但已过新鲜度 SLA，仅供追溯。', [rows.length])}
          </p>}
          <details className="ix-business-details" open={diagnostics}
            data-testid={`${testIdPrefix}-reference-details`}>
          <summary>{phrase('展开历史参考明细')}</summary>
          <div
            className="ix-note ix-note--warn"
            data-testid={`${testIdPrefix}-reference-warning`}
            style={{ marginBottom: 8 }}
          >
            {phrase(diagnostics ? '已超出新鲜度 SLA，不得作为当前告警，也不得据此处置。' : '历史记录，仅供参考')}
          </div>
          <div className="ix-rows">
            {rows.map((reference) => (
              <div
                className="ix-row"
                key={reference.referenceId || reference.metricId}
                data-testid={`${testIdPrefix}-reference-${reference.metricId}`}
                data-reference-only="1"
              >
                {/* 身份行：名称（是谁） + ID（可检索） + 时间/档位（为什么在这儿）
                    ★ 括号必须留：原实现的文本是 `名称（ID）`，改动文本边界会让
                      形如 `toContainText('（RUN-024）')` 的断言无谓变红 —— 只调间距不调文本。 */}
                <div className="ix-row__head">
                  <span className="ix-row__name">{phrase(metricDisplayName(reference))}</span>
                  {diagnostics && <span className="ix-row__badge">（{reference.metricId}）</span>}
                  <span className="ix-row__badge">
                    {diagnostics ? reference.ageText : reference.observedAt && formatBeijingTime(reference.observedAt)}
                    {diagnostics && (' · ' + reference.thresholdStatus + ' · ' + reference.referenceSeverity)}
                  </span>
                </div>
                {/* 结论行：本行唯一的正文，给最实的字色 */}
                {diagnostics ? <div className="ix-row__body">{reference.conclusion}</div> : (
                  <HistoricalValue reference={reference} />
                )}
                {/* 脚注：责任域 —— 要能查到，不是要读到 */}
                {diagnostics && <div className="ix-row__foot">{phrase('责任域')} {reference.ownerDomain || '—'}</div>}
              </div>
            ))}
          </div>
          </details>
        </>
      )}
    </Card>
  );
}

function HistoricalValue({ reference }) {
  const evidence = Array.isArray(reference.evidence) ? reference.evidence.find(item => Number.isFinite(item?.value)) : reference.evidence;
  if (!Number.isFinite(evidence?.value)) return null;
  return <div className="ix-row__body">
    {evidence.statistic?.startsWith('P') ? evidence.statistic + ' ' : ''}
    {formatMetricValue(evidence.value, evidence.unit, evidence.displayUnit)}
  </div>;
}
