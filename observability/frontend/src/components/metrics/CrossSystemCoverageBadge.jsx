import React, { useState } from 'react';
import { useI18n } from '../../i18n/I18nProvider';
import { getActiveLocale } from '../../i18n/locale';
import {
  displayDigits,
  formatAggregationReason,
  formatChartNumber,
  formatCoverageBadge,
  normalizeDisplayUnit,
  toDisplayValue,
} from '../../pages/metric-monitor/metricMonitorModel';

const TONE_STYLES = Object.freeze({
  warning: { color: '#ad6800', background: '#fff7e6', border: '#ffd591' },
  info: { color: '#0958d9', background: '#e6f4ff', border: '#91caff' },
  error: { color: '#cf1322', background: '#fff2f0', border: '#ffccc7' },
  success: { color: '#389e0d', background: '#f6ffed', border: '#b7eb8f' },
  neutral: { color: '#595959', background: '#fafafa', border: '#d9d9d9' },
});

function formatMetricScalar(raw, entry, unitOverride, isEn) {
  if (raw == null || !Number.isFinite(Number(raw))) return '—';
  const scaled = entry ? toDisplayValue(Number(raw), entry) : Number(raw);
  if (scaled == null) return '—';
  const digits = entry ? displayDigits(entry) : 2;
  const formatted = formatChartNumber(scaled, digits);
  const resolvedUnit = unitOverride != null
    ? unitOverride
    : normalizeDisplayUnit(entry?.displayUnit || entry?.unit || '');
  if (!resolvedUnit) return formatted;
  return `${formatted}${isEn && /[a-z]/i.test(resolvedUnit) ? ' ' : ''}${resolvedUnit}`;
}

function formatSystemStatus(status, reason, isEn) {
  if (reason) return formatAggregationReason(reason, isEn ? 'en-US' : 'zh-CN');
  const code = String(status || '').toUpperCase();
  const labels = {
    FRESH: isEn ? 'Fresh' : '新鲜',
    STALE: isEn ? 'Stale' : '陈旧',
    NO_DATA: isEn ? 'No data' : '无数据',
    UNAVAILABLE: isEn ? 'Unavailable' : '不可用',
    WAITING_SOURCE: isEn ? 'Waiting source' : '等待来源',
    WAITING_EXTERNAL: isEn ? 'Waiting external' : '需外部输入',
    WAITING_EVALUATION: isEn ? 'Waiting evaluation' : '待评测',
  };
  return labels[code] || code || '—';
}

/**
 * Displays Topic 87 cross-system coverage semantics, partial values (never labeled as Total),
 * missing system reasons, per-system sum hints (when unified identity is missing),
 * and an expandable per-system breakdown.
 */
export default function CrossSystemCoverageBadge({
  reduction,
  entry = null,
  unit = null,
  totalSystems = null,
  systemDisplays = {},
  locale: localeProp = null,
  compact = false,
  defaultExpanded = false,
}) {
  const i18n = useI18n();
  const locale = localeProp || i18n?.locale || getActiveLocale();
  const isEn = locale === 'en-US';
  const [expanded, setExpanded] = useState(Boolean(defaultExpanded));

  if (!reduction || !reduction.coverage) return null;
  const coverage = String(reduction.coverage).toUpperCase();
  const perSystemEntries = Object.entries(reduction.perSystemValues || {});
  const contributing = Array.isArray(reduction.contributingSystems) ? reduction.contributingSystems : [];

  // Single-system FULL needs no extra cross-system chrome.
  if (coverage === 'FULL' && contributing.length <= 1 && perSystemEntries.length <= 1) {
    return null;
  }

  const badge = formatCoverageBadge(reduction, totalSystems, systemDisplays, locale);
  if (!badge) return null;

  const tone = TONE_STYLES[badge.tone] || TONE_STYLES.neutral;
  const missingMap = reduction.missingSystems || {};
  const hasBreakdown = perSystemEntries.length > 0;
  const showInlineBreakdown = coverage === 'SPLIT_ONLY' && !compact && hasBreakdown;
  const showBreakdownList = showInlineBreakdown || (expanded && hasBreakdown);
  const nameOf = (key) => systemDisplays?.[key] || key;

  const toggleBreakdown = (event) => {
    event.stopPropagation();
    setExpanded((prev) => !prev);
  };

  return (
    <div
      data-testid="cross-system-coverage"
      data-coverage={coverage}
      onClick={(event) => event.stopPropagation()}
      style={{
        display: 'flex',
        flexDirection: 'column',
        gap: compact ? 4 : 6,
        marginTop: compact ? 4 : 8,
        fontSize: compact ? 11 : 12,
      }}
    >
      <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
        {badge.label && (
          <span
            data-testid="coverage-badge"
            data-coverage={coverage}
            style={{
              display: 'inline-flex',
              alignItems: 'center',
              padding: compact ? '1px 6px' : '2px 8px',
              borderRadius: 999,
              fontSize: compact ? 10 : 11,
              fontWeight: 600,
              color: tone.color,
              background: tone.background,
              border: `1px solid ${tone.border}`,
              lineHeight: 1.4,
            }}
          >
            {badge.label}
          </span>
        )}
        {hasBreakdown && !showInlineBreakdown && (
          <button
            type="button"
            data-testid="breakdown-toggle"
            aria-expanded={expanded}
            onClick={toggleBreakdown}
            style={{
              background: 'transparent',
              border: 'none',
              padding: 0,
              color: '#1677ff',
              fontSize: compact ? 10 : 11,
              cursor: 'pointer',
              fontWeight: 500,
            }}
          >
            {expanded
              ? (isEn ? 'Hide breakdown' : '收起明细')
              : (isEn ? `Breakdown (${perSystemEntries.length})` : `按系统明细 (${perSystemEntries.length})`)}
          </button>
        )}
      </div>

      {coverage === 'PARTIAL' && reduction.partialValue != null && (
        <div
          data-testid="partial-value"
          style={{
            display: 'flex',
            alignItems: 'baseline',
            gap: 6,
            color: '#ad6800',
            fontWeight: 600,
          }}
        >
          <span>{isEn ? 'Partial value:' : '部分样本值：'}</span>
          <span style={{ fontFamily: "'JetBrains Mono', monospace" }}>
            {formatMetricScalar(reduction.partialValue, entry, unit, isEn)}
          </span>
        </div>
      )}

      {coverage === 'PARTIAL' && badge.detail && (
        <div
          data-testid="missing-systems"
          style={{ color: 'rgba(0,0,0,.55)', fontSize: compact ? 10 : 11, lineHeight: 1.4 }}
        >
          {isEn ? `Missing: ${badge.detail}` : `缺口：${badge.detail}`}
        </div>
      )}

      {coverage === 'SPLIT_ONLY' && reduction.perSystemSumHint != null && (
        <div
          data-testid="per-system-sum-hint"
          style={{ color: '#0958d9', fontSize: compact ? 10 : 11, lineHeight: 1.4 }}
        >
          {isEn
            ? `Sum of systems (may overlap): ${formatMetricScalar(reduction.perSystemSumHint, entry, unit, isEn)}`
            : `各系统合计（可能重复）：${formatMetricScalar(reduction.perSystemSumHint, entry, unit, isEn)}`}
        </div>
      )}

      {showBreakdownList && (
        <div
          data-testid="per-system-breakdown"
          style={{
            border: '1px solid #f0f0f0',
            borderRadius: 6,
            background: '#fafafa',
            padding: compact ? '4px 6px' : '6px 10px',
            display: 'flex',
            flexDirection: 'column',
            gap: 3,
          }}
        >
          {perSystemEntries.map(([systemKey, stats]) => {
            const sysReason = missingMap[systemKey] || null;
            const sysValue = stats?.value;
            const hasVal = sysValue != null && Number.isFinite(Number(sysValue));
            return (
              <div
                key={systemKey}
                data-testid={`breakdown-row-${systemKey}`}
                style={{
                  display: 'flex',
                  justifyContent: 'space-between',
                  alignItems: 'center',
                  gap: 8,
                  fontSize: compact ? 10 : 11,
                }}
              >
                <span style={{ color: 'rgba(0,0,0,.75)', fontWeight: 500 }}>{nameOf(systemKey)}</span>
                <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
                  <span style={{ fontFamily: "'JetBrains Mono', monospace", fontWeight: 600, color: hasVal ? 'rgba(0,0,0,.88)' : 'rgba(0,0,0,.35)' }}>
                    {formatMetricScalar(sysValue, entry, unit, isEn)}
                  </span>
                  <span style={{ color: 'rgba(0,0,0,.45)' }}>
                    {formatSystemStatus(stats?.status, sysReason, isEn)}
                  </span>
                </span>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}
