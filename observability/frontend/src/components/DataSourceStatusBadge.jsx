import { useI18n } from "../i18n/I18nProvider";
import { phrase } from "../i18n/phrases";
import React from 'react';
import { getSourceStatusMeta } from '../utils/observabilityView';

/**
 * 数据源状态徽章。
 *
 * 徽章只露出中文口径（实时 / 数据不可用 / 等待外部数据源…），机器可读的枚举码
 * 始终保留在 `data-source-status` 属性上，供测试与自动化查询。
 * 英文枚举码（FRESH / UNAVAILABLE…）会与中文标签重复表达同一状态，在紧凑卡片里
 * 纯属噪音，因此默认不再渲染；确需并排展示审计码时传 `showCode`。
 */
function DataSourceStatusBadge({
  status, label, value, suffix = '', compact = false, showValue = true, showCode = false,
}) {
  useI18n();
  const meta = getSourceStatusMeta(status);
  const hasValue = meta.numeric && value !== null && value !== undefined && Number.isFinite(Number(value));

  return (
    <span
      data-source-status={meta.status}
      style={{ display: 'inline-flex', alignItems: 'center', gap: compact ? 5 : 8, flexWrap: 'wrap', flexShrink: 0 }}
    >
      {showValue && hasValue && (
        <strong style={{ fontVariantNumeric: 'tabular-nums', color: '#1f1f1f' }}>
          {value}{suffix}
        </strong>
      )}
      {showValue && !hasValue && <strong aria-label={phrase("无可用数值")}>—</strong>}
      <span
        style={{
          display: 'inline-flex',
          alignItems: 'center',
          padding: compact ? '1px 6px' : '2px 8px',
          borderRadius: 999,
          fontSize: compact ? 10 : 11,
          fontWeight: 600,
          color: meta.color,
          background: meta.background,
          // borderStyle 缺省为 solid ⇒ 既有状态的边框渲染逐字节不变；
          // EMPTY（区间无数据）用虚线框与 NO_DATA 的实线框区分（0915）。
          border: `1px ${meta.borderStyle || 'solid'} ${meta.border}`,
          whiteSpace: 'nowrap',
          flexShrink: 0,
        }}
      >
        {label ?? meta.label}
      </span>
      {showCode && <code style={{ fontSize: 9, color: '#8c8c8c' }}>{meta.status}</code>}
    </span>
  );
}

export default DataSourceStatusBadge;
