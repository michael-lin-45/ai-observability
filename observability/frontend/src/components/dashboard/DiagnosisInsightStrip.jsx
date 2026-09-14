import React from 'react';
import { itab } from '../../utils/nav';
import useAiInsightsEnabled from '../../hooks/useAiInsightsEnabled';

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
 */
function DiagnosisInsightStrip({ insight }) {
  const tone = TONE[insight?.severity] || TONE.UNKNOWN;
  const aiInsightsEnabled = useAiInsightsEnabled();
  const RowTag = aiInsightsEnabled ? 'button' : 'div';
  const rowClickProps = aiInsightsEnabled
    ? { type: 'button', onClick: () => itab('diagnosis') }
    : {};
  return (
    <div data-testid="diagnosis-insight-strip">
      <div style={sectionHeaderStyle}>
        诊断摘要
        <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', fontWeight: 400 }}>跨 TAB 聚合</span>
        <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', fontWeight: 400 }}>
          {insight?.windowLabel || '近 6h'}
        </span>
        {aiInsightsEnabled ? (
          <span
            data-testid="diagnosis-insight-deeplink"
            style={{ marginLeft: 'auto', fontSize: 11, color: '#1677ff', cursor: 'pointer' }}
            onClick={() => itab('diagnosis')}
          >
            查看智能诊断 →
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
              data-testid={`diagnosis-row-${row.metricId}`}
              style={{
                display: 'grid',
                gridTemplateColumns: '64px minmax(0, 1.4fr) minmax(0, 1.2fr) 88px 72px',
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
              <span style={{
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
                {row.status === 'RISK' ? '高危' : '预警'}
              </span>
              <span>{row.label}</span>
              <span>
                {row.valueText}
                {row.thresholdText ? ` ${row.comparator || '>'} ${row.thresholdText}` : ''}
              </span>
              <code style={{ color: '#8c8c8c', fontSize: 11 }}>{row.metricId}</code>
              <span style={{ color: rowTone.text, fontWeight: 600 }}>
                {row.deviationPct == null ? '' : `超 ${Math.round(row.deviationPct)}%`}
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
            还有 {insight.overflow} 项 → 智能诊断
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
