import React from 'react';
import { itab } from '../../utils/nav';
import useAiInsightsEnabled from '../../hooks/useAiInsightsEnabled';
import { useI18n } from '../../i18n/I18nProvider';
import { phrase } from '../../i18n/phrases';
import './DiagnosisInsightStrip.css';

const TONE = {
  RISK: { bg: '#fff2f0', border: '#ff4d4f', text: '#cf1322', pill: '#ff4d4f' },
  WARN: { bg: '#fff7e6', border: '#fa8c16', text: '#d46b08', pill: '#fa8c16' },
  OK: { bg: '#f6ffed', border: '#52c41a', text: '#389e0d', pill: '#52c41a' },
  UNKNOWN: { bg: '#fafafa', border: '#d9d9d9', text: '#8c8c8c', pill: '#8c8c8c' },
};

/**
 * DiagnosisInsightStrip — 总览大屏「诊断摘要」条。
 *
 * 数据本身恒定展示；只有「指向 AI 洞察」的交互入口受系统设置里的显隐开关控制：
 * 关闭时移除「查看智能诊断 →」、行下钻与「还有 N 项 →」按钮，行退化为纯展示。
 *
 * ★ `data-loading` 挂点（2026-09-18 补，与七个 TAB 的根挂点同一约定）：
 *   本组件**无自有请求**，数据来自父级的 `insight` prop；数据未到时它照样渲染外壳
 *   （`insight?.headline` 为空、`rows` 为空数组）。于是「容器已可见」与「数据已落定」
 *   是**两个时刻** —— 这本身没错（不该让整条摘要占着骨架闪烁），但没有落定标识时，
 *   下游只能靠"等一会儿"或"数行数"来判断，而**数行数会把「还没到」读成「确实没有」**。
 *   实证：`e2e-ai-insights-visibility.spec.mjs` 的「诊断行下钻 A/B」用例
 *   在容器可见后**立刻** `rows().count()`，拿到瞬时 0 就 `test.skip`，
 *   并把理由写成「旧引擎载荷 rows 恒为空 ⇒ 本 E2E 永久跳过」——
 *   而 2026-09-18 实测该页**确实渲染 2 行**（`diagnosis-row-RUN-004` / `-AGT-002`）。
 *   即：**一个可跑的用例被一条错误的判据永久静音了**，还附带一条与现场相反的产品结论。
 *
 *   ⚠️ 落定信号只能是父级的 **`loading`**，不能是本组件拿到的 `insight`：
 *   父级用 `useMemo` 在**首屏**就把 `insight` 造成了一个非 null 对象
 *   （`buildDiagnosisInsight({ config, samples: 空, … })`）⇒ 拿 `insight == null`
 *   当"没到"会从第一帧起就恒为「已落定」（本挂点第一版就写错了，E2E 仍读到 0 行才暴露）。
 *   `loading` 由父级在 `fetchMetricBatch` 前后翻转，才是真正的落定边界。
 */
function formatDeviationPct(pct) {
  if (pct == null || !Number.isFinite(Number(pct))) return null;
  const abs = Math.abs(Number(pct));
  if (abs > 0 && abs < 1) return Number(abs.toFixed(2));
  return Math.round(abs);
}

function DiagnosisInsightStrip({ insight, loading = false, title }) {
  useI18n();
  const tone = TONE[insight?.severity] || TONE.UNKNOWN;
  const aiInsightsEnabled = useAiInsightsEnabled();
  const RowTag = aiInsightsEnabled ? 'button' : 'div';
  const rowClickProps = aiInsightsEnabled
    ? { type: 'button', onClick: () => itab('diagnosis') }
    : {};
  /** 未落定 = 父级仍在取数，或父级压根没给 `insight`（缺值）。 */
  const pending = loading || insight == null;
  return (
    <div
      className="dashboard-diagnosis-strip"
      data-testid="diagnosis-insight-strip"
      /* 1 = 还没到（缺值 / 取数中），0 = 已落定。
         ★ 缺值≠0 的纪律在这里同样成立：未落定只表示"没拿到"，
         不代表"没有超阈值项"（后者由 `insight.rows.length === 0` 表达）。 */
      data-loading={pending ? '1' : '0'}
    >
      <div style={sectionHeaderStyle}>
        {title || phrase('诊断摘要')}
        <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', fontWeight: 400 }}>{phrase('跨 TAB 聚合')}</span>
        <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', fontWeight: 400 }}>
          {insight?.windowLabel || phrase('近 6h')}
        </span>
        {aiInsightsEnabled ? (
          <span
            data-testid="diagnosis-insight-deeplink"
            style={{ marginLeft: 'auto', fontSize: 11, color: '#1677ff', cursor: 'pointer' }}
            onClick={() => itab('diagnosis')}
          >
            {phrase('查看智能诊断 →')}
          </span>
        ) : null}
      </div>
      <div style={{
        border: `1px solid ${tone.border}`,
        borderRadius: 8,
        overflow: 'hidden',
        background: '#fff',
      }}>
        <div style={{
          padding: '10px 14px',
          background: tone.bg,
          color: tone.text,
          fontSize: 13,
          fontWeight: 600,
          borderBottom: insight?.rows?.length ? `1px solid ${tone.border}` : 'none',
        }}>
          {insight?.headline}
          {insight?.detail ? (
            <div style={{ fontWeight: 400, fontSize: 12, marginTop: 4 }}>{insight.detail}</div>
          ) : null}
        </div>
        {(insight?.rows || []).map((row) => {
          const rowTone = TONE[row.status] || TONE.WARN;
          return (
            <RowTag
              {...rowClickProps}
              key={`${row.metricId}-${row.expr}`}
              className="dashboard-diagnosis-row"
              data-testid={`diagnosis-row-${row.metricId}`}
              style={{
                alignItems: 'center',
                gap: 8,
                width: '100%',
                textAlign: 'left',
                border: 'none',
                borderTop: '1px solid #f0f0f0',
                background: '#fff',
                padding: '8px 14px',
                cursor: aiInsightsEnabled ? 'pointer' : 'default',
                fontSize: 12,
                color: 'rgba(0,0,0,.75)',
              }}
            >
              <span className="dashboard-diagnosis-row__status" style={{
                display: 'inline-flex',
                alignItems: 'center',
                gap: 4,
                color: rowTone.pill,
                fontWeight: 600,
              }}>
                <span style={{
                  width: 8,
                  height: 8,
                  borderRadius: '50%',
                  background: rowTone.pill,
                  flex: '0 0 auto',
                }} />
                {row.status === 'RISK' ? phrase('高危') : phrase('预警')}
              </span>
              <span className="dashboard-diagnosis-row__label">{row.label}</span>
              <span className="dashboard-diagnosis-row__comparison">
                {row.valueText}
                {row.thresholdText ? ` ${row.comparator || '>'} ${row.thresholdText}` : ''}
              </span>
              <code className="dashboard-diagnosis-row__metric" style={{ color: '#8c8c8c', fontSize: 11 }}>{row.metricId}</code>
              <span className="dashboard-diagnosis-row__deviation" style={{ color: rowTone.text, fontWeight: 600 }}>
                {(() => {
                  const pct = formatDeviationPct(row.deviationPct);
                  if (pct == null) return '';
                  return phrase(row.comparator === '<' ? '低 {0}%' : '超 {0}%', [pct]);
                })()}
              </span>
            </RowTag>
          );
        })}
        {aiInsightsEnabled && insight?.overflow > 0 ? (
          <button
            type="button"
            data-testid="diagnosis-overflow-deeplink"
            onClick={() => itab('diagnosis')}
            style={{
              width: '100%',
              border: 'none',
              background: '#fafafa',
              padding: '8px 14px',
              textAlign: 'right',
              color: '#1677ff',
              cursor: 'pointer',
              fontSize: 12,
            }}
          >
            {phrase('还有 ')}{insight.overflow}{phrase(' 项 → 智能诊断')}
          </button>
        ) : null}
      </div>
    </div>
  );
}

const sectionHeaderStyle = {
  fontSize: 13,
  fontWeight: 600,
  color: 'rgba(0,0,0,.65)',
  marginBottom: 12,
  display: 'flex',
  alignItems: 'center',
  gap: 8,
  paddingLeft: 10,
  borderLeft: '3px solid #1677ff',
};

export default DiagnosisInsightStrip;
